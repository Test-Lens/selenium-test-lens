package io.github.testlens.browser;

import io.github.testlens.selenium.network.NetworkCaptureMode;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.network.NetworkDiagnosticsOptions;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Opt-in, non-CI measurement of what starting and stopping a BiDi network capture costs. Enable with
 * {@code -Dperf.captureStart=true}. The default variant uses only API that exists since 0.7.0, so the same file
 * measures an older checkout for a before/after comparison. {@code -Dperf.captureStart.variant=recovery} selects the
 * 0.7.1 availability policy {@code REQUIRED} with the maximum number of start attempts through reflection: on a
 * healthy session it must cost the same as the default, because recovery only acts after a failed attempt.
 */
class NetworkCaptureStartPerformanceIT {
    private static final int WARMUPS = Integer.getInteger("perf.warmups", 5);
    private static final int ITERATIONS = Integer.getInteger("perf.iterations", 60);

    @Test
    void measuresStartAndStopOfAHealthyCapture() throws Exception {
        Assumptions.assumeTrue(Boolean.getBoolean("perf.captureStart"), "opt-in performance measurement");
        String variant = System.getProperty("perf.captureStart.variant", "default");
        NetworkDiagnosticsOptions options = options(variant);
        WebDriver driver = BrowserTestHarness.createBiDiDriver();
        long[] start = new long[ITERATIONS];
        long[] stop = new long[ITERATIONS];
        try {
            driver.get("data:text/html,<title>Capture start performance</title>");
            NetworkDiagnostics network = new NetworkDiagnostics(driver);
            for (int iteration = -WARMUPS; iteration < ITERATIONS; iteration++) {
                long before = System.nanoTime();
                network.start(options);
                long started = System.nanoTime();
                assertTrue(network.isStarted(), "the capture must start on a healthy session");
                long beforeStop = System.nanoTime();
                network.stop();
                long stopped = System.nanoTime();
                if (iteration >= 0) {
                    start[iteration] = started - before;
                    stop[iteration] = stopped - beforeStop;
                }
            }
        } finally {
            driver.quit();
        }
        List<String> lines = new ArrayList<>();
        lines.add("variant,phase,iterations,medianMillis,p90Millis,minMillis,maxMillis");
        lines.add(line(variant, "start", start));
        lines.add(line(variant, "stop", stop));
        lines.forEach(line -> System.out.println("CAPTURE_START_PERF " + line));
        Path output = Path.of(System.getProperty("perf.output", "target/perf"));
        Files.createDirectories(output);
        Files.write(output.resolve("capture-start-" + variant + ".csv"), lines, StandardCharsets.UTF_8);
    }

    private static NetworkDiagnosticsOptions options(String variant) throws Exception {
        NetworkDiagnosticsOptions.Builder builder = NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI);
        if (variant.equals("recovery")) {
            Class<?> availability = Class.forName("io.github.testlens.selenium.network.NetworkCaptureAvailability");
            Method setAvailability = builder.getClass().getMethod("availability", availability);
            setAvailability.invoke(builder, availability.getField("REQUIRED").get(null));
            builder.getClass().getMethod("maxStartAttempts", int.class).invoke(builder, 3);
        } else if (!variant.equals("default")) {
            throw new IOException("Unknown perf.captureStart.variant: " + variant);
        }
        return builder.build();
    }

    private static String line(String variant, String phase, long[] nanos) {
        long[] sorted = nanos.clone();
        Arrays.sort(sorted);
        return String.format(Locale.ROOT, "%s,%s,%d,%.2f,%.2f,%.2f,%.2f", variant, phase, sorted.length,
                sorted[sorted.length / 2] / 1e6, sorted[(int) Math.floor((sorted.length - 1) * 0.9)] / 1e6,
                sorted[0] / 1e6, sorted[sorted.length - 1] / 1e6);
    }
}
