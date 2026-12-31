package io.github.testlens.browser;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.locator.UiElementState;
import io.github.testlens.selenium.locator.UiLocatorException;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Locator waits against a real browser: what a failed wait reports about the element it was waiting for. */
class LocatorWaitDiagnosticsIT {
    private static final Path ROOT = Path.of("target", "locator-wait-diagnostics").toAbsolutePath().normalize();
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(3);
    private static ObservabilityFixture fixture;
    private static WebDriver driver;
    private static TestLens lens;
    private static UiTestLensSession session;

    @BeforeAll
    static void open() throws IOException {
        fixture = ObservabilityFixture.start();
        driver = BrowserTestHarness.createDriver();
        lens = TestLens.attach(driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).build())
                .outputRoot(ROOT)
                .failureBundleOptions(FailureBundleOptions.builder().enabled(false).build())
                .locatorOptions(UiLocatorOptions.builder().timeout(DEFAULT_TIMEOUT).pollInterval(Duration.ofMillis(50)).build())
                .build());
        session = lens.startSession("LocatorWaitDiagnosticsIT");
    }

    @AfterAll
    static void close() {
        try {
            if (lens != null) lens.finishPassed();
        } finally {
            if (driver != null) driver.quit();
            if (fixture != null) fixture.close();
        }
    }

    @BeforeEach
    void loadForm() {
        driver.get(fixture.url("/form"));
    }

    @Test
    void missingElementIsReportedAsNotFound() {
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(By.id("no-such-element"), "Missing").waitUntilVisible(Duration.ofMillis(600)));

        Map<String, String> diagnostics = failure.diagnostics();
        assertEquals("waitUntilVisible", diagnostics.get(UiLocatorException.API_METHOD));
        assertEquals("By.id: no-such-element", diagnostics.get(UiLocatorException.SELECTOR));
        assertEquals("600", diagnostics.get(UiLocatorException.TIMEOUT_MS));
        assertEquals("TIMEOUT", diagnostics.get(UiLocatorException.OUTCOME));
        assertEquals(UiElementState.NOT_FOUND, failure.lastObservedState());
        assertEquals("0", diagnostics.get("operation.matchedElements"));
        assertTrue(failure.getCause() instanceof TimeoutException, "the Selenium timeout is kept as the cause");
        assertTrue(failure.getCause().getCause() instanceof org.openqa.selenium.NoSuchElementException);
    }

    @Test
    void hiddenElementIsReportedAsPresentButNotVisible() {
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(By.cssSelector("input[type='email']"), "Email").waitUntilVisible(Duration.ofMillis(600)));

        assertEquals(UiElementState.NOT_VISIBLE, failure.lastObservedState());
        assertEquals("1", failure.diagnostics().get("operation.matchedElementsAtLeast"));
        assertEquals("false", failure.diagnostics().get("operation.firstMatchVisible"));
        assertEquals("By.cssSelector: input[type='email']", failure.diagnostics().get(UiLocatorException.SELECTOR));
    }

    @Test
    void disabledElementIsReportedAsVisibleButDisabled() {
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(By.id("submit"), "Sign in").waitUntilClickable(Duration.ofMillis(600)));

        assertEquals(UiElementState.DISABLED, failure.lastObservedState());
        assertEquals("true", failure.diagnostics().get("operation.firstMatchVisible"));
        assertEquals("false", failure.diagnostics().get("operation.firstMatchEnabled"));
    }

    @Test
    void unmetCountReportsTheNumberOfMatchesAndThePerCallTimeout() {
        long started = System.nanoTime();
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(By.cssSelector("#rows .row"), "Rows").waitUntilCountAtLeast(3, Duration.ofSeconds(1)));
        long elapsed = (System.nanoTime() - started) / 1_000_000L;

        assertEquals("waitUntilCountAtLeast", failure.diagnostics().get(UiLocatorException.API_METHOD));
        assertEquals("1000", failure.diagnostics().get(UiLocatorException.TIMEOUT_MS));
        assertEquals("2", failure.diagnostics().get("operation.matchedElements"));
        assertEquals(UiElementState.PRESENT, failure.lastObservedState());
        assertTrue(elapsed >= 1_000 && elapsed < DEFAULT_TIMEOUT.toMillis(),
                "the call waited its own second, not the configured three: " + elapsed + " ms");

        // The same locator without an argument still uses the configured timeout.
        started = System.nanoTime();
        UiLocatorException configured = assertThrows(UiLocatorException.class,
                () -> lens.locator(By.cssSelector("#rows .row"), "Rows").waitUntilCountAtLeast(3));
        elapsed = (System.nanoTime() - started) / 1_000_000L;
        assertEquals(String.valueOf(DEFAULT_TIMEOUT.toMillis()), configured.diagnostics().get(UiLocatorException.TIMEOUT_MS));
        assertTrue(elapsed >= DEFAULT_TIMEOUT.toMillis(), "the default timeout is unchanged: " + elapsed + " ms");
    }

    @Test
    void anElementAddedAfterTheTimeoutIsSeenByTheSampleAndTheWaitStillFails() {
        TestLens sampling = TestLens.attach(driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).build())
                .outputRoot(ROOT)
                .screenshotOnFailure(false)
                .failureBundleOptions(FailureBundleOptions.builder().enabled(false).build())
                .locatorOptions(UiLocatorOptions.builder().timeout(Duration.ofMillis(400)).pollInterval(Duration.ofMillis(50))
                        .postTimeoutSampleDelay(Duration.ofMillis(2_000)).build())
                .build());
        UiTestLensSession sampled = sampling.startSession("Late element sample");
        ((JavascriptExecutor) driver).executeScript("setTimeout(() => { const late = document.createElement('p');"
                + " late.id = 'sampled'; late.textContent = 'Late'; document.body.append(late); }, 1200);");

        UiLocatorException late = assertThrows(UiLocatorException.class,
                () -> sampling.locator(By.id("sampled"), "Late element").waitUntilVisible());
        assertThrows(UiLocatorException.class, () -> sampling.locator(By.id("wrong"), "Wrong locator").waitUntilVisible());
        sampling.finishFailed(late);

        List<Map<String, String>> failed = sampled.events().stream()
                .filter(event -> "WAIT".equals(event.attributes().get("uiEventType")) && event.status() == TraceStatus.FAILED)
                .map(TraceEvent::attributes).toList();
        assertEquals(List.of("NOT_FOUND", "NOT_FOUND"), failed.stream().map(event -> event.get("metadata.lastState")).toList());
        assertEquals(List.of("CONDITION_SATISFIED", "NOT_FOUND"),
                failed.stream().map(event -> event.get("metadata.postTimeoutState")).toList());
        assertEquals("CONDITION_SATISFIED", late.diagnostics().get("operation.postTimeoutState"));
        assertTrue(Long.parseLong(failed.get(0).get("metadata.durationMs")) < 1_500, failed.get(0).toString());
        assertTrue(Long.parseLong(failed.get(0).get("metadata.postTimeoutElapsedMs")) >= 2_300, failed.get(0).toString());
    }

    @Test
    void satisfiedCountAndVisibilityWaitsPassAndRecordTheirOutcome() {
        lens.locator(By.cssSelector("#rows .row"), "Rows").waitUntilCountAtLeast(2, Duration.ofSeconds(1));
        ((JavascriptExecutor) driver).executeScript("window.showLater('late', 300)");
        lens.locator(By.id("late"), "Late element").waitUntilVisible(Duration.ofSeconds(3));

        List<TraceEvent> passed = session.events().stream()
                .filter(event -> "WAIT".equals(event.attributes().get("uiEventType")) && event.status() == TraceStatus.PASSED
                        && "By.id: late".equals(event.attributes().get("metadata.locator"))).toList();
        assertEquals(1, passed.size());
        assertEquals("SATISFIED", passed.get(0).attributes().get("metadata.waitOutcome"));
        List<String> states = states(passed.get(0).attributes().get("metadata.stateHistory"));
        assertEquals(List.of("NOT_FOUND", "VISIBLE", "CONDITION_SATISFIED"), states, "the element appeared while the wait was polling");
    }

    @Test
    void changingStateIsRecordedAsHistoryNotAsOneEventPerPoll() {
        ((JavascriptExecutor) driver).executeScript("window.startFlicker()");
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(By.id("flicker"), "Flicker").waitUntilVisible(Duration.ofSeconds(2)));

        List<String> history = new java.util.ArrayList<>(states(failure.diagnostics().get(UiLocatorException.STATE_HISTORY)));
        // A poll that holds the element in the instant the page removes it reads STALE; the next poll finds it gone.
        // Whether a poll lands in that instant depends on timing, so STALE is accepted only directly before DETACHED.
        List<String> recorded = List.copyOf(history);
        int stale = history.indexOf("STALE");
        if (stale >= 0) {
            assertEquals("DETACHED", history.get(stale + 1), "a stale read is followed by the detached state: " + history);
            history.remove(stale);
        }
        assertEquals(List.of("NOT_FOUND", "NOT_VISIBLE", "DETACHED", "NOT_VISIBLE"), history);
        assertEquals(UiElementState.NOT_VISIBLE, failure.lastObservedState());
        TraceEvent failed = session.events().stream()
                .filter(event -> "WAIT".equals(event.attributes().get("uiEventType")) && event.status() == TraceStatus.FAILED
                        && "By.id: flicker".equals(event.attributes().get("metadata.locator"))).reduce((first, second) -> second).orElseThrow();
        int polls = Integer.parseInt(failed.attributes().get("metadata.polls"));
        // The events themselves are the transitions: the same states in the same order as the history of the exception,
        // including a STALE read when there was one. Comparing only their number would accept wrong states.
        List<String> stateEvents = session.events().stream()
                .filter(event -> "LOCATOR_RETRY".equals(event.attributes().get("uiEventType"))
                        && failed.attributes().get("metadata.operationId").equals(event.attributes().get("metadata.operationId")))
                .map(event -> event.attributes().get("metadata.waitState")).toList();
        assertTrue(polls >= 10, "the wait polled many times: " + polls);
        assertEquals(recorded, stateEvents, "one event per state change, in order, although the wait polled " + polls + " times");
        assertEquals(recorded, states(failed.attributes().get("metadata.stateHistory")),
                "the terminal event of the trace carries the same history as the exception");
        assertTrue(stateEvents.size() < polls, "polls that saw no change produced no event");
    }

    @Test
    void typedValueIsNotRecordedByTheOperationDiagnostics() {
        String typed = "Zaufany-Sekret-91";
        lens.locator(By.id("name"), "Name").fill(typed);
        assertThrows(UiLocatorException.class,
                () -> lens.locator(By.id("no-such-element"), "Missing").waitUntilVisible(Duration.ofMillis(300)));

        assertFalse(session.exportJson().contains(typed), "a value typed into a form never reaches the trace");
    }

    private static List<String> states(String history) {
        return Arrays.stream(history.split(";")).map(entry -> entry.substring(entry.indexOf('=') + 1)).toList();
    }
}
