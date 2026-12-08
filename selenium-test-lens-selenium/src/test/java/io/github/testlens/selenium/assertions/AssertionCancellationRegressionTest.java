package io.github.testlens.selenium.assertions;

import io.github.testlens.JsOverlayDebug;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.InMemoryLogSink;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code LockSupport.parkNanos} returns immediately while the interrupt flag is set. These tests prove that a
 * canceled polling assertion stops instead of spinning against the browser until its deadline.
 */
class AssertionCancellationRegressionTest {

    @AfterEach
    void clearInterruptFlag() {
        Thread.interrupted();
    }

    @Test
    void canceledElementAssertionStopsPollingAndReportsOneFailure() {
        AtomicInteger visibilityReads = new AtomicInteger();
        WebDriver driver = driver(visibilityReads, 2, null);
        JsOverlayDebug overlay = new JsOverlayDebug(driver);
        UiAssertionOptions options = UiAssertionOptions.builder()
                .timeout(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).build();

        long started = System.nanoTime();
        WebDriverException failure = assertThrows(WebDriverException.class,
                () -> overlay.locator(By.id("panel")).expect(options).toBeVisible());
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be preserved");
        assertInstanceOf(InterruptedException.class, failure.getCause());
        assertEquals(2, visibilityReads.get(), "no browser read after cancellation");
        assertTrue(elapsedMs < 10_000, "canceled assertion must not wait for its deadline: " + elapsedMs);
    }

    @Test
    void canceledPageAssertionStopsPollingAndReportsOneFailure() {
        AtomicInteger urlReads = new AtomicInteger();
        WebDriver driver = driver(null, -1, urlReads);
        InMemoryLogSink sink = new InMemoryLogSink();
        OverlayLogger logger = OverlayLogger.from(UiTestLensLogger.builder().build()).withSink(sink);
        UiAssertionOptions options = UiAssertionOptions.builder()
                .timeout(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).build();

        long started = System.nanoTime();
        WebDriverException failure = assertThrows(WebDriverException.class,
                () -> new UiPageExpect(driver, options, logger).toHaveUrl("https://example.test/ready"));
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);

        assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be preserved");
        assertInstanceOf(InterruptedException.class, failure.getCause());
        assertEquals(2, urlReads.get(), "no browser read after cancellation");
        assertEquals(1, sink.entries().stream()
                .filter(entry -> entry.eventType() == UiTestLensEventType.ASSERTION_FAILED).count());
        assertEquals(0, sink.entries().stream()
                .filter(entry -> entry.eventType() == UiTestLensEventType.ASSERTION_PASSED).count());
        assertTrue(elapsedMs < 10_000, "canceled assertion must not wait for its deadline: " + elapsedMs);
    }

    /** Driver that interrupts the calling thread on the configured read and keeps the condition unsatisfied. */
    private static WebDriver driver(AtomicInteger visibilityReads, int interruptOnVisibilityRead,
                                    AtomicInteger urlReads) {
        WebElement hidden = (WebElement) Proxy.newProxyInstance(
                AssertionCancellationRegressionTest.class.getClassLoader(), new Class<?>[]{WebElement.class},
                (proxy, method, args) -> {
                    if ("isDisplayed".equals(method.getName())) {
                        if (visibilityReads.incrementAndGet() == interruptOnVisibilityRead) {
                            Thread.currentThread().interrupt();
                        }
                        return false;
                    }
                    return objectOrDefault(proxy, method.getName(), method.getReturnType(), args);
                });
        return (WebDriver) Proxy.newProxyInstance(AssertionCancellationRegressionTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "findElement":
                            return hidden;
                        case "getCurrentUrl":
                            if (urlReads.incrementAndGet() == 2) Thread.currentThread().interrupt();
                            return "https://example.test/loading";
                        default:
                            return objectOrDefault(proxy, method.getName(), method.getReturnType(), args);
                    }
                });
    }

    private static Object objectOrDefault(Object proxy, String name, Class<?> type, Object[] args) {
        if ("toString".equals(name)) return "cancellation-driver";
        if ("hashCode".equals(name)) return System.identityHashCode(proxy);
        if ("equals".equals(name)) return proxy == args[0];
        if (type == boolean.class) return false;
        if (type == int.class || type == long.class) return 0;
        return null;
    }
}
