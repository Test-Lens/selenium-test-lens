package io.github.testlens.browser;

import com.sun.net.httpserver.HttpServer;
import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.SensorFailure;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.selenium.assertions.UiAssertionError;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.HasCapabilities;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises final sensor failure correlation through actual Selenium polling and standalone HTML. */
class SensorFailureBrowserIT {
    @Test
    void timedOutVisibilityAssertionProducesOneConfirmedFinalSensorFailure() throws Exception {
        Path output = Path.of(System.getProperty("sensor.failure.output",
                "target/sensor-step-html-task/browser")).toAbsolutePath().normalize();
        Files.createDirectories(output);
        Path report = output.resolve("sensor-failure.html");
        byte[] page = """
                <!doctype html><html lang="en"><head><title>Sensor timeout fixture</title></head>
                <body><h1>Save status fixture</h1><div id="save-status" hidden>Saved</div></body></html>
                """.getBytes(StandardCharsets.UTF_8);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/fixture", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, page.length);
            try (var body = exchange.getResponseBody()) { body.write(page); }
        });
        server.createContext("/report", exchange -> {
            byte[] html = Files.readAllBytes(report);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, html.length);
            try (var body = exchange.getResponseBody()) { body.write(html); }
        });
        server.start();
        WebDriver driver = null;
        try {
            driver = BrowserTestHarness.createDriver();
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            driver.get(baseUrl + "/fixture");
            assertEquals(1, driver.findElements(By.id("save-status")).size());
            assertFalse(driver.findElement(By.id("save-status")).isDisplayed());
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .outputRoot(output.resolve("finalization"))
                    .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                    .screenshotOnFailure(false).build());
            var session = lens.startSession("Save visibility sensor browser smoke");
            session.markSensor(SensorMetadata.builder("save-visibility", "Save visibility sensor").build());
            Duration timeout = Duration.ofMillis(500);
            var options = UiAssertionOptions.builder().timeout(timeout)
                    .pollInterval(Duration.ofMillis(40)).build();
            long started = System.nanoTime();
            UiAssertionError original = assertThrows(UiAssertionError.class,
                    () -> lens.step("Save order", () -> lens.step("Verify saved status",
                            () -> lens.locator(By.id("save-status"), "Save status").expect(options).toBeVisible())));
            Duration observed = Duration.ofNanos(System.nanoTime() - started);
            String originalMessage = original.getMessage();
            Throwable originalCause = original.getCause();

            var result = lens.finishFailed(original);
            assertTrue(result.fullySuccessful(), result.diagnosticFailures().toString());
            assertEquals(TraceStatus.FAILED, session.metadata().status());
            assertEquals(originalMessage, original.getMessage());
            assertSame(originalCause, original.getCause());
            var failure = session.sensorFailure().orElseThrow();
            assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
            assertEquals(Optional.of(timeout), failure.configuredTimeout(),
                    "the final failure must retain the configured assertion timeout");
            var assertion = failure.assertion().orElseThrow();
            var step = failure.step().orElseThrow();
            assertEquals("Verify saved status", step.name());
            assertFalse(step.executionId().isBlank());
            assertEquals(List.of("Save order", "Verify saved status"), failure.stepPath().stream()
                    .map(SensorFailure.StepExecution::name).toList());
            assertEquals(step, failure.stepPath().get(1));
            assertEquals(2, failure.stepPath().stream().map(SensorFailure.StepExecution::executionId)
                    .distinct().count(), "each managed scope must identify its physical execution");
            assertTrue(failure.stepPathComplete());
            assertTrue(assertion.stepName().isEmpty(), "the legacy projection has no step storage");
            assertEquals("toBeVisible", assertion.operation());
            assertEquals(SensorFailure.Outcome.TIMED_OUT, assertion.outcome());
            assertEquals(Optional.of("Save status"), assertion.targetLabel());
            Duration elapsed = assertion.elapsed().orElseThrow();
            assertTrue(elapsed.compareTo(Duration.ofMillis(40)) >= 0,
                    "elapsed must include the observed polling execution");
            assertTrue(elapsed.compareTo(observed) <= 0, "elapsed must fit within observed assertion execution");
            assertTrue(assertion.configuredTimeout().isEmpty());

            var assertionEvents = session.events().stream()
                    .filter(event -> event.attributes().getOrDefault("uiEventType", "").startsWith("ASSERTION_"))
                    .toList();
            var terminals = assertionEvents.stream()
                    .filter(event -> event.type() == TraceEventType.ASSERTION_FAILED
                            && event.status() == TraceStatus.FAILED).toList();
            assertEquals(1, terminals.size(), "one terminal candidate must explain the final failure");
            String operationId = terminals.get(0).attributes().get("metadata.operationId");
            assertFalse(operationId.isBlank());
            var starts = assertionEvents.stream()
                    .filter(event -> "ASSERTION_STARTED".equals(event.attributes().get("uiEventType"))).toList();
            var retries = assertionEvents.stream()
                    .filter(event -> "ASSERTION_RETRY".equals(event.attributes().get("uiEventType"))).toList();
            assertEquals(1, starts.size());
            assertFalse(retries.isEmpty(), "the hidden existing element must produce real polling retries");
            assertTrue(assertionEvents.stream().allMatch(event ->
                    operationId.equals(event.attributes().get("metadata.operationId"))));

            String json = session.exportJson();
            String html = session.exportHtml();
            for (var execution : failure.stepPath()) {
                assertFalse(json.contains(execution.executionId()), "step execution IDs must remain Java-only");
                assertFalse(html.contains(execution.executionId()), "step execution IDs must remain Java-only");
            }
            Files.writeString(report, html, StandardCharsets.UTF_8);
            driver.manage().window().setSize(new Dimension(1400, 1000));
            driver.get(baseUrl + "/report");
            // Since 0.7.0 the final failure is summarized in "Why it failed" and detailed under Technical details.
            var why = driver.findElement(By.cssSelector(".tl-why"));
            assertTrue(why.isDisplayed());
            assertEquals(String.join(" › ", failure.stepPath().stream().map(SensorFailure.StepExecution::name).toList()),
                    why.findElement(By.xpath(".//dt[normalize-space(.)='Failed step']/following-sibling::dd[1]")).getText(),
                    "Why it failed shows the confirmed step path from the final failure model");
            assertEquals("Confirmed: the thrown failure matches this assertion",
                    why.findElement(By.xpath(".//dt[normalize-space(.)='Final failure']/following-sibling::dd[1]")).getText());
            driver.findElement(By.cssSelector("#technical-details > summary")).click();
            var sections = driver.findElements(By.id("sensor-final-failure"));
            assertEquals(1, sections.size());
            assertTrue(sections.get(0).isDisplayed());
            String rendered = sections.get(0).getText();
            assertEquals(step.name(), sections.get(0).findElement(By.xpath(
                    ".//dt[normalize-space(.)='Confirmed step']/following-sibling::dd[1]")).getText(),
                    "HTML must display the confirmed leaf from the final failure model");
            assertEquals("Complete retained scope chain", sections.get(0).findElement(By.xpath(
                    ".//dt[normalize-space(.)='Step path availability']/following-sibling::dd[1]")).getText(),
                    "HTML must display the retained path's completeness separately from its names");
            var paths = sections.get(0).findElements(By.cssSelector("ol[aria-label='Confirmed step path']"));
            assertEquals(1, paths.size(), "the final failure must contain one ordered confirmed step path");
            var pathItems = paths.get(0).findElements(By.tagName("li"));
            assertEquals(2, pathItems.size());
            assertEquals(failure.stepPath().stream().map(SensorFailure.StepExecution::name).toList(),
                    pathItems.stream().map(org.openqa.selenium.WebElement::getText).toList(),
                    "HTML must preserve the model's outermost-to-innermost path order");
            for (String expected : new String[]{"Final sensor failure", "CONFIRMED", "toBeVisible",
                    "TIMED_OUT", "Save status", "Configured timeout", "Measured execution time",
                    "Complete retained scope chain"}) {
                assertTrue(rendered.contains(expected), "missing rendered failure detail: " + expected);
            }
            assertEquals("500 ms", sections.get(0).findElement(By.xpath(
                    ".//dt[normalize-space(.)='Configured timeout']/following-sibling::dd[1]")).getText(),
                    "HTML must display the configured timeout from assertion options");
            assertEquals(elapsed.toMillis() + " ms", sections.get(0).findElement(By.xpath(
                    ".//dt[normalize-space(.)='Measured execution time']/following-sibling::dd[1]")).getText(),
                    "HTML must display measured execution time separately from the configured timeout");
            ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'start'})", sections.get(0));
            Files.write(output.resolve("sensor-final-failure.png"),
                    ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES));
            String version = ((HasCapabilities) driver).getCapabilities().getBrowserVersion();
            Files.writeString(output.resolve("smoke-evidence.txt"),
                    "browser=" + BrowserTestHarness.browserName() + "\nversion=" + version
                            + "\noperationId=" + operationId + "\nretries=" + retries.size()
                            + "\nterminalCandidates=" + terminals.size()
                            + "\nstepName=" + step.name() + "\nstepExecutionId=" + step.executionId()
                            + "\nstepPath=" + failure.stepPath() + "\nstepPathCount=" + failure.stepPath().size()
                            + "\nstepPathComplete=" + failure.stepPathComplete()
                            + "\nconfiguredMs=" + failure.configuredTimeout().orElseThrow().toMillis()
                            + "\nelapsedMs=" + elapsed.toMillis()
                            + "\nobservedMs=" + observed.toMillis() + "\nreport=" + report + "\n");
        } finally {
            try { if (driver != null) driver.quit(); }
            finally { server.stop(0); }
        }
    }
}
