package io.github.testlens;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.InMemoryLogSink;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceJsonExporter;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.TraceHtmlExporter;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Regression coverage for wait outcomes that were previously reported as PASSED by the HUD stop event. */
class OverlayWaitOutcomeRegressionTest {

    @Test
    void successfulWaitRecordsOnePassedTerminalEventWithMeasuredDuration() {
        Fixture fixture = new Fixture();
        String result = fixture.wait(Duration.ofSeconds(1), steppingTicker(1_250_000_000L))
                .until(driver -> "ready", "dashboard ready");

        assertEquals("ready", result);
        TraceEvent terminal = fixture.singleTerminalWaitEvent();
        assertEquals(TraceStatus.PASSED, terminal.status());
        assertEquals("DONE", terminal.attributes().get("metadata.outcome"));
        assertEquals(Duration.ofMillis(1250), terminal.duration());
        assertTrue(terminal.message().startsWith("[WAIT][DONE] dashboard ready"), terminal.message());
        assertNoFailedWaitEvents(fixture.session);
    }

    @Test
    void timedOutWaitIsFailedWarningAndNeverPassed() {
        Fixture fixture = new Fixture();

        assertThrows(TimeoutException.class, () -> fixture.wait(Duration.ofMillis(50), System::nanoTime)
                .until(driver -> false, "never ready"));

        TraceEvent terminal = fixture.singleTerminalWaitEvent();
        assertEquals(TraceStatus.FAILED, terminal.status());
        assertEquals("WARN", terminal.attributes().get("logLevel"));
        assertEquals("TIMEOUT", terminal.attributes().get("metadata.outcome"));
        assertNoPassedWaitEvents(fixture.session);
        assertEquals("FAILED", fixture.userChannelTerminal().status().name());
    }

    @Test
    void failingConditionIsFailedErrorAndNeverPassed() {
        Fixture fixture = new Fixture();

        IllegalStateException failure = assertThrows(IllegalStateException.class, () -> fixture
                .wait(Duration.ofSeconds(1), System::nanoTime)
                .until(driver -> { throw new IllegalStateException("broken condition"); }, "broken"));

        assertEquals("broken condition", failure.getMessage());
        TraceEvent terminal = fixture.singleTerminalWaitEvent();
        assertEquals(TraceStatus.FAILED, terminal.status());
        assertEquals("ERROR", terminal.attributes().get("logLevel"));
        assertEquals("ERROR", terminal.attributes().get("metadata.outcome"));
        assertNoPassedWaitEvents(fixture.session);
    }

    @Test
    void canceledWaitReportsFailureWithoutFurtherHudBrowserCommands() {
        Fixture fixture = new Fixture();
        OverlayWait wait = fixture.wait(Duration.ofSeconds(5), System::nanoTime);
        fixture.scripts.clear();
        Thread.currentThread().interrupt();
        try {
            assertThrows(WebDriverException.class, () -> wait.until(driver -> true, "canceled wait"));
            assertTrue(Thread.currentThread().isInterrupted(), "interrupt flag must be preserved");
        } finally {
            Thread.interrupted();
        }

        TraceEvent terminal = fixture.singleTerminalWaitEvent();
        assertEquals(TraceStatus.FAILED, terminal.status());
        assertEquals("false", terminal.attributes().get("metadata.browserIndicatorUpdated"));
        assertEquals(List.of(), fixture.scripts, "a canceled wait must not issue browser commands");
        assertEquals("true", fixture.userChannelTerminal().metadata().get("canceled"));
    }

    @Test
    void htmlAndJsonReportsAgreeOnTimedOutWait() {
        Fixture fixture = new Fixture();
        assertThrows(TimeoutException.class, () -> fixture.wait(Duration.ofMillis(30), System::nanoTime)
                .until(driver -> null, "missing panel"));

        String html = new TraceHtmlExporter().export(fixture.session);
        String json = new TraceJsonExporter().export(fixture.session);
        assertTrue(html.contains("<span>PASS</span><strong>0</strong>"), "no passed events expected in HTML summary");
        assertTrue(html.contains("[WAIT][TIMEOUT] missing panel"));
        assertTrue(json.contains("[WAIT][TIMEOUT] missing panel"));
        assertFalse(json.contains("Wait HUD stopped"), "the legacy always-passed stop message must not be used");
    }

    @Test
    void publicWaitHudStopKeepsHistoricalPassedBehavior() {
        Fixture fixture = new Fixture();
        fixture.overlay.waitHudStop("manual", 42);

        TraceEvent stop = fixture.session.events().stream()
                .filter(event -> "waitHud.stop".equals(event.attributes().get("action")))
                .findFirst().orElseThrow();
        assertEquals(TraceStatus.PASSED, stop.status());
        assertEquals("Wait HUD stopped: manual", stop.message());
    }

    private static void assertNoPassedWaitEvents(UiTestLensSession session) {
        assertTrue(session.events().stream().noneMatch(event -> event.status() == TraceStatus.PASSED),
                () -> "unexpected PASSED events: " + session.events());
    }

    private static void assertNoFailedWaitEvents(UiTestLensSession session) {
        assertTrue(session.events().stream().noneMatch(event ->
                event.status() == TraceStatus.FAILED || event.status() == TraceStatus.ERROR));
    }

    private static LongSupplier steppingTicker(long stepNanos) {
        AtomicLong calls = new AtomicLong();
        return () -> calls.getAndIncrement() * stepNanos;
    }

    private static final class Fixture {
        final List<String> scripts = new CopyOnWriteArrayList<>();
        final JsOverlayDebug overlay = new JsOverlayDebug(driver(scripts));
        final UiTestLensSession session = overlay.startSession("overlay wait outcome");
        final InMemoryLogSink userSink = new InMemoryLogSink();

        OverlayWait wait(Duration timeout, LongSupplier ticker) {
            OverlayLogger logger = OverlayLogger.from(UiTestLensLogger.builder().build()).withSink(userSink);
            return new OverlayWait(overlay.getDriver(), timeout, overlay, logger, Clock.systemUTC(), ticker);
        }

        TraceEvent singleTerminalWaitEvent() {
            List<TraceEvent> terminal = session.events().stream()
                    .filter(event -> "WAIT".equals(event.attributes().get("uiEventType")))
                    .filter(event -> event.status() != TraceStatus.STARTED)
                    .toList();
            assertEquals(1, terminal.size(), () -> "expected one terminal wait event: " + terminal);
            return terminal.get(0);
        }

        UiTestLensLogEntry userChannelTerminal() {
            return userSink.entries().stream()
                    .filter(entry -> entry.status() == UiTestLensStatus.PASSED || entry.status() == UiTestLensStatus.FAILED)
                    .reduce((first, second) -> second).orElseThrow();
        }
    }

    private static WebDriver driver(List<String> scripts) {
        return (WebDriver) Proxy.newProxyInstance(
                OverlayWaitOutcomeRegressionTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class},
                (proxy, method, args) -> {
                    if ("executeScript".equals(method.getName())) {
                        scripts.add(String.valueOf(args[0]));
                        return null;
                    }
                    if ("toString".equals(method.getName())) return "overlay-wait-driver";
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    if (type == long.class || type == int.class) return 0;
                    return null;
                });
    }
}
