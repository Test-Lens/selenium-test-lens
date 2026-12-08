package io.github.testlens;

import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthGuard;
import org.openqa.selenium.*;
import org.openqa.selenium.support.ui.WebDriverWait;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;

public class OverlayWait {

    private final WebDriver driver;
    private final WebDriverWait wait;
    private final JsOverlayDebug overlay;
    private final OverlayLogger logger;
    private final Clock clock;
    private final LongSupplier nanoTicker;
    private final String waitSession = UUID.randomUUID().toString();
    private final AtomicLong waitSequence = new AtomicLong();

    public OverlayWait(WebDriver driver,
                       Duration timeout,
                       JsOverlayDebug overlay,
                       OverlayLogger logger) {
        this(driver, timeout, overlay, logger, Clock.systemDefaultZone());
    }

    public OverlayWait(WebDriver driver,
                       Duration timeout,
                       JsOverlayDebug overlay) {
        this(driver, timeout, overlay, OverlayLogger.noop(), Clock.systemDefaultZone());
    }

    OverlayWait(WebDriver driver,
                Duration timeout,
                JsOverlayDebug overlay,
                OverlayLogger logger,
                Clock clock) {
        this(driver, timeout, overlay, logger, clock, System::nanoTime);
    }

    /**
     * @param clock wall clock used only for event timestamps
     * @param nanoTicker monotonic time source used for durations
     */
    OverlayWait(WebDriver driver,
                Duration timeout,
                JsOverlayDebug overlay,
                OverlayLogger logger,
                Clock clock,
                LongSupplier nanoTicker) {
        this.driver = driver;
        this.wait = new WebDriverWait(driver, timeout);
        this.overlay = overlay;
        this.logger = logger != null ? logger : OverlayLogger.noop();
        this.clock = clock != null ? clock : Clock.systemDefaultZone();
        this.nanoTicker = nanoTicker != null ? nanoTicker : System::nanoTime;
    }


    private WebElement waitInteractable(By by, long timeoutMs, String what) {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));

        while (System.nanoTime() - deadlineNanos < 0) {
            try {
                WebElement el = driver.findElement(by);

                if (!el.isDisplayed() || !el.isEnabled()) {
                    pauseBeforeNextPoll(120);
                    continue;
                }

                // Real-world interactivity: pointer-events/visibility/opacity + elementFromPoint.
                Boolean ok = (Boolean) ((JavascriptExecutor) driver).executeScript(
                        "var e=arguments[0];" +
                                "if(!e) return false;" +
                                "var cs=getComputedStyle(e);" +
                                "if(cs.pointerEvents==='none' || cs.visibility==='hidden' || cs.opacity==='0') return false;" +
                                "var r=e.getBoundingClientRect();" +
                                "if(r.width<2 || r.height<2) return false;" +
                                "var x=r.left + Math.min(r.width-1, Math.max(1, r.width/2));" +
                                "var y=r.top  + Math.min(r.height-1, Math.max(1, r.height/2));" +
                                "var top=document.elementFromPoint(x,y);" +
                                "return top===e || (top && e.contains(top));",
                        el
                );

                if (Boolean.TRUE.equals(ok)) {
                    return el; // Return the freshly resolved element.
                }

                pauseBeforeNextPoll(120);
            } catch (NoSuchElementException e) {
                pauseBeforeNextPoll(120);
            } catch (StaleElementReferenceException e) {
                // Expected with React re-renders: keep waiting and resolve a fresh element on the next poll.
                pauseBeforeNextPoll(120);
            }
        }

        throw new NoSuchElementException("Not interactable within timeout: " + what + " | locator=" + by);
    }

    private void pauseBeforeNextPoll(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new WebDriverException("Wait interrupted", ie);
        }
    }


    public <T> T until(Function<? super WebDriver, T> condition, String description) {
        final String desc = (description == null || description.isBlank()) ? "waiting..." : description;
        final String waitId = waitSession + ":" + waitSequence.incrementAndGet();
        final long startedNanos = nanoTicker.getAsLong();

        safeLog(UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.WAIT)
                .status(UiTestLensStatus.STARTED)
                .message("WAIT STARTED | " + desc)
                .step("WAIT: " + desc)
                .action("wait")
                .metadata("description", desc)
                .metadata("waitId", waitId)
                .build());

        if (!Thread.currentThread().isInterrupted()) {
            // A canceled wait ends below without evaluating the condition; do not start the HUD in the browser.
            safeOverlay(() -> {
                overlay.ensureWaitHudInjected();
                overlay.setStep("WAIT: " + desc);
                overlay.waitHudStart(desc, waitId);
            });
        }

        PageHealthGuard healthGuard = overlay == null ? null : overlay.pageHealthGuard();
        PageHealthGuard.Checkpoint health = healthGuard == null ? null
                : healthGuard.checkpoint("overlayWait", desc, 0L);
        WaitHudOutcome outcome = WaitHudOutcome.ERROR;
        try {
            T result = wait.until(currentDriver -> {
                if (Thread.currentThread().isInterrupted()) {
                    throw new WebDriverException("Wait interrupted");
                }
                T value;
                try {
                    value = condition.apply(currentDriver);
                } catch (NotFoundException miss) {
                    if (health != null) health.afterMiss(miss);
                    throw miss;
                }
                if (health != null && (value == null || Boolean.FALSE.equals(value))) health.afterMiss();
                return value;
            });
            outcome = WaitHudOutcome.DONE;
            return result;

        } catch (TimeoutException e) {
            RuntimeException translated = health == null ? e : health.beforeFailure(e);
            if (translated instanceof PageHealthException) throw translated;
            outcome = WaitHudOutcome.TIMEOUT;
            throw e;

        } finally {
            long elapsedNanos = Math.max(0L, nanoTicker.getAsLong() - startedNanos);
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(elapsedNanos);
            Instant completedAt = clock.instant();
            boolean canceled = Thread.currentThread().isInterrupted();

            String duration = formatDuration(elapsedMs); // mm:ss.SSS
            String tag = "[WAIT][" + outcome.name() + "]"; // for example [WAIT][DONE]
            String msg = tag + " " + desc + " | duration=" + duration + " | elapsedMs=" + elapsedMs;

            // The HUD stop event is the single terminal wait event of the presentation channel. It carries the
            // real outcome and the formatted message that previously required a separate HUD log entry.
            WaitHudOutcome finalOutcome = outcome;
            safeOverlay(() -> overlay.waitHudStop(finalOutcome.name() + ": " + desc, msg, finalOutcome, waitId,
                    elapsedNanos, !canceled));
            if (!canceled) {
                // A canceled scenario must not issue further browser commands for presentation only.
                safeOverlay(() -> overlay.forceHideWaitHud());
            }

            safeLog(finalOutcome, desc, duration, elapsedMs, elapsedNanos, completedAt, waitId, canceled);
        }

    }

    private static String formatDuration(long ms) {
        long total = Math.max(0, ms);
        long s = total / 1000;
        long mm = s / 60;
        long ss = s % 60;
        long mmm = total % 1000;
        return String.format("%02d:%02d.%03d", mm, ss, mmm);
    }


    private void safeOverlay(Runnable r) {
        if (overlay == null) return;
        try { r.run(); } catch (Exception ignored) {}
    }

    private void safeLog(WaitHudOutcome outcome, String desc, String duration, long elapsedMs, long elapsedNanos,
                         Instant timestamp, String waitId, boolean canceled) {
        String msg = "WAIT " + outcome.name() + " | " + desc + " | duration=" + duration + " | elapsedMs=" + elapsedMs;
        UiTestLensEventType eventType = outcome == WaitHudOutcome.ERROR
                ? UiTestLensEventType.ERROR
                : UiTestLensEventType.WAIT;

        safeLog(UiTestLensLogEntry.builder()
                .timestamp(timestamp)
                .level(outcome.level())
                .eventType(eventType)
                .status(outcome.status())
                .message(msg)
                .step("WAIT: " + desc)
                .action("wait")
                .metadata("description", desc)
                .metadata("duration", duration)
                .metadata("elapsedMs", String.valueOf(elapsedMs))
                .metadata("durationNanos", String.valueOf(elapsedNanos))
                .metadata("status", outcome.name())
                .metadata("waitId", waitId)
                .metadata("canceled", String.valueOf(canceled))
                .build());
    }

    private void safeLog(UiTestLensLogEntry entry) {
        try {
            logger.emit(entry);
        } catch (Exception ignored) {}
    }

    private static String fmtMs(long ms) {
        long total = Math.max(0, ms);
        long s = total / 1000;
        long mm = s / 60;
        long ss = s % 60;
        long mmm = total % 1000;
        return String.format("%02d:%02d.%03d", mm, ss, mmm);
    }

}
