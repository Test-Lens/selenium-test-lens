package io.github.testlens;

import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.steps.UiStepResult;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A step that performs real work must expose its measured duration in the result, trace, JSON and HTML report,
 * while a descriptive step with an empty body may legitimately measure close to zero.
 */
class StepDurationTimelineRegressionTest {
    private static final Duration WORK = Duration.ofMillis(40);

    @Test
    void realStepDurationSurvivesResultTraceJsonAndHtml() {
        armStalePermit();
        JsOverlayDebug overlay = new JsOverlayDebug(driver());
        UiTestLensSession session = overlay.startSession("step durations");

        UiStepResult real = overlay.step("real work", StepDurationTimelineRegressionTest::work);
        UiStepResult descriptive = overlay.step("descriptive", () -> { });

        assertTrue(real.elapsed().compareTo(WORK) >= 0, "result elapsed " + real.elapsed());
        assertFalse(descriptive.elapsed().isNegative());
        TraceEvent passed = stepPassed(session, "real work");
        assertTrue(passed.duration().compareTo(WORK) >= 0, "trace duration " + passed.duration());
        long millis = passed.duration().toMillis();
        assertTrue(session.exportJson().contains("\"durationMs\":" + millis), "JSON duration");
        assertTrue(session.exportHtml().contains(">" + millis + " ms<"), "HTML duration");
    }

    @Test
    void failedStepKeepsMeasuredDurationAndClosesTheScope() {
        armStalePermit();
        JsOverlayDebug overlay = new JsOverlayDebug(driver());
        UiTestLensSession session = overlay.startSession("failed step durations");

        assertThrows(IllegalStateException.class, () -> overlay.step("failing work", () -> {
            work();
            throw new IllegalStateException("boom");
        }));

        TraceEvent failed = session.events().stream()
                .filter(event -> event.type() == TraceEventType.STEP_FAILED)
                .filter(event -> "failing work".equals(event.name()))
                .findFirst().orElseThrow();
        assertTrue(failed.duration().compareTo(WORK) >= 0, "trace duration " + failed.duration());
        assertEquals(1, session.events().stream().filter(event -> event.type() == TraceEventType.STEP_STARTED).count());
    }

    /**
     * Spends {@link #WORK} for real. {@link LockSupport#parkNanos(long)} alone may return at once, for example when an
     * earlier test in the same thread left a park permit. That happened in CI, where a 40 ms body measured 0.6 ms.
     */
    private static void work() {
        long deadline = System.nanoTime() + WORK.toNanos();
        for (long left = WORK.toNanos(); left > 0; left = deadline - System.nanoTime()) LockSupport.parkNanos(left);
    }

    /** Reproduces the CI condition deterministically: the first park of this thread returns immediately. */
    private static void armStalePermit() {
        LockSupport.unpark(Thread.currentThread());
    }

    private static TraceEvent stepPassed(UiTestLensSession session, String name) {
        return session.events().stream()
                .filter(event -> event.type() == TraceEventType.STEP_PASSED)
                .filter(event -> name.equals(event.name()))
                .findFirst().orElseThrow();
    }

    private static WebDriver driver() {
        return (WebDriver) Proxy.newProxyInstance(StepDurationTimelineRegressionTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    if ("toString".equals(method.getName())) return "step-driver";
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    if (type == long.class || type == int.class) return 0;
                    return null;
                });
    }
}
