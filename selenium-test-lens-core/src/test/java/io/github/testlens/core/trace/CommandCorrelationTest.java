package io.github.testlens.core.trace;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.command.CommandCategory;
import io.github.testlens.core.trace.command.CommandContext;
import io.github.testlens.core.trace.command.CommandDescription;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandOrigin;
import io.github.testlens.core.trace.command.CommandOutcome;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** How semantic events delimit the scopes of the command history. */
class CommandCorrelationTest {
    private final UiTestLensSession session = UiTestLensSession.start("correlation", RetryOutcomePolicy.REPORT_ONLY, 0,
            RedactionPolicy.defaults(), TraceRetentionOptions.defaults(), CommandHistoryOptions.defaults());

    @Test
    void theLoginOfAnAuthStageIsTheTestsOwnWorkAndARestoreIsNot() {
        stage("LOGIN", TraceStatus.STARTED, "AUTH_STATE_STAGE_STARTED");
        command("sendKeysToElement");
        stage("LOGIN", TraceStatus.PASSED, "AUTH_STATE_STAGE_PASSED");
        stage("RESTORE", TraceStatus.STARTED, "AUTH_STATE_STAGE_STARTED");
        try (CommandContext.Mark ignored = CommandContext.operation("auth state")) {
            command("addCookie");
        }
        stage("RESTORE", TraceStatus.FAILED, "AUTH_STATE_STAGE_FAILED");
        command("getTitle");

        List<CommandEntry> entries = session.commandHistory().entries();
        assertEquals(List.of(CommandOrigin.TEST, CommandOrigin.LENS_OPERATION, CommandOrigin.TEST),
                entries.stream().map(CommandEntry::origin).toList());
        assertEquals(List.of("LOGIN-id", "RESTORE-id", ""), entries.stream().map(CommandEntry::scopeId).toList());
        assertEquals(TraceStatus.FAILED, session.commandHistory().scopes().get(1).status());
    }

    @Test
    void browserEventsStayOutsideStepsAndAreNotCommands() {
        event("step", TraceStatus.STARTED, "STEP_STARTED", Map.of());
        event("", TraceStatus.INFO, "NETWORK_REQUEST_RECORDED",
                Map.of("metadata.method", "GET", "metadata.url", "https://example.test/a"));
        event("", TraceStatus.FAILED, "NETWORK_FAILURE_RECORDED",
                Map.of("metadata.method", "GET", "metadata.url", "https://example.test/b"));
        event("step", TraceStatus.PASSED, "STEP_PASSED", Map.of());

        List<CommandEntry> entries = session.commandHistory().entries();
        assertEquals(List.of("network.beforeRequestSent", "network.fetchError"),
                entries.stream().map(CommandEntry::name).toList());
        assertTrue(entries.stream().allMatch(entry -> entry.event() && entry.scopeId().isEmpty()));
        assertNull(entries.get(0).duration());
        assertEquals(2, session.commandHistory().timing().events());
        assertEquals(0, session.commandHistory().timing().commands());
    }

    @Test
    void anObservedNativeCallBelongsToTheTestAndALocatorActionToLens() {
        event("native", TraceStatus.STARTED, "ACTION", Map.of("action", "selenium.click"));
        command("clickElement");
        event("native", TraceStatus.PASSED, "ACTION", Map.of("action", "selenium.click"));
        event("locator", TraceStatus.STARTED, "LOCATOR_ACTION_STARTED", Map.of("action", "click"));
        command("clickElement");
        // A retry inside the operation carries the same id and neither reopens nor ends it.
        event("locator", TraceStatus.STARTED, "RETRY", Map.of("action", "click"));
        command("clickElement");
        event("locator", TraceStatus.PASSED, "LOCATOR_ACTION_PASSED", Map.of("action", "click"));

        List<CommandEntry> entries = session.commandHistory().entries();
        assertEquals(List.of(CommandOrigin.TEST, CommandOrigin.LENS_OPERATION, CommandOrigin.LENS_OPERATION),
                entries.stream().map(CommandEntry::origin).toList());
        assertEquals(List.of("native", "locator", "locator"), entries.stream().map(CommandEntry::scopeId).toList());
        assertEquals(2, session.commandHistory().scopes().size());
    }

    private void stage(String stage, TraceStatus status, String type) {
        event(stage + "-id", status, type, Map.of("metadata.stage", stage));
    }

    private void event(String operationId, TraceStatus status, String type, Map<String, String> attributes) {
        TraceEvent.Builder event = TraceEvent.builder(TraceEventType.CUSTOM, status, type).attributes(attributes)
                .attribute("uiEventType", type);
        if (!operationId.isEmpty()) event.attribute("metadata.operationId", operationId);
        session.addLogEvent(event.duration(Duration.ZERO).build());
    }

    private void command(String name) {
        var timeline = session.commandTimeline();
        var pending = timeline.begin(new CommandDescription(name, CommandCategory.OTHER, "", ""));
        timeline.finish(pending, System.nanoTime(), CommandOutcome.SUCCEEDED, "", "");
    }
}
