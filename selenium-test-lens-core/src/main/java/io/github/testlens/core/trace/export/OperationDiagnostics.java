package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.export.StepTimelineModel.Row;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * What one operation tried, on which element, what it expected and what it observed. Values come from the
 * operation's recorded events first and from the failure details carried by its exception second, so the
 * diagnostics survive when a wrapping exception or an unobserved caller hides the operation row. A value that was
 * not recorded stays empty; nothing is inferred.
 */
final class OperationDiagnostics {
    /** One recorded state change of a wait. */
    record StateChange(long elapsedMs, String state, String matched) {}

    final String action;
    final String locator;
    final String expected;
    final String outcome;
    final String lastState;
    final String matched;
    final String firstMatchVisible;
    final String firstMatchEnabled;
    final String polls;
    final String authStage;
    final String authReason;
    final long timeoutMs;
    final long elapsedMs;
    final long omittedStateChanges;
    final List<StateChange> history;

    private OperationDiagnostics(Row row, Map<String, String> details) {
        this.action = first(row == null ? "" : row.apiMethod(), details.get("operation.apiMethod"));
        this.locator = first(row == null ? "" : row.attribute("metadata.locator"), details.get("operation.selector"));
        this.expected = first(attribute(row, "expected"), details.get("operation.expected"));
        this.outcome = first(attribute(row, "waitOutcome"), attribute(row, "failureOutcome"), details.get("operation.outcome"));
        this.lastState = first(attribute(row, "lastState"), details.get("operation.lastState"));
        // One count, in one of two forms: both forms are read from the same source.
        boolean ownCount = !attribute(row, "matchedElements").isEmpty() || !attribute(row, "matchedElementsAtLeast").isEmpty();
        String exact = ownCount ? attribute(row, "matchedElements") : first(details.get("operation.matchedElements"));
        String atLeast = ownCount ? attribute(row, "matchedElementsAtLeast") : first(details.get("operation.matchedElementsAtLeast"));
        this.matched = !exact.isEmpty() ? exact : atLeast.isEmpty() ? "" : "at least " + atLeast;
        this.firstMatchVisible = first(attribute(row, "firstMatchVisible"), details.get("operation.firstMatchVisible"));
        this.firstMatchEnabled = first(attribute(row, "firstMatchEnabled"), details.get("operation.firstMatchEnabled"));
        this.polls = attribute(row, "polls");
        this.authStage = first(details.get("auth.stage"));
        this.authReason = first(details.get("auth.reason"));
        long timeout = parse(first(attribute(row, "timeoutMs"), details.get("operation.timeoutMs")));
        if (timeout < 0 && row != null) {
            String configured = row.attribute("metadata.configuredTimeout");
            if (!configured.isEmpty()) {
                try {
                    timeout = Duration.parse(configured).toMillis();
                } catch (RuntimeException ignored) {
                    timeout = -1L;
                }
            }
        }
        this.timeoutMs = timeout;
        long elapsed = parse(first(attribute(row, "elapsedMs"), details.get("operation.elapsedMs")));
        if (elapsed < 0 && row != null && row.duration != null) elapsed = row.duration.toMillis();
        this.elapsedMs = elapsed;
        this.history = parseHistory(first(attribute(row, "stateHistory"), details.get("operation.stateHistory")));
        this.omittedStateChanges = Math.max(0L, parse(first(attribute(row, "stateHistoryOmitted"),
                details.get("operation.stateHistoryOmitted"))));
    }

    static OperationDiagnostics of(Row row, TraceFailure failure) {
        Map<String, String> details = failure == null ? Map.of() : failure.details();
        if (row != null) {
            TraceFailure own = row.terminal == null ? null : row.terminal.failure();
            if (own != null && !own.details().isEmpty()) details = own.details();
        }
        return new OperationDiagnostics(row, details);
    }

    /**
     * The diagnostics of the operation the report explains, with the failure that ended the session. That failure can
     * belong to a later operation, for example when the test caught the first one. Its operation details complete the
     * row only when they describe that row; the details of another operation are never mixed in.
     */
    static OperationDiagnostics ofFinalFailure(StepTimelineModel model, Row row, TraceFailure failure) {
        if (row == null || failure == null || failure.details().isEmpty() || describes(model, row, failure.details())) {
            return of(row, failure);
        }
        Map<String, String> remaining = new java.util.LinkedHashMap<>(failure.details());
        remaining.keySet().removeIf(key -> key.startsWith("operation."));
        return of(row, new TraceFailure(failure.message(), failure.exceptionType(), "", remaining));
    }

    /** The details carry no execution id, so they are matched to the last failed row with the same call. */
    private static boolean describes(StepTimelineModel model, Row row, Map<String, String> details) {
        Row last = null;
        for (Row candidate : model.rows) {
            if (candidate.failed() && sameCall(candidate, details)) last = candidate;
        }
        return last == row;
    }

    private static boolean sameCall(Row row, Map<String, String> details) {
        String method = first(details.get("operation.apiMethod"));
        if (method.isEmpty() || !method.equals(row.apiMethod())) return false;
        if (!first(details.get("operation.selector")).equals(row.attribute("metadata.locator"))) return false;
        String elapsed = attribute(row, "elapsedMs");
        return elapsed.isEmpty() || elapsed.equals(first(details.get("operation.elapsedMs")));
    }

    /** Whether anything beyond the bare action name was recorded. */
    boolean hasObservation() {
        return !lastState.isEmpty() || !matched.isEmpty() || !history.isEmpty();
    }

    boolean timedOut() {
        return "TIMEOUT".equals(outcome);
    }

    /** {@code element visible} style description of the last observed state, or an empty string. */
    String lastStateText() {
        return lastState.isEmpty() ? "" : describe(lastState);
    }

    static String describe(String state) {
        return switch (state == null ? "" : state) {
            case "NOT_FOUND" -> "Element not found";
            case "PRESENT" -> "Element present";
            case "VISIBLE" -> "Element visible";
            case "NOT_VISIBLE" -> "Element present, not visible";
            case "DISABLED" -> "Element visible, disabled";
            case "DETACHED" -> "Element detached";
            case "STALE" -> "Stale element reference";
            case "CONDITION_SATISFIED" -> "Condition satisfied";
            case "UNKNOWN", "" -> "No observation recorded";
            default -> state;
        };
    }

    static String outcomeText(String outcome) {
        return switch (outcome == null ? "" : outcome) {
            case "TIMEOUT" -> "TIMEOUT";
            case "SATISFIED" -> "SATISFIED";
            case "PAGE_UNHEALTHY" -> "PAGE UNHEALTHY";
            case "" -> "";
            default -> outcome.replace('_', ' ');
        };
    }

    /** {@code 00.420 s} relative to the start of the operation. */
    static String stateOffset(long elapsedMs) {
        long seconds = elapsedMs / 1000L;
        long millis = elapsedMs % 1000L;
        return String.format(java.util.Locale.ROOT, "%02d.%03d s", seconds, millis);
    }

    private static List<StateChange> parseHistory(String encoded) {
        List<StateChange> out = new ArrayList<>();
        if (encoded.isEmpty()) return out;
        for (String part : encoded.split(";")) {
            int equals = part.indexOf('=');
            if (equals <= 0) continue;
            long elapsed = parse(part.substring(0, equals));
            if (elapsed < 0) continue;
            String state = part.substring(equals + 1).trim();
            String matched = "";
            int open = state.indexOf('(');
            if (open > 0 && state.endsWith(")")) {
                matched = state.substring(open + 1, state.length() - 1);
                state = state.substring(0, open);
            }
            out.add(new StateChange(elapsed, state, matched));
        }
        return out;
    }

    private static String attribute(Row row, String key) {
        return row == null ? "" : row.attribute("metadata." + key);
    }

    private static String first(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) return value.trim();
        }
        return "";
    }

    private static long parse(String value) {
        try {
            return Long.parseLong(value == null ? "" : value.trim());
        } catch (NumberFormatException invalid) {
            return -1L;
        }
    }
}
