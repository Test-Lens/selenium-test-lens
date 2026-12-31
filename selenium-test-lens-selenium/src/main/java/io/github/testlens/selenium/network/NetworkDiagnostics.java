package io.github.testlens.selenium.network;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.redaction.PayloadRedaction;
import io.github.testlens.core.redaction.RedactionPolicy;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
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
import java.util.Set;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Provides passive manual or WebDriver BiDi network diagnostics for one WebDriver session.
 * Requested and active capture modes are distinct: unsupported or failed starts never constitute a valid capture
 * snapshot. The component observes what WebDriver BiDi exposes and nothing else: it does not intercept or mock
 * requests, does not repeat them, and does not fall back to CDP, DevTools, performance logs or a proxy.
 *
 * <p>Request and response bodies are captured only when {@link NetworkDiagnosticsOptions#bodyCapture()} enables them,
 * through WebDriver BiDi data collectors on the connection the capture already uses. A body exists in two forms that
 * are kept apart: the content as the browser provided it, which only {@link #observeResponse(NetworkRequestCriteria)}
 * hands to the assertions of a test and which is never written anywhere, and the redacted
 * {@link NetworkCapturedBody}, which is what the network log, the trace and the report contain.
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
    private final List<NetworkResponseObservation> observations = new ArrayList<>();
    private final Map<String, NetworkCapturedBody> capturedBodies = new LinkedHashMap<>();
    private long exportedBodyChars;
    /** When each request of this generation was first seen; independent of how many events are retained. */
    private final LinkedHashMap<String, Long> requestSequence = new LinkedHashMap<>();
    private long requestsSeen;
    private boolean requestSequenceOverflow;

    private static final String START_ATTEMPTS = "captureStartAttempts";
    private static final Duration START_RETRY_BACKOFF = Duration.ofMillis(250);
    private static final Duration MAX_START_RETRY_BACKOFF = Duration.ofSeconds(1);
    private static final int MAX_OPEN_OBSERVATIONS = 64;
    private static final int MAX_OBSERVED_EXCHANGES = 64;
    private static final int MAX_TRACKED_REQUESTS = 16_384;
    private static final Duration OBSERVATION_POLL = Duration.ofMillis(250);
    /** Statuses with which a response sends the browser on to another URL. */
    private static final Set<Integer> REDIRECT_STATUSES = Set.of(301, 302, 303, 307, 308);
    private static final String BODY_PENDING = "PENDING";
    private static final Duration BODY_DRAIN = Duration.ofMillis(1500);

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
        List<NetworkObservedResponse> ended = new ArrayList<>();
        lock.lock();
        try {
            // A later start/stop may finish while the old source performs health/cleanup I/O.
            // An older restart must not reset or leak that newer generation's source.
            if (stoppedGeneration < 0 || generation != stoppedGeneration) return this;
            options = effective;
            generation++;
            token = generation;
            endObservationsLocked(ended);
            started = false;
            activeMode = null;
            status = NetworkDiagnosticsStatus.STOPPED;
            startFailure = null;
            startDiagnostics = Map.of();
            captureSnapshotValid = false;
            startInProgress = requestedMode == NetworkCaptureMode.BIDI
                    || requestedMode == NetworkCaptureMode.AUTO;
            limitWarningEmitted = false;
            requestSequence.clear();
            requestSequenceOverflow = false;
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
        ended.forEach(NetworkObservedResponse::release);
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
                    reportBodyCapture(token, effective);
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
        List<NetworkObservedResponse> ended = new ArrayList<>();
        // Bodies that are being read belong to the last exchanges before the stop, which a failed test needs most.
        // They get a moment to arrive; whatever is not read by then is reported as not read.
        NetworkCaptureSource draining;
        lock.lock();
        try {
            draining = started && options.bodyCapture().enabled() ? captureSource : null;
        } finally {
            lock.unlock();
        }
        if (draining != null) draining.bodies().awaitIdle(BODY_DRAIN);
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
            endObservationsLocked(ended);
            eventArrived.signalAll();
        } finally {
            lock.unlock();
        }
        ended.forEach(NetworkObservedResponse::release);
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
            bindObservations(event);
            NetworkEvent sanitized = retainable(event);
            AddResult result = addCaptured(sanitized);
            completeObservations(event, sanitized, null);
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
        BodyPlan plan;
        NetworkBodyChannel channel;
        lock.lock();
        try {
            if (!started || activeMode != NetworkCaptureMode.BIDI || generation != token) return;
            bindObservations(event);
            plan = planBodies(event);
            NetworkEvent retained = retainable(plan == null ? event : plan.annotate(event));
            AddResult result = addCaptured(retained);
            recorded = result == AddResult.ADDED;
            if (recorded) emission = prepareRawLog(retained);
            warnLimit = result == AddResult.DROPPED_WITH_WARNING;
            completeObservations(event, retained, plan);
            channel = captureSource == null ? NetworkBodyChannel.NONE : captureSource.bodies();
        } finally { lock.unlock(); }
        if (recorded) emitRecorded(emission);
        if (warnLimit) emitLimitWarning();
        if (plan == null) return;
        // Reading is asked for after the lock is released and is carried out on the reader thread of the source, so
        // the thread that delivers browser events never waits for a command.
        for (BodyTask task : plan.tasks) {
            if (task.read()) {
                channel.read(task.direction(), task.requestId(), task.urgent(), read -> bodyArrived(token, task, read));
            }
            else channel.release(task.direction(), task.requestId());
        }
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
        exchangeDetails(event, metadata);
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

    // ---- request and response bodies ------------------------------------------------------------------------------

    /**
     * Whether request and response bodies can be captured right now. Read it before an action that cannot be
     * repeated when the test depends on a body: a capture that is not available is never replaced by another source.
     *
     * @since 0.8.0
     */
    public NetworkBodyCaptureState bodyCapture() {
        lock.lock();
        try {
            NetworkBodyCaptureOptions capture = options.bodyCapture();
            boolean running = started && activeMode == NetworkCaptureMode.BIDI && captureSource != null;
            NetworkBodyChannel channel = running ? captureSource.bodies() : NetworkBodyChannel.NONE;
            String reason = "";
            NetworkBodyCaptureAvailability[] states = new NetworkBodyCaptureAvailability[2];
            for (NetworkBodyDirection direction : NetworkBodyDirection.values()) {
                NetworkBodyCaptureAvailability state;
                if (!capture.captures(direction)) {
                    state = NetworkBodyCaptureAvailability.DISABLED;
                } else if (!running) {
                    state = NetworkBodyCaptureAvailability.NOT_STARTED;
                    if (reason.isEmpty()) reason = statusMessage;
                } else {
                    String unavailable = channel.unavailableReason(direction);
                    state = unavailable.isEmpty() ? NetworkBodyCaptureAvailability.AVAILABLE
                            : NetworkBodyCaptureAvailability.UNSUPPORTED;
                    if (!unavailable.isEmpty() && reason.isEmpty()) reason = unavailable;
                }
                states[direction.ordinal()] = state;
            }
            return new NetworkBodyCaptureState(states[0], states[1], redactionPolicy.redact(reason));
        } finally {
            lock.unlock();
        }
    }

    /**
     * The bodies that were read, in the redacted form that is published. A body that was not read because capture is
     * off, a filter excluded it, it was empty, too large or of an unsupported type has no entry here; its status is
     * an attribute of the response event.
     *
     * @since 0.8.0
     */
    public List<NetworkCapturedBody> capturedBodies() {
        lock.lock();
        try { return List.copyOf(capturedBodies.values()); } finally { lock.unlock(); }
    }

    /**
     * Starts observing the response to a request that has not been sent yet. Call it before the action that sends the
     * request, and close the observation when the assertions are done.
     *
     * @param criteria the request to select; {@code null} selects the next request of any kind
     * @since 0.8.0
     */
    public NetworkResponseObservation observeResponse(NetworkRequestCriteria criteria) {
        NetworkRequestCriteria effective = criteria == null ? NetworkRequestCriteria.builder().build() : criteria;
        lock.lock();
        try {
            observations.removeIf(observation -> observation.closed);
            if (observations.size() >= MAX_OPEN_OBSERVATIONS) {
                throw new IllegalStateException("Too many open network observations (" + MAX_OPEN_OBSERVATIONS
                        + "); close the ones that are finished");
            }
            NetworkResponseObservation observation =
                    new NetworkResponseObservation(this, effective, generation, requestsSeen);
            observations.add(observation);
            return observation;
        } finally {
            lock.unlock();
        }
    }

    void closeObservation(NetworkResponseObservation observation) {
        List<NetworkObservedResponse> delivered = new ArrayList<>();
        lock.lock();
        try {
            if (observation.closed) return;
            observation.closed = true;
            observations.remove(observation);
            releaseLocked(observation, delivered);
            eventArrived.signalAll();
        } finally {
            lock.unlock();
        }
        delivered.forEach(NetworkObservedResponse::release);
    }

    /** Drops the content of an observation; the responses it handed out are released by the caller without the lock. */
    private static void releaseLocked(NetworkResponseObservation observation, List<NetworkObservedResponse> delivered) {
        for (ObservedExchange exchange : observation.exchanges.values()) {
            exchange.clearContent();
            if (exchange.delivered != null) delivered.add(exchange.delivered);
        }
    }

    /**
     * A capture generation ended. Its observations keep the facts of the responses that arrived, so a wait can still
     * return them, but no content: open reads end, content that was not handed out is dropped, and the responses that
     * were handed out are added to {@code delivered} for the caller to release once the lock is free. The observations
     * no longer count as open.
     */
    private void endObservationsLocked(List<NetworkObservedResponse> delivered) {
        for (NetworkResponseObservation observation : observations) {
            for (ObservedExchange exchange : observation.exchanges.values()) {
                exchange.abandonPending("Network capture ended before the body was read");
                exchange.dropContent("Network capture ended; the content was dropped");
                if (exchange.delivered != null) delivered.add(exchange.delivered);
            }
        }
        observations.clear();
    }

    NetworkObservationOutcome awaitObservation(NetworkResponseObservation observation, int index, Duration timeout) {
        Instant startedAt = Instant.now();
        String described = redactionPolicy.redact(observation.criteria().describe());
        emit(UiTestLensEventType.NETWORK_WAIT_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Network observation wait started: " + described, null, null);
        NetworkObservationOutcome outcome;
        lock.lock();
        try {
            outcome = awaitObservationLocked(observation, index, timeout, described, startedAt);
        } finally {
            lock.unlock();
        }
        boolean response = outcome.status() == NetworkObservationStatus.RESPONSE;
        boolean timedOut = outcome.status() == NetworkObservationStatus.TIMED_OUT;
        emit(response ? UiTestLensEventType.NETWORK_WAIT_PASSED
                        : timedOut ? UiTestLensEventType.NETWORK_WAIT_TIMED_OUT : UiTestLensEventType.NETWORK_WAIT_FAILED,
                response ? UiTestLensStatus.PASSED : UiTestLensStatus.FAILED,
                response ? UiTestLensLogLevel.INFO : UiTestLensLogLevel.ERROR, outcome.message(), null, null);
        return outcome;
    }

    private NetworkObservationOutcome awaitObservationLocked(NetworkResponseObservation observation, int index,
                                                             Duration timeout, String described, Instant startedAt) {
        long deadline = System.nanoTime() + timeout.toNanos();
        boolean healthChecked = false;
        while (true) {
            if (observation.closed) {
                return outcome(NetworkObservationStatus.CLOSED, null, "The network observation is closed", startedAt);
            }
            ObservedExchange exchange = exchangeAt(observation, index);
            boolean running = started && generation == observation.generation;
            if (exchange != null && exchange.failure != null) {
                return outcome(NetworkObservationStatus.TRANSPORT_ERROR, null, "Request for " + described
                        + " failed without a response: " + exchange.failure, startedAt);
            }
            if (exchange != null && exchange.response != null) {
                if (!running) exchange.abandonPending("Network capture ended before the body was read");
                if (!exchange.bodiesPending()) {
                    NetworkObservedResponse response = deliver(exchange);
                    return outcome(NetworkObservationStatus.RESPONSE, response, "Response observed for " + described
                            + ": HTTP " + response.status(), startedAt);
                }
            }
            if (!running) {
                String why = generation != observation.generation
                        ? (observation.generation == 0 && !started ? "network capture was not started"
                                : "network capture was restarted or stopped after the observation was created")
                        : statusMessage;
                return outcome(NetworkObservationStatus.CAPTURE_UNAVAILABLE, null,
                        "No response can be observed for " + described + ": " + why, startedAt);
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                if (exchange != null && exchange.response != null) {
                    exchange.abandonPending("The body was not read before the wait ended");
                    continue;
                }
                if (!healthChecked) {
                    // A lost connection explains a missing response better than a timeout does.
                    healthChecked = true;
                    verifyCaptureHealthLocked("WAIT");
                    continue;
                }
                return outcome(NetworkObservationStatus.TIMED_OUT, null, "No response for " + described + " within "
                        + timeout.toMillis() + " ms; matching requests seen: " + observation.exchanges.size()
                        + (exchange == null ? "" : ", the request was sent and is still pending"), startedAt);
            }
            try {
                eventArrived.awaitNanos(Math.min(remaining, OBSERVATION_POLL.toNanos()));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return outcome(NetworkObservationStatus.CLOSED, null, "The wait for " + described + " was interrupted",
                        startedAt);
            }
        }
    }

    private NetworkObservationOutcome outcome(NetworkObservationStatus status, NetworkObservedResponse response,
                                              String message, Instant startedAt) {
        return new NetworkObservationOutcome(status, response, redactionPolicy.redact(message), elapsedSince(startedAt));
    }

    private static ObservedExchange exchangeAt(NetworkResponseObservation observation, int index) {
        if (index >= observation.exchanges.size()) return null;
        int position = 0;
        for (ObservedExchange exchange : observation.exchanges.values()) {
            if (position++ == index) return exchange;
        }
        return null;
    }

    /** Hands the content to the test; from here on only the returned response holds it. */
    private NetworkObservedResponse deliver(ObservedExchange exchange) {
        if (exchange.delivered != null) return exchange.delivered;
        NetworkResponse response = exchange.response.response();
        String subject = join(exchange.method, safeUrlPreview(response.url()));
        NetworkAssertionContext context = new NetworkAssertionContext(redactionPolicy,
                options.bodyCapture().redaction(), subject.isBlank() ? "the observed request" : subject,
                this::emitAssertion);
        NetworkBody requestBody = body(NetworkBodyDirection.REQUEST, exchange.request, context);
        NetworkBody responseBody = body(NetworkBodyDirection.RESPONSE, exchange.body, context);
        exchange.clearContent();
        boolean timed = Boolean.parseBoolean(exchange.response.attributes().getOrDefault("durationAvailable", "false"));
        exchange.delivered = new NetworkObservedResponse(response.requestId(), exchange.method, response.url(),
                response.status(), response.statusText(), response.mimeType(), redirectCount(exchange.response),
                exchange.response.attributes().getOrDefault("browsingContext", ""),
                timed ? response.duration() : Duration.ZERO, response.headers(), requestBody, responseBody, context);
        return exchange.delivered;
    }

    private NetworkBody body(NetworkBodyDirection direction, ObservedExchange.Slot slot, NetworkAssertionContext context) {
        return new NetworkBody(direction, slot.status, redactionPolicy.redact(slot.reason), slot.content,
                slot.contentType, slot.sizeBytes, context);
    }

    private void emitAssertion(boolean passed, String message) {
        emit(passed ? UiTestLensEventType.NETWORK_ASSERTION_PASSED : UiTestLensEventType.NETWORK_ASSERTION_FAILED,
                passed ? UiTestLensStatus.PASSED : UiTestLensStatus.FAILED,
                passed ? UiTestLensLogLevel.INFO : UiTestLensLogLevel.ERROR, message, null, null);
    }

    /** Selects requests for the open observations. Called with the event as the browser reported it. */
    private void bindObservations(NetworkEvent event) {
        if (!observations.isEmpty()) {
            String context = event.attributes().getOrDefault("browsingContext", "");
            if (event.request() != null) {
                NetworkRequest request = event.request();
                // A redirect hop of a request that started before the observation is not a new request.
                bind(request.id(), request.method(), request.url(), context, redirectCount(event) > 0);
            } else if (event.response() != null && event.correlatedRequest() != null) {
                // The response overtook its request event, or the request event never arrived. It is bound here,
                // before the bodies are planned, so the body of an observed exchange is not released as unwanted.
                NetworkRequest correlated = event.correlatedRequest();
                bind(event.response().requestId(), correlated.method(), correlated.url(), context, true);
            }
        }
        noteRequest(event);
    }

    private void bind(String requestId, String method, String url, String context, boolean onlyIfNew) {
        for (NetworkResponseObservation observation : observations) {
            if (observation.closed || observation.generation != generation) continue;
            if (observation.exchanges.containsKey(requestId)) continue;
            if (observation.exchanges.size() >= MAX_OBSERVED_EXCHANGES) continue;
            if (!observation.criteria().matches(method, url, context)) continue;
            // A request event can arrive after the response of its request. An exchange that was complete before
            // the observation existed stays out even then.
            if (onlyIfNew ? seenBefore(observation, requestId) : knownBefore(observation, requestId)) continue;
            observation.exchanges.put(requestId, new ObservedExchange(requestId, method));
        }
    }

    /**
     * Whether the request was known when the observation was created. The answer does not depend on the retained
     * events, which stop growing at their limit. A request this capture no longer remembers counts as known: an
     * observation must not take an old request for the one the action sent.
     */
    private boolean seenBefore(NetworkResponseObservation observation, String requestId) {
        Long sequence = requestSequence.get(requestId);
        if (sequence != null) return sequence <= observation.requestsAtRegistration;
        return requestSequenceOverflow;
    }

    /** Whether this capture saw the request, in any of its events, before the observation was created. */
    private boolean knownBefore(NetworkResponseObservation observation, String requestId) {
        Long sequence = requestSequence.get(requestId);
        return sequence != null && sequence <= observation.requestsAtRegistration;
    }

    /** Remembers when a request was first seen in this generation. */
    private void noteRequest(NetworkEvent event) {
        String requestId = event.request() != null ? event.request().id()
                : event.response() != null ? event.response().requestId()
                : event.failure() != null ? event.failure().requestId() : null;
        if (requestId == null || requestId.isEmpty() || requestSequence.containsKey(requestId)) return;
        requestSequence.put(requestId, ++requestsSeen);
        if (requestSequence.size() > MAX_TRACKED_REQUESTS) {
            requestSequence.remove(requestSequence.keySet().iterator().next());
            requestSequenceOverflow = true;
        }
    }

    private boolean observed(String requestId) {
        for (NetworkResponseObservation observation : observations) {
            if (!observation.closed && observation.generation == generation
                    && observation.exchanges.containsKey(requestId)) return true;
        }
        return false;
    }

    /** Gives a response or a failure to the observations that selected its request. */
    private void completeObservations(NetworkEvent event, NetworkEvent retained, BodyPlan plan) {
        if (observations.isEmpty()) return;
        boolean signal = false;
        if (event.response() != null) {
            String requestId = event.response().requestId();
            NetworkRequest correlated = event.correlatedRequest();
            for (NetworkResponseObservation observation : observations) {
                if (observation.closed || observation.generation != generation) continue;
                ObservedExchange exchange = observation.exchanges.get(requestId);
                if (exchange == null || exchange.response != null || redirectHop(event)) continue;
                if (exchange.method.isEmpty() && correlated != null) exchange.method = correlated.method();
                exchange.response = retained;
                if (plan != null) plan.apply(exchange);
                signal = true;
            }
        } else if (event.failure() != null) {
            String requestId = event.failure().requestId();
            for (NetworkResponseObservation observation : observations) {
                if (observation.closed || observation.generation != generation) continue;
                ObservedExchange exchange = observation.exchanges.get(requestId);
                if (exchange == null || exchange.response != null) continue;
                exchange.failure = retained.failure() == null ? "network error" : retained.failure().message();
                signal = true;
            }
        } else if (event.request() != null) {
            signal = true;
        }
        if (signal) eventArrived.signalAll();
    }

    private static long redirectCount(NetworkEvent event) {
        try {
            return Long.parseLong(event.attributes().getOrDefault("redirectCount", "0"));
        } catch (NumberFormatException invalid) {
            return 0;
        }
    }

    /** A response that sends the browser on. WebDriver BiDi keeps the request id and exposes only the last body. */
    private static boolean redirectHop(NetworkEvent event) {
        return event.response() != null && REDIRECT_STATUSES.contains(event.response().status())
                && Boolean.parseBoolean(event.attributes().getOrDefault("redirectsOn", "false"));
    }

    /** Decides, for a response as the browser reported it, what happens to its two bodies. */
    private BodyPlan planBodies(NetworkEvent event) {
        NetworkBodyCaptureOptions capture = options.bodyCapture();
        if (event.response() == null || !capture.enabled()) return null;
        NetworkResponse response = event.response();
        NetworkRequest request = event.correlatedRequest();
        String method = request == null ? "" : safe(request.method());
        String requestId = safe(response.requestId());
        NetworkBodyChannel channel = captureSource == null ? NetworkBodyChannel.NONE : captureSource.bodies();
        BodyPlan plan = new BodyPlan();
        boolean wanted = observed(requestId) || !capture.observedRequestsOnly()
                && capture.matchesUrl(response.url()) && capture.matchesMethod(method);
        for (NetworkBodyDirection direction : NetworkBodyDirection.values()) {
            boolean requestSide = direction == NetworkBodyDirection.REQUEST;
            // The whole Content-Type header where the source provides it: it names the character set.
            String contentType = requestSide ? event.attributes().getOrDefault("requestContentType", "")
                    : event.attributes().getOrDefault("responseContentType", safe(response.mimeType()));
            long size = size(event.attributes().get(requestSide ? "requestBodySize" : "bodySize"));
            NetworkBodyStatus status;
            String reason = "";
            boolean release = false;
            if (!capture.captures(direction)) {
                status = NetworkBodyStatus.DISABLED;
                reason = "Body capture is not enabled for this direction";
            } else if (!channel.unavailableReason(direction).isEmpty()) {
                status = NetworkBodyStatus.UNAVAILABLE;
                reason = channel.unavailableReason(direction);
            } else if (redirectHop(event)) {
                status = NetworkBodyStatus.UNAVAILABLE;
                reason = "A redirect response: WebDriver BiDi exposes only the data of the final request";
            } else if (!wanted) {
                status = NetworkBodyStatus.FILTERED;
                reason = capture.observedRequestsOnly() ? "No observation selected this request"
                        : "The URL or method filter of body capture excludes this request";
                release = true;
            } else if (requestSide ? size == 0 || size < 0 && contentType.isEmpty() && bodiless(method)
                    : noContent(response.status(), method)) {
                // Empty is stated only where HTTP rules out a body or the request declares a length of zero. A size
                // of zero that the browser reports for a response is not trusted: the body is read, and an empty
                // read is what makes it empty.
                status = NetworkBodyStatus.EMPTY;
            } else if (size > capture.maxBodyBytes()) {
                status = NetworkBodyStatus.TOO_LARGE;
                reason = "The body has " + size + " bytes; the limit is " + capture.maxBodyBytes();
                release = true;
            } else if (!capture.readable(contentType)) {
                status = NetworkBodyStatus.UNSUPPORTED_FORMAT;
                String type = NetworkBodyCaptureOptions.mediaType(contentType);
                reason = type.isEmpty() ? "The exchange declared no content type"
                        : "Content type " + type + " is not read as text";
                release = true;
            } else {
                status = null;
            }
            plan.decide(direction, status, reason, contentType, size);
            if (status == null || release) {
                plan.tasks.add(new BodyTask(direction, requestId, redirectCount(event), contentType, status == null,
                        method, safeUrlPreview(redactionPolicy.redactUrl(response.url())), response.status(),
                        observed(requestId)));
            }
        }
        return plan;
    }

    private static boolean bodiless(String method) {
        return "GET".equalsIgnoreCase(method) || "HEAD".equalsIgnoreCase(method);
    }

    private static boolean noContent(int status, String method) {
        return status == 204 || status == 205 || status == 304 || "HEAD".equalsIgnoreCase(method);
    }

    private static long size(String value) {
        if (value == null || value.isBlank()) return -1;
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }

    /** Runs on the reader thread of the capture source, or on the calling thread when nothing could be read. */
    private void bodyArrived(long token, BodyTask task, BodyRead read) {
        NetworkBodyCaptureOptions capture;
        lock.lock();
        try {
            if (generation != token) return;
            capture = options.bodyCapture();
        } finally {
            lock.unlock();
        }
        NetworkBodyStatus status;
        String reason = "";
        String content = null;
        long size = -1;
        switch (read.kind()) {
            case TEXT -> {
                content = read.text();
                size = content.getBytes(StandardCharsets.UTF_8).length;
                status = NetworkBodyStatus.AVAILABLE;
            }
            case BYTES -> {
                size = read.bytes().length;
                content = size > capture.maxBodyBytes() ? null : decode(read.bytes(), task.contentType());
                status = content == null ? NetworkBodyStatus.UNSUPPORTED_FORMAT : NetworkBodyStatus.AVAILABLE;
                if (content == null) reason = "The body is not text in the declared character set";
            }
            default -> {
                status = NetworkBodyStatus.UNAVAILABLE;
                reason = read.reason();
            }
        }
        if (size > capture.maxBodyBytes()) {
            status = NetworkBodyStatus.TOO_LARGE;
            reason = "The body has " + size + " bytes; the limit is " + capture.maxBodyBytes();
            content = null;
        } else if (status == NetworkBodyStatus.AVAILABLE && content.isEmpty()) {
            status = NetworkBodyStatus.EMPTY;
            content = null;
        }
        // The observation gets the content first. Preparing the published form takes time in proportion to the
        // body, and an assertion does not have to wait for it.
        lock.lock();
        try {
            if (generation != token) return;
            for (NetworkResponseObservation observation : observations) {
                ObservedExchange exchange = observation.exchanges.get(task.requestId());
                if (exchange == null || observation.closed || observation.generation != generation) continue;
                ObservedExchange.Slot slot = exchange.slot(task.direction());
                // A wait that ended without the body already said so; the content must not appear afterwards.
                if (!slot.pending) continue;
                slot.pending = false;
                slot.status = status;
                slot.reason = reason;
                slot.content = content;
                slot.sizeBytes = size;
            }
            eventArrived.signalAll();
        } finally {
            lock.unlock();
        }
        NetworkCapturedBody published = publishable(task, capture, status, reason, content, size);
        boolean stored = false;
        lock.lock();
        try {
            if (generation != token) return;
            long room = capture.maxTotalExportedChars() - exportedBodyChars;
            if (published.text().length() > room) {
                published = new NetworkCapturedBody(published.requestId(), published.redirectCount(),
                        published.direction(), NetworkBodyStatus.UNAVAILABLE,
                        "The limit for published body text of this capture was reached", "", false,
                        published.sizeBytes(), published.contentType());
            }
            String key = task.direction() + ":" + task.requestId() + "#" + task.redirectCount();
            if (!capturedBodies.containsKey(key)) {
                if (capturedBodies.size() < options.maxCapturedEvents()) {
                    capturedBodies.put(key, published);
                    exportedBodyChars += published.text().length();
                } else {
                    // Not kept, but still reported: the report must not say that the read never finished.
                    published = new NetworkCapturedBody(published.requestId(), published.redirectCount(),
                            published.direction(), NetworkBodyStatus.UNAVAILABLE,
                            "The limit for captured bodies of this capture was reached", "", false,
                            published.sizeBytes(), published.contentType());
                }
                stored = true;
            }
            eventArrived.signalAll();
        } finally {
            lock.unlock();
        }
        if (stored) emitBody(task, published);
    }

    /** The form of a body that may leave the test process. Nothing here keeps the content it was made from. */
    private NetworkCapturedBody publishable(BodyTask task, NetworkBodyCaptureOptions capture, NetworkBodyStatus status,
                                           String reason, String content, long size) {
        String type = NetworkBodyCaptureOptions.mediaType(task.contentType());
        if (status != NetworkBodyStatus.AVAILABLE) {
            return new NetworkCapturedBody(task.requestId(), task.redirectCount(), task.direction(), status,
                    redactionPolicy.redact(reason), "", false, size, type);
        }
        if (!capture.exportBodies()) {
            return new NetworkCapturedBody(task.requestId(), task.redirectCount(), task.direction(),
                    NetworkBodyStatus.WITHHELD, "Publishing bodies is turned off; the body is available to assertions only",
                    "", false, size, type);
        }
        PayloadRedaction redaction = redactionPolicy.redactPayload(content, task.contentType(), capture.redaction());
        if (redaction.withheld()) {
            return new NetworkCapturedBody(task.requestId(), task.redirectCount(), task.direction(),
                    NetworkBodyStatus.WITHHELD, redaction.reason(), "", false, size, type);
        }
        String text = redaction.text();
        boolean truncated = text.length() > capture.maxExportedBodyChars();
        if (truncated) text = text.substring(0, capture.maxExportedBodyChars());
        return new NetworkCapturedBody(task.requestId(), task.redirectCount(), task.direction(),
                redaction.outcome() == PayloadRedaction.Outcome.REDACTED ? NetworkBodyStatus.REDACTED
                        : NetworkBodyStatus.AVAILABLE, "", text, truncated, size, type);
    }

    /** Strict decoding: bytes that are not text in the declared character set are not turned into replacement signs. */
    private static String decode(byte[] bytes, String contentType) {
        Charset charset = StandardCharsets.UTF_8;
        String lower = contentType == null ? "" : contentType.toLowerCase(java.util.Locale.ROOT);
        int at = lower.indexOf("charset=");
        if (at >= 0) {
            String name = lower.substring(at + 8).trim();
            int end = name.indexOf(';');
            if (end >= 0) name = name.substring(0, end);
            name = name.replace("\"", "").trim();
            try {
                charset = Charset.forName(name);
            } catch (IllegalArgumentException unknown) {
                charset = StandardCharsets.UTF_8;
            }
        }
        try {
            return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException notText) {
            return null;
        }
    }

    private void emitBody(BodyTask task, NetworkCapturedBody body) {
        String prefix = task.direction() == NetworkBodyDirection.REQUEST ? "requestBody" : "responseBody";
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("networkEventType", "BODY");
        metadata.put("requestId", task.requestId());
        metadata.put("redirectCount", String.valueOf(task.redirectCount()));
        metadata.put("method", task.method());
        metadata.put("url", task.safeUrl());
        metadata.put("bodyDirection", task.direction().name());
        metadata.put(prefix + "Capture", body.status().name());
        if (!body.reason().isEmpty()) metadata.put(prefix + "CaptureReason", body.reason());
        if (!body.text().isEmpty()) metadata.put(prefix + "Text", body.text());
        if (body.truncated()) metadata.put(prefix + "Truncated", "true");
        if (body.sizeBytes() >= 0) metadata.put(prefix + "Bytes", String.valueOf(body.sizeBytes()));
        if (!body.contentType().isEmpty()) metadata.put(prefix + "ContentType", body.contentType());
        metadata.put("hudVisible", "false");
        String label = task.direction() == NetworkBodyDirection.REQUEST ? "Request body" : "Response body";
        emit(UiTestLensEventType.NETWORK_BODY_RECORDED, UiTestLensStatus.INFO, UiTestLensLogLevel.INFO,
                label + " " + body.status() + ": " + join(task.method(), task.safeUrl()), null, null, metadata);
    }

    /** Says once, after a start, when body capture was asked for and the browser cannot provide it. */
    private void reportBodyCapture(long token, NetworkDiagnosticsOptions effective) {
        if (!effective.bodyCapture().enabled()) return;
        NetworkBodyCaptureState state = bodyCapture();
        boolean missing = false;
        for (NetworkBodyDirection direction : NetworkBodyDirection.values()) {
            missing |= state.of(direction) == NetworkBodyCaptureAvailability.UNSUPPORTED;
        }
        if (!missing) return;
        String message = "Body capture is unavailable: " + state.reason()
                + ". Bodies are reported as UNAVAILABLE; no other capture technology is used";
        lock.lock();
        try {
            if (generation != token) return;
            addInternal(NetworkEvent.warning(message));
        } finally {
            lock.unlock();
        }
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put("requestBodyCapture", state.requestBodies().name());
        metadata.put("responseBodyCapture", state.responseBodies().name());
        emit(UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED, UiTestLensStatus.WARN, UiTestLensLogLevel.WARN,
                message, null, null, metadata);
    }

    /** Headers, query parameters, timing and body states of an exchange, for the report. All of it is redacted. */
    private void exchangeDetails(NetworkEvent event, Map<String, String> metadata) {
        NetworkRequest request = event.request() != null ? event.request() : event.correlatedRequest();
        if (request != null && !request.headers().isEmpty()) metadata.put("requestHeaders", lines(request.headers()));
        if (event.response() != null) {
            if (!event.response().headers().isEmpty()) metadata.put("responseHeaders", lines(event.response().headers()));
            if (!event.response().mimeType().isBlank()) metadata.put("mimeType", event.response().mimeType());
        }
        // Every request of a session passes here, so only what says something is recorded: a phase that took no
        // time, a response that did not come from the cache and headers that were not asked for are left out.
        for (String name : List.of("requestBodyCapture", "requestBodyCaptureReason", "responseBodyCapture",
                "responseBodyCaptureReason", "timingDnsMs", "timingConnectMs", "timingTlsMs", "timingWaitMs",
                "timingDownloadMs", "bodySize", "fromCache", "protocol")) {
            String value = event.attributes().get(name);
            if (value == null || value.isBlank()) continue;
            if (value.equals("0.0") || value.equals("0") && name.startsWith("timing") || value.equals("false")) continue;
            // The same sentence for every request; the status says it.
            if (name.endsWith("CaptureReason")) {
                String state = event.attributes().getOrDefault(name.substring(0, name.length() - "Reason".length()), "");
                if (state.equals("DISABLED") || state.equals("FILTERED")) continue;
            }
            metadata.put(name, value);
        }
        NetworkDiagnosticsOptions current;
        lock.lock();
        try { current = options; } finally { lock.unlock(); }
        if (current.includeHeaders()) metadata.put("headersRecorded", "true");
        String url = safe(event.url());
        int question = url.indexOf('?');
        if (question < 0 || question == url.length() - 1) return;
        String query = url.substring(question + 1);
        int fragment = query.indexOf('#');
        if (fragment >= 0) query = query.substring(0, fragment);
        PayloadRedaction safeQuery = redactionPolicy.redactPayload(query, "application/x-www-form-urlencoded",
                current.bodyCapture().redaction());
        if (safeQuery.withheld()) {
            metadata.put("queryStatus", "WITHHELD");
            return;
        }
        StringBuilder out = new StringBuilder();
        for (String pair : safeQuery.text().split("&")) {
            if (pair.isEmpty()) continue;
            int equals = pair.indexOf('=');
            String name = equals < 0 ? pair : pair.substring(0, equals);
            if (out.length() > 0) out.append('\n');
            out.append(name);
            if (current.includeQueryParameters() && equals >= 0) out.append('=').append(pair, equals + 1, pair.length());
        }
        metadata.put("queryParameters", out.toString());
        // Names without values are the default and are not stated for each request.
        if (current.includeQueryParameters()) metadata.put("queryStatus", "RECORDED");
    }

    private static String lines(Map<String, String> headers) {
        StringBuilder out = new StringBuilder();
        headers.forEach((name, value) -> {
            if (out.length() > 0) out.append('\n');
            out.append(name).append(": ").append(value == null ? "" : value.replace('\n', ' '));
        });
        return out.toString();
    }

    /** One body of a response: read it, or give it up in the browser. */
    private record BodyTask(NetworkBodyDirection direction, String requestId, long redirectCount, String contentType,
                            boolean read, String method, String safeUrl, int status, boolean urgent) {}

    /** What was decided for the two bodies of one response. */
    private static final class BodyPlan {
        private final List<BodyTask> tasks = new ArrayList<>();
        private final Map<String, String> attributes = new LinkedHashMap<>();
        private final NetworkBodyStatus[] statuses = new NetworkBodyStatus[2];
        private final String[] reasons = {"", ""};
        private final String[] contentTypes = {"", ""};
        private final long[] sizes = {-1, -1};

        void decide(NetworkBodyDirection direction, NetworkBodyStatus status, String reason, String contentType,
                    long size) {
            int index = direction.ordinal();
            statuses[index] = status;
            reasons[index] = reason;
            contentTypes[index] = contentType;
            sizes[index] = size;
            String name = direction == NetworkBodyDirection.REQUEST ? "requestBodyCapture" : "responseBodyCapture";
            attributes.put(name, status == null ? BODY_PENDING : status.name());
            if (!reason.isEmpty()) attributes.put(name + "Reason", reason);
        }

        NetworkEvent annotate(NetworkEvent event) {
            Map<String, String> merged = new LinkedHashMap<>(event.attributes());
            merged.putAll(attributes);
            return NetworkEvent.redacted(event.id(), event.type(), event.request(), event.response(),
                    event.correlatedRequest(), event.failure(), event.message(), event.timestamp(), merged);
        }

        void apply(ObservedExchange exchange) {
            for (NetworkBodyDirection direction : NetworkBodyDirection.values()) {
                int index = direction.ordinal();
                ObservedExchange.Slot slot = exchange.slot(direction);
                slot.pending = statuses[index] == null;
                slot.status = statuses[index] == null ? NetworkBodyStatus.UNAVAILABLE : statuses[index];
                slot.reason = statuses[index] == null ? "The body is still being read" : reasons[index];
                slot.contentType = NetworkBodyCaptureOptions.mediaType(contentTypes[index]);
                slot.sizeBytes = sizes[index];
            }
        }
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
