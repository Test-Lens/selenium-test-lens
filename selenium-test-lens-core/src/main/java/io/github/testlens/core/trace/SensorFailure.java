package io.github.testlens.core.trace;

import java.time.Duration;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Immutable, passive description of a failed sensor session, not an inferred business root cause.
 * Only a unique assertion reference on the final exception's cause chain and a matching retained
 * terminal event establish correlation. Suppressed exceptions are not examined. Raw exceptions,
 * selectors, expected/actual values and messages are never copied. Exporters may render this same
 * snapshot without performing their own correlation.
 *
 * @since 0.7.0
 */
public final class SensorFailure {
    /** A confirmed physical step execution; identity is independent of its redacted name. @since 0.7.0 */
    public record StepExecution(String executionId, String name) {
        public StepExecution {
            java.util.Objects.requireNonNull(executionId);
            java.util.Objects.requireNonNull(name);
        }
    }
    /** Whether the final exception can be tied to one retained assertion. @since 0.7.0 */
    public enum Correlation { CONFIRMED, UNKNOWN }
    /** Explanation of the correlation decision, not the cause of a business failure. @since 0.7.0 */
    public enum Reason {
        MATCHED_ASSERTION, NO_FINAL_THROWABLE, NO_ASSERTION_REFERENCE, AMBIGUOUS_CAUSE_CHAIN,
        INCOMPLETE_CAUSE_CHAIN, NO_RETAINED_ASSERTION, AMBIGUOUS_RETAINED_ASSERTION, DIAGNOSTIC_UNAVAILABLE
    }
    /** Recorded terminal assertion outcome, distinct from the session status. @since 0.7.0 */
    public enum Outcome { FAILED, TIMED_OUT }
    /** Provenance of a retained human label; semantic/generated descriptions are not author labels. @since 0.7.0 */
    public enum TargetOrigin { EXPLICIT_USER, INHERITED_USER, UNKNOWN }

    /**
     * Bounded information from the session-redacted retained event. Elapsed is the reporter's measured
     * duration, never a configured timeout. This legacy projection has no timeout component;
     * use {@link SensorFailure#configuredTimeout()} for the confirmed invocation's configured limit.
     *
     * @since 0.7.0
     */
    public record AssertionDetails(String operation, Outcome outcome, Optional<String> targetLabel,
                                   TargetOrigin targetOrigin, Optional<Duration> elapsed) {
        public AssertionDetails {
            java.util.Objects.requireNonNull(operation);
            java.util.Objects.requireNonNull(outcome);
            java.util.Objects.requireNonNull(targetLabel);
            java.util.Objects.requireNonNull(targetOrigin);
            java.util.Objects.requireNonNull(elapsed);
        }
        /** Legacy projection without step storage; use {@link SensorFailure#step()}. */
        public Optional<String> stepName() { return Optional.empty(); }
        /** Legacy projection without timeout storage; use {@link SensorFailure#configuredTimeout()}. */
        public Optional<Duration> configuredTimeout() { return Optional.empty(); }
    }

    private final Reason reason;
    private final Optional<AssertionDetails> assertion;
    private final Optional<Duration> configuredTimeout;
    private final List<StepExecution> stepPath;
    private final boolean stepPathComplete;

    private SensorFailure(Reason reason, AssertionDetails assertion) {
        this(reason, assertion, Optional.empty());
    }

    private SensorFailure(Reason reason, AssertionDetails assertion, Optional<Duration> configuredTimeout) {
        this(reason, assertion, configuredTimeout, new StepEvidence.Resolved(List.of(), false));
    }

    private SensorFailure(Reason reason, AssertionDetails assertion, Optional<Duration> configuredTimeout,
                          StepEvidence.Resolved steps) {
        this.reason = reason;
        this.assertion = Optional.ofNullable(assertion);
        this.configuredTimeout = assertion == null ? Optional.empty() : configuredTimeout;
        this.stepPath = assertion == null ? List.of() : List.copyOf(steps.path());
        this.stepPathComplete = !stepPath.isEmpty() && steps.complete();
    }

    public TraceStatus sessionStatus() { return TraceStatus.FAILED; }
    public Correlation correlation() { return assertion.isPresent() ? Correlation.CONFIRMED : Correlation.UNKNOWN; }
    public Reason reason() { return reason; }
    public Optional<AssertionDetails> assertion() { return assertion; }

    /**
     * The limit captured from this confirmed assertion's options when polling began, not an effective
     * overall deadline or a claim that the limit was exhausted. Empty for unknown correlation or when
     * the retained event lacks a valid configured limit. Never inferred from elapsed or current defaults.
     * @since 0.7.0
     */
    public Optional<Duration> configuredTimeout() { return configuredTimeout; }

    /** Innermost confirmed step of the matched assertion; empty independently of assertion correlation. @since 0.7.0 */
    public Optional<StepExecution> step() {
        return stepPath.isEmpty() ? Optional.empty() : Optional.of(stepPath.get(stepPath.size() - 1));
    }

    /**
     * Confirmed contiguous suffix of the synchronous managed step path, outermost known to innermost.
     * A single known step does not establish a complete path; inspect {@link #stepPathComplete()}.
     * No context is inherited across threads. Names are redacted and bounded to 512 UTF-16 units.
     * @since 0.7.0
     */
    public List<StepExecution> stepPath() { return stepPath; }

    /**
     * Whether every registered managed scope at capture has retained naming evidence. This is not
     * coverage of external step mechanisms or unobserved code. False for unknown or partial paths.
     * @since 0.7.0
     */
    public boolean stepPathComplete() { return stepPathComplete; }

    static SensorFailure unknown(Reason reason) { return new SensorFailure(reason, null); }

    static SensorFailure describe(Throwable terminal, List<TraceEvent> events, String replacement) {
        return describe(terminal, events, replacement, java.util.Map.of());
    }

    static SensorFailure describe(Throwable terminal, List<TraceEvent> events, String replacement,
                                  java.util.Map<TraceEvent, StepEvidence> stepEvidence) {
        if (terminal == null) return unknown(Reason.NO_FINAL_THROWABLE);
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        String operationId = null;
        Throwable current = terminal;
        int references = 0;
        while (current != null) {
            if (seen.size() >= 64 || !seen.add(current)) return unknown(Reason.INCOMPLETE_CAUSE_CHAIN);
            if (current instanceof TraceAssertionFailure reference) {
                if (++references > 1) return unknown(Reason.AMBIGUOUS_CAUSE_CHAIN);
                operationId = reference.assertionOperationId();
            }
            current = current.getCause();
        }
        if (operationId == null || operationId.isBlank()) return unknown(Reason.NO_ASSERTION_REFERENCE);
        TraceEvent match = null;
        for (TraceEvent event : events) {
            if (event.type() == TraceEventType.ASSERTION_FAILED && event.status() == TraceStatus.FAILED
                    && operationId.equals(event.attributes().get("metadata.operationId"))) {
                if (match != null) return unknown(Reason.AMBIGUOUS_RETAINED_ASSERTION);
                match = event;
            }
        }
        if (match == null) return unknown(Reason.NO_RETAINED_ASSERTION);
        var attributes = match.attributes();
        Outcome outcome = switch (attributes.getOrDefault("uiEventType", "")) {
            case "ASSERTION_FAILED" -> Outcome.FAILED;
            case "ASSERTION_TIMED_OUT" -> Outcome.TIMED_OUT;
            default -> null;
        };
        Optional<String> operation = text(attributes.get("metadata.assertion"), replacement);
        if (operation.isEmpty() || outcome == null) return unknown(Reason.DIAGNOSTIC_UNAVAILABLE);
        TargetOrigin origin = switch (attributes.getOrDefault("target.metadata.labelProvenance", "")) {
            case "EXPLICIT_USER" -> TargetOrigin.EXPLICIT_USER;
            case "INHERITED_USER" -> TargetOrigin.INHERITED_USER;
            default -> TargetOrigin.UNKNOWN;
        };
        Optional<String> label = origin == TargetOrigin.UNKNOWN ? Optional.empty()
                : text(attributes.get("target.label"), replacement);
        if (label.isEmpty()) origin = TargetOrigin.UNKNOWN;
        return new SensorFailure(Reason.MATCHED_ASSERTION, new AssertionDetails(operation.orElseThrow(),
                outcome, label, origin, elapsed(attributes.get("metadata.durationMs"))),
                configuredLimit(attributes.get("metadata.configuredTimeout"), replacement),
                resolveSteps(match, stepEvidence, events, replacement));
    }

    private static StepEvidence.Resolved resolveSteps(TraceEvent match, java.util.Map<TraceEvent, StepEvidence> evidence,
                                                     List<TraceEvent> events, String replacement) {
        try {
            StepEvidence proof = evidence.get(match);
            return proof == null ? new StepEvidence.Resolved(List.of(), false) : proof.resolve(events, replacement);
        } catch (RuntimeException | LinkageError | AssertionError diagnosticFailure) {
            // Step collection is independent of the already-confirmed assertion link.
            return new StepEvidence.Resolved(List.of(), false);
        }
    }

    private static Optional<Duration> configuredLimit(String value, String replacement) {
        if (value == null || value.equals(replacement) || value.length() > 128) return Optional.empty();
        try {
            Duration limit = Duration.parse(value);
            return limit.isNegative() || limit.isZero() ? Optional.empty() : Optional.of(limit);
        } catch (java.time.format.DateTimeParseException | ArithmeticException ignored) {
            return Optional.empty();
        }
    }

    private static Optional<String> text(String value, String replacement) {
        if (value == null || value.isBlank() || value.equals(replacement) || value.equals("[REDACTION_FAILED]")
                || value.equals("***")) return Optional.empty();
        // Redaction has already happened; never truncate before the policy sees the complete value.
        return Optional.of(value.length() <= 512 ? value : value.substring(0, 512));
    }

    private static Optional<Duration> elapsed(String value) {
        if (value == null || value.length() > 19) return Optional.empty();
        try {
            long millis = Long.parseLong(value);
            return millis >= 0 ? Optional.of(Duration.ofMillis(millis)) : Optional.empty();
        } catch (NumberFormatException ignored) { return Optional.empty(); }
    }
}
