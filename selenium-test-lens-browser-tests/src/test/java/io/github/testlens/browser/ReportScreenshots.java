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
        metrics(cdp, width, (int) Math.max(600, Math.min(height, 15_000)));
        Map<String, Object> shot = cdp.executeCdpCommand("Page.captureScreenshot",
                Map.of("format", "png", "captureBeyondViewport", true));
        Files.write(png, Base64.getDecoder().decode((String) shot.get("data")));
    }

    private static void metrics(HasCdp cdp, int width, int height) {
        cdp.executeCdpCommand("Emulation.setDeviceMetricsOverride", Map.of("width", width, "height", height,
                "deviceScaleFactor", 1, "mobile", width < 600));
    }
}
