package io.github.testlens.browser;

import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.events.EventFiringDecorator;
import org.openqa.selenium.support.events.WebDriverListener;

import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Opt-in, non-CI measurement of locator waits and actions. Enable with {@code -Dperf.locator=true}; add
 * {@code -Dtest.grid.url=http://host:4444} to run the same workload through Selenium Grid. It uses only API that
 * exists since 0.7.0, so the same file measures an older checkout for a before/after comparison.
 */
class LocatorWaitPerformanceIT {
    private static final int WARMUPS = Integer.getInteger("perf.warmups", 1);
    private static final int REPETITIONS = Integer.getInteger("perf.repetitions", 5);
    private static final int OPERATIONS = Integer.getInteger("perf.operations", 200);
    private static final int POLLED_WAITS = 20;
    private static final int FAILED_WAITS = 10;
    private static final String PAGE = "data:text/html,<title>Locator performance</title><main>"
            + "<button id='go' onclick=\"this.dataset.n=(+this.dataset.n||0)+1\">go</button><div id='ready'>ready</div>"
            + "<ul id='rows'><li class='row'>a</li><li class='row'>b</li></ul>"
            + "<div id='late' style='display:none'>late</div><div id='hidden' style='display:none'>hidden</div></main>"
            + "<script>window.showLate=function(ms){var e=document.getElementById('late');e.style.display='none';"
            + "setTimeout(function(){e.style.display='block'},ms)}</script>";

    @Test
    void measuresLocatorWaitsAndActions() throws IOException {
        Assumptions.assumeTrue(Boolean.getBoolean("perf.locator"), "opt-in performance measurement");
        String grid = System.getProperty("test.grid.url", "").trim();
        WebDriver raw = grid.isEmpty() ? BrowserTestHarness.createDriver()
                : new RemoteWebDriver(URI.create(grid).toURL(), new ChromeOptions().addArguments("--headless=new"));
        Counter counter = new Counter();
        WebDriver driver = new EventFiringDecorator<>(WebDriver.class, counter).decorate(raw);
        Map<String, List<Sample>> samples = new LinkedHashMap<>();
        long traceEvents = 0;
        try {
            for (int repetition = -WARMUPS; repetition < REPETITIONS; repetition++) {
                driver.get(PAGE);
                TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                        .locatorOptions(UiLocatorOptions.builder().timeout(Duration.ofMillis(300))
                                .pollInterval(Duration.ofMillis(50)).build())
                        .screenshotOnFailure(false)
                        .build());
                UiTestLensSession session = lens.startSession("locator performance " + repetition);
                boolean measured = repetition >= 0;
                record(samples, measured, "visible-satisfied", counter, OPERATIONS, () -> {
                    for (int i = 0; i < OPERATIONS; i++) lens.locator(By.id("ready"), "Ready").waitUntilVisible();
                });
                record(samples, measured, "count-satisfied", counter, OPERATIONS, () -> {
                    for (int i = 0; i < OPERATIONS; i++) lens.locator(By.cssSelector("#rows .row"), "Rows").waitUntilCountAtLeast(2);
                });
                record(samples, measured, "click", counter, OPERATIONS, () -> {
                    for (int i = 0; i < OPERATIONS; i++) lens.locator(By.id("go"), "Go").click();
                });
                record(samples, measured, "visible-after-150ms", counter, POLLED_WAITS, () -> {
                    for (int i = 0; i < POLLED_WAITS; i++) {
                        ((JavascriptExecutor) driver).executeScript("window.showLate(150)");
                        lens.locator(By.id("late"), "Late").waitUntilVisible();
                    }
                });
                record(samples, measured, "visible-timeout-300ms", counter, FAILED_WAITS, () -> {
                    for (int i = 0; i < FAILED_WAITS; i++) {
                        try {
                            lens.locator(By.id("hidden"), "Hidden").waitUntilVisible();
                            throw new AssertionError("the hidden element must not become visible");
                        } catch (RuntimeException expected) {
                            // The timeout path is what this phase measures.
                        }
                    }
                });
                if (measured) traceEvents = session.events().size();
                lens.finishPassed();
            }
        } finally {
            driver.quit();
        }
        Path output = Path.of(System.getProperty("perf.outputDir", "target/performance-audit")).toAbsolutePath().normalize();
        Files.createDirectories(output);
        List<String> lines = new ArrayList<>();
        lines.add("phase,operations,medianMillis,minMillis,maxMillis,millisPerOperation,commandsPerOperation");
        for (Map.Entry<String, List<Sample>> entry : samples.entrySet()) {
            List<Sample> sorted = entry.getValue().stream().sorted((a, b) -> Long.compare(a.nanos, b.nanos)).toList();
            Sample median = sorted.get(sorted.size() / 2);
            lines.add(String.format(java.util.Locale.ROOT, "%s,%d,%.1f,%.1f,%.1f,%.3f,%.2f", entry.getKey(), median.operations,
                    median.nanos / 1e6, sorted.get(0).nanos / 1e6, sorted.get(sorted.size() - 1).nanos / 1e6,
                    median.nanos / 1e6 / median.operations, (double) median.commands / median.operations));
        }
        lines.add("trace-events-per-session," + traceEvents);
        lines.add("target," + (grid.isEmpty() ? "local" : "grid") + ",repetitions," + REPETITIONS);
        Files.write(output.resolve("locator-performance.csv"), lines, StandardCharsets.UTF_8);
        lines.forEach(line -> System.out.println("[locator-performance] " + line));
    }

    private static void record(Map<String, List<Sample>> samples, boolean measured, String phase, Counter counter,
                               int operations, Runnable workload) {
        counter.commands.set(0);
        long started = System.nanoTime();
        workload.run();
        long elapsed = System.nanoTime() - started;
        if (measured) {
            samples.computeIfAbsent(phase, ignored -> new ArrayList<>()).add(new Sample(operations, elapsed, counter.commands.get()));
        }
    }

    private record Sample(int operations, long nanos, long commands) {}

    /** Counts every WebDriver and WebElement call that reaches the decorated driver. */
    private static final class Counter implements WebDriverListener {
        private final AtomicLong commands = new AtomicLong();

        @Override
        public void beforeAnyWebDriverCall(WebDriver driver, Method method, Object[] args) {
            commands.incrementAndGet();
        }

        @Override
        public void beforeAnyWebElementCall(org.openqa.selenium.WebElement element, Method method, Object[] args) {
            commands.incrementAndGet();
        }
    }
}
