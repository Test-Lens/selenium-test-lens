package io.github.testlens.selenium.locator;

import io.github.testlens.JsOverlayDebug;
import io.github.testlens.OverlayConfig;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceLogSink;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.FluentWait;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The one check of a wait condition after its timeout: what it records, and that it changes nothing else. */
class UiLocatorPostTimeoutSampleTest {
    private static final Duration TIMEOUT = Duration.ofMillis(40);
    private static final Duration DELAY = Duration.ofMillis(5);
    /** The wall clock of a wait and the monotonic clock of the trace can differ by one timer tick. */
    private static final long CLOCK_TICK_MS = 16;
    private static final By TARGET = By.id("target");

    @Test
    void anElementThatAppearedAfterTheTimeoutIsRecordedAndTheWaitStillFails() {
        Page page = new Page(List::of, () -> List.of(element(true, true, "")));
        UiLocatorException failure = assertThrows(UiLocatorException.class, () -> page.locator(DELAY).waitUntilVisible());

        Map<String, String> event = page.failedWait();
        assertEquals("TIMEOUT", event.get("metadata.waitOutcome"));
        assertEquals("NOT_FOUND", event.get("metadata.lastState"));
        assertTrue(event.get("metadata.stateHistory").matches("\\d+=NOT_FOUND"), event.get("metadata.stateHistory"));
        assertEquals("0", event.get("metadata.matchedElements"));
        assertEquals("TAKEN", event.get("metadata.postTimeoutSample"));
        assertEquals("CONDITION_SATISFIED", event.get("metadata.postTimeoutState"));
        assertEquals("1", event.get("metadata.postTimeoutMatchedElementsAtLeast"));
        assertFalse(event.containsKey("metadata.postTimeoutMatchedElements"), "findElement does not count");
        assertEquals(List.of("findElement", "isDisplayed"), page.afterTimeout, "exactly one check");

        assertEquals(UiElementState.NOT_FOUND, failure.lastObservedState());
        page.session.finishFailed(failure);
        Map<String, String> details = page.session.events().stream().filter(found -> found.failure() != null)
                .reduce((first, second) -> second).orElseThrow().failure().details();
        for (String field : List.of("postTimeoutSample", "postTimeoutState", "postTimeoutElapsedMs",
                "postTimeoutMatchedElementsAtLeast")) {
            assertEquals(event.get("metadata." + field), details.get("operation." + field), field);
        }
    }

    @Test
    void aWrongLocatorIsStillNotFound() {
        Page page = new Page(List::of, List::of);
        assertThrows(UiLocatorException.class, () -> page.locator(DELAY).waitUntilVisible());
        assertEquals("NOT_FOUND", page.failedWait().get("metadata.postTimeoutState"));
        assertEquals("0", page.failedWait().get("metadata.postTimeoutMatchedElements"));
        assertEquals(List.of("findElement"), page.afterTimeout);
    }

    @Test
    void aDisabledElementIsStillDisabled() {
        Page page = new Page(() -> List.of(element(true, false, "")));
        assertThrows(UiLocatorException.class, () -> page.locator(DELAY).waitUntilClickable());
        assertEquals("DISABLED", page.failedWait().get("metadata.postTimeoutState"));
        assertEquals("DISABLED", page.failedWait().get("metadata.lastState"));
    }

    @Test
    void hiddenWaitsReportAnElementThatDisappearedLateOrStayed() {
        Page late = new Page(() -> List.of(element(true, true, "")), List::of);
        assertThrows(UiLocatorException.class, () -> late.locator(DELAY).waitUntilHidden());
        assertEquals("CONDITION_SATISFIED", late.failedWait().get("metadata.postTimeoutState"));
        assertEquals("0", late.failedWait().get("metadata.postTimeoutMatchedElements"));
        assertEquals("VISIBLE", late.failedWait().get("metadata.lastState"));

        Page stayed = new Page(() -> List.of(element(true, true, "")));
        assertThrows(UiLocatorException.class, () -> stayed.locator(DELAY).waitUntilHidden());
        assertEquals("VISIBLE", stayed.failedWait().get("metadata.postTimeoutState"));
    }

    @Test
    void countWaitsReportTheExactCountOfTheSample() {
        List<WebElement> two = List.of(element(true, true, ""), element(true, true, ""));
        Page late = new Page(List::of, () -> two);
        UiLocatorException failure = assertThrows(UiLocatorException.class, () -> late.locator(DELAY).waitUntilCount(2));
        assertEquals("CONDITION_SATISFIED", late.failedWait().get("metadata.postTimeoutState"));
        assertEquals("2", late.failedWait().get("metadata.postTimeoutMatchedElements"));
        assertEquals("0", late.failedWait().get("metadata.matchedElements"));
        assertTrue(failure.actionabilitySummary().startsWith("lastCount=0,"), failure.actionabilitySummary());
        assertEquals("2", failure.diagnostics().get("operation.postTimeoutMatchedElements"));
        assertEquals(List.of("findElements"), late.afterTimeout);

        Page some = new Page(List::of, () -> two);
        assertThrows(UiLocatorException.class, () -> some.locator(DELAY).waitUntilCountAtLeast(3));
        assertEquals("PRESENT", some.failedWait().get("metadata.postTimeoutState"));
        Page none = new Page(List::of);
        assertThrows(UiLocatorException.class, () -> none.locator(DELAY).waitUntilCount(1));
        assertEquals("NOT_FOUND", none.failedWait().get("metadata.postTimeoutState"));
    }

    @Test
    void detachedAndStaleElementsKeepTheirMeaning() {
        Page detached = new Page(() -> List.of(element(false, true, "")), List::of);
        assertThrows(UiLocatorException.class, () -> detached.locator(DELAY).waitUntilVisible());
        assertEquals("DETACHED", detached.failedWait().get("metadata.postTimeoutState"), "the wait had matched it");

        Page stale = new Page(List::of, () -> { throw new StaleElementReferenceException("replaced"); });
        assertThrows(UiLocatorException.class, () -> stale.locator(DELAY).waitUntilVisible());
        assertEquals("TAKEN", stale.failedWait().get("metadata.postTimeoutSample"));
        assertEquals("STALE", stale.failedWait().get("metadata.postTimeoutState"));
    }

    @Test
    void theOptionIsOffByDefaultAndThenNothingIsAddedOrSent() {
        assertEquals(Duration.ZERO, UiLocatorOptions.defaults().postTimeoutSampleDelay());
        for (Function<UiLocator, UiLocator> wait : List.<Function<UiLocator, UiLocator>>of(
                UiLocator::waitUntilVisible, locator -> locator.waitUntilCount(1))) {
            Page page = new Page(List::of, () -> List.of(element(true, true, "")));
            UiLocatorException failure = assertThrows(UiLocatorException.class, () -> wait.apply(page.locator(Duration.ZERO)));
            assertTrue(page.failedWait().keySet().stream().noneMatch(key -> key.contains("postTimeout")));
            assertTrue(failure.diagnostics().keySet().stream().noneMatch(key -> key.contains("postTimeout")));
            assertEquals(List.of(), page.afterTimeout);
        }
    }

    @Test
    void aFailingSampleLeavesTheOriginalFailureUntouched() {
        Page plain = new Page(List::of);
        UiLocatorException expected = assertThrows(UiLocatorException.class, () -> plain.locator(Duration.ZERO).waitUntilVisible());
        for (Supplier<List<WebElement>> broken : List.<Supplier<List<WebElement>>>of(
                () -> { throw new WebDriverException("sample failed"); },
                () -> { throw new NoSuchSessionException("sample lost the session"); },
                () -> { throw new AssertionError("sample error"); })) {
            Page page = new Page(List::of, broken);
            UiLocatorException failure = assertThrows(UiLocatorException.class, () -> page.locator(DELAY).waitUntilVisible());
            assertEquals(withoutTimes(expected.getMessage()), withoutTimes(failure.getMessage()));
            assertEquals(types(expected), types(failure));
            assertEquals(0, failure.getSuppressed().length + failure.getCause().getSuppressed().length);
            assertEquals("TIMEOUT", page.failedWait().get("metadata.waitOutcome"));
            assertUnavailable(page.failedWait(), "metadata.");
            assertUnavailable(failure.diagnostics(), "operation.");
        }
    }

    @Test
    void waitsThatDidNotTimeOutAreNotSampled() {
        Page lost = new Page(() -> { throw new NoSuchSessionException("gone"); });
        assertThrows(RuntimeException.class, () -> lost.locator(DELAY).waitUntilVisible());
        assertEquals("ERROR", lost.failedWait().get("metadata.waitOutcome"));
        assertNull(lost.failedWait().get("metadata.postTimeoutSample"));
        assertEquals(List.of(), lost.afterTimeout);
    }

    @Test
    void aBrowserThatDidNotAnswerIsNotAskedAgain() {
        Page page = new Page(() -> { throw new TimeoutException("the command was not answered"); });
        assertThrows(UiLocatorException.class, () -> page.locator(DELAY).waitUntilVisible());
        assertUnavailable(page.failedWait(), "metadata.");
        assertEquals(List.of(), page.afterTimeout);
    }

    @Test
    void theTimesOfTheWaitExcludeTheDelay() {
        long delay = 300;
        Page page = new Page(List::of);
        long started = System.nanoTime();
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> page.locator(Duration.ofMillis(delay)).waitUntilVisible());
        long total = (System.nanoTime() - started) / 1_000_000L;

        Map<String, String> event = page.failedWait();
        long sampled = Long.parseLong(event.get("metadata.postTimeoutElapsedMs"));
        long waitEndedBy = sampled - delay + CLOCK_TICK_MS;
        assertTrue(sampled >= TIMEOUT.toMillis() + delay - 2 * CLOCK_TICK_MS && sampled <= total, sampled + " of " + total);
        assertTrue(Long.parseLong(event.get("metadata.elapsedMs")) <= waitEndedBy, event.toString());
        assertTrue(Long.parseLong(event.get("metadata.durationMs")) <= waitEndedBy, event.toString());
        assertTrue(Long.parseLong(failure.diagnostics().get(UiLocatorException.ELAPSED_MS)) <= waitEndedBy);
        TraceEvent failed = page.wait(TraceStatus.FAILED);
        assertTrue(failed.duration().toMillis() <= waitEndedBy, failed.duration().toString());
        assertTrue(Duration.between(page.wait(TraceStatus.STARTED).timestamp(), failed.timestamp()).toMillis()
                <= waitEndedBy + CLOCK_TICK_MS, "the event is dated to the end of the wait");
    }

    @Test
    void anInterruptedThreadSkipsTheSampleAndStaysInterrupted() throws Exception {
        Page page = new Page(List::of, () -> List.of(element(true, true, "")));
        Thread waiting = Thread.currentThread();
        Thread interrupter = new Thread(() -> {
            while (java.util.Arrays.stream(waiting.getStackTrace())
                    .noneMatch(frame -> frame.getMethodName().equals("samplePostTimeoutState"))) Thread.onSpinWait();
            waiting.interrupt();
        });
        interrupter.setDaemon(true);
        interrupter.start();
        long started = System.nanoTime();
        UiLocatorException failure;
        boolean interrupted;
        try {
            failure = assertThrows(UiLocatorException.class, () -> page.locator(Duration.ofSeconds(30)).waitUntilVisible());
        } finally {
            interrupted = Thread.interrupted();
        }
        assertTrue(interrupted, "the flag is restored");
        assertTrue(System.nanoTime() - started < Duration.ofSeconds(20).toNanos(), "the delay was cut short");
        assertTrue(failure.getCause() instanceof TimeoutException);
        assertUnavailable(page.failedWait(), "metadata.");
        assertEquals(List.of(), page.afterTimeout);
    }

    @Test
    void theTextOfTheElementIsNotRecorded() {
        Page page = new Page(() -> List.of(element(true, true, "canary-text")));
        UiLocatorException failure = assertThrows(UiLocatorException.class, () -> page.locator(DELAY).waitUntilText("Saved"));
        assertEquals("PRESENT", page.failedWait().get("metadata.postTimeoutState"));
        page.session.finishFailed(failure);
        assertFalse(page.session.exportJson().contains("canary-text"));
    }

    @Test
    void theOptionIsValidatedAndSurvivesTheInternalCopy() {
        assertThrows(IllegalArgumentException.class, () -> UiLocatorOptions.builder().postTimeoutSampleDelay(null).build());
        assertThrows(IllegalArgumentException.class,
                () -> UiLocatorOptions.builder().postTimeoutSampleDelay(Duration.ofMillis(-1)).build());
        assertEquals(DELAY, UiLocatorOptions.builder().postTimeoutSampleDelay(DELAY).build()
                .withTimeout(Duration.ofSeconds(1)).postTimeoutSampleDelay());
    }

    private static void assertUnavailable(Map<String, String> fields, String prefix) {
        assertEquals("UNAVAILABLE", fields.get(prefix + "postTimeoutSample"));
        assertEquals(1, fields.keySet().stream().filter(key -> key.contains("postTimeout")).count(), fields.toString());
    }

    private static String withoutTimes(String message) {
        return message.replaceAll("(attempts|elapsed)=\\d+", "$1=n");
    }

    private static List<String> types(Throwable failure) {
        List<String> types = new ArrayList<>();
        for (Throwable at = failure; at != null; at = at.getCause()) types.add(at.getClass().getName());
        return types;
    }

    private static WebElement element(boolean displayed, boolean enabled, String text) {
        return (WebElement) Proxy.newProxyInstance(UiLocatorPostTimeoutSampleTest.class.getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "isDisplayed" -> displayed;
                    case "isEnabled" -> enabled;
                    case "getText" -> text;
                    case "toString" -> "element";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    /**
     * A fake page that shows one content to the wait and another to the check after it. A lookup belongs to the wait
     * when Selenium's {@link FluentWait} is on the stack, so no test depends on how fast the machine is.
     */
    private static final class Page {
        final UiTestLensSession session = UiTestLensSession.start("sample");
        final List<String> afterTimeout = Collections.synchronizedList(new ArrayList<>());
        final WebDriver driver;

        Page(Supplier<List<WebElement>> content) { this(content, content); }

        Page(Supplier<List<WebElement>> duringWait, Supplier<List<WebElement>> afterwards) {
            driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if (name.equals("toString")) return "fake-driver";
                        if (name.equals("hashCode")) return System.identityHashCode(proxy);
                        if (name.equals("equals")) return proxy == args[0];
                        if (!name.startsWith("findElement")) return null;
                        List<WebElement> found = (record(name) ? duringWait : afterwards).get();
                        if (name.equals("findElements")) return found.stream().map(this::recording).toList();
                        if (found.isEmpty()) throw new NoSuchElementException("no such element");
                        return recording(found.get(0));
                    });
        }

        private boolean record(String command) {
            boolean waiting = StackWalker.getInstance().walk(frames ->
                    frames.anyMatch(frame -> frame.getClassName().equals(FluentWait.class.getName())));
            if (!waiting) afterTimeout.add(command);
            return waiting;
        }

        private WebElement recording(WebElement element) {
            return (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WebElement.class},
                    (proxy, method, args) -> {
                        if (method.getDeclaringClass() != Object.class) record(method.getName());
                        try {
                            return method.invoke(element, args);
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    });
        }

        UiLocator locator(Duration sampleDelay) {
            UiLocatorOptions options = UiLocatorOptions.builder().timeout(TIMEOUT).pollInterval(Duration.ofMillis(5))
                    .postTimeoutSampleDelay(sampleDelay).build();
            OverlayConfig config = OverlayConfig.builder().enabled(false).showHudPanel(false)
                    .globalOverlayCloseButtonSelector("").build();
            OverlayLogger logger = OverlayLogger.from(UiTestLensLogger.builder().sink(new TraceLogSink(session)).build());
            return new UiLocator(driver, TARGET, "Target", new JsOverlayDebug(driver, config), options, logger, System::nanoTime);
        }

        TraceEvent wait(TraceStatus status) {
            List<TraceEvent> events = session.events().stream()
                    .filter(event -> "WAIT".equals(event.attributes().get("uiEventType")) && event.status() == status).toList();
            assertEquals(1, events.size());
            return events.get(0);
        }

        Map<String, String> failedWait() { return wait(TraceStatus.FAILED).attributes(); }
    }
}
