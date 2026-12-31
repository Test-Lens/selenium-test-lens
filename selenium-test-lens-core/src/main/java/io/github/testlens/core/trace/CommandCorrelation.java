package io.github.testlens.core.trace;

import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.trace.command.CommandScopeKind;
import io.github.testlens.core.trace.command.CommandTimeline;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

/**
 * Connects the semantic events of Lens with the command history. An operation is a scope from its start event to its
 * terminal event, identified by the operation id both carry; commands sent in between on the same thread belong to it.
 * Events only delimit scopes and never add commands, so nothing is counted twice.
 */
final class CommandCorrelation {
    private static final String OPERATION_ID = "metadata.operationId";

    private CommandCorrelation() { }

    static void apply(CommandTimeline timeline, TraceEvent event) {
        try {
            Map<String, String> attributes = event.attributes();
            String type = attributes.getOrDefault("uiEventType", "");
            if (type.isEmpty()) return;
            if (type.startsWith("NETWORK_") && type.endsWith("_RECORDED")) {
                browserEvent(timeline, event, type);
                return;
            }
            String id = attributes.getOrDefault(OPERATION_ID, "");
            if (id.isEmpty()) return;
            if (event.status() == TraceStatus.STARTED) {
                CommandScopeKind kind = opens(type);
                if (kind == null) return;
                String action = attributes.getOrDefault("action", "");
                // An observed native call is the test's own command; everything else is work Lens does for the test.
                timeline.openScope(id, kind, name(event, kind), kind != CommandScopeKind.STEP
                        && !action.startsWith("selenium.") && !runsTestCode(kind, attributes));
            } else if (closes(type, event.status())) {
                // An event can carry the time at which the operation ended, which is earlier than its report.
                timeline.closeScope(id, event.status(), Duration.between(event.timestamp(), Instant.now()));
            }
        } catch (RuntimeException ignored) {
            // Correlation is diagnostic; the event itself is recorded in any case.
        }
    }

    /** The login and validation stages of Managed Auth State call back into code of the test. */
    private static boolean runsTestCode(CommandScopeKind kind, Map<String, String> attributes) {
        return kind == CommandScopeKind.STAGE && switch (attributes.getOrDefault("metadata.stage", "")) {
            case "LOGIN", "RELOGIN", "SESSION_VALIDATION", "LOGIN_VALIDATION" -> true;
            default -> false;
        };
    }

    private static CommandScopeKind opens(String type) {
        return switch (type) {
            case "STEP_STARTED" -> CommandScopeKind.STEP;
            case "AUTH_STATE_STAGE_STARTED" -> CommandScopeKind.STAGE;
            // A resolve or an assertion retry inside an operation carries its id as well and must not reopen it.
            case "LOCATOR_ACTION_STARTED", "WAIT", "ASSERTION_STARTED", "ACTION" -> CommandScopeKind.OPERATION;
            default -> null;
        };
    }

    private static boolean closes(String type, TraceStatus status) {
        return switch (type) {
            case "STEP_PASSED", "STEP_FAILED", "AUTH_STATE_STAGE_PASSED", "AUTH_STATE_STAGE_FAILED",
                 "LOCATOR_ACTION_PASSED", "LOCATOR_ACTION_FAILED", "ASSERTION_PASSED", "ASSERTION_FAILED",
                 "ASSERTION_TIMED_OUT" -> true;
            case "WAIT", "ACTION" -> status == TraceStatus.PASSED || status == TraceStatus.FAILED;
            default -> false;
        };
    }

    private static String name(TraceEvent event, CommandScopeKind kind) {
        if (kind == CommandScopeKind.STEP) return event.name();
        Map<String, String> attributes = event.attributes();
        if (kind == CommandScopeKind.STAGE) return attributes.getOrDefault("metadata.stage", event.name());
        String target = attributes.getOrDefault("target.label", "");
        if (target.isEmpty()) target = attributes.getOrDefault("target.selector", "");
        return target.isEmpty() ? event.name() : event.name() + " " + target;
    }

    private static void browserEvent(CommandTimeline timeline, TraceEvent event, String type) {
        Map<String, String> attributes = event.attributes();
        boolean failed = UiTestLensEventType.NETWORK_FAILURE_RECORDED.name().equals(type);
        String name = failed ? "network.fetchError"
                : UiTestLensEventType.NETWORK_REQUEST_RECORDED.name().equals(type) ? "network.beforeRequestSent"
                : "network.responseCompleted";
        String detail = (attributes.getOrDefault("metadata.status", "") + " "
                + attributes.getOrDefault("metadata.resourceType", "")).trim();
        // The log entry is stamped when it is processed, which can be later than the browser observed the event.
        long observed = Long.parseLong(attributes.getOrDefault("metadata.observedAtEpochMs", "0"));
        timeline.event(name, (attributes.getOrDefault("metadata.method", "") + " "
                + attributes.getOrDefault("metadata.url", "")).trim(), detail,
                observed > 0 ? Instant.ofEpochMilli(observed) : null, failed);
    }
}
