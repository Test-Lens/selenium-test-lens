package io.github.testlens.browser;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Captures documentation media from a real Page Health Guard run: the browser error page, the exception message and
 * the HTML report of the same session. Output goes to {@code target/page-health-guard/media}.
 */
class PageHealthMediaCaptureIT {
    /** Documentation is written in English; the browser UI language follows that, not the machine locale. */
    private static WebDriver createEnglishDriver() {
        if (!"chrome".equals(BrowserTestHarness.browserName())) return BrowserTestHarness.createDriver();
        org.openqa.selenium.chrome.ChromeOptions options = new org.openqa.selenium.chrome.ChromeOptions();
        String binary = System.getProperty("test.chrome.binary", "").trim();
        if (!binary.isEmpty()) options.setBinary(binary);
        options.addArguments("--headless=new", "--window-size=1280,900", "--lang=en-US", "--no-sandbox");
        options.setExperimentalOption("prefs", java.util.Map.of("intl.accept_languages", "en-US,en"));
        return new org.openqa.selenium.chrome.ChromeDriver(options);
    }

    @Test
    void captureConnectionRefusedEvidence() throws Exception {
        Path media = Path.of("target", "page-health-guard", "media", BrowserTestHarness.browserName());
        Files.createDirectories(media);
        WebDriver driver = createEnglishDriver();
        try {
            String url = PageHealthFixtureServer.refusedUrl();
            try {
                driver.get(url);
            } catch (WebDriverException navigationFailure) {
                // Chrome and Firefox may report the network error on navigation; the error page is still shown.
            }
            Files.write(media.resolve("browser-error-page.png"), ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES));

            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                    .screenshotOnFailure(false)
                    .locatorOptions(UiLocatorOptions.builder().timeout(Duration.ofSeconds(10))
                            .pollInterval(Duration.ofMillis(100)).build())
                    .pageHealth(PageHealthOptions.defaults())
                    .build());
            UiTestLensSession session = lens.startSession("checkout with the application server stopped");
            PageHealthException failure = assertThrows(PageHealthException.class,
                    () -> lens.locator(By.id("submit"), "Submit button").click());
            Files.writeString(media.resolve("page-health-exception.txt"), failure.getMessage() + "\n", StandardCharsets.UTF_8);
            lens.finishFailed(failure);

            Path report = session.exportHtml(media.resolve("report.html")).toAbsolutePath();
            driver.get(report.toUri().toString());
            org.openqa.selenium.WebElement event = driver.findElements(By.xpath("//*[contains(normalize-space(.), 'PAGE HEALTH FAILURE') and not(*[contains(normalize-space(.), 'PAGE HEALTH FAILURE')])]")).stream().findFirst().orElseThrow();
            ((org.openqa.selenium.JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block: 'center'});", event);
            Files.write(media.resolve("html-report.png"), ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES));
            String html = Files.readString(report, StandardCharsets.UTF_8);
            assertTrue(html.contains("PAGE HEALTH FAILURE"), "the report shows the page health failure");
        } finally {
            driver.quit();
        }
    }
}
