package io.github.testlens.selenium.network;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.redaction.RedactionPolicy;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Provides passive manual or WebDriver BiDi network diagnostics for one WebDriver session.
 * Requested and active capture modes are distinct: unsupported or failed starts never constitute a valid capture
 * snapshot. The component observes metadata exposed by WebDriver BiDi; it does not intercept, mock, or capture
 * request or response bodies, and it does not fall back to CDP or performance logs.
 */
public final class NetworkDiagnostics {
    private final WebDriver driver;
    private final OverlayLogger logger;
    private final NetworkCaptureSourceFactory captureFactory;
    private final RedactionPolicy redactionPolicy;
    private final ReentrantLock lock = new ReentrantLock();
    private final Condition eventArrived = lock.newCondition();
    private final List<NetworkEvent> events = new ArrayList<>();
    private NetworkDiagnosticsOptions options = NetworkDiagnosticsOptions.defaults();
    private NetworkDiagnosticsStatus status = NetworkDiagnosticsStatus.STOPPED;
    private NetworkCaptureMode activeMode;
    private NetworkCaptureSource captureSource;
    private Throwable startFailure;
    private Map<String, String> startDiagnostics = Map.of();
    private String statusMessage = "Network diagnostics are not started";
    private boolean started;
    private boolean captureSnapshotValid;
    private boolean startInProgress;
    private boolean limitWarningEmitted;
    private long generation;
    private int capturedEvents;
    private int ignoredEvents;
    private int droppedEvents;
    private int startAttempts;

    private static final String START_ATTEMPTS = "captureStartAttempts";
    private static final Duration START_RETRY_BACKOFF = Duration.ofMillis(250);
    private static final Duration MAX_START_RETRY_BACKOFF = Duration.ofSeconds(1);

    public NetworkDiagnostics(WebDriver driver) {
        this(driver, OverlayLogger.noop(), SeleniumBiDiNetworkCaptureSource::open);
    }

    public NetworkDiagnostics(WebDriver driver, OverlayLogger logger) {
        this(driver, logger, SeleniumBiDiNetworkCaptureSource::open);
    }

    NetworkDiagnostics(WebDriver driver, OverlayLogger logger, NetworkCaptureSourceFactory captureFactory) {
        if (driver == null) throw new IllegalArgumentException("driver must not be null");
        this.driver = driver;
        this.logger = logger == null ? OverlayLogger.noop() : logger;
        this.redactionPolicy = this.logger.redactionPolicy();
        this.captureFactory = Objects.requireNonNull(captureFactory, "captureFactory");
    }

    /**
     * Starts a new capture generation in the requested mode without falling back to another source.
     * A concurrent {@link #stop()} invalidates an initialization in progress; late callbacks and late completion
     * from that generation cannot reactivate capture.
     */
    public NetworkDiagnostics start(NetworkDiagnosticsOptions requestedOptions) {
        long stoppedGeneration = stopGeneration();
        NetworkDiagnosticsOptions effective = requestedOptions == null
                ? NetworkDiagnosticsOptions.defaults() : requestedOptions;
        NetworkCaptureMode requestedMode = effective.captureMode();
        long token;
        lock.lock();
        try {
            // A later start/stop may finish while the old source performs health/cleanup I/O.
            // An older restart must not reset or leak that newer generation's source.
            if (stoppedGeneration < 0 || generation != stoppedGeneration) return this;
            options = effective;
            generation++;
            token = generation;
            started = false;
            activeMode = null;
            status = NetworkDiagnosticsStatus.STOPPED;
            startFailure = null;
            startDiagnostics = Map.of();
            captureSnapshotValid = false;
            startInProgress = requestedMode == NetworkCaptureMode.BIDI
                    || requestedMode == NetworkCaptureMode.AUTO;
            limitWarningEmitted = false;
            startAttempts = 0;
            statusMessage = "Network diagnostics are not started";
            if (requestedMode == NetworkCaptureMode.OFF) {
                statusMessage = "Network diagnostics are disabled (OFF)";
                addInternal(NetworkEvent.info(statusMessage));
            } else if (requestedMode == NetworkCaptureMode.MANUAL) {
                activate(token, NetworkCaptureMode.MANUAL, null);
                statusMessage = "Network diagnostics started in MANUAL mode";
                addInternal(NetworkEvent.info(statusMessage));
            } else if (requestedMode == NetworkCaptureMode.PERFORMANCE_LOGS) {
                markUnsupported("Network capture mode PERFORMANCE_LOGS is not implemented");
                startDiagnostics = Map.of("failureCategory", "UNSUPPORTED", "initializationStage", "SELECT_CAPTURE_MODE");
            }
            eventArrived.signalAll();
        } finally {
            lock.unlock();
        }
        if (requestedMode == NetworkCaptureMode.OFF) {
            emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STOPPED, UiTestLensStatus.SKIPPED,
                    UiTestLensLogLevel.INFO, statusMessage(), null, null);
            return this;
        }
        if (requestedMode == NetworkCaptureMode.MANUAL) {
            emitStarted(NetworkCaptureMode.MANUAL);
            return this;
        }
        if (requestedMode == NetworkCaptureMode.PERFORMANCE_LOGS) {
            emitUnsupported();
            requireAvailable(token, effective);
            return this;
        }

        NetworkCaptureSink sink = new NetworkCaptureSink() {
            @Override
            public void recorded(NetworkEvent event) {
                recordCaptured(token, event);
            }

            @Override
            public void ignored() {
                recordIgnored(token);
            }

            @Override
            public void failed(RuntimeException failure) {
                recordCaptureFailure(token, failure, "EVENT");
            }
        };
        int maxAttempts = effective.maxStartAttempts();
        boolean activated = false;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            recordStartAttempt(token, attempt);
            NetworkCaptureSource opened = null;
            try {
                opened = captureFactory.open(driver, effective, sink);
                boolean accepted;
                lock.lock();
                try {
                    accepted = generation == token && startInProgress && !started && captureSource == null;
                    if (accepted) {
                        Map<String, String> diagnostics = new LinkedHashMap<>(opened.diagnostics());
                        diagnostics.put(START_ATTEMPTS, String.valueOf(attempt));
                        startDiagnostics = Map.copyOf(diagnostics);
                        activate(token, NetworkCaptureMode.BIDI, opened);
                        statusMessage = "Network diagnostics started with WebDriver BiDi"
                                + (requestedMode == NetworkCaptureMode.AUTO ? " (AUTO selected BIDI)" : "");
                        addInternal(NetworkEvent.info(statusMessage));
                        opened = null;
                    }
                    eventArrived.signalAll();
                } finally {
                    lock.unlock();
                }
                if (!accepted) {
                    RuntimeException cleanupFailure = closeQuietly(opened, null);
                    opened = null;
                    if (cleanupFailure != null) emitCancelledSourceCleanupFailure(cleanupFailure);
                } else {
                    activated = true;
                    emitStarted(NetworkCaptureMode.BIDI);
                }
                break;
            } catch (NetworkCaptureUnsupportedException unsupported) {
                markStartUnsupported(token, requestedMode, unsupported);
                break;
            } catch (LinkageError failure) {
                markStartFailed(token, requestedMode,
                        SeleniumBiDiCompatibility.incompatible("Selenium BiDi startup is incompatible", failure));
                break;
            } catch (RuntimeException failure) {
                // The factory released whatever the failed attempt had created before it threw.
                if (attempt < maxAttempts && retryable(failure) && awaitRetry(token, attempt, maxAttempts, failure)) {
                    continue;
                }
                markStartFailed(token, requestedMode, failure);
                break;
            } finally {
                RuntimeException cleanupFailure = closeQuietly(opened, null);
                if (cleanupFailure != null) emitCancelledSourceCleanupFailure(cleanupFailure);
            }
        }
        // The policy judges the start. A capture that started and failed a moment later was lost, not missing: it is
        // reported as lost and stays held until stop, and whether start() throws must not depend on that timing.
        if (!activated) requireAvailable(token, effective);
        return this;
    }

    private void recordStartAttempt(long token, int attempt) {
        lock.lock();
        try {
            if (generation == token) startAttempts = attempt;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Only a failure another attempt can change is retried: a command that got no answer, a connection that could not
     * be opened. An unsupported session, an incompatible Selenium version, a closed session and a subscription the
     * browser rejected stay failed.
     */
    private static boolean retryable(RuntimeException failure) {
        if (!(failure instanceof BiDiCaptureException bidi)) return false;
        return switch (bidi.category()) {
            case TRANSPORT_ERROR, REMOTE_ENDPOINT_UNAVAILABLE -> true;
            // A session that was created without the webSocketUrl capability has no BiDi endpoint to wait for.
            case INITIALIZATION_FAILED -> !"false".equals(bidi.diagnostics().get("webSocketUrlCapability"));
            default -> false;
        };
    }

    /** Reports the failed attempt and waits before the next one; {@code false} when the start was cancelled. */
    private boolean awaitRetry(long token, int attempt, int maxAttempts, RuntimeException failure) {
        Map<String, String> diagnostics = new LinkedHashMap<>(failureDiagnostics(failure));
        diagnostics.put(START_ATTEMPTS, String.valueOf(attempt));
        String message = "Network capture start attempt " + attempt + " of " + maxAttempts + " failed ("
                + diagnostics.getOrDefault("failureCategory", "CAPTURE_START_FAILED") + "); retrying";
        lock.lock();
        try {
            if (generation != token || !startInProgress) return false;
            addInternal(NetworkEvent.warning(message));
        } finally {
            lock.unlock();
        }
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, UiTestLensStatus.WARN,
                UiTestLensLogLevel.WARN, message, null, failure, diagnostics);
        try {
            Thread.sleep(Math.min(START_RETRY_BACKOFF.toMillis() * attempt, MAX_START_RETRY_BACKOFF.toMillis()));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
        lock.lock();
        try {
            return generation == token && startInProgress;
        } finally {
            lock.unlock();
        }
    }

    /** Raises the availability policy for the start that just finished, unless a later start or stop replaced it. */
    private void requireAvailable(long token, NetworkDiagnosticsOptions effective) {
        if (effective.availability() != NetworkCaptureAvailability.REQUIRED) return;
        NetworkCaptureState state;
        lock.lock();
        try {
            if (generation != token || started) return;
            if (status != NetworkDiagnosticsStatus.FAILED && status != NetworkDiagnosticsStatus.UNSUPPORTED) return;
            state = captureStateLocked();
        } finally {
            lock.unlock();
        }
        throw new NetworkDiagnosticsException(redactionPolicy.redact(
                "Required network capture is unavailable: " + state.describe()), state.failure().orElse(null), state);
    }

    /**
     * Returns what the capture was asked to do and what it is doing: the requested mode, the active mode, the
     * status, the availability policy and, when the capture is not available, the category, stage and cause of the
     * failure. The failure of a capture that was lost stays readable after {@link #stop()}.
     *
     * @since 0.7.1
     */
    public NetworkCaptureState captureState() {
        lock.lock();
        try {
            return captureStateLocked();
        } finally {
            lock.unlock();
        }
    }

    private NetworkCaptureState captureStateLocked() {
        Map<String, String> diagnostics = redactMap(startDiagnostics);
        boolean failed = startFailure != null || status == NetworkDiagnosticsStatus.FAILED
                || status == NetworkDiagnosticsStatus.UNSUPPORTED;
        Throwable cause = startFailure == null ? null : NetworkDiagnosticThrowable.copy(startFailure, redactionPolicy);
        return new NetworkCaptureState(options.captureMode(), started ? activeMode : null, status,
                options.availability(), redactionPolicy.redact(statusMessage),
                failed ? diagnostics.getOrDefault("failureCategory", "") : "",
                failed ? diagnostics.getOrDefault("initializationStage", "") : "",
                startAttempts, cause, diagnostics);
    }

    private void emitCancelledSourceCleanupFailure(RuntimeException failure) {
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STOPPED, UiTestLensStatus.FAILED,
                UiTestLensLogLevel.WARN, "Cancelled network capture cleanup failed", null, failure);
    }

    /**
     * Stops or invalidates the current capture generation, preserves collected events, and never closes the
     * WebDriver. A successfully activated generation remains a valid diagnostic snapshot after it is stopped.
     */
    public NetworkDiagnostics stop() {
        stopGeneration();
        return this;
    }

    private long stopGeneration() {
        NetworkCaptureSource source;
        long stoppedGeneration;
        lock.lock();
        try {
            if (!started && captureSource == null && !startInProgress) return generation;
            if (!verifyCaptureHealthLocked("STOP")) return -1;
            generation++;
            stoppedGeneration = generation;
            started = false;
            startInProgress = false;
            activeMode = null;
            status = NetworkDiagnosticsStatus.STOPPED;
            // A capture that was lost keeps saying why after it is released.
            statusMessage = startFailure == null ? "Network diagnostics stopped"
                    : "Network diagnostics stopped after the capture was lost: " + statusMessage;
            source = captureSource;
            captureSource = null;
            eventArrived.signalAll();
        } finally {
            lock.unlock();
        }
        RuntimeException closeFailure = closeQuietly(source, null);
        if (closeFailure != null) {
            lock.lock();
            try {
                addInternal(NetworkEvent.warning("Network capture stop failed: " + messageFor(closeFailure)));
            } finally {
                lock.unlock();
            }
            emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STOPPED, UiTestLensStatus.FAILED,
                    UiTestLensLogLevel.WARN, "Network diagnostics stopped with a cleanup failure", null, closeFailure);
        } else {
            emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STOPPED, UiTestLensStatus.PASSED,
                    UiTestLensLogLevel.INFO, "Network diagnostics stopped", null, null);
        }
        return stoppedGeneration;
    }

    public boolean isStarted() {
        lock.lock();
        try { return started; } finally { lock.unlock(); }
    }

    public List<NetworkEvent> events() {
        lock.lock();
        try { return List.copyOf(events); } finally { lock.unlock(); }
    }

    public NetworkSummary summary() {
        lock.lock();
        try {
            return NetworkSummary.from(events, ignoredEvents, droppedEvents,
                    options.failedStatusThreshold(), status);
        } finally { lock.unlock(); }
    }

    /** Returns the requested capture mode without starting or changing capture. */
    public NetworkCaptureMode captureMode() {
        lock.lock();
        try { return options.captureMode(); } finally { lock.unlock(); }
    }

    /** Returns the actual active capture mode, which can differ from requested {@code AUTO}. */
    public Optional<NetworkCaptureMode> activeCaptureMode() {
        lock.lock();
        try { return started ? Optional.ofNullable(activeMode) : Optional.empty(); } finally { lock.unlock(); }
    }

    /** Adds a caller-supplied event while MANUAL capture is active. */
    public NetworkEvent addManualEvent(NetworkEvent event) {
        if (event == null) return null;
        NetworkEvent recorded = null;
        RawLogEmission emission = null;
        boolean warnLimit = false;
        lock.lock();
        try {
            if (!started || activeMode != NetworkCaptureMode.MANUAL) return redactEvent(event);
            if (options.isIgnored(event.url())) {
                ignoredEvents++;
                return redactEvent(event);
            }
            NetworkEvent sanitized = retainable(event);
            AddResult result = addCaptured(sanitized);
            recorded = result == AddResult.ADDED ? sanitized : null;
            if (recorded != null) emission = prepareRawLog(recorded);
            warnLimit = result == AddResult.DROPPED_WITH_WARNING;
        } finally { lock.unlock(); }
        if (emission != null) emitRecorded(emission);
        if (warnLimit) emitLimitWarning();
        return recorded == null ? redactEvent(event) : recorded;
    }

    /**
     * Asserts that a valid active or previously activated capture generation contains no failed requests.
     * Never-started, {@code OFF}, unsupported, initializing, and failed-start states fail the assertion rather
     * than treating an absence of data as success.
     */
    public NetworkDiagnosticsResult assertNoFailedRequests() {
        Instant startedAt = Instant.now();
        boolean sameGeneration;
        AssertionCaptureSnapshot snapshot;
        lock.lock();
        try {
            sameGeneration = verifyCaptureHealthLocked("ASSERTION");
            snapshot = assertionCaptureSnapshot();
        }
        finally { lock.unlock(); }
        NetworkSummary current = NetworkSummary.from(snapshot.events(), snapshot.ignoredEvents(),
                snapshot.droppedEvents(), snapshot.failedStatusThreshold(), snapshot.status());
        if (!snapshot.valid() || !sameGeneration) {
            String message = !sameGeneration ? "Network capture changed while verifying connection health"
                    : invalidCaptureAssertionMessage(snapshot);
            NetworkDiagnosticsResult result = NetworkDiagnosticsResult.of(
                    NetworkDiagnosticsStatus.ASSERTION_FAILED, message, current, elapsedSince(startedAt));
            emit(UiTestLensEventType.NETWORK_ASSERTION_FAILED, UiTestLensStatus.FAILED,
                    UiTestLensLogLevel.ERROR, result.message(), null, snapshot.startFailure());
            throw NetworkAssertionError.redacted(result.message(), current, null,
                    snapshot.startFailure(), redactionPolicy);
        }
        if (current.hasFailures()) {
            NetworkDiagnosticsResult result = NetworkDiagnosticsResult.of(
                    NetworkDiagnosticsStatus.ASSERTION_FAILED, current.failureSummary(), current, elapsedSince(startedAt));
            emit(UiTestLensEventType.NETWORK_ASSERTION_FAILED, UiTestLensStatus.FAILED,
                    UiTestLensLogLevel.ERROR, result.message(), null, null);
            throw NetworkAssertionError.redacted(result.message(), current, null, redactionPolicy);
        }
        NetworkDiagnosticsResult result = NetworkDiagnosticsResult.of(
                NetworkDiagnosticsStatus.ASSERTION_PASSED, "No failed network requests", current, elapsedSince(startedAt));
        emit(UiTestLensEventType.NETWORK_ASSERTION_PASSED, UiTestLensStatus.PASSED,
                UiTestLensLogLevel.INFO, result.message(), null, null);
        return result;
    }

    public NetworkWaitResult waitForResponse(String urlContains, int status) {
        return waitForResponse(NetworkWaitCondition.builder().urlContains(urlContains).status(status).build());
    }

    /** Waits on a condition signalled directly by asynchronous capture callbacks. */
    public NetworkWaitResult waitForResponse(NetworkWaitCondition condition) {
        NetworkWaitCondition effective = condition == null ? NetworkWaitCondition.builder().build() : condition;
        Instant startedAt = Instant.now();
        emit(UiTestLensEventType.NETWORK_WAIT_STARTED, UiTestLensStatus.STARTED,
                UiTestLensLogLevel.INFO, "Network wait started: " + effective.summary(), null, null);
        NetworkWaitResult result;
        NetworkWaitCondition retainedCondition = effective.retainedMatchCopy(redactionPolicy);
        lock.lock();
        try {
            result = immediateWaitFailure(effective, startedAt);
            if (result == null) result = awaitMatch(retainedCondition, startedAt);
        } finally { lock.unlock(); }
        NetworkEvent safeEvent = result.matchedEvent();
        NetworkRequest safeRequest = result.matchedRequest();
        NetworkWaitResult safeResult = result.retainedRedacted(redactionPolicy, safeEvent, safeRequest,
                effective.diagnosticSummary(redactionPolicy));
        // The logger creates the redacted diagnostic copy. Keep the original Throwable here so
        // its structural type provenance is captured before any public network wrapper is made.
        emitWaitResult(result);
        return safeResult;
    }

    public NetworkResponseExpectation expectResponse() { return new NetworkResponseExpectation(this); }

    NetworkAssertionError assertionError(NetworkWaitResult result) {
        return NetworkAssertionError.redacted(result == null ? "Network assertion failed" : result.message(),
                summary(), result, redactionPolicy);
    }

    public Optional<NetworkEvent> findMatchingEvent(NetworkWaitCondition condition) {
        NetworkWaitCondition effective = condition == null ? NetworkWaitCondition.builder().build() : condition;
        lock.lock();
        try {
            List<NetworkEvent> snapshot = List.copyOf(events);
            NetworkWaitCondition retained = effective.retainedMatchCopy(redactionPolicy);
            return snapshot.stream().filter(event -> retained.matches(event, snapshot)).findFirst();
        } finally { lock.unlock(); }
    }

    /** Explicitly attaches the current summary to a session. Options never invoke this automatically. */
    public NetworkDiagnosticsResult attachToSession(UiTestLensSession session) {
        NetworkSummary current = summary();
        if (session == null) {
            return NetworkDiagnosticsResult.failed("No UiTestLensSession attached", current, null, Duration.ZERO);
        }
        session.addEvent(io.github.testlens.core.trace.TraceEvent.builder(
                        io.github.testlens.core.trace.TraceEventType.CUSTOM,
                        io.github.testlens.core.trace.TraceStatus.INFO, "Network diagnostics summary")
                .message(current.failureSummary())
                .attribute("requestedCaptureMode", captureMode().name())
                .attribute("activeCaptureMode", activeCaptureMode().map(Enum::name).orElse(""))
                .attribute("totalRequests", String.valueOf(current.totalRequests()))
                .attribute("totalResponses", String.valueOf(current.totalResponses()))
                .attribute("failedResponses", String.valueOf(current.failedResponses()))
                .attribute("failedRequests", String.valueOf(current.failedRequests()))
                .attribute("ignoredEvents", String.valueOf(current.ignoredEvents()))
                .attribute("droppedEvents", String.valueOf(current.droppedEvents())).build());
        return NetworkDiagnosticsResult.of(NetworkDiagnosticsStatus.ATTACHED,
                "Network diagnostics summary attached", current, Duration.ZERO);
    }

    /** Explicitly exports the current event log and attaches it to a session. */
    public NetworkDiagnosticsResult attachToSession(UiTestLensSession session, Path outputPath) {
        Instant startedAt = Instant.now();
        if (session == null) return NetworkDiagnosticsResult.failed(
                "No UiTestLensSession attached", summary(), null, elapsedSince(startedAt));
        if (outputPath == null) return NetworkDiagnosticsResult.failed(
                "Network log output path must not be null", summary(), null, elapsedSince(startedAt));
        try {
            Path parent = outputPath.getParent();
            if (parent != null) Files.createDirectories(parent);
            Files.writeString(outputPath, exportJson());
            NetworkSummary current = summary();
            TraceArtifact artifact = session.attachArtifact(TraceArtifact.networkLog("Network log", outputPath)
                    .withMetadata("totalRequests", String.valueOf(current.totalRequests()))
                    .withMetadata("failedResponses", String.valueOf(current.failedResponses()))
                    .withMetadata("failedRequests", String.valueOf(current.failedRequests()))
                    .withMetadata("droppedEvents", String.valueOf(current.droppedEvents())));
            emit(UiTestLensEventType.NETWORK_LOG_ATTACHED, UiTestLensStatus.PASSED,
                    UiTestLensLogLevel.INFO, "Network log attached", artifact.path(), null);
            return NetworkDiagnosticsResult.of(NetworkDiagnosticsStatus.ATTACHED,
                    "Network log attached", current, elapsedSince(startedAt));
        } catch (IOException | RuntimeException failure) {
            return NetworkDiagnosticsResult.failed(redactionPolicy.redact(
                            "Failed to attach network log: " + messageFor(failure)),
                    summary(), NetworkDiagnosticThrowable.copy(failure, redactionPolicy), elapsedSince(startedAt));
        }
    }

    public String exportJson() { return new NetworkLogExporter().export(this); }

    private void activate(long token, NetworkCaptureMode mode, NetworkCaptureSource source) {
        if (generation != token) return;
        captureSource = source;
        activeMode = mode;
        started = true;
        captureSnapshotValid = true;
        startInProgress = false;
        status = NetworkDiagnosticsStatus.STARTED;
        startFailure = null;
    }

    private void markStartUnsupported(long token, NetworkCaptureMode requestedMode, RuntimeException unsupported) {
        lock.lock();
        try {
            if (generation != token) return;
            captureSnapshotValid = false;
            startInProgress = false;
            markUnsupported("Network capture mode " + requestedMode.name() + " is unsupported: "
                    + messageFor(unsupported));
            startFailure = unsupported;
            startDiagnostics = failureDiagnostics(unsupported);
            eventArrived.signalAll();
        } finally { lock.unlock(); }
        emitUnsupported();
    }

    private void markStartFailed(long token, NetworkCaptureMode requestedMode, RuntimeException failure) {
        lock.lock();
        try {
            if (generation != token) return;
            started = false;
            activeMode = null;
            captureSource = null;
            captureSnapshotValid = false;
            startInProgress = false;
            status = NetworkDiagnosticsStatus.FAILED;
            startFailure = failure;
            Map<String, String> diagnostics = new LinkedHashMap<>(failureDiagnostics(failure));
            diagnostics.put(START_ATTEMPTS, String.valueOf(startAttempts));
            startDiagnostics = Map.copyOf(diagnostics);
            String category = startDiagnostics.getOrDefault("failureCategory", "CAPTURE_START_FAILED");
            statusMessage = "WebDriver BiDi network capture unavailable for " + requestedMode.name()
                    + " (" + category + "): " + messageFor(failure);
            addInternal(NetworkEvent.warning(statusMessage));
            eventArrived.signalAll();
        } finally { lock.unlock(); }
        // An optional capture that is missing is a warning; a required one is a failure of the test setup.
        boolean required = required();
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, required ? UiTestLensStatus.FAILED : UiTestLensStatus.WARN,
                required ? UiTestLensLogLevel.ERROR : UiTestLensLogLevel.WARN, statusMessage(), null, failure,
                startDiagnostics());
    }

    private boolean required() {
        lock.lock();
        try { return options.availability() == NetworkCaptureAvailability.REQUIRED; }
        finally { lock.unlock(); }
    }

    private void markUnsupported(String message) {
        started = false;
        captureSnapshotValid = false;
        startInProgress = false;
        activeMode = null;
        captureSource = null;
        status = NetworkDiagnosticsStatus.UNSUPPORTED;
        statusMessage = message;
        addInternal(NetworkEvent.warning(message));
    }

    private AssertionCaptureSnapshot assertionCaptureSnapshot() {
        lock.lock();
        try {
            return new AssertionCaptureSnapshot(generation, captureSnapshotValid, startInProgress,
                    options.captureMode(), status, startFailure, List.copyOf(events), ignoredEvents,
                    droppedEvents, options.failedStatusThreshold());
        } finally {
            lock.unlock();
        }
    }

    private static String invalidCaptureAssertionMessage(AssertionCaptureSnapshot snapshot) {
        if (snapshot.startInProgress()) {
            return "Cannot assert network failures: capture is still starting";
        }
        if (snapshot.generation() == 0) {
            return "Cannot assert network failures: capture was not started";
        }
        if (snapshot.requestedMode() == NetworkCaptureMode.OFF) {
            return "Cannot assert network failures: capture mode OFF";
        }
        if (snapshot.status() == NetworkDiagnosticsStatus.UNSUPPORTED) {
            return "Cannot assert network failures: capture mode " + snapshot.requestedMode() + " is unsupported";
        }
        if (snapshot.status() == NetworkDiagnosticsStatus.FAILED) {
            return "Cannot assert network failures: capture failed to start";
        }
        return "Cannot assert network failures: current capture generation was not started";
    }

    private void recordCaptured(long token, NetworkEvent event) {
        if (event == null) return;
        boolean recorded = false;
        RawLogEmission emission = null;
        boolean warnLimit = false;
        lock.lock();
        try {
            if (!started || activeMode != NetworkCaptureMode.BIDI || generation != token) return;
            NetworkEvent retained = retainable(event);
            AddResult result = addCaptured(retained);
            recorded = result == AddResult.ADDED;
            if (recorded) emission = prepareRawLog(retained);
            warnLimit = result == AddResult.DROPPED_WITH_WARNING;
        } finally { lock.unlock(); }
        if (recorded) emitRecorded(emission);
        if (warnLimit) emitLimitWarning();
    }

    private void recordIgnored(long token) {
        lock.lock();
        try {
            if (started && activeMode == NetworkCaptureMode.BIDI && generation == token) ignoredEvents++;
        } finally { lock.unlock(); }
    }

    /**
     * Records the loss of a capture that had started. {@code detectedBy} says what noticed it: a failed event
     * callback, or the health check of a wait, an assertion or a stop. The loss itself can be older.
     */
    private void recordCaptureFailure(long token, RuntimeException failure, String detectedBy) {
        lock.lock();
        try {
            if (generation != token || (!started && !startInProgress)) return;
            started = false;
            startInProgress = false;
            activeMode = null;
            captureSnapshotValid = false;
            status = NetworkDiagnosticsStatus.FAILED;
            startFailure = failure;
            startDiagnostics = failureDiagnostics(failure);
            statusMessage = "WebDriver BiDi network capture failed ("
                    + startDiagnostics.getOrDefault("failureCategory", "CAPTURE_CALLBACK_FAILED")
                    + "; Selenium " + startDiagnostics.getOrDefault("seleniumVersion", "unknown") + ")";
            addInternal(NetworkEvent.warning(statusMessage));
            eventArrived.signalAll();
        } finally { lock.unlock(); }
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, UiTestLensStatus.FAILED,
                required() ? UiTestLensLogLevel.ERROR : UiTestLensLogLevel.WARN,
                "WebDriver BiDi network capture failed", null, failure, detected(failureDiagnostics(failure), detectedBy));
    }

    private static Map<String, String> detected(Map<String, String> diagnostics, String detectedBy) {
        Map<String, String> metadata = new LinkedHashMap<>(diagnostics);
        metadata.put("lossDetectedBy", detectedBy);
        return metadata;
    }

    /** Called with one lock hold; network I/O must not block stop/restart or event callbacks. */
    private boolean verifyCaptureHealthLocked(String detectedBy) {
        NetworkCaptureSource source = captureSource;
        long token = generation;
        if (source == null || !started) return true;
        RuntimeException failure = null;
        lock.unlock();
        try { source.verifyHealth(); }
        catch (RuntimeException problem) { failure = problem; }
        catch (LinkageError problem) {
            failure = SeleniumBiDiCompatibility.incompatible("Selenium BiDi health verification is incompatible", problem);
        } finally { lock.lock(); }
        if (generation != token || captureSource != source) return false;
        if (failure != null) {
            lock.unlock();
            try { recordCaptureFailure(token, failure, detectedBy); }
            finally { lock.lock(); }
        }
        return generation == token && captureSource == source;
    }

    private AddResult addCaptured(NetworkEvent event) {
        if (isCapturedEvent(event) && capturedEvents >= options.maxCapturedEvents()) {
            droppedEvents++;
            if (!limitWarningEmitted) {
                limitWarningEmitted = true;
                addInternal(NetworkEvent.warning("Network event limit reached; subsequent events are dropped"));
                return AddResult.DROPPED_WITH_WARNING;
            }
            return AddResult.DROPPED;
        }
        events.add(event);
        if (isCapturedEvent(event)) capturedEvents++;
        eventArrived.signalAll();
        return AddResult.ADDED;
    }

    private NetworkWaitResult immediateWaitFailure(NetworkWaitCondition condition, Instant startedAt) {
        if (status == NetworkDiagnosticsStatus.UNSUPPORTED) return NetworkWaitResult.skipped(
                condition, statusMessage, NetworkWaitFailureReason.UNSUPPORTED_CAPTURE_MODE, 0, elapsedSince(startedAt));
        if (status == NetworkDiagnosticsStatus.FAILED) return NetworkWaitResult.failed(
                condition, statusMessage, NetworkWaitFailureReason.CAPTURE_START_FAILED,
                startFailure, 0, elapsedSince(startedAt));
        if (!started) return NetworkWaitResult.skipped(condition, "Network diagnostics capture is not started",
                NetworkWaitFailureReason.CAPTURE_NOT_STARTED, 0, elapsedSince(startedAt));
        return null;
    }

    private NetworkWaitResult awaitMatch(NetworkWaitCondition condition, Instant startedAt) {
        long deadline = System.nanoTime() + condition.timeout().toNanos();
        int attempts = 0;
        while (true) {
            attempts++;
            if (status == NetworkDiagnosticsStatus.FAILED) return NetworkWaitResult.failed(condition,
                    statusMessage, NetworkWaitFailureReason.CAPTURE_START_FAILED,
                    startFailure, attempts, elapsedSince(startedAt));
            List<NetworkEvent> snapshot = List.copyOf(events);
            Optional<NetworkEvent> failed = snapshot.stream()
                    .filter(event -> condition.matchesFailedResponse(event, snapshot)).findFirst();
            if (failed.isPresent()) return NetworkWaitResult.failed(condition,
                    "Failed response matched while waiting for: " + condition.summary(),
                    NetworkWaitFailureReason.FAILED_RESPONSE_MATCHED, null, attempts, elapsedSince(startedAt));
            Optional<NetworkEvent> matched = snapshot.stream()
                    .filter(event -> condition.matches(event, snapshot)).findFirst();
            if (matched.isPresent()) {
                if (!verifyCaptureHealthLocked("WAIT")) return NetworkWaitResult.skipped(condition,
                        "Network capture changed while verifying connection health",
                        NetworkWaitFailureReason.CAPTURE_NOT_STARTED, attempts, elapsedSince(startedAt));
                if (status == NetworkDiagnosticsStatus.FAILED) continue;
                NetworkRequest request = matched.get().request();
                if (request == null) request = findRequestFor(matched.get(), snapshot).orElse(null);
                return NetworkWaitResult.matched(condition, matched.get(), request, attempts, elapsedSince(startedAt));
            }
            if (!started) return NetworkWaitResult.skipped(condition,
                    "Network diagnostics capture stopped while waiting",
                    NetworkWaitFailureReason.CAPTURE_NOT_STARTED, attempts, elapsedSince(startedAt));
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                if (!verifyCaptureHealthLocked("WAIT")) return NetworkWaitResult.skipped(condition,
                        "Network capture changed while verifying connection health",
                        NetworkWaitFailureReason.CAPTURE_NOT_STARTED, attempts, elapsedSince(startedAt));
                if (status == NetworkDiagnosticsStatus.FAILED) continue;
                if (events.size() != snapshot.size()) continue;
                return NetworkWaitResult.timedOut(condition, attempts,
                        elapsedSince(startedAt), NetworkSummary.from(events, ignoredEvents, droppedEvents,
                                options.failedStatusThreshold(), status));
            }
            try {
                eventArrived.awaitNanos(Math.min(remaining, condition.pollInterval().toNanos()));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return NetworkWaitResult.failed(condition, "Network wait was interrupted",
                        NetworkWaitFailureReason.UNKNOWN, interrupted, attempts, elapsedSince(startedAt));
            }
        }
    }

    private Optional<NetworkRequest> findRequestFor(NetworkEvent responseEvent, List<NetworkEvent> snapshot) {
        if (responseEvent == null || responseEvent.response() == null) return Optional.empty();
        String requestId = responseEvent.response().requestId();
        NetworkRequest embedded = responseEvent.correlatedRequest();
        if (embedded != null && requestId.equals(embedded.id())) return Optional.of(embedded);
        String redirect = responseEvent.attributes().get("redirectCount");
        Optional<NetworkRequest> correlated = snapshot.stream()
                .filter(event -> event.request() != null && requestId.equals(event.request().id()))
                .filter(event -> redirect == null || redirect.equals(event.attributes().get("redirectCount")))
                .map(NetworkEvent::request).findFirst();
        if (correlated.isPresent() || redirect != null) return correlated;
        return snapshot.stream().map(NetworkEvent::request).filter(Objects::nonNull)
                .filter(request -> requestId.equals(request.id())).findFirst();
    }

    private NetworkEvent sanitize(NetworkEvent event) {
        if (!options.includeHeaders()) return removeHeaders(event);
        if (options.maskSensitiveHeaders()) return maskHeaders(event);
        return event;
    }

    private NetworkEvent retainable(NetworkEvent event) {
        return redactEvent(sanitize(event));
    }

    private NetworkEvent redactEvent(NetworkEvent event) {
        if (event == null || !redactionPolicy.enabled()) return event;
        Map<String, String> attributes = redactMap(event.attributes());
        if (event.request() != null) {
            NetworkRequest request = redactRequest(event.request());
            return NetworkEvent.redacted(event.id(), event.type(), request, null, null, null,
                    redactionPolicy.redact(event.message()), event.timestamp(), attributes);
        }
        if (event.response() != null) {
            NetworkResponse response = event.response();
            NetworkResponse safeResponse = new NetworkResponse(redactionPolicy.redact(response.requestId()),
                    redactionPolicy.redactUrl(response.url()), response.status(), redactionPolicy.redact(response.statusText()),
                    redactionPolicy.redact(response.mimeType()), response.duration(), response.timestamp(),
                    redactMap(response.headers()));
            NetworkRequest correlated = event.correlatedRequest() == null ? null : redactRequest(event.correlatedRequest());
            return NetworkEvent.redacted(event.id(), event.type(), null, safeResponse, correlated, null,
                    redactionPolicy.redact(event.message()), event.timestamp(), attributes);
        }
        if (event.failure() != null) {
            NetworkFailure failure = event.failure();
            NetworkFailure safeFailure = new NetworkFailure(redactionPolicy.redact(failure.requestId()),
                    redactionPolicy.redactUrl(failure.url()), redactionPolicy.redact(failure.message()),
                    redactionPolicy.redact(failure.failureType()), failure.timestamp());
            return NetworkEvent.redacted(event.id(), event.type(), null, null, null, safeFailure,
                    redactionPolicy.redact(event.message()), event.timestamp(), attributes);
        }
        return NetworkEvent.redacted(event.id(), event.type(), null, null, null, null,
                redactionPolicy.redact(event.message()), event.timestamp(), attributes);
    }

    private NetworkSummary redactSummary(NetworkSummary summary) {
        if (summary == null || !redactionPolicy.enabled()) return summary;
        NetworkEvent firstFailure = summary.firstFailure().map(this::redactEvent).orElse(null);
        return new NetworkSummary(summary.totalRequests(), summary.totalResponses(), summary.failedResponses(),
                summary.failedRequests(), summary.ignoredEvents(), summary.droppedEvents(), firstFailure,
                summary.status());
    }

    private NetworkRequest redactRequest(NetworkRequest request) {
        return new NetworkRequest(redactionPolicy.redact(request.id()), redactionPolicy.redact(request.method()),
                redactionPolicy.redactUrl(request.url()), redactionPolicy.redact(request.resourceType()),
                request.timestamp(), redactMap(request.headers()));
    }

    private Map<String, String> redactMap(Map<String, String> values) {
        if (values == null || values.isEmpty()) return Map.of();
        Map<String, String> safe = new LinkedHashMap<>();
        values.forEach((key, value) -> safe.put(key, redactionPolicy.redact(key, value)));
        return safe;
    }

    private NetworkEvent removeHeaders(NetworkEvent event) {
        if (event.request() != null) {
            NetworkRequest request = event.request();
            return NetworkEvent.redacted(event.id(), event.type(), new NetworkRequest(request.id(), request.method(),
                    request.url(), request.resourceType(), request.timestamp(), Map.of()), null, null, null,
                    event.message(), event.timestamp(), event.attributes());
        }
        if (event.response() != null) {
            NetworkResponse response = event.response();
            NetworkRequest correlated = event.correlatedRequest();
            if (correlated != null) correlated = new NetworkRequest(correlated.id(), correlated.method(),
                    correlated.url(), correlated.resourceType(), correlated.timestamp(), Map.of());
            return NetworkEvent.redacted(event.id(), event.type(), null,
                    new NetworkResponse(response.requestId(), response.url(), response.status(), response.statusText(),
                            response.mimeType(), response.duration(), response.timestamp(), Map.of()), correlated, null,
                    event.message(), event.timestamp(), event.attributes());
        }
        return event;
    }

    private NetworkEvent maskHeaders(NetworkEvent event) {
        if (event.request() != null) {
            NetworkRequest request = event.request();
            return NetworkEvent.redacted(event.id(), event.type(), new NetworkRequest(request.id(), request.method(),
                    request.url(), request.resourceType(), request.timestamp(), mask(request.headers())), null, null,
                    null, event.message(), event.timestamp(), event.attributes());
        }
        if (event.response() != null) {
            NetworkResponse response = event.response();
            NetworkRequest correlated = event.correlatedRequest();
            if (correlated != null) correlated = new NetworkRequest(correlated.id(), correlated.method(),
                    correlated.url(), correlated.resourceType(), correlated.timestamp(), mask(correlated.headers()));
            return NetworkEvent.redacted(event.id(), event.type(), null,
                    new NetworkResponse(response.requestId(), response.url(), response.status(), response.statusText(),
                            response.mimeType(), response.duration(), response.timestamp(), mask(response.headers())),
                    correlated, null, event.message(), event.timestamp(), event.attributes());
        }
        return event;
    }

    private Map<String, String> mask(Map<String, String> headers) {
        Map<String, String> masked = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : headers == null ? Map.<String, String>of().entrySet() : headers.entrySet()) {
            masked.put(entry.getKey(), SeleniumBiDiNetworkCaptureSource.isSensitive(entry.getKey())
                    ? "***" : entry.getValue());
        }
        return masked;
    }

    private void addInternal(NetworkEvent event) { events.add(redactEvent(event)); }

    /**
     * The event of a start that succeeded says so, whatever happened to the capture between its activation and this
     * call: a loss in that moment is a separate event and must not relabel this one.
     */
    private void emitStarted(NetworkCaptureMode mode) {
        String message;
        Map<String, String> metadata;
        lock.lock();
        try {
            message = started ? statusMessage : mode == NetworkCaptureMode.BIDI
                    ? "Network diagnostics started with WebDriver BiDi" : "Network diagnostics started in " + mode.name() + " mode";
            metadata = new LinkedHashMap<>(started ? startDiagnostics : Map.of());
        } finally {
            lock.unlock();
        }
        metadata.put("captureStatus", NetworkDiagnosticsStatus.STARTED.name());
        metadata.put("activeMode", mode.name());
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, UiTestLensStatus.STARTED,
                UiTestLensLogLevel.INFO, message, null, null, metadata);
    }

    private void emitUnsupported() {
        boolean required = required();
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, required ? UiTestLensStatus.FAILED : UiTestLensStatus.WARN,
                required ? UiTestLensLogLevel.ERROR : UiTestLensLogLevel.WARN, statusMessage(), null, startFailure(),
                startDiagnostics());
    }

    private Map<String, String> startDiagnostics() {
        lock.lock();
        try { return startDiagnostics; }
        finally { lock.unlock(); }
    }

    private static Map<String, String> failureDiagnostics(Throwable failure) {
        return failure instanceof BiDiCaptureException bidi ? bidi.diagnostics() : Map.of(
                "failureCategory", BiDiFailureCategory.CAPTURE_START_FAILED.name(),
                "initializationStage", "START_CAPTURE");
    }

    private void emitRecorded(RawLogEmission emission) {
        NetworkEvent event = emission.event();
        UiTestLensEventType eventType = switch (event.type()) {
            case REQUEST -> UiTestLensEventType.NETWORK_REQUEST_RECORDED;
            case RESPONSE -> UiTestLensEventType.NETWORK_RESPONSE_RECORDED;
            case FAILED -> UiTestLensEventType.NETWORK_FAILURE_RECORDED;
            default -> UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED;
        };
        RawLogDetails details = emission.details();
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("networkEventType", event.type().name());
        metadata.put("requestId", details.requestId());
        metadata.put("method", details.method());
        metadata.put("url", details.safeUrl());
        metadata.put("status", details.status());
        metadata.put("resourceType", details.resourceType());
        metadata.put("resourceTypeAvailable", String.valueOf(!details.resourceType().isBlank()));
        metadata.put("redirectCount", event.attributes().getOrDefault("redirectCount", ""));
        if (event.attributes().containsKey("requestObservationSource")) {
            metadata.put("requestObservationSource", event.attributes().get("requestObservationSource"));
        }
        // The window or tab and the navigation the browser reported for the request, when it reported them.
        String browsingContext = event.attributes().getOrDefault("browsingContext", "");
        if (!browsingContext.isBlank()) metadata.put("browsingContext", browsingContext);
        String navigationId = event.attributes().getOrDefault("navigationId", "");
        if (!navigationId.isBlank()) metadata.put("navigationId", navigationId);
        // When the browser observed the event. The log entry itself is stamped when it is processed, which can be later.
        if (event.timestamp() != null && event.timestamp().toEpochMilli() > 0) {
            metadata.put("observedAtEpochMs", String.valueOf(event.timestamp().toEpochMilli()));
        }
        metadata.put("durationMs", details.durationMs());
        metadata.put("hudVisible", String.valueOf(emission.hudVisible()));
        emit(eventType, UiTestLensStatus.INFO, UiTestLensLogLevel.INFO,
                compactMessage(event, details), event.url(), null, metadata);
    }

    private void emitLimitWarning() {
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, UiTestLensStatus.WARN,
                UiTestLensLogLevel.WARN, "Network event limit reached; subsequent events are dropped", null, null);
    }

    private void emitWaitResult(NetworkWaitResult result) {
        UiTestLensEventType eventType;
        UiTestLensStatus eventStatus;
        UiTestLensLogLevel level;
        if (result.status() == NetworkWaitStatus.MATCHED) {
            eventType = UiTestLensEventType.NETWORK_WAIT_PASSED;
            eventStatus = UiTestLensStatus.PASSED;
            level = UiTestLensLogLevel.INFO;
        } else if (result.status() == NetworkWaitStatus.TIMED_OUT) {
            eventType = UiTestLensEventType.NETWORK_WAIT_TIMED_OUT;
            eventStatus = UiTestLensStatus.FAILED;
            level = UiTestLensLogLevel.ERROR;
        } else {
            eventType = UiTestLensEventType.NETWORK_WAIT_FAILED;
            eventStatus = result.status() == NetworkWaitStatus.SKIPPED
                    ? UiTestLensStatus.SKIPPED : UiTestLensStatus.FAILED;
            level = result.status() == NetworkWaitStatus.SKIPPED
                    ? UiTestLensLogLevel.WARN : UiTestLensLogLevel.ERROR;
        }
        String url = result.matchedEvent() == null ? null : result.matchedEvent().url();
        emit(eventType, eventStatus, level, result.message(), url, result.exception());
    }

    private void emit(UiTestLensEventType eventType, UiTestLensStatus eventStatus, UiTestLensLogLevel level,
                      String message, String url, Throwable throwable) {
        emit(eventType, eventStatus, level, message, url, throwable, Map.of());
    }

    private void emit(UiTestLensEventType eventType, UiTestLensStatus eventStatus, UiTestLensLogLevel level,
                      String message, String url, Throwable throwable, Map<String, String> extraMetadata) {
        try {
            NetworkSummary current = summary();
            UiTestLensLogEntry.Builder entry = UiTestLensLogEntry.builder().level(level).eventType(eventType).status(eventStatus)
                    .message(message).action("network.diagnostics")
                    .metadata("requestedMode", captureMode().name())
                    .metadata("activeMode", activeCaptureMode().map(Enum::name).orElse(""))
                    .metadata("captureStatus", current.status().name())
                    .metadata("availability", availabilityName())
                    .metadata("url", safeUrlPreview(url))
                    .metadata("totalRequests", String.valueOf(current.totalRequests()))
                    .metadata("totalResponses", String.valueOf(current.totalResponses()))
                    .metadata("failedResponses", String.valueOf(current.failedResponses()))
                    .metadata("failedRequests", String.valueOf(current.failedRequests()))
                    .metadata("ignoredEvents", String.valueOf(current.ignoredEvents()))
                    .metadata("droppedEvents", String.valueOf(current.droppedEvents()))
                    .throwable(throwable);
            extraMetadata.forEach(entry::metadata);
            logger.emit(entry.build());
        } catch (RuntimeException ignored) {
            // Diagnostics must not change application behavior.
        }
    }

    /** Must be called while {@link #lock} is held so filter and correlation use one capture snapshot. */
    private RawLogEmission prepareRawLog(NetworkEvent event) {
        List<NetworkEvent> snapshot = List.copyOf(events);
        NetworkRequest request = event.request();
        if (request == null && event.response() != null) {
            request = findRequestFor(event, snapshot).orElse(null);
        } else if (request == null && event.failure() != null) {
            String requestId = event.failure().requestId();
            String redirect = event.attributes().get("redirectCount");
            request = snapshot.stream()
                    .filter(candidate -> candidate.request() != null && requestId.equals(candidate.request().id()))
                    .filter(candidate -> redirect == null
                            || redirect.equals(candidate.attributes().get("redirectCount")))
                    .map(NetworkEvent::request).findFirst().orElse(null);
        }
        String requestId = request != null ? request.id()
                : event.response() != null ? event.response().requestId()
                : event.failure() != null ? event.failure().requestId() : "";
        String method = request == null ? "" : request.method();
        String resourceType = request == null ? "" : request.resourceType();
        String status = event.response() == null ? "" : String.valueOf(event.response().status());
        String durationMs = event.response() != null
                && Boolean.parseBoolean(event.attributes().getOrDefault("durationAvailable", "false"))
                ? String.valueOf(event.response().duration().toMillis()) : "";
        RawLogDetails details = new RawLogDetails(safe(requestId), safe(method), safeUrlPreview(event.url()),
                status, safe(resourceType), durationMs);
        boolean hudVisible = options.hudFilter().isVisible(event, options.failedStatusThreshold());
        return new RawLogEmission(event, details, hudVisible);
    }

    private static String compactMessage(NetworkEvent event, RawLogDetails details) {
        String target = join(details.method(), details.safeUrl());
        if (event.type() == NetworkEventType.REQUEST) return target.isBlank() ? "Network request" : target;
        if (event.type() == NetworkEventType.RESPONSE) {
            String base = target.isBlank() ? "Network response" : target;
            if (!details.status().isBlank()) base += " → " + details.status();
            return !details.durationMs().isBlank() ? base + " (" + details.durationMs() + " ms)" : base;
        }
        String base = target.isBlank() ? "Network request" : target;
        return base + " → failed";
    }

    private static String join(String left, String right) {
        if (left == null || left.isBlank()) return right == null ? "" : right;
        if (right == null || right.isBlank()) return left;
        return left + " " + right;
    }

    private String availabilityName() {
        lock.lock();
        try { return options.availability().name(); } finally { lock.unlock(); }
    }

    private String statusMessage() {
        lock.lock();
        try { return statusMessage; } finally { lock.unlock(); }
    }

    private Throwable startFailure() {
        lock.lock();
        try { return startFailure; } finally { lock.unlock(); }
    }

    private static RuntimeException closeQuietly(NetworkCaptureSource source, RuntimeException primary) {
        if (source == null) return primary;
        try { source.close(); }
        catch (RuntimeException | LinkageError problem) {
            // An incompatible Selenium close must not escape start() or stop() as an Error.
            RuntimeException failure = problem instanceof RuntimeException runtime ? runtime
                    : SeleniumBiDiCompatibility.incompatible("Selenium BiDi close is incompatible", problem);
            if (primary != null) primary.addSuppressed(failure);
            else primary = failure;
        }
        return primary;
    }

    private static boolean isCapturedEvent(NetworkEvent event) {
        return event != null && (event.type() == NetworkEventType.REQUEST
                || event.type() == NetworkEventType.RESPONSE || event.type() == NetworkEventType.FAILED);
    }

    private static String safeUrlPreview(String url) {
        String value = safe(url).trim();
        try {
            URI uri = new URI(value);
            String path = uri.getRawPath();
            value = path == null || path.isBlank() ? "/" : path;
        } catch (URISyntaxException ignored) {
            int query = value.indexOf('?');
            if (query >= 0) value = value.substring(0, query);
            int fragment = value.indexOf('#');
            if (fragment >= 0) value = value.substring(0, fragment);
            int userInfo = value.indexOf('@');
            int scheme = value.indexOf("://");
            if (scheme >= 0 && userInfo > scheme) {
                value = value.substring(0, scheme + 3) + value.substring(userInfo + 1);
            }
        }
        return value.length() <= 180 ? value : value.substring(0, 177) + "...";
    }

    private static String safe(String value) { return value == null ? "" : value; }

    private static Duration elapsedSince(Instant started) {
        Duration elapsed = Duration.between(started, Instant.now());
        return elapsed.isNegative() ? Duration.ZERO : elapsed;
    }

    private static String messageFor(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? throwable.getClass().getSimpleName() : message;
    }

    private enum AddResult { ADDED, DROPPED, DROPPED_WITH_WARNING }

    private record RawLogEmission(NetworkEvent event, RawLogDetails details, boolean hudVisible) {}
    private record RawLogDetails(String requestId, String method, String safeUrl, String status,
                                 String resourceType, String durationMs) {}
    private record AssertionCaptureSnapshot(long generation, boolean valid, boolean startInProgress,
                                             NetworkCaptureMode requestedMode, NetworkDiagnosticsStatus status,
                                             Throwable startFailure, List<NetworkEvent> events,
                                             int ignoredEvents, int droppedEvents, int failedStatusThreshold) {}
}
