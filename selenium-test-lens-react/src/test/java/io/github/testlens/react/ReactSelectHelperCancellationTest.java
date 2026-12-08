package io.github.testlens.react;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression coverage for the two React Select polling loops that previously swallowed
 * {@link InterruptedException} and kept polling until their deadlines.
 */
class ReactSelectHelperCancellationTest {

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void interruptionDuringOptionPollingStopsImmediatelyAndPreservesTheFlag() {
        ScriptedDriver scripted = new ScriptedDriver();
        scripted.interruptOnOptionPoll = 2;
        ReactSelectHelper helper = new ReactSelectHelper(scripted.driver());

        long started = System.nanoTime();
        WebDriverException failure = assertThrows(WebDriverException.class, () ->
                helper.pickByLabel(null, "Country", "Poland", "country", 30_000, ""));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be preserved");
        assertInstanceOf(InterruptedException.class, failure.getCause());
        assertEquals(2, scripted.optionPolls.get(), "no additional option poll after cancellation");
        assertEquals(List.of(), scripted.callsAfterInterruption, "no WebDriver command after cancellation");
        assertTrue(elapsedMs < 10_000, "cancellation must not wait for the 30 s deadline: " + elapsedMs);
    }

    @Test
    void interruptionDuringConfirmationPollingDoesNotTriggerRecoveryRetry() {
        ScriptedDriver scripted = new ScriptedDriver();
        scripted.optionClickSucceeds = true;
        scripted.interruptOnHiddenRead = 2;
        ReactSelectHelper helper = new ReactSelectHelper(scripted.driver());

        long started = System.nanoTime();
        WebDriverException failure = assertThrows(WebDriverException.class, () ->
                helper.pickByLabel(null, "Country", "Poland", "country", 30_000, ""));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be preserved");
        assertInstanceOf(InterruptedException.class, failure.getCause());
        assertEquals(2, scripted.hiddenReads.get(), "no further confirmation poll or recovery attempt");
        assertEquals(List.of(), scripted.callsAfterInterruption, "no WebDriver command after cancellation");
        assertTrue(elapsedMs < 10_000, "cancellation must not wait for the deadline: " + elapsedMs);
    }

    @Test
    void confirmationUsesTheSharedDeadlineInsteadOfAFreshEightSecondWindow() {
        ScriptedDriver scripted = new ScriptedDriver();
        scripted.optionClickSucceeds = true;
        ReactSelectHelper helper = new ReactSelectHelper(scripted.driver());

        long started = System.nanoTime();
        RuntimeException failure = assertThrows(RuntimeException.class, () ->
                helper.pickByLabel(null, "Country", "Poland", "country", 300, ""));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(failure.getMessage().contains("CONFIRM: Country"), failure.getMessage());
        assertTrue(scripted.hiddenReads.get() >= 1, "the hidden value must be evaluated at least once");
        assertTrue(elapsedMs < 6_000, "confirmation must honor the 300 ms budget, took " + elapsedMs + " ms");
    }

    /** Minimal scripted WebDriver for the React Select DOM contract used by {@code pickByLabel}. */
    private static final class ScriptedDriver {
        final AtomicInteger optionPolls = new AtomicInteger();
        final AtomicInteger hiddenReads = new AtomicInteger();
        final List<String> callsAfterInterruption = new CopyOnWriteArrayList<>();
        volatile int interruptOnOptionPoll = -1;
        volatile int interruptOnHiddenRead = -1;
        volatile boolean optionClickSucceeds;
        private volatile boolean interrupted;

        WebDriver driver() {
            return (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if (isObjectMethod(name)) return objectMethod(proxy, name, args);
                        recordAfterInterruption("driver." + name);
                        if ("findElement".equals(name)) return element((By) args[0]);
                        if ("executeScript".equals(name)) return script(String.valueOf(args[0]));
                        return defaultValue(method.getReturnType());
                    });
        }

        private Object script(String script) {
            if (script.contains("-option-")) {
                int poll = optionPolls.incrementAndGet();
                if (poll == interruptOnOptionPoll) interrupt();
                return optionClickSucceeds;
            }
            if (script.contains("aria-controls")) return "react-select-7";
            return null;
        }

        private WebElement element(By by) {
            boolean hidden = by.toString().contains("@type='hidden'");
            return (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebElement.class}, (proxy, method, args) -> {
                        String name = method.getName();
                        if (isObjectMethod(name)) return objectMethod(proxy, name, args);
                        recordAfterInterruption("element." + name);
                        if (hidden && "getAttribute".equals(name)) {
                            int read = hiddenReads.incrementAndGet();
                            if (read == interruptOnHiddenRead) interrupt();
                            return "";
                        }
                        return defaultValue(method.getReturnType());
                    });
        }

        private void interrupt() {
            interrupted = true;
            Thread.currentThread().interrupt();
        }

        private void recordAfterInterruption(String call) {
            if (interrupted) callsAfterInterruption.add(call);
        }

        private static boolean isObjectMethod(String name) {
            return "toString".equals(name) || "hashCode".equals(name) || "equals".equals(name);
        }

        private static Object objectMethod(Object proxy, String name, Object[] args) {
            return switch (name) {
                case "toString" -> "scripted-react-select";
                case "hashCode" -> System.identityHashCode(proxy);
                default -> proxy == args[0];
            };
        }

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == int.class || type == long.class) return 0;
            return null;
        }
    }
}
