package io.github.testlens;

import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandScope;
import io.github.testlens.core.trace.command.CommandScopeKind;
import io.github.testlens.core.trace.export.TraceHtmlExportOptions;
import io.github.testlens.core.trace.export.TraceHtmlExporter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.ImmutableCapabilities;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The report shows native Selenium next to Lens operations and keeps commands out of steps they did not run in. */
class CommandReportTest {
    @TempDir Path output;
    private final CommandCaptureTest.RemoteEnd remote = new CommandCaptureTest.RemoteEnd();
    private final RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());

    @Test
    void nativeActionsAppearInTheStepThatRanThemAndOutsideStepsOtherwise() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        driver.get("https://example.test/");
        lens.step("Pay", () -> {
            driver.findElement(By.id("pay")).click();
            remote.missing = 1;
            assertThrows(NoSuchElementException.class, () -> driver.findElement(By.id("late")));
        });
        driver.getTitle();
        String html = html(lens.finishPassed().session(), TraceHtmlExportOptions.defaults());

        String flow = between(html, "data-flow aria-labelledby", "</section>");
        String step = between(flow, "is-step", "</ol></li>");
        assertTrue(flow.indexOf("Open URL :: ") < flow.indexOf("is-step"), "the navigation ran before the step");
        assertTrue(flow.substring(0, flow.indexOf("is-step")).contains("outside every step"));
        assertTrue(flow.substring(flow.indexOf("is-step")).contains("Click :: "), flow);
        assertTrue(flow.contains("WebDriver 3"), "two lookups and one click");
        assertFalse(step.contains("Open URL"));
        assertFalse(flow.contains("No Test Lens operation was recorded inside this step"));

        String axis = axis(html);
        assertTrue(axis.indexOf("\tget\t") < axis.indexOf("\tclickElement\t"));
        assertTrue(axis.indexOf("\tclickElement\t") < axis.indexOf("\tgetTitle\t"));
        assertTrue(axis.contains("! no such element"));
        assertEquals("", column(axis, "getTitle", 8), "outside every step");
        String scope = column(axis, "clickElement", 8);
        assertTrue(html.contains("\n" + scope + "\tSTEP\tPay\tPay") || html.contains(">" + scope + "\tSTEP\tPay\tPay"), scope);
        assertEquals("WebElement.click", column(axis, "clickElement", 9));
        assertFalse(html.contains("id=\"tl-command-note\""), "nothing was lost");
    }

    @Test
    void aWaitWhoseConditionCallsLensStaysOneWait() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        for (int round = 0; round < 2; round++) {
            int[] polls = {0};
            new WebDriverWait(driver, Duration.ofSeconds(5)).pollingEvery(Duration.ofMillis(2)).until(any -> {
                lens.locator(By.id("busy")).isVisible();
                driver.findElement(By.id("row"));
                return ++polls[0] == 4;
            });
            lens.locator(By.id("next")).isVisible();
            driver.getTitle();
        }
        List<CommandScope> waits = lens.finishPassed().session().commandHistory().scopes().stream()
                .filter(scope -> scope.kind() == CommandScopeKind.WAIT).toList();
        assertEquals(2, waits.size(), waits.toString());
        waits.forEach(wait -> assertEquals(4, wait.commands(), wait.toString()));
    }

    @Test
    void aStepReportedByAnotherToolMakesNoClaimAboutItsCommands() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        lens.session().orElseThrow().addEvent(TraceEvent.builder(TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Foreign").attribute("metadata.operationId", "foreign-1").build());
        driver.getTitle();
        lens.session().orElseThrow().addEvent(TraceEvent.builder(TraceEventType.STEP_PASSED, TraceStatus.PASSED, "Foreign").attribute("metadata.operationId", "foreign-1").build());
        String html = html(lens.finishPassed().session(), TraceHtmlExportOptions.defaults());
        assertTrue(html.contains("Foreign"));
        assertFalse(html.contains("No WebDriver command was sent on its thread either."));
    }

    @Test
    void aStepWithReadsOnlyListsItsCommandsInsteadOfLookingEmpty() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        lens.step("Read", () -> { driver.getTitle(); });
        lens.step("Think", () -> { });
        String html = html(lens.finishPassed().session(), TraceHtmlExportOptions.defaults());
        assertTrue(html.contains("The WebDriver commands sent in it are listed below."));
        assertTrue(html.contains("No WebDriver command was sent on its thread either."));
    }

    @Test
    void theRowLimitOfThePageIsStatedAndTheJsonStaysComplete() throws Exception {
        TestLens lens = start(CommandHistoryOptions.defaults());
        lens.step("Many", () -> { for (int index = 0; index < 40; index++) driver.getTitle(); });
        TestLensFinalizationResult result = lens.finishPassed();
        String html = html(result.session(), TraceHtmlExportOptions.builder().maxCommandRows(10).build());
        assertEquals(10, axis(html).lines().filter(line -> line.contains("\tgetTitle\t")).count());
        assertTrue(html.contains("30 entries in the middle are not in this page"), axis(html));
        assertTrue(html.contains("30 commands are not listed here: omitted by the row limit of this page"));
        String json = Files.readString(result.jsonReport());
        assertEquals(40, json.split("\"name\" ?: ?\"getTitle\"", -1).length - 1);
        assertFalse(between(html, "<summary>Raw JSON</summary>", "</pre>").contains("commandHistory"),
                "the page does not repeat the history");
    }

    @Test
    void everyKindOfLossIsReported() {
        TestLens evicted = start(CommandHistoryOptions.builder().maxEntries(3).build());
        for (int index = 0; index < 5; index++) driver.getTitle();
        assertTrue(html(evicted.finishPassed().session(), TraceHtmlExportOptions.defaults())
                .contains("2 oldest entries were dropped at the limit of 3 entries."));

        TestLens summary = start(CommandHistoryOptions.builder()
                .passedSessionRetention(PassedTraceRetention.SUMMARY_ONLY).build());
        summary.step("Read", () -> { driver.getTitle(); });
        String discarded = html(summary.finishPassed().session(), TraceHtmlExportOptions.defaults());
        assertTrue(discarded.contains("1 entries were discarded because passed sessions keep a summary only."));
        assertTrue(discarded.contains("WebDriver 1"), "totals survive the retention");

        TestLens facade = start(CommandHistoryOptions.builder().captureMode(CommandCaptureMode.FACADE).build());
        assertTrue(html(facade.finishPassed().session(), TraceHtmlExportOptions.defaults())
                .contains("Only calls made through the driver returned by observeDriver()"));

        TestLens off = start(CommandHistoryOptions.builder().captureMode(CommandCaptureMode.OFF).build());
        driver.getTitle();
        String none = html(off.finishPassed().session(), TraceHtmlExportOptions.defaults());
        assertFalse(none.contains("id=\"tl-commands\""));
    }

    @Test
    void actionsLeftOutOfTheFlowAreCountedThereAndTheLastOneIsShown() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        for (int index = 1; index <= 9; index++) driver.get("https://example.test/" + index);
        String html = html(lens.finishPassed().session(), TraceHtmlExportOptions.builder().maxCommandRows(4).build());
        assertTrue(html.contains("5 native Selenium actions or waits are not shown in the test flow"), html);
        assertTrue(html.contains("id=\"tl-native-1\"") && html.contains("id=\"tl-native-9\""), "the first and the last are shown");
        assertFalse(html.contains("id=\"tl-native-5\""));
    }

    @Test
    void commandsOfAnotherThreadAreNotDeniedInTheStep() throws Exception {
        TestLens lens = start(CommandHistoryOptions.defaults());
        lens.step("Load", () -> { java.util.concurrent.CompletableFuture.supplyAsync(driver::getTitle).join(); });
        String html = html(lens.finishPassed().session(), TraceHtmlExportOptions.defaults());
        assertTrue(html.contains("No WebDriver command was sent on its thread either."), html);
        assertEquals("", column(axis(html), "getTitle", 8));
    }

    @Test
    void aSeleniumWaitIsOneCollapsedOperationWithItsPolls() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        lens.step("Open", () -> {
            remote.missing = 3;
            new org.openqa.selenium.support.ui.WebDriverWait(driver, java.time.Duration.ofSeconds(5))
                    .pollingEvery(java.time.Duration.ofMillis(1))
                    .until(org.openqa.selenium.support.ui.ExpectedConditions.visibilityOfElementLocated(By.id("late")));
            driver.getTitle();
        });
        UiTestLensSession session = lens.finishPassed().session();
        var history = session.commandHistory();
        var wait = history.scopes().stream().filter(scope -> scope.kind() == CommandScopeKind.WAIT).findFirst().orElseThrow();
        assertEquals(4, wait.polls(), "three misses and the hit");
        assertEquals(3, wait.failedCommands());
        assertEquals("Open", history.scopes().stream().filter(scope -> scope.id().equals(wait.parentId())).findFirst().orElseThrow().name());
        assertTrue(wait.duration() != null && !wait.duration().isNegative());
        assertEquals(1, history.entries().stream().filter(entry -> entry.name().equals("getTitle") && entry.scopeId().equals(wait.parentId())).count(),
                "the command after the wait is not part of it");
        assertTrue(history.entries().stream().filter(entry -> entry.scopeId().equals(wait.id()))
                .allMatch(entry -> entry.caller().contains("aSeleniumWaitIsOneCollapsedOperationWithItsPolls:")));

        String html = html(session, TraceHtmlExportOptions.defaults());
        String node = between(html, "data-kind=\"wait\"", "</li>");
        assertTrue(node.contains("4 polls") && node.contains("FluentWait.until :: "), node);
        assertTrue(node.startsWith("data-kind=\"wait\" data-failed=\"false\""), "misses of a poll are not a failure");
        assertTrue(between(html, "tl-node is-step", ">").contains("data-failed=\"false\""), "the step passed");
    }

    @Test
    void repeatedWaitsOfDifferentPlacesAreSeparateAndSharedPlacesDoNotInventAPollCount() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        waitFor("a");
        waitFor("b");
        for (String id : List.of("c", "d")) waitFor(id);
        var waits = lens.finishPassed().session().commandHistory().scopes().stream()
                .filter(scope -> scope.kind() == CommandScopeKind.WAIT).toList();
        assertEquals(3, waits.size(), "a, b, and the loop, whose waits come from one place");
        assertEquals(List.of(1L, 1L, 0L), waits.stream().map(CommandScope::polls).toList());
    }

    private void waitFor(String id) {
        new org.openqa.selenium.support.ui.WebDriverWait(driver, java.time.Duration.ofSeconds(5))
                .until(current -> current.findElement(By.id(id)));
    }

    @Test
    void theHistoryNamesTheCallTheComponentAndThePageObjectAndCanBeToldNotTo() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        CommandCaptureTest.Page page = new CommandCaptureTest.Page();
        org.openqa.selenium.support.PageFactory.initElements(driver, page);
        page.save.click();
        new org.openqa.selenium.interactions.Actions(driver).moveByOffset(1, 1).perform();
        lens.locator(By.id("lens")).click();
        var entries = lens.finishPassed().session().commandHistory().entries();
        var find = entries.stream().filter(entry -> entry.target().contains("save")).findFirst().orElseThrow();
        assertEquals("PageFactory", find.via());
        assertTrue(find.caller().startsWith("CommandReportTest.theHistoryNames"), find.caller());
        assertEquals("WebElement.click", entries.stream().filter(entry -> entry.name().equals("clickElement")).findFirst().orElseThrow().api());
        assertEquals("Actions.perform", entries.stream().filter(entry -> entry.name().equals("actions")).findFirst().orElseThrow().api());
        assertTrue(entries.stream().filter(entry -> entry.origin() != io.github.testlens.core.trace.command.CommandOrigin.TEST)
                .allMatch(entry -> entry.caller().isEmpty() && entry.api().isEmpty()), "only the test has a place in the test");

        TestLens without = start(CommandHistoryOptions.builder().callSites(false).build());
        driver.getTitle();
        assertTrue(without.finishPassed().session().commandHistory().entries().stream()
                .allMatch(entry -> entry.api().isEmpty() && entry.caller().isEmpty()));
    }

    @Test
    void aDriverProxyOfTheProjectIsNotTakenForTheCaller() {
        org.openqa.selenium.WebDriver wrapped = (org.openqa.selenium.WebDriver) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{org.openqa.selenium.WebDriver.class}, (proxy, method, arguments) -> method.invoke(driver, arguments));
        TestLens lens = start(CommandHistoryOptions.defaults());
        CommandCaptureTest.Page page = new CommandCaptureTest.Page();
        org.openqa.selenium.support.PageFactory.initElements(wrapped, page);
        page.save.click();
        wrapped.getTitle();
        var entries = lens.finishPassed().session().commandHistory().entries();
        assertEquals(List.of("PageFactory", "PageFactory", ""), entries.stream().map(entry -> entry.via()).toList());
        assertEquals("WebDriver.getTitle", entries.get(2).api());
        for (var entry : entries) {
            assertTrue(entry.caller().startsWith("CommandReportTest.aDriverProxyOfTheProjectIsNotTakenForTheCaller:")
                    && !entry.caller().contains(" < "), entry.caller());
        }
    }

    @Test
    void aFailureOfNativeSeleniumNamesTheCommandInsteadOfABoundary() {
        TestLens lens = start(CommandHistoryOptions.defaults());
        remote.missing = 1;
        NoSuchElementException failure = assertThrows(NoSuchElementException.class, () -> driver.findElement(By.id("late")));
        String html = html(lens.finishFailed(failure).session(), TraceHtmlExportOptions.defaults());
        assertTrue(html.contains("The last WebDriver command answered with an error was findElement"), html);
        assertFalse(html.contains("ran outside the Lens observability boundary"));
    }

    @Test
    void aSuiteReportKeepsTheCommandsOfItsSessionsApart() {
        TestLens first = start(CommandHistoryOptions.defaults());
        driver.getTitle();
        UiTestLensSession one = first.finishPassed().session();
        TestLens second = start(CommandHistoryOptions.defaults());
        driver.getTitle();
        UiTestLensSession two = second.finishPassed().session();
        String html = new TraceHtmlExporter().exportSuite(List.of(one, two));
        List<String> ids = java.util.regex.Pattern.compile("id=\"([^\"]*tl-command-data)\"").matcher(html).results()
                .map(match -> match.group(1)).toList();
        assertEquals(2, ids.size());
        assertEquals(2, ids.stream().distinct().count());
    }

    @Test
    void parallelSessionsNeverMixTheirCommands() throws Exception {
        int workers = 8;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        CountDownLatch ready = new CountDownLatch(workers);
        try {
            List<Future<Long>> results = new java.util.ArrayList<>();
            for (int worker = 0; worker < workers; worker++) {
                int commands = 50 + worker;
                results.add(pool.submit(() -> {
                    RemoteWebDriver own = new RemoteWebDriver(new CommandCaptureTest.RemoteEnd(), new ImmutableCapabilities());
                    TestLens lens = TestLens.attach(own, options(CommandHistoryOptions.defaults()));
                    lens.startSession("parallel " + commands);
                    ready.countDown();
                    ready.await();
                    lens.step("Work", () -> { for (int index = 0; index < commands; index++) own.getTitle(); });
                    var history = lens.finishPassed().session().commandHistory();
                    assertTrue(history.entries().stream().noneMatch(entry -> entry.scopeId().isEmpty()));
                    return history.timing().testCommands() - commands;
                }));
            }
            for (Future<Long> result : results) assertEquals(0L, result.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private TestLens start(CommandHistoryOptions history) {
        TestLens lens = TestLens.attach(driver, options(history));
        lens.startSession("commands");
        return lens;
    }

    private TestLensOptions options(CommandHistoryOptions history) {
        return TestLensOptions.builder().outputRoot(output).commandHistory(history)
                .overlayConfig(OverlayConfig.builder().enabled(false).build()).build();
    }

    private static String html(UiTestLensSession session, TraceHtmlExportOptions options) {
        return new TraceHtmlExporter().export(session, options);
    }

    private static String axis(String html) { return between(html, "<pre data-part=\"rows\"", "</pre>"); }

    private static String column(String rows, String command, int index) {
        String[] columns = rows.lines().filter(line -> line.contains("\t" + command + "\t")).findFirst().orElseThrow().split("\t", -1);
        return index < columns.length ? columns[index] : "";
    }

    private static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        assertTrue(from >= 0, "missing: " + start);
        int to = text.indexOf(end, from);
        return text.substring(from, to < 0 ? text.length() : to);
    }
}
