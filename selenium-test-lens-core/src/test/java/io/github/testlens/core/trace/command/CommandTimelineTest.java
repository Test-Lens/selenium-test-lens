package io.github.testlens.core.trace.command;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.trace.TraceStatus;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandTimelineTest {
    @Test
    void attributesCommandsToTheInnermostScopeOfTheSameThread() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        run(timeline, "before");
        timeline.openScope("step", CommandScopeKind.STEP, "Pay", false);
        run(timeline, "inStep");
        timeline.openScope("op", CommandScopeKind.OPERATION, "locator.click", true);
        run(timeline, "inOperation");
        timeline.closeScope("op", TraceStatus.PASSED);
        run(timeline, "inStepAgain");
        timeline.closeScope("step", TraceStatus.PASSED);
        run(timeline, "after");

        CommandHistory history = timeline.history();
        assertEquals(List.of("", "step", "op", "step", ""),
                history.entries().stream().map(CommandEntry::scopeId).toList());
        assertEquals(List.of(CommandOrigin.TEST, CommandOrigin.TEST, CommandOrigin.LENS_OPERATION, CommandOrigin.TEST,
                CommandOrigin.TEST), history.entries().stream().map(CommandEntry::origin).toList());
        assertEquals("step", history.scopes().get(1).parentId());
        assertEquals(2, history.scopes().get(0).commands());
        assertEquals(1, history.scopes().get(1).commands());
        assertEquals(5, history.timing().commands());
    }

    @Test
    void commandsOfAnotherThreadAreNotAttributedByTime() throws Exception {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        timeline.openScope("step", CommandScopeKind.STEP, "Pay", false);
        Thread other = new Thread(() -> run(timeline, "background"));
        other.start();
        other.join();
        timeline.closeScope("step", TraceStatus.PASSED);
        assertEquals("", timeline.history().entries().get(0).scopeId());
        assertEquals(0, timeline.history().scopes().get(0).commands());
    }

    @Test
    void aScopeClosedByAnotherThreadCollectsNothingLater() throws Exception {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        timeline.openScope("step", CommandScopeKind.STEP, "Pay", false);
        Thread other = new Thread(() -> timeline.closeScope("step", TraceStatus.PASSED));
        other.start();
        other.join();
        run(timeline, "after");
        assertEquals("", timeline.history().entries().get(0).scopeId());
    }

    @Test
    void theTimeOfAScopeEndsWhereItsWorkEnded() throws Exception {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        timeline.openScope("wait", CommandScopeKind.OPERATION, "locator.waitUntilVisible", true);
        Thread.sleep(60);
        timeline.closeScope("wait", TraceStatus.FAILED, Duration.ofMillis(50));
        Duration measured = timeline.history().scopes().get(0).duration();
        assertTrue(measured.toMillis() >= 5 && measured.toMillis() < 60, measured.toString());
        timeline.openScope("short", CommandScopeKind.OPERATION, "x", true);
        timeline.closeScope("short", TraceStatus.PASSED, Duration.ofHours(1));
        assertEquals(Duration.ZERO, timeline.history().scopes().get(1).duration(), "never negative");
    }

    @Test
    void anUnreportedInnerScopeEndsWithItsParentAndCollectsNothingLater() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        timeline.openScope("step", CommandScopeKind.STEP, "Pay", false);
        timeline.openScope("lost", CommandScopeKind.OPERATION, "locator.click", true);
        timeline.closeScope("step", TraceStatus.FAILED);
        run(timeline, "after");
        CommandHistory history = timeline.history();
        assertEquals("", history.entries().get(0).scopeId());
        assertEquals(CommandOrigin.TEST, history.entries().get(0).origin());
        assertEquals(TraceStatus.STARTED, history.scopes().get(1).status());
        assertEquals(TraceStatus.FAILED, history.scopes().get(0).status());
    }

    @Test
    void diagnosticCommandsAreSeparatedFromTheTest() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        try (CommandContext.Mark hud = CommandContext.diagnostic("hud")) {
            run(timeline, "executeScript");
            try (CommandContext.Mark nested = CommandContext.operation("screenshot")) {
                run(timeline, "screenshot");
            }
        }
        try (CommandContext.Mark operation = CommandContext.operation("auth state")) {
            run(timeline, "getCookies");
        }
        run(timeline, "getTitle");
        assertEquals(List.of(CommandOrigin.LENS_DIAGNOSTIC, CommandOrigin.LENS_DIAGNOSTIC,
                        CommandOrigin.LENS_OPERATION, CommandOrigin.TEST),
                timeline.history().entries().stream().map(CommandEntry::origin).toList());
        assertEquals("hud", timeline.history().entries().get(1).via());
        assertEquals(2, timeline.history().timing().lensDiagnosticCommands());
    }

    @Test
    void aLookupWithWithheldLocatorsKeepsTheEnclosingOriginAndCoversInnerMarks() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        assertFalse(CommandContext.locatorsWithheld());
        try (CommandContext.Mark lookup = CommandContext.withheldLocators("visual mask")) {
            assertTrue(CommandContext.locatorsWithheld());
            run(timeline, "findElements");
            try (CommandContext.Mark inner = CommandContext.diagnostic("overlay")) {
                assertTrue(CommandContext.locatorsWithheld(), "a mark opened inside belongs to the same lookup");
            }
            try (CommandContext.Mark inner = CommandContext.operation("locator")) {
                assertTrue(CommandContext.locatorsWithheld());
            }
        }
        assertFalse(CommandContext.locatorsWithheld());
        try (CommandContext.Mark screenshot = CommandContext.operation("screenshot")) {
            try (CommandContext.Mark lookup = CommandContext.withheldLocators("visual mask")) {
                run(timeline, "findElements");
            }
            assertFalse(CommandContext.locatorsWithheld(), "the enclosing mark is back unchanged");
        }
        List<CommandEntry> entries = timeline.history().entries();
        assertEquals(CommandOrigin.LENS_DIAGNOSTIC, entries.get(0).origin());
        assertEquals("visual mask", entries.get(0).via());
        assertEquals(CommandOrigin.LENS_OPERATION, entries.get(1).origin());
        assertEquals("screenshot", entries.get(1).via());
    }

    @Test
    void evictionDropsTheOldestEntriesAndKeepsTheTotals() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.builder().maxEntries(3).build());
        for (int i = 0; i < 10; i++) run(timeline, "command" + i);
        CommandHistory history = timeline.history();
        assertEquals(List.of(8L, 9L, 10L), history.entries().stream().map(CommandEntry::sequence).toList());
        assertEquals(7, history.loss().evictedByCount());
        assertEquals(7, history.loss().lostEntries());
        assertEquals(List.of("COUNT_EVICTION"), history.loss().issues());
        assertEquals(10, history.timing().commands());
    }

    @Test
    void theByteLimitIsReportedSeparately() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.builder().maxBytes(1_000).build());
        for (int i = 0; i < 20; i++) run(timeline, "command" + i);
        CommandLoss loss = timeline.history().loss();
        assertEquals(0, loss.evictedByCount());
        assertTrue(loss.evictedByBytes() > 0);
        assertEquals(20 - timeline.history().entries().size(), loss.evictedByBytes());
    }

    @Test
    void aPassedSessionKeepsItsHistoryUnlessSummaryOnlyWasRequested() {
        CommandTimeline kept = timeline(CommandHistoryOptions.defaults());
        run(kept, "getTitle");
        kept.close(TraceStatus.PASSED);
        assertEquals(1, kept.history().entries().size());
        assertTrue(kept.history().loss().none());

        CommandHistoryOptions summary = CommandHistoryOptions.builder()
                .passedSessionRetention(PassedTraceRetention.SUMMARY_ONLY).build();
        CommandTimeline passed = timeline(summary);
        run(passed, "getTitle");
        passed.close(TraceStatus.PASSED);
        assertEquals(0, passed.history().entries().size());
        assertEquals(1, passed.history().loss().discardedByPolicy());
        assertEquals(1, passed.history().timing().commands());

        CommandTimeline failed = timeline(summary);
        run(failed, "getTitle");
        failed.close(TraceStatus.FAILED);
        assertEquals(1, failed.history().entries().size());
    }

    @Test
    void commandsAfterTheEndAreCountedAndUnfinishedOnesAreNotGivenAResult() {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        CommandTimeline.Pending pending = timeline.begin(command("get"));
        timeline.close(TraceStatus.FAILED);
        timeline.finish(pending, System.nanoTime(), CommandOutcome.SUCCEEDED, "", "");
        assertNull(timeline.begin(command("late")));
        CommandHistory history = timeline.history();
        assertEquals(CommandOutcome.UNFINISHED, history.entries().get(0).outcome());
        assertNull(history.entries().get(0).duration());
        assertEquals(1, history.loss().afterClose());
        assertEquals(List.of("AFTER_SESSION_CLOSE"), history.loss().issues());
    }

    @Test
    void browserEventsAreOrderedByTheTimeOfTheBrowserWithTheClockDifferenceRemoved() {
        Instant start = Instant.now();
        CommandTimeline timeline = new CommandTimeline(start, null, CommandHistoryOptions.defaults());
        // The clock of the browser is an hour behind, and the events arrive in the opposite order.
        Instant browser = start.minusSeconds(3600);
        timeline.event("network.responseCompleted", "", "", browser.plusMillis(900), false);
        timeline.event("network.beforeRequestSent", "", "", browser.plusMillis(400), false);
        List<CommandEntry> entries = timeline.history().entries();
        assertEquals(List.of("network.beforeRequestSent", "network.responseCompleted"),
                entries.stream().map(CommandEntry::name).toList());
        assertTrue(entries.stream().allMatch(entry -> !entry.offset().isNegative()));
    }

    @Test
    void theCloseActionRunsOnceAndAtOnceWhenTheSessionHasEnded() {
        CommandTimeline timeline = new CommandTimeline(Instant.now(), null, CommandHistoryOptions.defaults());
        java.util.concurrent.atomic.AtomicInteger runs = new java.util.concurrent.atomic.AtomicInteger();
        timeline.onClose(runs::incrementAndGet);
        timeline.close(TraceStatus.PASSED);
        timeline.close(TraceStatus.PASSED);
        assertEquals(1, runs.get());
        timeline.onClose(runs::incrementAndGet);
        assertEquals(2, runs.get());
    }

    @Test
    void everyTextIsRedactedBeforeItIsStored() {
        RedactionPolicy policy = RedactionPolicy.builder().secret("canary-secret").build();
        CommandTimeline timeline = new CommandTimeline(Instant.now(), policy, CommandHistoryOptions.defaults());
        timeline.openScope("s", CommandScopeKind.STEP, "Log in canary-secret", false);
        timeline.finish(timeline.begin(new CommandDescription("get", CommandCategory.NAVIGATION, "canary-secret",
                "x".repeat(505) + "canary-secret")), System.nanoTime(), CommandOutcome.FAILED, "canary-secret", "canary-secret");
        timeline.event("network.beforeRequestSent", "GET canary-secret", "canary-secret", Instant.now(), false);
        String stored = timeline.history().toString();
        assertFalse(stored.contains("canary"), stored);
    }

    @Test
    void phasesMeasuredElsewhereKeepTheirPlaceAndSharedFixturesAreNotAddedToTheTest() {
        Instant start = Instant.now();
        CommandTimeline timeline = new CommandTimeline(start, null, CommandHistoryOptions.defaults());
        timeline.addPhase(TestPhase.SETUP, "Create browser", start.minusMillis(500), start, TraceStatus.PASSED, false);
        timeline.addPhase(TestPhase.SETUP, "beforeAll", start.minusSeconds(9), start.minusSeconds(5), TraceStatus.PASSED, true);
        CommandHistory history = timeline.history();
        assertEquals(Duration.ofMillis(500), history.timing().setup());
        assertEquals(Duration.ofMillis(-500), history.scopes().get(0).offset());
        assertTrue(history.scopes().get(1).shared());
    }

    @Test
    void parallelProducersLoseAndDuplicateNothing() throws Exception {
        CommandTimeline timeline = timeline(CommandHistoryOptions.defaults());
        int threads = 8;
        int perThread = 500;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Future<?>> running = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                String scope = "step" + t;
                running.add(pool.submit(() -> {
                    start.await();
                    timeline.openScope(scope, CommandScopeKind.STEP, scope, false);
                    for (int i = 0; i < perThread; i++) run(timeline, scope);
                    timeline.closeScope(scope, TraceStatus.PASSED);
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : running) future.get();
        } finally {
            pool.shutdownNow();
        }
        CommandHistory history = timeline.history();
        assertEquals(threads * perThread, history.entries().size());
        assertEquals(threads * perThread, history.entries().stream().map(CommandEntry::sequence).distinct().count());
        assertTrue(history.entries().stream().allMatch(entry -> entry.name().equals(entry.scopeId())));
        assertEquals(java.util.Set.of((long) perThread),
                history.scopes().stream().map(CommandScope::commands).collect(Collectors.toSet()));
    }

    private static CommandTimeline timeline(CommandHistoryOptions options) {
        return new CommandTimeline(Instant.now(), RedactionPolicy.defaults(), options);
    }

    private static CommandDescription command(String name) {
        return new CommandDescription(name, CommandCategory.READ, "", "");
    }

    private static void run(CommandTimeline timeline, String name) {
        timeline.finish(timeline.begin(command(name)), System.nanoTime(), CommandOutcome.SUCCEEDED, "", "string");
    }
}
