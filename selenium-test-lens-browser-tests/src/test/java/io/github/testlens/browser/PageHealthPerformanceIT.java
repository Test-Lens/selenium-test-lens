package io.github.testlens.browser;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.locator.UiLocatorException;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Performance acceptance criteria P1-P7 of docs/maintainers/page-health-guard-performance-0.6.0.md. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PageHealthPerformanceIT {
    private static final By SUBMIT = By.id("submit");
    private static final int WARMUP = 30;
    private static final int MEASURED = 300;
    private static final int BLOCK = 25;
    private static final String PROBE_MARKER = "var sigs = arguments[0]";

    private PageHealthFixtureServer server;
    private BrowserTestHarness.ExecutorCommandMetrics metrics;
    private WebDriver driver;
    private Path output;

    @BeforeAll
    void start() throws IOException {
        server = new PageHealthFixtureServer();
        metrics = new BrowserTestHarness.ExecutorCommandMetrics();
        driver = BrowserTestHarness.createDriver(metrics);
        output = Path.of("target", "page-health-guard", "performance-" + BrowserTestHarness.browserName() + ".tsv");
        Files.createDirectories(output.getParent());
        Files.writeString(output, "criterion\tmetric\tvalue\n", StandardCharsets.UTF_8);
    }

    @AfterAll
    void stop() {
        if (driver != null) driver.quit();
        if (server != null) server.close();
    }

    @Test
    void p1p2p3SuccessPath() {
        driver.get(server.url("/ok"));
        TestLens disabled = lens(PageHealthOptions.disabled(), Duration.ofSeconds(10));
        TestLens enabled = lens(PageHealthOptions.defaults(), Duration.ofSeconds(10));
        for (int i = 0; i < WARMUP; i++) {
            disabled.locator(SUBMIT).click();
            enabled.locator(SUBMIT).click();
        }
        List<Long> disabledNanos = new ArrayList<>();
        List<Long> enabledNanos = new ArrayList<>();
        int disabledCommands = 0;
        int enabledCommands = 0;
        int enabledProbes = 0;
        for (int block = 0; block < MEASURED / BLOCK; block++) {
            metrics.reset();
            measure(disabled, disabledNanos);
            disabledCommands += metrics.total();
            metrics.reset();
            measure(enabled, enabledNanos);
            enabledCommands += metrics.total();
            enabledProbes += enabled.pageHealth().lastDiagnosis().isPresent() ? 1 : 0;
        }
        long medianDisabled = percentile(disabledNanos, 50);
        long medianEnabled = percentile(enabledNanos, 50);
        long p95Disabled = percentile(disabledNanos, 95);
        long p95Enabled = percentile(enabledNanos, 95);
        record("P1", "commands per operation (DISABLED)", per(disabledCommands));
        record("P1", "commands per operation (default)", per(enabledCommands));
        record("P1", "page health diagnoses on success path", String.valueOf(enabledProbes));
        record("P2", "median ms (DISABLED)", ms(medianDisabled));
        record("P2", "median ms (default)", ms(medianEnabled));
        record("P2", "median overhead ms", ms(medianEnabled - medianDisabled));
        record("P3", "p95 ms (DISABLED)", ms(p95Disabled));
        record("P3", "p95 ms (default)", ms(p95Enabled));
        record("P3", "p95 overhead ms", ms(p95Enabled - p95Disabled));

        assertEquals(disabledCommands, enabledCommands, "P1: no extra WebDriver commands on the success path");
        assertEquals(0, enabledProbes, "P1: no probe on the success path");
        long allowed = Math.max(medianDisabled / 20, 2_000_000L);
        assertTrue(medianEnabled - medianDisabled <= allowed,
                "P2: median overhead " + ms(medianEnabled - medianDisabled) + " ms exceeds " + ms(allowed) + " ms");
    }

    @Test
    void p4DelayedElementUsesAtMostOneProbe() {
        TestLens disabled = lens(PageHealthOptions.disabled(), Duration.ofSeconds(10));
        TestLens enabled = lens(PageHealthOptions.defaults(), Duration.ofSeconds(10));
        int maxProbes = 0;
        for (int i = 0; i < 5; i++) {
            int withoutGuard = scriptsFor(disabled, "/delayed", SUBMIT);
            int withGuard = scriptsFor(enabled, "/delayed", SUBMIT);
            maxProbes = Math.max(maxProbes, withGuard - withoutGuard);
        }
        record("P4", "max probes for an element appearing after ~700 ms", String.valueOf(maxProbes));
        assertTrue(maxProbes <= 1, "P4: " + maxProbes + " probes");
    }

    @Test
    void p5DetectionLatencyOnBrowserErrorPage() throws IOException {
        List<Long> latencies = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            try {
                driver.get(PageHealthFixtureServer.refusedUrl());
            } catch (WebDriverException navigationFailure) {
                // Chrome and Firefox may report the network error on navigation.
            }
            TestLens lens = lens(PageHealthOptions.defaults(), Duration.ofSeconds(10));
            long started = System.nanoTime();
            try {
                lens.locator(SUBMIT).click();
            } catch (PageHealthException expected) {
                latencies.add(System.nanoTime() - started);
            }
        }
        assertEquals(10, latencies.size(), "every attempt must end with PageHealthException");
        long median = percentile(latencies, 50);
        long max = Collections.max(latencies);
        record("P5", "median detection ms", ms(median));
        record("P5", "max detection ms", ms(max));
        assertTrue(median < 1_500_000_000L && max < 3_000_000_000L, "P5: median " + ms(median) + " max " + ms(max));
    }

    @Test
    void p6p7ProbesDuringAMissOnAHealthyPage() {
        int withoutGuard = scriptsFor(lens(PageHealthOptions.disabled(), Duration.ofSeconds(3)), "/ok", By.id("missing"));
        int probes = scriptsFor(lens(PageHealthOptions.defaults(), Duration.ofSeconds(3)), "/ok", By.id("missing"))
                - withoutGuard;
        var script = metrics.snapshot().get("executeScript");
        record("P6", "executeScript calls during a 3 s miss (DISABLED)", String.valueOf(withoutGuard));
        record("P6", "probes during a 3 s miss", String.valueOf(probes));
        if (script != null && script.count() > 0) {
            record("P7", "mean executeScript ms during the miss (default)", ms(script.elapsedNanos() / script.count()));
        }
        assertTrue(probes <= 4, "P6: " + probes + " probes");
    }

    /** Loads the page, runs one click and returns the number of executeScript commands it caused. */
    private int scriptsFor(TestLens lens, String path, By target) {
        driver.get(server.url(path));
        metrics.reset();
        try {
            lens.locator(target).click();
        } catch (UiLocatorException expected) {
            // A miss on a healthy page keeps the ordinary timeout.
        }
        return metrics.count("executeScript");
    }

    private void measure(TestLens lens, List<Long> sink) {
        for (int i = 0; i < BLOCK; i++) {
            long started = System.nanoTime();
            lens.locator(SUBMIT).click();
            sink.add(System.nanoTime() - started);
        }
    }

    private TestLens lens(PageHealthOptions pageHealth, Duration timeout) {
        return TestLens.attach(driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false)
                .locatorOptions(UiLocatorOptions.builder().timeout(timeout).pollInterval(Duration.ofMillis(100))
                        .maxRetries(2).build())
                .pageHealth(pageHealth)
                .build());
    }

    private static long percentile(List<Long> values, int percentile) {
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index)));
    }

    private static String per(int commands) {
        return String.format(Locale.ROOT, "%.2f", commands / (double) MEASURED);
    }

    private static String ms(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1_000_000.0);
    }

    private void record(String criterion, String metric, String value) {
        try {
            Files.writeString(output, criterion + "\t" + metric + "\t" + value + "\n", StandardCharsets.UTF_8,
                    StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // Best effort evidence.
        }
    }
}
