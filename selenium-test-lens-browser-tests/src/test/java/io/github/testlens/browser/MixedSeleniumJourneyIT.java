package io.github.testlens.browser;

import io.github.testlens.ObservabilityMode;
import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensFinalizationResult;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandOrigin;
import io.github.testlens.core.trace.command.CommandScopeKind;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.support.FindBy;
import org.openqa.selenium.support.PageFactory;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * One test that uses classic Selenium, PageFactory, WebDriverWait, Actions, Shadow DOM, scripts and Lens together. The
 * report has to show the whole run, whichever API a part of it used and in whichever observability mode.
 */
class MixedSeleniumJourneyIT {
    private static final Path ROOT = Path.of("target", "mixed-journey").toAbsolutePath().normalize();

    @ParameterizedTest
    @EnumSource(ObservabilityMode.class)
    void theReportShowsTheWholeRunWhicheverApiWasUsed(ObservabilityMode mode) throws Exception {
        BrowserTestHarness.ExecutorCommandMetrics metrics = new BrowserTestHarness.ExecutorCommandMetrics();
        WebDriver driver = BrowserTestHarness.createDriver(metrics);
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder().outputRoot(ROOT.resolve(mode.name()))
                    .observabilityMode(mode)
                    .overlayConfig(OverlayConfig.builder().enabled(mode != ObservabilityMode.FAST).build()).build());
            var session = lens.startSession("mixed journey");
            metrics.reset();
            CommandHistory before = session.commandHistory();
            assertEquals(0, before.entries().stream().filter(entry -> entry.origin() == CommandOrigin.TEST).count());

            driver.get(fixture.url("/form"));
            FormPage page = new FormPage(driver);
            lens.step("Fill in the form", () -> {
                page.signInAs("canary-name");
                lens.locator(By.id("name"), "Name").fill("second canary-name");
            });
            lens.step("Wait for the result", () -> {
                ((JavascriptExecutor) driver).executeScript("window.showLater('late', 500)");
                new WebDriverWait(driver, Duration.ofSeconds(5)).pollingEvery(Duration.ofMillis(100))
                        .until(ExpectedConditions.visibilityOfElementLocated(By.id("late")));
                new Actions(driver).moveToElement(driver.findElement(By.id("late"))).click().perform();
            });
            // Outside every step: nested elements, Shadow DOM and an expected failure.
            WebElement list = driver.findElement(By.id("rows"));
            assertEquals("First", list.findElement(By.className("row")).getText());
            ((JavascriptExecutor) driver).executeScript("""
                    const host = document.createElement('div');
                    host.id = 'host';
                    host.attachShadow({mode: 'open'}).innerHTML = '<b id="inner">Shadow</b>';
                    document.body.append(host);
                    """);
            assertEquals("Shadow", driver.findElement(By.id("host")).getShadowRoot().findElement(By.cssSelector("#inner")).getText());
            assertThrows(NoSuchElementException.class, () -> driver.findElement(By.id("absent")));

            Map<String, Integer> sent = new TreeMap<>();
            metrics.snapshot().forEach((name, value) -> sent.put(name, value.count()));
            CommandHistory history = session.commandHistory();
            Map<String, Integer> recorded = new TreeMap<>();
            history.entries().stream().skip(before.entries().size()).filter(entry -> !entry.event())
                    .forEach(entry -> recorded.merge(entry.name(), 1, Integer::sum));
            assertEquals(sent, recorded, "every command the browser received is recorded once");
            assertOneHierarchy(history);

            TestLensFinalizationResult result = lens.finishPassed();
            CommandHistory finished = result.session().commandHistory();
            assertTrue(finished.loss().none(), finished.loss().toString());
            assertTrue(finished.coverage().complete());
            verifyReport(result.htmlReport(), finished);
        } finally {
            driver.quit();
        }
    }

    private static void assertOneHierarchy(CommandHistory history) {
        Map<String, String> scopes = history.scopes().stream()
                .collect(Collectors.toMap(scope -> scope.id(), scope -> scope.kind() + " " + scope.name()));
        List<CommandEntry> test = history.entries().stream().filter(entry -> entry.origin() == CommandOrigin.TEST).toList();
        CommandEntry typed = test.stream().filter(entry -> entry.name().equals("sendKeysToElement")).findFirst().orElseThrow();
        assertEquals("STEP Fill in the form", scopes.get(typed.scopeId()));
        assertEquals("WebElement.sendKeys", typed.api());
        assertTrue(typed.caller().startsWith("MixedSeleniumJourneyIT.FormPage.signInAs"), typed.caller());
        assertTrue(typed.caller().contains(" < MixedSeleniumJourneyIT.theReportShowsTheWholeRunWhicheverApiWasUsed"), typed.caller());
        assertTrue(test.stream().anyMatch(entry -> entry.via().equals("PageFactory") && entry.name().equals("findElement")));

        var wait = history.scopes().stream().filter(scope -> scope.kind() == CommandScopeKind.WAIT).findFirst().orElseThrow();
        assertEquals("STEP Wait for the result", scopes.get(wait.parentId()));
        assertTrue(wait.polls() >= 2 && wait.failedCommands() == wait.polls() - 1, wait.toString());
        assertTrue(wait.duration().toMillis() >= 200, wait.toString());

        for (String outside : List.of("By.className: row", "#inner", "absent")) {
            String value = outside.substring(outside.lastIndexOf(' ') + 1);
            CommandEntry found = test.stream().filter(entry -> entry.name().startsWith("find") && entry.target().contains(value))
                    .findFirst().orElseThrow(() -> new AssertionError(outside));
            assertEquals("", found.scopeId(), outside + " is not assigned to a step");
        }
        assertTrue(history.entries().stream().filter(entry -> entry.origin() == CommandOrigin.LENS_OPERATION)
                .allMatch(entry -> scopes.get(entry.scopeId()).startsWith("OPERATION ")), "commands of Lens are below their operation");
    }

    /** Opens the report as a reader does and compares what it shows with the recorded history. */
    private static void verifyReport(Path report, CommandHistory history) {
        WebDriver viewer = BrowserTestHarness.createDriver();
        try {
            viewer.get(report.toUri().toString());
            JavascriptExecutor js = (JavascriptExecutor) viewer;
            assertFalse(viewer.getPageSource().contains("canary-name"));
            // Every step and operation states its status, its duration and, when opened, its start.
            assertEquals(List.of(), js.executeScript("""
                    document.querySelectorAll('[data-flow] details').forEach(details => { details.open = true; });
                    return Array.from(document.querySelectorAll('[data-flow] .tl-node:not(.is-group)')).filter(node => {
                      const summary = node.querySelector(':scope > details > summary');
                      return !summary.querySelector('.tl-status') || !summary.querySelector('.tl-time');
                    }).map(node => node.textContent.trim().slice(0, 80));
                    """));
            new WebDriverWait(viewer, Duration.ofSeconds(5)).until(ignored -> (Boolean) js.executeScript("""
                    return Array.from(document.querySelectorAll('[data-flow] [data-command-number]')).every(node => node.children.length > 0);
                    """));
            assertEquals(List.of(), js.executeScript("""
                    return Array.from(document.querySelectorAll('[data-flow] .tl-node:not(.is-group)')).filter(node =>
                      !/Started/.test(node.querySelector(':scope > details > .tl-node-body').textContent))
                      .map(node => node.textContent.trim().slice(0, 80));
                    """), "every step and operation states when it started");
            assertTrue(((String) js.executeScript("return document.querySelector('[data-flow] [data-kind=\"wait\"]').textContent"))
                    .contains("polls"));

            long outside = history.entries().stream().filter(entry -> entry.origin() == CommandOrigin.TEST
                    && entry.scopeId().isEmpty()).count();
            assertTrue(((String) js.executeScript("return document.querySelector('#test-flow, [data-flow]').closest('section').textContent"))
                    .contains(outside + " commands of the test ran outside every step"), "the flow does not hide them");
            // The axis has every command, in the order of the history.
            js.executeScript("""
                    document.querySelector('details.tl-command-axis').open = true;
                    """);
            new WebDriverWait(viewer, Duration.ofSeconds(5)).until(ignored -> (Boolean) js.executeScript(
                    "return document.querySelectorAll('table.tl-command-table tbody tr').length > 0"));
            js.executeScript("""
                    let button;
                    while ((button = document.querySelector('.tl-command-group button[aria-expanded="false"]'))) button.click();
                    """);
            Object shown = js.executeScript("""
                    return Array.from(document.querySelectorAll('table.tl-command-table tbody tr[id]'))
                      .map(row => row.children[1].querySelector('code').textContent);
                    """);
            assertEquals(history.entries().stream().map(CommandEntry::name).toList(), shown);

            // A link to a command works from another page and inside a collapsed group.
            CommandEntry polled = history.entries().stream().filter(entry -> entry.failed()).findFirst().orElseThrow();
            viewer.get(report.toUri() + "#tl-cmd-" + polled.sequence());
            viewer.navigate().refresh();
            new WebDriverWait(viewer, Duration.ofSeconds(5)).until(ExpectedConditions.visibilityOfElementLocated(
                    By.id("tl-cmd-" + polled.sequence())));
        } finally {
            viewer.quit();
        }
    }

    static final class FormPage {
        @FindBy(id = "name") private WebElement name;

        FormPage(WebDriver driver) { PageFactory.initElements(driver, this); }

        void signInAs(String value) {
            name.clear();
            name.sendKeys(value);
        }
    }
}
