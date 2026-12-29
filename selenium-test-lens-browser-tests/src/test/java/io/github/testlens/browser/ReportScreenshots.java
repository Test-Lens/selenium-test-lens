package io.github.testlens.browser;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chromium.HasCdp;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/** Full-page screenshots of generated reports through Chrome DevTools, with a chosen width and color scheme. */
final class ReportScreenshots {
    private ReportScreenshots() {}

    static void capture(WebDriver driver, Path html, Path png, int width, String colorScheme) throws IOException {
        if (!(driver instanceof HasCdp cdp)) throw new IllegalStateException("Report screenshots need a Chromium driver");
        cdp.executeCdpCommand("Emulation.setEmulatedMedia", Map.of("features",
                List.of(Map.of("name", "prefers-color-scheme", "value", colorScheme))));
        metrics(cdp, width, 900);
        driver.get(html.toUri().toString());
        long height = ((Number) ((JavascriptExecutor) driver)
                .executeScript("return Math.ceil(document.documentElement.scrollHeight)")).longValue();
        int captured = (int) Math.max(600, Math.min(height, 15_000));
        metrics(cdp, width, captured);
        // Chrome repeats the top of the page in a capture taller than its largest texture, so a very long report is
        // clipped to the part that fits instead.
        Map<String, Object> shot = cdp.executeCdpCommand("Page.captureScreenshot",
                Map.of("format", "png", "captureBeyondViewport", true,
                        "clip", Map.of("x", 0, "y", 0, "width", width, "height", captured, "scale", 1)));
        Files.write(png, Base64.getDecoder().decode((String) shot.get("data")));
    }

    /** Opens a report at a phone width and returns the texts of flow labels that reach past the right edge of the page. */
    @SuppressWarnings("unchecked")
    static List<String> clippedOnPhone(WebDriver driver, Path html) {
        if (!(driver instanceof HasCdp cdp)) throw new IllegalStateException("Report screenshots need a Chromium driver");
        metrics(cdp, 375, 900);
        try {
            driver.get(html.toUri().toString());
            return (List<String>) ((JavascriptExecutor) driver).executeScript("""
                    document.querySelectorAll('[data-flow] details').forEach(details => { details.open = true; });
                    const edge = document.documentElement.clientWidth + 1;
                    return Array.from(document.querySelectorAll('[data-flow] .tl-node-sum *, [data-flow-action], [data-flow-toggle]'))
                        .filter(element => element.offsetParent !== null && element.getBoundingClientRect().right > edge)
                        .map(element => (element.textContent || element.className).trim().slice(0, 60));
                    """);
        } finally {
            cdp.executeCdpCommand("Emulation.clearDeviceMetricsOverride", Map.of());
        }
    }

    private static void metrics(HasCdp cdp, int width, int height) {
        cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride", Map.of("width", width, "height", height,
                "deviceScaleFactor", 1, "mobile", width < 600));
    }
}
