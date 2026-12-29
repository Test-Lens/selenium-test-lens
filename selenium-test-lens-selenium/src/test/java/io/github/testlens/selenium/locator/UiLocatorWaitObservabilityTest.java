package io.github.testlens.selenium.locator;

import io.github.testlens.JsOverlayDebug;
import io.github.testlens.OverlayConfig;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceLogSink;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntFunction;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What a failed or passed locator wait records: the public method, the selector, the timeout and what was observed. */
class UiLocatorWaitObservabilityTest {
    private static final Duration SHORT = Duration.ofMillis(60);
    /**
     * Selenium ends a wait by the wall clock, Lens measures the elapsed time with the monotonic clock. The wall clock
     * advances in timer ticks (up to 15.6 ms on Windows), so a wait that timed out can measure slightly less than its
     * timeout: a bare 60 ms wall-clock deadline measured 58 ms once in 400 runs. One tick is tolerated, not more.
     */
    private static final long CLOCK_TICK_MS = 16;

    @Test
    void missingElementReportsNotFoundWithTheRealMethodSelectorTimeoutAndCauseChain() {
        Page page = new Page(poll -> List.of());
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> page.locator(By.cssSelector("input[type='email']"), "Email").waitUntilVisible(SHORT));

        Map<String, String> diagnostics = failure.diagnostics();
        assertEquals("waitUntilVisible", diagnostics.get(UiLocatorException.API_METHOD));
        assertEquals("By.cssSelector: input[type='email']", diagnostics.get(UiLocatorException.SELECTOR));
        assertEquals("element visible", diagnostics.get(UiLocatorException.EXPECTED));
        assertEquals("60", diagnostics.get(UiLocatorException.TIMEOUT_MS));
        assertEquals("TIMEOUT", diagnostics.get(UiLocatorException.OUTCOME));
        assertEquals("NOT_FOUND", diagnostics.get(UiLocatorException.LAST_STATE));
        assertEquals("0", diagnostics.get("operation.matchedElements"));
        assertFalse(diagnostics.containsKey("operation.firstMatchVisible"), "visibility of a missing element was never measured");
        assertSame(UiElementState.NOT_FOUND, failure.lastObservedState());
        long elapsed = Long.parseLong(diagnostics.get(UiLocatorException.ELAPSED_MS));
        assertTrue(elapsed >= 60 - CLOCK_TICK_MS && elapsed < 2_000, "the wait lasted its timeout: " + diagnostics);
        assertTrue(failure.getCause() instanceof TimeoutException, "the Selenium timeout is the cause, not a replacement");
        assertTrue(failure.getCause().getCause() instanceof NoSuchElementException, "and it keeps the last lookup failure");

        TraceEvent started = page.waits(TraceStatus.STARTED).get(0);
        assertEquals("locator.waitUntilVisible", started.attributes().get("action"));
        assertEquals("60", started.attributes().get("metadata.timeoutMs"));
        assertEquals("element visible", started.attributes().get("metadata.expected"));
        TraceEvent failed = page.waits(TraceStatus.FAILED).get(0);
        assertEquals("waitUntilVisible", failed.attributes().get("metadata.apiMethod"));
        assertEquals("By.cssSelector: input[type='email']", failed.attributes().get("metadata.locator"));
        assertEquals("TIMEOUT", failed.attributes().get("metadata.waitOutcome"));
        assertEquals("NOT_FOUND", failed.attributes().get("metadata.lastState"));
        assertEquals("0", failed.attributes().get("metadata.matchedElements"));
        assertEquals(started.attributes().get("metadata.operationId"), failed.attributes().get("metadata.operationId"));
        TraceFailure recorded = failed.failure();
        assertEquals(TimeoutException.class.getName(), recorded.exceptionType());
        assertEquals(List.of(NoSuchElementException.class.getName()),
                recorded.causes().stream().map(TraceFailure.Cause::exceptionType).toList());
    }

    @Test
    void presentButHiddenElementReportsNotVisibleAndOnlyWhatFindElementProved() {
        Page page = new Page(poll -> List.of(element(false, true)));
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> page.locator(By.id("email"), "Email").waitUntilVisible(SHORT));

        Map<String, String> diagnostics = failure.diagnostics();
        assertEquals("NOT_VISIBLE", diagnostics.get(UiLocatorException.LAST_STATE));
        assertEquals("1", diagnostics.get("operation.matchedElementsAtLeast"),
                "findElement proves one match; the total was not counted");
        assertFalse(diagnostics.containsKey("operation.matchedElements"));
        assertEquals("false", diagnostics.get("operation.firstMatchVisible"));
        assertFalse(diagnostics.containsKey("operation.firstMatchEnabled"), "enabled state is not part of this wait");
        assertTrue(failure.getCause() instanceof TimeoutException);
    }

    @Test
    void visibleButDisabledElementReportsDisabledForClickableWait() {
        Page page = new Page(poll -> List.of(element(true, false)));
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> page.locator(By.id("submit"), "Submit").waitUntilClickable(SHORT));

        Map<String, String> diagnostics = failure.diagnostics();
        assertEquals("waitUntilClickable", diagnostics.get(UiLocatorException.API_METHOD));
        assertEquals("element visible and enabled", diagnostics.get(UiLocatorException.EXPECTED));
        assertEquals("DISABLED", diagnostics.get(UiLocatorException.LAST_STATE));
        assertEquals("true", diagnostics.get("operation.firstMatchVisible"));
        assertEquals("false", diagnostics.get("operation.firstMatchEnabled"));
    }

    @Test
    void staleElementReferenceIsReportedAsStaleAndKeptInTheCauseChain() {
        WebElement stale = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WebElement.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("isDisplayed")) throw new StaleElementReferenceException("node was replaced");
                    return defaultValue(method.getReturnType());
                });
        Page page = new Page(poll -> List.of(stale));
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> page.locator(By.id("row"), "Row").waitUntilVisible(SHORT));

        assertEquals("STALE", failure.diagnostics().get(UiLocatorException.LAST_STATE));
        assertEquals("TIMEOUT", failure.diagnostics().get(UiLocatorException.OUTCOME));
        assertTrue(failure.getCause().getCause() instanceof StaleElementReferenceException);
        TraceFailure recorded = page.waits(TraceStatus.FAILED).get(0).failure();
        assertEquals(List.of(StaleElementReferenceException.class.getName()),
                recorded.causes().stream().map(TraceFailure.Cause::exceptionType).toList());
    }

    @Test
    void unmetCountReportsTheExactNumberOfMatchesAndTheAppliedTimeout() {
        Page page = new Page(poll -> List.of(element(true, true), element(true, true)));
        UiLocator rows = page.locator(By.cssSelector("tr.row"), "Rows");
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> rows.waitUntilCountAtLeast(3, Duration.ofMillis(40)));

        Map<String, String> diagnostics = failure.diagnostics();
        assertEquals("waitUntilCountAtLeast", diagnostics.get(UiLocatorException.API_METHOD));
        assertEquals("element count >= 3", diagnostics.get(UiLocatorException.EXPECTED));
        assertEquals("40", diagnostics.get(UiLocatorException.TIMEOUT_MS));
        assertEquals("PRESENT", diagnostics.get(UiLocatorException.LAST_STATE));
        assertEquals("2", diagnostics.get("operation.matchedElements"));
        assertEquals("TIMEOUT", diagnostics.get(UiLocatorException.OUTCOME));
        TraceEvent failed = page.waits(TraceStatus.FAILED).get(0);
        assertEquals("locator.waitUntilCountAtLeast", failed.attributes().get("action"));
        assertEquals("40", failed.attributes().get("metadata.timeoutMs"));
        assertEquals("2", failed.attributes().get("metadata.matchedElements"));

        Page empty = new Page(poll -> List.of());
        UiLocatorException none = assertThrows(UiLocatorException.class,
                () -> empty.locator(By.cssSelector("tr.row"), "Rows").waitUntilCount(1, Duration.ofMillis(40)));
        assertEquals("NOT_FOUND", none.diagnostics().get(UiLocatorException.LAST_STATE));
        assertEquals("0", none.diagnostics().get("operation.matchedElements"));
        assertEquals("element count == 1", none.diagnostics().get(UiLocatorException.EXPECTED));
    }

    @Test
    void perCallTimeoutAppliesToThatCallOnlyAndTheDefaultStaysConfigured() {
        Page page = new Page(poll -> List.of());
        UiLocator rows = page.locator(By.cssSelector("tr.row"), "Rows", Duration.ofMillis(400));

        long started = System.nanoTime();
        UiLocatorException individual = assertThrows(UiLocatorException.class,
                () -> rows.waitUntilCountAtLeast(1, Duration.ofMillis(30)));
        long individualMillis = (System.nanoTime() - started) / 1_000_000L;
        assertEquals("30", individual.diagnostics().get(UiLocatorException.TIMEOUT_MS));
        assertTrue(individualMillis < 350, "the configured 400 ms must not be waited: " + individualMillis + " ms");

        started = System.nanoTime();
        UiLocatorException configured = assertThrows(UiLocatorException.class, () -> rows.waitUntilCountAtLeast(1));
        long configuredMillis = (System.nanoTime() - started) / 1_000_000L;
        assertEquals("400", configured.diagnostics().get(UiLocatorException.TIMEOUT_MS),
                "a per-call timeout does not change the locator");
        assertTrue(configuredMillis >= 400, "the configured timeout is still honoured: " + configuredMillis + " ms");
        assertEquals(Duration.ofMillis(400), page.options.timeout());

        assertThrows(NullPointerException.class, () -> rows.waitUntilCountAtLeast(1, null));
        assertThrows(IllegalArgumentException.class, () -> rows.waitUntilCountAtLeast(1, Duration.ofMillis(-1)));
        assertThrows(IllegalArgumentException.class, () -> rows.waitUntilVisible(Duration.ofMillis(-1)));
    }

    @Test
    void everyWaitWithAPerCallTimeoutReportsTheTimeoutItApplied() {
        Page page = new Page(poll -> List.of());
        UiLocator locator = page.locator(By.id("x"), "X", Duration.ofMillis(400));
        Duration applied = Duration.ofMillis(25);
        List<org.junit.jupiter.api.function.Executable> calls = List.of(
                () -> locator.waitUntilVisible(applied),
                () -> locator.waitUntilClickable(applied),
                () -> locator.waitUntilText("Saved", applied),
                () -> locator.waitUntilCount(2, applied),
                () -> locator.waitUntilCountAtLeast(2, applied));
        List<String> methods = new ArrayList<>();
        for (org.junit.jupiter.api.function.Executable call : calls) {
            UiLocatorException failure = assertThrows(UiLocatorException.class, call);
            assertEquals("25", failure.diagnostics().get(UiLocatorException.TIMEOUT_MS));
            methods.add(failure.diagnostics().get(UiLocatorException.API_METHOD));
        }
        assertEquals(List.of("waitUntilVisible", "waitUntilClickable", "waitUntilText", "waitUntilCount",
                "waitUntilCountAtLeast"), methods, "the recorded name is the public method the test called");

        Page visible = new Page(poll -> List.of(element(true, true)));
        UiLocator shown = visible.locator(By.id("x"), "X", Duration.ofMillis(400));
        UiLocatorException hidden = assertThrows(UiLocatorException.class, () -> shown.waitUntilHidden(applied));
        assertEquals("waitUntilHidden", hidden.diagnostics().get(UiLocatorException.API_METHOD));
        assertEquals("VISIBLE", hidden.diagnostics().get(UiLocatorException.LAST_STATE));
        UiLocatorException tooMany = assertThrows(UiLocatorException.class, () -> shown.waitUntilCountAtMost(0, applied));
        assertEquals("waitUntilCountAtMost", tooMany.diagnostics().get(UiLocatorException.API_METHOD));
        assertEquals("25", tooMany.diagnostics().get(UiLocatorException.TIMEOUT_MS));
    }

    @Test
    void parallelWaitsKeepTheirOwnTimeouts() throws Exception {
        Page page = new Page(poll -> List.of());
        UiLocator first = page.locator(By.id("a"), "A", Duration.ofMillis(400));
        UiLocator second = page.locator(By.id("b"), "B", Duration.ofMillis(400));
        CompletableFuture<UiLocatorException> shortWait = CompletableFuture.supplyAsync(
                () -> assertThrows(UiLocatorException.class, () -> first.waitUntilCountAtLeast(1, Duration.ofMillis(30))));
        CompletableFuture<UiLocatorException> longWait = CompletableFuture.supplyAsync(
                () -> assertThrows(UiLocatorException.class, () -> second.waitUntilCountAtLeast(1, Duration.ofMillis(150))));

        assertEquals("30", shortWait.get(10, TimeUnit.SECONDS).diagnostics().get(UiLocatorException.TIMEOUT_MS));
        Map<String, String> longer = longWait.get(10, TimeUnit.SECONDS).diagnostics();
        assertEquals("150", longer.get(UiLocatorException.TIMEOUT_MS));
        assertTrue(Long.parseLong(longer.get(UiLocatorException.ELAPSED_MS)) >= 150 - CLOCK_TICK_MS, longer.toString());
    }

    @Test
    void unchangedStateIsRecordedOnceAndTelemetryAddsNoWebDriverCommands() {
        Page page = new Page(poll -> List.of(element(false, true)));
        assertThrows(UiLocatorException.class,
                () -> page.locator(By.id("email"), "Email").waitUntilVisible(Duration.ofMillis(150)));

        TraceEvent failed = page.waits(TraceStatus.FAILED).get(0);
        int polls = Integer.parseInt(failed.attributes().get("metadata.polls"));
        assertTrue(polls > 2, "the wait polled repeatedly: " + polls);
        assertEquals(1, page.stateEvents().size(), "one event for the one state, not one per poll");
        assertEquals("NOT_VISIBLE", page.stateEvents().get(0).attributes().get("metadata.waitState"));
        assertEquals(polls, page.calls.get("findElement").get(), "one lookup per poll, exactly what the condition needs");
        assertEquals(polls, page.elementCalls.get("isDisplayed").get(), "one visibility check per poll");
        assertFalse(page.calls.containsKey("findElements"), "no counting query is added for telemetry");
        assertFalse(page.elementCalls.containsKey("isEnabled"), "no extra element command is added for telemetry");
        // The Page Health Guard (0.6.0) checks the page once before a wait fails; that probe is not telemetry.
        List<String> otherScripts = page.scripts.stream().filter(script -> !script.startsWith("var sigs = arguments[0]")).toList();
        assertEquals(List.of(), otherScripts, "no script is run for telemetry");
        assertTrue(page.scripts.size() <= 1, "the page health probe is not repeated per poll: " + page.scripts.size());
        assertFalse(page.calls.containsKey("getPageSource"));
        assertFalse(page.calls.containsKey("getScreenshotAs"));
    }

    @Test
    void changingStateIsRecordedAsAnOrderedHistoryOfChanges() {
        Page page = new Page(poll -> {
            if (poll <= 2) return List.of();
            if (poll <= 4) return List.of(element(false, true));
            if (poll <= 6) return List.of();
            return List.of(element(true, true));
        });
        page.locator(By.id("email"), "Email").waitUntilVisible(Duration.ofSeconds(5));

        assertEquals(List.of("NOT_FOUND", "NOT_VISIBLE", "DETACHED"),
                page.stateEvents().stream().map(event -> event.attributes().get("metadata.waitState")).toList(),
                "three state changes, three events, although the wait polled six times before it passed");
        TraceEvent passed = page.waits(TraceStatus.PASSED).get(0);
        assertEquals("SATISFIED", passed.attributes().get("metadata.waitOutcome"));
        assertEquals("CONDITION_SATISFIED", passed.attributes().get("metadata.lastState"));
        assertEquals("7", passed.attributes().get("metadata.polls"));
        List<String> states = Arrays.stream(passed.attributes().get("metadata.stateHistory").split(";"))
                .map(entry -> entry.substring(entry.indexOf('=') + 1)).toList();
        assertEquals(List.of("NOT_FOUND", "NOT_VISIBLE", "DETACHED", "VISIBLE", "CONDITION_SATISFIED"), states);
        List<Long> offsets = Arrays.stream(passed.attributes().get("metadata.stateHistory").split(";"))
                .map(entry -> Long.parseLong(entry.substring(0, entry.indexOf('=')))).toList();
        assertEquals(offsets.stream().sorted().toList(), offsets, "offsets are chronological");
        assertTrue(page.waits(TraceStatus.FAILED).isEmpty());
    }

    @Test
    void flappingStateKeepsABoundedHistoryAndABoundedNumberOfEvents() {
        WaitObservation observation = new WaitObservation("waitUntilVisible", "element visible", Duration.ofSeconds(15),
                System.nanoTime());
        int reported = 0;
        for (int poll = 0; poll < 5_000; poll++) {
            observation.poll();
            if (poll % 2 == 0) {
                observation.missing();
            } else {
                observation.matched(1, false);
                observation.observe(UiElementState.NOT_VISIBLE);
            }
            if (observation.consumeChange()) reported++;
        }
        assertEquals(WaitObservation.MAX_TRANSITIONS, reported, "at most this many state events per wait");
        assertEquals(WaitObservation.MAX_TRANSITIONS, observation.transitions().size());
        Map<String, String> terminal = observation.terminalMetadata("TIMEOUT", 15_000);
        assertEquals("5000", terminal.get("polls"));
        assertEquals(Integer.toString(5_000 - WaitObservation.MAX_TRANSITIONS), terminal.get("stateHistoryOmitted"));
        assertTrue(terminal.get("stateHistory").contains(";...;"), "the gap is marked: " + terminal.get("stateHistory"));
        assertTrue(terminal.get("stateHistory").length() < 1_000, "bounded: " + terminal.get("stateHistory").length());
        assertEquals("NOT_VISIBLE", terminal.get("lastState"), "the last state is the real last observation");
    }

    @Test
    void noObservationIsReportedAsUnknownNotAsANegativeMeasurement() {
        WaitObservation observation = new WaitObservation("waitUntilVisible", "element visible", Duration.ofSeconds(1),
                System.nanoTime());
        Map<String, String> details = observation.failureDetails("By.id: email", "ERROR", 3);
        assertEquals("UNKNOWN", details.get(UiLocatorException.LAST_STATE));
        assertFalse(details.containsKey("operation.matchedElements"), "no count was measured, so none is reported");
        assertFalse(details.containsKey("operation.matchedElementsAtLeast"));
        assertFalse(details.containsKey("operation.firstMatchVisible"));
        assertFalse(details.containsKey(UiLocatorException.STATE_HISTORY));
    }

    @Test
    void secretInADynamicSelectorNeverReachesTheTrace() {
        String secret = "jan.kowalski@example.test";
        UiTestLensSession session = UiTestLensSession.start("Redaction", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.builder().secret(secret).build());
        Page page = new Page(poll -> List.of(), session);
        assertThrows(UiLocatorException.class,
                () -> page.locator(By.cssSelector("li[data-user='" + secret + "']"), "User row").waitUntilVisible(SHORT));
        session.finishFailed(new IllegalStateException("failed for " + secret));

        String json = session.exportJson();
        assertFalse(json.contains(secret), "the selector value is redacted in every recorded field");
        assertTrue(json.contains("waitUntilVisible"));
        assertNotNull(page.waits(TraceStatus.FAILED).get(0).attributes().get("metadata.locator"));
    }

    private static WebElement element(boolean displayed, boolean enabled) {
        return (WebElement) Proxy.newProxyInstance(UiLocatorWaitObservabilityTest.class.getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "isDisplayed" -> displayed;
                    case "isEnabled" -> enabled;
                    case "getText" -> "";
                    case "toString" -> "element";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == String.class) return "";
        if (type == List.class) return List.of();
        return null;
    }

    /** A fake page: what each lookup returns depends on the number of the lookup, and every command is counted. */
    private static final class Page {
        final Map<String, AtomicInteger> calls = new ConcurrentHashMap<>();
        final Map<String, AtomicInteger> elementCalls = new ConcurrentHashMap<>();
        final AtomicInteger lookups = new AtomicInteger();
        final List<String> scripts = java.util.Collections.synchronizedList(new ArrayList<>());
        final UiTestLensSession session;
        final WebDriver driver;
        final OverlayLogger logger;
        UiLocatorOptions options;

        Page(IntFunction<List<WebElement>> content) {
            this(content, UiTestLensSession.start("waits"));
        }

        Page(IntFunction<List<WebElement>> content, UiTestLensSession session) {
            this.session = session;
            this.logger = OverlayLogger.from(UiTestLensLogger.builder().sink(new TraceLogSink(session)).build());
            this.driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if (name.equals("toString")) return "fake-driver";
                        if (name.equals("hashCode")) return System.identityHashCode(proxy);
                        if (name.equals("equals")) return proxy == args[0];
                        calls.computeIfAbsent(name, key -> new AtomicInteger()).incrementAndGet();
                        if (name.startsWith("execute")) {
                            String script = String.valueOf(args[0]);
                            scripts.add(script.substring(0, Math.min(160, script.length())).replaceAll("\\s+", " "));
                        }
                        if (name.equals("findElement")) {
                            List<WebElement> found = content.apply(lookups.incrementAndGet());
                            if (found.isEmpty()) throw new NoSuchElementException("no such element");
                            return counted(found.get(0));
                        }
                        if (name.equals("findElements")) {
                            return content.apply(lookups.incrementAndGet()).stream().map(this::counted).toList();
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private WebElement counted(WebElement element) {
            return (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WebElement.class},
                    (proxy, method, args) -> {
                        String name = method.getName();
                        if (name.equals("toString")) return "element";
                        if (name.equals("hashCode")) return System.identityHashCode(proxy);
                        if (name.equals("equals")) return proxy == args[0];
                        elementCalls.computeIfAbsent(name, key -> new AtomicInteger()).incrementAndGet();
                        try {
                            return method.invoke(element, args);
                        } catch (java.lang.reflect.InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }

        UiLocator locator(By by, String label) {
            return locator(by, label, Duration.ofSeconds(1));
        }

        UiLocator locator(By by, String label, Duration timeout) {
            options = UiLocatorOptions.builder().timeout(timeout).pollInterval(Duration.ofMillis(5)).build();
            OverlayConfig config = OverlayConfig.builder().enabled(false).showHudPanel(false)
                    .globalOverlayCloseButtonSelector("").build();
            return new UiLocator(driver, by, label, new JsOverlayDebug(driver, config), options, logger, System::nanoTime);
        }

        List<TraceEvent> waits(TraceStatus status) {
            return session.events().stream()
                    .filter(event -> "WAIT".equals(event.attributes().get("uiEventType")) && event.status() == status).toList();
        }

        List<TraceEvent> stateEvents() {
            return session.events().stream()
                    .filter(event -> "LOCATOR_RETRY".equals(event.attributes().get("uiEventType"))).toList();
        }
    }
}
