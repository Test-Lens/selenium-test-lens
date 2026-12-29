package io.github.testlens.selenium.steps;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.InMemoryLogSink;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.logging.export.HtmlLogExporter;
import io.github.testlens.core.logging.export.JsonLogExporter;
import io.github.testlens.core.logging.export.PlainTextLogExporter;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceFailureDetails;
import io.github.testlens.core.trace.TraceLogSink;
import io.github.testlens.core.trace.TraceRetentionOptions;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The exception attached to a failed step obeys the step options, the redaction policy and the trace retention on
 * every route it takes: the log entry, the trace event and the log exports.
 */
class StepFailureLimitsTest {
    private static final String SECRET = "tenant-api-key-4f9d2c7a";
    private static final String MARK = "...";

    @Test
    void everyMessageOfTheFailureIsShortenedToThePreviewLimitIncludingCausesRootCauseAndSuppressed() {
        Recording recording = new Recording(RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
        UiStepOptions options = UiStepOptions.builder().failFast(false).messagePreviewLimit(40).build();

        recording.steps.run("Submit order", options, () -> { throw layered(SECRET); });

        UiTestLensLogEntry entry = recording.failedStep();
        List<Throwable> attached = flatten(entry.throwable());
        assertEquals(5, attached.size(), "top, two causes and two suppressed exceptions are all present");
        for (Throwable throwable : attached) {
            assertTrue(throwable.getMessage().length() <= 40 + MARK.length(), throwable.getMessage());
            assertTrue(throwable.getMessage().endsWith(MARK), "the long message was shortened: " + throwable.getMessage());
            assertEquals(0, throwable.getStackTrace().length, "no frames without includeStackTrace");
        }
        assertTrue(entry.metadata().get("failure").length() <= 40 + MARK.length());

        TraceFailure failure = recording.failedStepEvent().failure();
        assertTrue(failure.message().length() <= 40 + MARK.length(), failure.message());
        assertEquals("", failure.stackTrace());
        assertEquals(List.of("java.lang.IllegalStateException", "java.lang.IllegalArgumentException"),
                failure.causes().stream().map(TraceFailure.Cause::exceptionType).toList(), "the chain keeps its types");
        assertEquals("java.lang.AssertionError", failure.exceptionType());
        for (TraceFailure.Cause cause : failure.causes()) {
            assertTrue(cause.message().length() <= 40 + MARK.length(), "cause: " + cause.message());
        }
        assertTrue(failure.rootCause().orElseThrow().message().length() <= 40 + MARK.length(), "root cause is bounded too");
        for (String value : failure.details().values()) {
            assertTrue(value.length() <= 40 + MARK.length(), "structured detail: " + value);
        }
    }

    @Test
    void stackFramesAreAttachedOnlyWhenTheStepAsksForThemAndStayWithinTheLimit() {
        Recording without = new Recording(RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
        without.steps.run("Without", UiStepOptions.builder().failFast(false).build(), () -> { throw layered(SECRET); });
        for (Throwable throwable : flatten(without.failedStep().throwable())) {
            assertEquals(0, throwable.getStackTrace().length, throwable.toString());
        }
        String exportedWithout = exports(without);
        assertFalse(exportedWithout.contains("StepFailureLimitsTest.java"), "no export shows a frame the step did not ask for");
        assertFalse(exportedWithout.contains("\tat "), exportedWithout);

        Recording with = new Recording(RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
        with.steps.run("With", UiStepOptions.builder().failFast(false).includeStackTrace(true)
                .messagePreviewLimit(300).build(), () -> { throw layered(SECRET); });
        Throwable attached = with.failedStep().throwable();
        assertTrue(attached.getStackTrace().length > 0, "frames travel with includeStackTrace");
        for (Throwable throwable : flatten(attached)) {
            int printed = 0;
            for (StackTraceElement frame : throwable.getStackTrace()) printed += frame.toString().length() + 5;
            assertTrue(printed <= 300, "frames of " + throwable + " take " + printed + " characters");
        }
        assertEquals(StepFailureLimitsTest.class.getName(), attached.getStackTrace()[0].getClassName(),
                "the frames kept are the ones nearest to the failure");
    }

    @Test
    void redactionSeesTheWholeMessageBeforeItIsCutSoNoPartOfASecretSurvivesAtTheBoundary() {
        RedactionPolicy policy = RedactionPolicy.builder().secret(SECRET).build();
        Recording recording = new Recording(policy, TraceRetentionOptions.defaults());
        // The limit ends in the middle of the secret in the top message, in a cause and in a suppressed exception.
        String prefix = "Order rejected for ";
        UiStepOptions options = UiStepOptions.builder().failFast(false).includeStackTrace(true)
                .messagePreviewLimit(prefix.length() + 9).build();
        AssertionError failure = new AssertionError(prefix + SECRET + " by the gateway",
                new IllegalStateException(prefix + SECRET + " at the second hop",
                        new IllegalArgumentException(prefix + SECRET + " at the root")));
        failure.addSuppressed(new IllegalStateException(prefix + SECRET + " while closing"));

        UiStepResult result = recording.steps.run("Pay", options, () -> { throw failure; });

        assertSame(failure, result.failure().cause(), "the caller still gets the exception that was thrown");
        String fragment = SECRET.substring(0, 6);
        UiTestLensLogEntry entry = recording.failedStep();
        for (Throwable throwable : flatten(entry.throwable())) {
            assertFalse(throwable.getMessage().contains(fragment), "attached exception: " + throwable.getMessage());
        }
        assertFalse(entry.metadata().get("failure").contains(fragment), entry.metadata().get("failure"));
        assertFalse(entry.message().contains(fragment));
        TraceEvent event = recording.failedStepEvent();
        assertFalse(event.failure().message().contains(fragment), event.failure().message());
        for (TraceFailure.Cause cause : event.failure().causes()) {
            assertFalse(cause.message().contains(fragment), cause.message());
        }
        event.attributes().forEach((key, value) -> assertFalse(value.contains(fragment), key + "=" + value));
        assertFalse(exports(recording).contains(fragment), "plain text, JSON and HTML log exports");
        assertTrue(entry.throwable().getMessage().startsWith(prefix), "the readable part of the message is kept");
    }

    @Test
    void structuredDiagnosticsOfTheExceptionAreRedactedByKeyAndBoundedAndItsTypeIsKept() {
        RedactionPolicy policy = RedactionPolicy.builder().sensitiveKey("tenant-session").secret(SECRET).build();
        Recording recording = new Recording(policy, TraceRetentionOptions.defaults());
        UiStepOptions options = UiStepOptions.builder().failFast(false).messagePreviewLimit(30).build();

        recording.steps.run("Open account", options, () -> {
            throw new DetailedFailure("Account page did not load", Map.of(
                    "tenant-session", "plain-session-value",
                    "locator.selector", "#account-" + "x".repeat(200),
                    "note", "seen with " + SECRET));
        });

        TraceFailure failure = recording.failedStepEvent().failure();
        assertEquals(DetailedFailure.class.getName(), failure.exceptionType());
        assertFalse(failure.details().get("tenant-session").contains("plain-session-value"));
        assertFalse(failure.details().get("note").contains(SECRET));
        assertTrue(failure.details().get("locator.selector").length() <= 30 + MARK.length());
        assertTrue(failure.details().get("locator.selector").startsWith("#account-"));
    }

    @Test
    void longChainsCyclesAndManySuppressedExceptionsCannotGrowTheAttachedFailureWithoutBound() {
        Recording recording = new Recording(RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
        RuntimeException deepest = new RuntimeException("level 0");
        RuntimeException chain = deepest;
        for (int level = 1; level <= 60; level++) chain = new RuntimeException("level " + level, chain);
        for (int index = 0; index < 50; index++) {
            RuntimeException suppressed = new RuntimeException("suppressed " + index);
            for (int nested = 0; nested < 50; nested++) suppressed.addSuppressed(new RuntimeException("nested " + nested));
            chain.addSuppressed(suppressed);
        }
        RuntimeException first = new RuntimeException("cycle a");
        RuntimeException second = new RuntimeException("cycle b", first);
        first.initCause(second);
        chain.addSuppressed(first);
        RuntimeException thrown = chain;

        recording.steps.run("Deep", UiStepOptions.builder().failFast(false).build(), () -> { throw thrown; });

        List<Throwable> attached = flatten(recording.failedStep().throwable());
        assertTrue(attached.size() <= StepFailureThrowable.MAX_EXCEPTIONS, "copied exceptions: " + attached.size());
        int depth = 0;
        for (Throwable current = recording.failedStep().throwable(); current != null; current = current.getCause()) depth++;
        assertTrue(depth <= StepFailureThrowable.MAX_CAUSE_DEPTH + 1, "cause depth: " + depth);
        assertTrue(recording.failedStep().throwable().getSuppressed().length <= StepFailureThrowable.MAX_SUPPRESSED);
        assertTrue(recording.failedStepEvent().failure().causes().size() <= StepFailureThrowable.MAX_CAUSE_DEPTH);
    }

    @Test
    void failedStepThatStillExceedsTheEventRetentionLimitIsCompactedByTheTraceNotStoredWhole() {
        TraceRetentionOptions retention = TraceRetentionOptions.builder().maxEventBytes(700).build();
        Recording recording = new Recording(RedactionPolicy.defaults(), retention);
        UiStepOptions options = UiStepOptions.builder().failFast(false).includeStackTrace(true)
                .messagePreviewLimit(5_000).build();

        recording.steps.run("Big", options, () -> { throw layered(SECRET); });

        TraceEvent event = recording.session.events().stream()
                .filter(candidate -> candidate.type() == TraceEventType.STEP_FAILED).findFirst().orElseThrow();
        assertTrue(event.failure() == null || event.failure().causes().isEmpty(), "the cause chain does not escape compaction");
        assertTrue(event.failure() == null || event.failure().details().isEmpty());
        long stored = (event.failure() == null ? 0 : event.failure().message().length()) + event.message().length();
        assertTrue(stored <= 700, "stored text: " + stored);
        recording.session.finishFailed(new AssertionError("done"));
        Map<String, String> labels = recording.session.metadata().labels();
        assertFalse("0".equals(labels.getOrDefault("testlens.retention.oversizedEvents", "0")),
                "the trace says that an event exceeded the limit: " + labels);
    }

    @Test
    void failFastStepRethrowsTheOriginalExceptionUntouched() {
        Recording recording = new Recording(RedactionPolicy.builder().secret(SECRET).build(), TraceRetentionOptions.defaults());
        AssertionError original = layered(SECRET);

        AssertionError thrown = assertThrows(AssertionError.class, () -> recording.steps.run("Fail fast",
                UiStepOptions.builder().messagePreviewLimit(10).build(), () -> { throw original; }));

        assertSame(original, thrown, "limits apply to what Lens records, never to the exception of the test");
        assertTrue(thrown.getMessage().length() > 10);
        assertTrue(thrown.getStackTrace().length > 0);
        assertEquals(1, thrown.getSuppressed().length);
        assertTrue(recording.failedStep().throwable().getMessage().length() <= 10 + MARK.length());
    }

    @Test
    void passedAndSkippedStepsCarryNoException() {
        Recording recording = new Recording(RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
        recording.steps.run("Fine", UiStepOptions.defaults(), () -> { });
        assertNull(recording.sink.entries().stream()
                .filter(entry -> entry.eventType() == UiTestLensEventType.STEP_PASSED).findFirst().orElseThrow().throwable());
    }

    /** A failure with a long message at every level: top, cause, root cause and two suppressed exceptions. */
    private static AssertionError layered(String token) {
        String filler = " lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor".repeat(4);
        AssertionError top = new AssertionError("Top level failure for " + token + filler,
                new IllegalStateException("Second level failure for " + token + filler,
                        new IllegalArgumentException("Root cause for " + token + filler)));
        top.getCause().getCause().addSuppressed(new IllegalArgumentException("Suppressed below the root " + token + filler));
        top.addSuppressed(new IllegalArgumentException("Suppressed at the top " + token + filler));
        return top;
    }

    private static List<Throwable> flatten(Throwable throwable) {
        List<Throwable> all = new ArrayList<>();
        collect(throwable, all);
        return all;
    }

    private static void collect(Throwable throwable, List<Throwable> all) {
        if (throwable == null || all.stream().anyMatch(seen -> seen == throwable)) return;
        all.add(throwable);
        collect(throwable.getCause(), all);
        for (Throwable suppressed : throwable.getSuppressed()) collect(suppressed, all);
    }

    private static String exports(Recording recording) {
        List<UiTestLensLogEntry> entries = recording.sink.entries();
        return new PlainTextLogExporter().export(entries) + new JsonLogExporter().export(entries)
                + new HtmlLogExporter().export(entries);
    }

    private static final class DetailedFailure extends RuntimeException implements TraceFailureDetails {
        private final Map<String, String> details;
        private DetailedFailure(String message, Map<String, String> details) {
            super(message);
            this.details = details;
        }
        @Override public Map<String, String> traceFailureDetails() { return details; }
    }

    private static final class Recording {
        private final InMemoryLogSink sink = new InMemoryLogSink();
        private final UiTestLensSession session;
        private final UiStepScope steps;

        private Recording(RedactionPolicy policy, TraceRetentionOptions retention) {
            session = UiTestLensSession.start("step failure limits", RetryOutcomePolicy.REPORT_ONLY, 0, policy, retention);
            steps = new UiStepScope(OverlayLogger.from(UiTestLensLogger.builder().redactionPolicy(policy)
                    .sink(sink).sink(new TraceLogSink(session)).build()), null, null);
        }

        private UiTestLensLogEntry failedStep() {
            return sink.entries().stream().filter(entry -> entry.eventType() == UiTestLensEventType.STEP_FAILED)
                    .findFirst().orElseThrow();
        }

        private TraceEvent failedStepEvent() {
            return session.events().stream().filter(event -> event.type() == TraceEventType.STEP_FAILED
                    && event.failure() != null).findFirst().orElseThrow();
        }
    }
}
