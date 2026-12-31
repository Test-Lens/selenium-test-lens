package io.github.testlens.core.trace;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandTimeline;
import io.github.testlens.core.trace.export.TraceHtmlExportOptions;
import io.github.testlens.core.trace.export.TraceHtmlExporter;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * In-memory trace/evidence session for a single UI automation flow.
 *
 * <p>The session collects timeline events and artifact references and can export JSON or HTML reports.
 * {@link TraceStatus#STARTED} identifies an unfinished session, not a successful one. The first call to a
 * terminal finish method wins; later finish calls are idempotent and do not alter status, finish time,
 * failure information, skip reason, or the recorded retry-policy decision.
 */
public final class UiTestLensSession {
    private final BoundedTraceStore traceStore;
    private final CommandTimeline commandTimeline;
    private final RetryOutcomePolicy retryOutcomePolicy;
    private final int allowedRetries;
    /** Session label holding the stable identity of the test this session executes. @since 0.7.1 */
    public static final String TEST_ID_LABEL = "testlens.test.id";
    /** Session label holding the one-based attempt number of the test. @since 0.7.1 */
    public static final String TEST_ATTEMPT_LABEL = "testlens.test.attempt";
    private static final CommandHistoryOptions NO_COMMANDS =
            CommandHistoryOptions.builder().captureMode(CommandCaptureMode.OFF).build();
    private static final java.util.Set<String> LENS_ARTIFACT_KEYS = java.util.Set.of(TraceArtifact.ID,
            TraceArtifact.STATUS, TraceArtifact.SESSION_ID, TraceArtifact.SIZE_BYTES, TraceArtifact.SHA256);
    private final RedactionPolicy redactionPolicy;
    private TraceMetadata metadata;
    private boolean retryDecisionRecorded;
    private boolean retryPolicyTriggered;
    private long retryCount;
    private SensorFailure sensorFailure;
    private final SessionStepContext stepContext = new SessionStepContext();
    private final Map<String, Path> artifactFiles = new java.util.HashMap<>();
    private int artifactFilePruneAt = 256;
    private final DurationAccumulator retryTime = new DurationAccumulator();
    private final Map<String, Long> retriesByAction = new TreeMap<>();
    private final Map<String, Long> retriesByLocator = new TreeMap<>();
    private final Map<String, Long> retriesByException = new TreeMap<>();

    private UiTestLensSession(String name, RetryOutcomePolicy retryOutcomePolicy, int allowedRetries,
                              RedactionPolicy redactionPolicy, TraceRetentionOptions traceRetention,
                              CommandHistoryOptions commandHistory) {
        if (allowedRetries < 0) throw new IllegalArgumentException("allowedRetries must not be negative");
        this.retryOutcomePolicy = retryOutcomePolicy == null ? RetryOutcomePolicy.REPORT_ONLY : retryOutcomePolicy;
        this.allowedRetries = allowedRetries;
        this.redactionPolicy = redactionPolicy == null ? RedactionPolicy.defaults() : redactionPolicy;
        this.traceStore = new BoundedTraceStore(traceRetention);
        String id = UUID.randomUUID().toString();
        String safeName = name == null || name.isBlank() ? "Test Lens session" : this.redactionPolicy.redact(name.trim());
        this.metadata = TraceMetadata.builder(id, safeName)
                .status(TraceStatus.STARTED)
                .build();
        this.commandTimeline = new CommandTimeline(this.metadata.startedAt(), this.redactionPolicy, commandHistory);
        addEvent(TraceEvent.started(TraceEventType.SESSION_STARTED, this.metadata.name())
                .toBuilder()
                .attribute("sessionId", id)
                .build());
    }

    public static UiTestLensSession start(String name) {
        return new UiTestLensSession(name, RetryOutcomePolicy.REPORT_ONLY, 0, RedactionPolicy.defaults(),
                TraceRetentionOptions.defaults(), NO_COMMANDS);
    }

    public static UiTestLensSession start(String name, RetryOutcomePolicy policy, int allowedRetries) {
        return new UiTestLensSession(name, policy, allowedRetries, RedactionPolicy.defaults(),
                TraceRetentionOptions.defaults(), NO_COMMANDS);
    }

    public static UiTestLensSession start(String name, RetryOutcomePolicy policy, int allowedRetries,
                                          RedactionPolicy redactionPolicy) {
        return new UiTestLensSession(name, policy, allowedRetries, redactionPolicy, TraceRetentionOptions.defaults(),
                NO_COMMANDS);
    }

    /** Starts a session with explicit bounded trace retention. @since 0.4.0 */
    public static UiTestLensSession start(String name, RetryOutcomePolicy policy, int allowedRetries,
                                          RedactionPolicy redactionPolicy, TraceRetentionOptions traceRetention) {
        return new UiTestLensSession(name, policy, allowedRetries, redactionPolicy,
                traceRetention == null ? TraceRetentionOptions.defaults() : traceRetention, NO_COMMANDS);
    }

    /**
     * Starts a session that also keeps a WebDriver command history. The history stays empty until a driver
     * integration reports commands to {@link #commandTimeline()}.
     *
     * @since 0.8.0
     */
    public static UiTestLensSession start(String name, RetryOutcomePolicy policy, int allowedRetries,
                                          RedactionPolicy redactionPolicy, TraceRetentionOptions traceRetention,
                                          CommandHistoryOptions commandHistory) {
        return new UiTestLensSession(name, policy, allowedRetries, redactionPolicy,
                traceRetention == null ? TraceRetentionOptions.defaults() : traceRetention,
                commandHistory == null ? CommandHistoryOptions.defaults() : commandHistory);
    }

    /** The recorder of WebDriver commands, for driver and test-framework integrations. @since 0.8.0 */
    public CommandTimeline commandTimeline() {
        return commandTimeline;
    }

    /**
     * Returns every retained WebDriver command and browser event of this session with timing, coverage and losses.
     *
     * @since 0.8.0
     */
    public CommandHistory commandHistory() {
        return commandTimeline.history();
    }

    public String id() {
        return metadata.sessionId();
    }

    public synchronized TraceMetadata metadata() {
        return metadata;
    }

    /**
     * Marks this active session as a sensor exactly once. Values are redacted using this session's
     * policy before storage in the existing metadata labels and environment. No automation is executed.
     *
     * @throws IllegalArgumentException if sensor is null
     * @throws IllegalStateException if the session is finished or already marked
     */
    public synchronized void markSensor(SensorMetadata sensor) {
        if (sensor == null) throw new IllegalArgumentException("sensor must not be null");
        if (isFinished()) throw new IllegalStateException("Cannot mark a finished session as a sensor");
        if (metadata.labels().containsKey(SensorMetadata.PREFIX + "id")) {
            throw new IllegalStateException("Session is already marked as a sensor");
        }
        TraceMetadata.Builder builder = metadata.toBuilder()
                .label(SensorMetadata.PREFIX + "id", redactionPolicy.redact(SensorMetadata.PREFIX + "id", sensor.id()))
                .label(SensorMetadata.PREFIX + "name", redactionPolicy.redact(SensorMetadata.PREFIX + "name", sensor.name()))
                .environment(sensor.environment().isEmpty() ? ""
                        : redactionPolicy.redact("environment", sensor.environment()));
        if (!sensor.category().isEmpty()) {
            builder.label(SensorMetadata.PREFIX + "category",
                    redactionPolicy.redact(SensorMetadata.PREFIX + "category", sensor.category()));
        }
        if (!sensor.description().isEmpty()) {
            builder.label(SensorMetadata.PREFIX + "description",
                    redactionPolicy.redact(SensorMetadata.PREFIX + "description", sensor.description()));
        }
        metadata = builder.build();
    }

    /** Returns this session's redacted sensor metadata, or empty for an ordinary session. */
    public synchronized java.util.Optional<SensorMetadata> sensor() {
        return metadata.labels().containsKey(SensorMetadata.PREFIX + "id")
                ? java.util.Optional.of(SensorMetadata.fromMetadata(metadata)) : java.util.Optional.empty();
    }

    /**
     * Passively summarizes this sensor session's currently retained evidence. The immutable snapshot
     * does not assert test coverage or infer final failure from individual events. Ordinary sessions
     * return empty. Call again after finalization for the closed recorder snapshot.
     * @since 0.7.0
     */
    public synchronized java.util.Optional<SensorDiagnostics> sensorDiagnostics() {
        return metadata.labels().containsKey(SensorMetadata.PREFIX + "id")
                ? java.util.Optional.of(SensorDiagnostics.analyze(metadata, traceStore.events(), redactionPolicy.replacement()))
                : java.util.Optional.empty();
    }

    /**
     * Returns the immutable final-failure description only for a marked FAILED session. Active,
     * passed, skipped and ordinary sessions return empty. Missing correlation is explicitly UNKNOWN.
     * The first terminal call fixes this snapshot; no Throwable is retained by this description.
     * @since 0.7.0
     */
    public synchronized java.util.Optional<SensorFailure> sensorFailure() {
        return java.util.Optional.ofNullable(sensorFailure);
    }

    /**
     * Opens a thread-confined diagnostic context around the existing Lens step runner. This is an
     * infrastructure bridge, not a step executor. Callers must close on the creating thread. It adds
     * no trace fields/events and never propagates context to child threads.
     * @since 0.7.0
     */
    public synchronized DiagnosticStepScope openDiagnosticStepScope() {
        try {
            return new DiagnosticStepScope(isFinished() ? () -> { } : stepContext.enter(), stepContext::bodyStarted);
        } catch (RuntimeException | LinkageError | AssertionError diagnosticFailure) {
            stepContext.discard();
            return new DiagnosticStepScope(() -> { }, () -> { });
        }
    }

    /** Thread-confined, best-effort diagnostic handle; does not execute or finalize steps. @since 0.7.0 */
    public static final class DiagnosticStepScope implements AutoCloseable {
        private final Thread owner = Thread.currentThread();
        private Runnable cleanup;
        private final Runnable sealStart;
        private DiagnosticStepScope(Runnable cleanup, Runnable sealStart) { this.cleanup = cleanup; this.sealStart = sealStart; }
        /** Seals the synchronous start-event window before entering the existing step body. */
        public void bodyStarted() {
            if (Thread.currentThread() != owner || cleanup == null) return;
            try { sealStart.run(); }
            catch (RuntimeException | LinkageError | AssertionError ignored) { }
        }
        @Override public void close() {
            if (Thread.currentThread() != owner || cleanup == null) return;
            Runnable action = cleanup;
            cleanup = null;
            try { action.run(); }
            catch (RuntimeException | LinkageError | AssertionError ignored) {
                // Optional diagnostic cleanup must not replace the step's result or Throwable.
            }
        }
    }

    public synchronized List<TraceEvent> events() {
        return traceStore.events();
    }

    public synchronized List<TraceArtifact> artifacts() {
        return traceStore.artifacts();
    }

    public synchronized RetrySummary retrySummary() {
        return new RetrySummary(retryCount, retryTime.value(), retryCount > 0, retryOutcomePolicy,
                retryPolicyTriggered, retriesByAction, retriesByLocator, retriesByException);
    }

    public synchronized TraceEvent addEvent(TraceEvent event) {
        return recordEvent(event, false);
    }

    synchronized TraceEvent addLogEvent(TraceEvent event) {
        if (commandTimeline.options().captureMode() != CommandCaptureMode.OFF) {
            CommandCorrelation.apply(commandTimeline, event);
        }
        return recordEvent(event, true);
    }

    private TraceEvent recordEvent(TraceEvent event, boolean synchronousLogEntry) {
        if (event == null) {
            return null;
        }
        TraceEvent safe = redactEvent(event);
        if (safe.type() == TraceEventType.RETRY) recordRetry(safe);
        StepEvidence proof = null;
        try {
            if (synchronousLogEntry && metadata.labels().containsKey(SensorMetadata.PREFIX + "id")) proof = stepContext.capture(safe);
        } catch (RuntimeException | LinkageError | AssertionError diagnosticFailure) {
            stepContext.discard();
        }
        TraceEvent retained = traceStore.add(safe, proof);
        if (synchronousLogEntry && safe.type() == TraceEventType.STEP_STARTED && safe.status() == TraceStatus.STARTED) {
            try { stepContext.bindStart(retained); }
            catch (RuntimeException | LinkageError | AssertionError diagnosticFailure) { stepContext.discard(); }
        }
        return retained;
    }

    public synchronized TraceArtifact attachArtifact(TraceArtifact artifact) {
        if (artifact == null) {
            throw new IllegalArgumentException("artifact must not be null");
        }
        Path source = sourceFile(artifact);
        TraceArtifact safe = redactArtifact(identify(artifact, source));
        TraceArtifact retained = traceStore.addArtifact(safe);
        if (retained == null) return safe;
        if (source != null) {
            artifactFiles.put(retained.id(), source);
            if (artifactFiles.size() > artifactFilePruneAt) {
                // The store evicts artifacts within its bounds; their files are forgotten with them.
                java.util.Set<String> kept = new java.util.HashSet<>();
                for (TraceArtifact current : traceStore.artifacts()) kept.add(current.id());
                artifactFiles.keySet().retainAll(kept);
                artifactFilePruneAt = Math.max(256, artifactFiles.size() * 2);
            }
        }
        safe = retained;
        addEvent(TraceEvent.builder(TraceEventType.ARTIFACT_ATTACHED, TraceStatus.INFO, safe.name())
                .message("Artifact attached")
                .attribute("artifactType", safe.type().name())
                .attribute("artifactId", safe.id())
                .attribute("artifactStatus", safe.status().name())
                .attribute("path", safe.path())
                .attribute("url", safe.url())
                .artifact(safe)
                .build());
        return safe;
    }

    /**
     * Returns the file recorded for an artifact of this session, as it was supplied before report redaction.
     * Report exporters use it to copy evidence into a portable report package; the path itself is never written
     * to a report.
     *
     * @param artifact an artifact returned by this session
     * @return the absolute source file, or empty for URL artifacts, unavailable artifacts and foreign artifacts
     * @since 0.7.1
     */
    public synchronized java.util.Optional<Path> artifactFile(TraceArtifact artifact) {
        if (artifact == null || artifact.id().isEmpty()) return java.util.Optional.empty();
        return java.util.Optional.ofNullable(artifactFiles.get(artifact.id()));
    }

    /**
     * Records which test and which attempt of that test this session represents, so reports can group repeated
     * executions of one test instead of listing them as unrelated sessions.
     *
     * @param testId stable, report-safe identity of the test; blank values are ignored
     * @param attempt one-based attempt number
     * @since 0.7.1
     */
    public synchronized void describeAttempt(String testId, int attempt) {
        if (testId == null || testId.isBlank()) return;
        if (attempt < 1) throw new IllegalArgumentException("attempt must be positive");
        metadata = metadata.toBuilder()
                .label(TEST_ID_LABEL, redactionPolicy.redact(testId.trim()))
                .label(TEST_ATTEMPT_LABEL, Integer.toString(attempt))
                .build();
    }

    private static Path sourceFile(TraceArtifact artifact) {
        if (artifact.path().isBlank()) return null;
        try {
            return Path.of(artifact.path()).toAbsolutePath().normalize();
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private TraceArtifact identify(TraceArtifact artifact, Path source) {
        TraceArtifact identified = artifact;
        if (identified.id().isEmpty()) {
            identified = identified.withMetadata(TraceArtifact.ID, UUID.randomUUID().toString());
        }
        identified = identified.withMetadata(TraceArtifact.SESSION_ID, metadata.sessionId());
        if (!identified.metadata().containsKey(TraceEvent.CONTEXT_THREAD)) {
            // The thread that produced the artifact: a report never attaches it to an operation of another thread.
            identified = identified.withMetadata(TraceEvent.CONTEXT_THREAD, Long.toString(Thread.currentThread().getId()));
        }
        if (source != null && identified.sizeBytes() < 0) {
            try {
                if (java.nio.file.Files.isRegularFile(source)) {
                    identified = identified.withMetadata(TraceArtifact.SIZE_BYTES,
                            Long.toString(java.nio.file.Files.size(source)));
                }
            } catch (java.io.IOException | RuntimeException unreadable) {
                // Size is optional integrity data; the report verifies the file again when it is generated.
            }
        }
        return identified;
    }

    public TraceArtifact attachScreenshot(String name, Path path) {
        return attachArtifact(TraceArtifact.screenshot(name, path));
    }

    public TraceArtifact attachVideo(String name, Path path) {
        return attachArtifact(TraceArtifact.video(name, path));
    }

    public TraceArtifact attachUrl(String name, TraceArtifactType type, String url) {
        return attachArtifact(TraceArtifact.url(name, type, url));
    }

    /**
     * Finalizes the session as passed unless its recovery-retry outcome policy requires failure.
     * Only the first terminal finish call can change the session.
     */
    public synchronized void finishPassed() {
        if (isFinished()) return;
        RetrySummary beforeDecision = retrySummary();
        retryPolicyTriggered = triggersPolicy(beforeDecision.totalRetries());
        RetrySummary decided = retrySummary();
        if (retryPolicyTriggered) {
            RetryPolicyViolationException retryPolicyViolation = new RetryPolicyViolationException(retryOutcomePolicy, decided);
            recordRetryDecision(decided);
            finish(TraceStatus.FAILED, retryPolicyViolation, retryPolicyViolation.getMessage());
            throw retryPolicyViolation;
        } else {
            recordRetryDecision(decided);
            finish(TraceStatus.PASSED, null, "");
        }
    }

    /**
     * Finalizes the session as failed and records the supplied failure when this is the first terminal call.
     * A {@code null} failure still produces a failed session.
     */
    public synchronized void finishFailed(Throwable throwable) {
        if (isFinished()) return;
        recordRetryDecision(retrySummary());
        finish(TraceStatus.FAILED, throwable, "");
    }

    /** Finalizes the session as skipped with the supplied reason when this is the first terminal call. */
    public synchronized void finishSkipped(String reason) {
        if (isFinished()) return;
        recordRetryDecision(retrySummary());
        finish(TraceStatus.SKIPPED, null, reason);
    }

    public String exportJson() {
        return new TraceJsonExporter().export(this);
    }

    public String exportJson(TraceJsonExportOptions options) {
        return new TraceJsonExporter().export(this, options);
    }

    public Path exportJson(Path outputPath) {
        return new TraceJsonExporter().exportTo(this, outputPath);
    }

    public Path exportJson(Path outputPath, TraceJsonExportOptions options) {
        return new TraceJsonExporter().exportTo(this, outputPath, options);
    }

    public Path exportJsonReport() {
        return new TraceJsonExporter().exportToDefault(this);
    }

    public Path exportJsonReport(TraceJsonExportOptions options) {
        return new TraceJsonExporter().exportToDefault(this, options);
    }

    public String exportHtml() {
        return new TraceHtmlExporter().export(this);
    }

    public String exportHtml(TraceHtmlExportOptions options) {
        return new TraceHtmlExporter().export(this, options);
    }

    public Path exportHtml(Path outputPath) {
        return new TraceHtmlExporter().exportTo(this, outputPath);
    }

    public Path exportHtml(Path outputPath, TraceHtmlExportOptions options) {
        return new TraceHtmlExporter().exportTo(this, outputPath, options);
    }

    public Path exportHtmlReport() {
        return new TraceHtmlExporter().exportToDefault(this);
    }

    public Path exportHtmlReport(TraceHtmlExportOptions options) {
        return new TraceHtmlExporter().exportToDefault(this, options);
    }

    private void finish(TraceStatus status, Throwable throwable, String message) {
        Instant finishedAt = Instant.now();
        if (status == TraceStatus.FAILED) {
            addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.FAILED, "Failure freeze")
                    .message(throwable == null ? "Terminal failure" : throwable.getMessage())
                    .failure(throwable == null ? null : TraceFailure.from(throwable, false))
                    .attribute(BoundedTraceStore.FREEZE, "true")
                    .build());
        }
        metadata = metadata.toBuilder()
                .status(status)
                .finishedAt(finishedAt)
                .build();
        TraceEvent.Builder event = TraceEvent.builder(TraceEventType.SESSION_FINISHED, status, metadata.name())
                .timestamp(finishedAt)
                .message(message == null ? "" : message)
                .attribute("sessionId", id());
        if (throwable != null) {
            event.failure(TraceFailure.from(throwable, false)).message(throwable.getMessage());
        }
        addEvent(event.build());
        BoundedTraceStore.Snapshot snapshot = traceStore.close(status);
        commandTimeline.close(status);
        Map<String, String> labels = new LinkedHashMap<>(metadata.labels());
        labels.putAll(snapshot.labels());
        labels.put("testlens.retention.retryPolicy", retryOutcomePolicy.name());
        labels.put("testlens.retention.allowedRetries", String.valueOf(allowedRetries));
        metadata = metadata.toBuilder().labels(labels).build();
        if (status == TraceStatus.FAILED && metadata.labels().containsKey(SensorMetadata.PREFIX + "id")) {
            try {
                sensorFailure = SensorFailure.describe(throwable, traceStore.events(), redactionPolicy.replacement(), traceStore.stepEvidence());
            } catch (RuntimeException | LinkageError | AssertionError diagnosticFailure) {
                // This optional snapshot must not replace the original test outcome/exception.
                sensorFailure = SensorFailure.unknown(SensorFailure.Reason.DIAGNOSTIC_UNAVAILABLE);
            }
        }
    }

    private boolean isFinished() {
        return metadata.status() != TraceStatus.STARTED;
    }

    private boolean triggersPolicy(long totalRetries) {
        return switch (retryOutcomePolicy) {
            case REPORT_ONLY, WARN -> false;
            case FAIL_ON_ANY_RETRY -> totalRetries >= 1;
            case FAIL_AFTER_N -> totalRetries > allowedRetries;
        };
    }

    private void recordRetryDecision(RetrySummary summary) {
        if (retryDecisionRecorded) return;
        retryDecisionRecorded = true;
        TraceStatus status = summary.policyTriggered() ? TraceStatus.FAILED
                : summary.policy() == RetryOutcomePolicy.WARN && summary.flakyCandidate()
                ? TraceStatus.WARNING : TraceStatus.INFO;
        addEvent(TraceEvent.builder(TraceEventType.RETRY_SUMMARY, status, "Retry summary")
                .message(summary.flakyCandidate() ? "Recovery retry summary" : "No recovery retries recorded")
                .attribute("flakyCandidate", String.valueOf(summary.flakyCandidate()))
                .attribute("totalRetries", String.valueOf(summary.totalRetries()))
                .attribute("timeLostMs", String.valueOf(summary.timeLost().toMillis()))
                .attribute("policy", summary.policy().name())
                .attribute("policyTriggered", String.valueOf(summary.policyTriggered()))
                .attribute("allowedRetries", String.valueOf(allowedRetries))
                .build());
    }

    private static void increment(Map<String, Long> target, String key) {
        if (key != null && !key.isBlank()) target.merge(key, 1L, Long::sum);
    }

    private void recordRetry(TraceEvent event) {
        retryCount++;
        retryTime.add(event.duration());
        increment(retriesByAction, event.attributes().get("retry.action"));
        increment(retriesByLocator, event.attributes().get("retry.locator"));
        increment(retriesByException, event.attributes().get("retry.exceptionType"));
    }

    private TraceEvent redactEvent(TraceEvent event) {
        Map<String, String> attributes = new java.util.LinkedHashMap<>();
        event.attributes().forEach((key, value) -> attributes.put(key, redactionPolicy.redact(key, value)));
        TraceEvent.Builder builder = event.toBuilder()
                .name(redactionPolicy.redact(event.name()))
                .message(redactionPolicy.redact(event.message()))
                .attributes(attributes)
                .artifacts(event.artifacts().stream().map(this::redactArtifact).toList());
        if (event.failure() != null) builder.failure(redactFailure(event.failure()));
        return builder.build();
    }

    private TraceFailure redactFailure(TraceFailure failure) {
        Map<String, String> details = new java.util.LinkedHashMap<>();
        failure.details().forEach((key, value) -> details.put(key, redactionPolicy.redact(key, value)));
        return new TraceFailure(redactionPolicy.redact(failure.message()), failure.exceptionType(),
                redactionPolicy.redact(failure.stackTrace()), details,
                failure.causes().stream().map(cause -> new TraceFailure.Cause(cause.exceptionType(),
                        TraceFailure.preview(redactionPolicy.redact(cause.message())))).toList());
    }

    private TraceArtifact redactArtifact(TraceArtifact artifact) {
        Map<String, String> metadata = new java.util.LinkedHashMap<>();
        artifact.metadata().forEach((key, value) -> metadata.put(key,
                LENS_ARTIFACT_KEYS.contains(key) ? value : redactionPolicy.redact(key, value)));
        return TraceArtifact.of(redactionPolicy.redact(artifact.name()), artifact.type(),
                redactionPolicy.redact(artifact.path()), redactionPolicy.redactUrl(artifact.url()),
                redactionPolicy.redact(artifact.mediaType()), artifact.createdAt(), metadata);
    }

    private static final class DurationAccumulator {
        private java.time.Duration value = java.time.Duration.ZERO;
        void add(java.time.Duration duration) {
            if (duration != null && !duration.isNegative()) value = value.plus(duration);
        }
        java.time.Duration value() { return value; }
    }
}

