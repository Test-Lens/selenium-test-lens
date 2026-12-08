package io.github.testlens.core.trace;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Passive, immutable observations of one sensor session's retained trace. Counts refer to events,
 * not logical operations or test coverage. Missing events never prove that code did not execute.
 * No labels, values, messages, selectors, exception text or sensor identity are copied into this report.
 *
 * @since 0.7.0
 */
public final class SensorDiagnostics {
    /**
     * Categories recognized from existing trace producers; other events remain unclassified.
     * @since 0.7.0
     */
    public enum Kind {
        STEPS, LOCATOR_OPERATIONS, NATIVE_OPERATIONS, ASSERTIONS,
        TECHNICAL_OBSERVATIONS, ASSERTION_POLLING, RECOVERY_RETRIES
    }

    /**
     * Observation of retained evidence, never a judgment about unseen test code.
     * @since 0.7.0
     */
    public enum Observation { CONFIRMED, UNKNOWN }

    /**
     * Recorder information at the snapshot boundary. NO_RECORDED_LOSS does not mean full test coverage.
     * @since 0.7.0
     */
    public enum TraceAvailability { IN_PROGRESS, NO_RECORDED_LOSS, INCOMPLETE, SUMMARY_ONLY, UNKNOWN }

    /**
     * Counts within one category. Naming is assessed only from the step name or a recorded target.label.
     * Missing means an explicitly empty field; unknown includes absent or wholly redacted fields.
     * A recorded nonempty label does not prove its semantic quality. Statuses describe events, not the test.
     * Timing is recorded only for positive event durations or explicit nonnegative durationMs/elapsedMs.
     *
     * @since 0.7.0
     */
    public record Evidence(int recordedEvents, int namedEvents, int missingNameEvents, int unknownNameEvents,
                           int eventsWithTiming, Map<TraceStatus, Integer> recordedStatuses) {
        public Evidence {
            recordedStatuses = Map.copyOf(recordedStatuses);
            if (recordedEvents < 0 || namedEvents < 0 || missingNameEvents < 0 || unknownNameEvents < 0
                    || (long) namedEvents + missingNameEvents + unknownNameEvents != recordedEvents
                    || eventsWithTiming < 0 || eventsWithTiming > recordedEvents
                    || recordedStatuses.values().stream().anyMatch(count -> count < 0)
                    || recordedStatuses.values().stream().mapToLong(Integer::longValue).sum() != recordedEvents) {
                throw new IllegalArgumentException("Inconsistent sensor evidence counts");
            }
        }

        /** Zero means unknown execution, not proof that the test did nothing. */
        public Observation presence() { return recordedEvents > 0 ? Observation.CONFIRMED : Observation.UNKNOWN; }
    }

    private final String sessionId;
    private final TraceStatus sessionStatus;
    private final TraceAvailability traceAvailability;
    private final int retainedEventCount;
    private final int otherRetainedEventCount;
    private final Map<Kind, Evidence> evidence;

    private SensorDiagnostics(TraceMetadata metadata, List<TraceEvent> events, String redactionReplacement) {
        sessionId = metadata.sessionId();
        sessionStatus = metadata.status();
        traceAvailability = availability(metadata);
        retainedEventCount = events.size();
        EnumMap<Kind, Counts> counts = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) counts.put(kind, new Counts());
        int other = 0;
        for (TraceEvent event : events) {
            Kind kind = kind(event);
            if (kind == null) { other++; continue; }
            Counts count = counts.get(kind);
            count.events++;
            count.statuses.merge(event.status(), 1, Integer::sum);
            String label = kind == Kind.STEPS
                    ? event.attributes().getOrDefault("step", event.name()) : event.attributes().get("target.label");
            if (label == null || label.equals(redactionReplacement) || label.equals("[REDACTION_FAILED]")
                    || label.equals("***")) count.unknown++;
            else if (label.isBlank()) count.missing++;
            else count.named++;
            if (!event.duration().isZero() || nonnegative(event.attributes().get("metadata.durationMs"))
                    || nonnegative(event.attributes().get("metadata.elapsedMs"))) count.timing++;
        }
        otherRetainedEventCount = other;
        EnumMap<Kind, Evidence> result = new EnumMap<>(Kind.class);
        counts.forEach((kind, count) -> result.put(kind, new Evidence(count.events, count.named, count.missing,
                count.unknown, count.timing, count.statuses)));
        evidence = Map.copyOf(result);
    }

    static SensorDiagnostics analyze(TraceMetadata metadata, List<TraceEvent> events, String redactionReplacement) {
        return new SensorDiagnostics(metadata, events, redactionReplacement);
    }

    /** Generated session identity, not the caller's stable sensor identity. */
    public String sessionId() { return sessionId; }
    /** Only the session lifecycle supplies this status; failed events do not override it. */
    public TraceStatus sessionStatus() { return sessionStatus; }
    public TraceAvailability traceAvailability() { return traceAvailability; }
    public int retainedEventCount() { return retainedEventCount; }
    public int otherRetainedEventCount() { return otherRetainedEventCount; }
    public Map<Kind, Evidence> evidence() { return evidence; }
    public Evidence evidence(Kind kind) { return evidence.get(java.util.Objects.requireNonNull(kind, "kind")); }

    @Override public String toString() {
        return "SensorDiagnostics{sessionId=" + sessionId + ", sessionStatus=" + sessionStatus
                + ", traceAvailability=" + traceAvailability + ", retainedEventCount=" + retainedEventCount
                + ", otherRetainedEventCount=" + otherRetainedEventCount + ", evidence=" + evidence + '}';
    }

    private static Kind kind(TraceEvent event) {
        return switch (event.type()) {
            case STEP_STARTED, STEP_PASSED, STEP_FAILED -> Kind.STEPS;
            case ACTION_STARTED, ACTION_PASSED, ACTION_FAILED -> Kind.LOCATOR_OPERATIONS;
            case LOCATOR_ACTION -> "ACTION".equals(event.attributes().get("logEventType"))
                    && event.attributes().getOrDefault("action", "").startsWith("selenium.")
                    ? Kind.NATIVE_OPERATIONS : null;
            case ASSERTION_STARTED, ASSERTION_PASSED, ASSERTION_FAILED ->
                    "ASSERTION_RETRY".equals(event.attributes().get("logEventType"))
                            || "poll".equals(event.attributes().get("metadata.retryKind"))
                            ? Kind.ASSERTION_POLLING : Kind.ASSERTIONS;
            case BUSINESS_ASSERTION_STARTED, BUSINESS_ASSERTION_PASSED, BUSINESS_ASSERTION_FAILED -> Kind.ASSERTIONS;
            case NETWORK_EVENT -> "NETWORK_ASSERTION_PASSED".equals(event.attributes().get("logEventType"))
                    || "NETWORK_ASSERTION_FAILED".equals(event.attributes().get("logEventType")) ? Kind.ASSERTIONS : null;
            case LOCATOR_RESOLVE, ACTIONABILITY_CHECK -> Kind.TECHNICAL_OBSERVATIONS;
            case RETRY -> Kind.RECOVERY_RETRIES;
            default -> null;
        };
    }

    private static TraceAvailability availability(TraceMetadata metadata) {
        if (metadata.status() == TraceStatus.STARTED) return TraceAvailability.IN_PROGRESS;
        Map<String, String> labels = metadata.labels();
        String prefix = "testlens.retention.";
        if (metadata.status() == TraceStatus.PASSED && "SUMMARY_ONLY".equals(labels.get(prefix + "passedSessionRetention"))) {
            return TraceAvailability.SUMMARY_ONLY;
        }
        if ("false".equals(labels.get(prefix + "complete")) || !labels.getOrDefault(prefix + "issues", "").isBlank()) {
            return TraceAvailability.INCOMPLETE;
        }
        if ("1".equals(labels.get(prefix + "schemaVersion")) && "true".equals(labels.get(prefix + "complete"))
                && !labels.getOrDefault(prefix + "snapshotClosedAt", "").isBlank()) {
            return TraceAvailability.NO_RECORDED_LOSS;
        }
        return TraceAvailability.UNKNOWN;
    }

    private static boolean nonnegative(String value) {
        if (value == null || value.length() > 19) return false;
        try { return Long.parseLong(value) >= 0; }
        catch (NumberFormatException ignored) { return false; }
    }

    private static final class Counts {
        int events, named, missing, unknown, timing;
        final EnumMap<TraceStatus, Integer> statuses = new EnumMap<>(TraceStatus.class);
    }
}
