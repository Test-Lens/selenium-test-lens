package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.SensorFailure;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.TraceHtmlExporter;
import io.github.testlens.selenium.assertions.UiAssertionError;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.WebDriver;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SensorStepHtmlTest {
    private static final String SECTION = "<section id=\"sensor-final-failure\"";
    private static final String PATH = "<ol aria-label=\"Confirmed step path\">";
    @TempDir Path output;

    @Test void nestedStepPathIsOrderedAndPreservesAssertionTimingAndOriginalFailure() throws Exception {
        TestLens lens = lens(RedactionPolicy.defaults());
        var session = sensor(lens);
        var error = assertThrows(UiAssertionError.class, () -> lens.step("Checkout", () ->
                lens.step("Check status", () -> assertVisible(lens, "Order status", true))));
        String message = error.getMessage();
        Throwable cause = error.getCause();

        String html = finish(lens, error);
        String section = section(html);
        var failure = session.sensorFailure().orElseThrow();

        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        field(section, "Confirmed step", "Check status");
        field(section, "Step path availability", "Complete retained scope chain");
        assertPath(section, "Checkout", "Check status");
        field(section, "Assertion correlation", "CONFIRMED");
        field(section, "Assertion operation", "toBeVisible");
        field(section, "Assertion outcome", "FAILED");
        field(section, "Target label", "Order status");
        field(section, "Measured execution time", failure.assertion().orElseThrow().elapsed().orElseThrow().toMillis() + " ms");
        field(section, "Configured timeout", "25 ms");
        assertEquals(options(true).timeout(), failure.configuredTimeout().orElseThrow());
        assertEquals(message, error.getMessage());
        assertSame(cause, error.getCause());
        var terminal = session.events().stream().filter(e -> e.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow();
        assertEquals(error.getClass().getName(), terminal.failure().exceptionType());
        assertEquals(message, terminal.failure().message());
        assertTrue(section.contains("retained synchronous managed scopes"));
        assertTrue(section.contains("not the whole test"));
        assertFalse(section.contains("Step attribution is not displayed"));
        assertNoIdentityLeak(session, html);
    }

    @Test void equalStepNamesRemainTwoEntriesWithoutExposingPhysicalExecutionIds() throws Exception {
        TestLens lens = lens(RedactionPolicy.defaults());
        var session = sensor(lens);
        var error = assertThrows(UiAssertionError.class, () -> lens.step("Check", () ->
                lens.step("Check", () -> assertVisible(lens, "Status", true))));

        String html = finish(lens, error);
        var path = session.sensorFailure().orElseThrow().stepPath();

        assertEquals(2, path.size());
        assertNotEquals(path.get(0).executionId(), path.get(1).executionId());
        assertPath(section(html), "Check", "Check");
        assertNoIdentityLeak(session, html);
    }

    @Test void assertionOutsideStepKeepsConfirmedAssertionAndUnknownStepDespiteEarlierCaughtStep() throws Exception {
        TestLens lens = lens(RedactionPolicy.defaults());
        sensor(lens);
        assertThrows(UiAssertionError.class, () -> lens.step("Earlier caught step", () -> assertVisible(lens, "Earlier target", true)));
        var error = assertThrows(UiAssertionError.class, () -> assertVisible(lens, "Final target", true));

        String section = section(finish(lens, error));

        field(section, "Assertion correlation", "CONFIRMED");
        field(section, "Target label", "Final target");
        unknownStep(section);
        assertFalse(section.contains("Earlier caught step"));
        assertFalse(section.contains("Earlier target"));
    }

    @Test void independentFinalErrorDoesNotGuessCaughtStepOrAssertion() throws Exception {
        TestLens lens = lens(RedactionPolicy.defaults());
        sensor(lens);
        assertThrows(UiAssertionError.class, () -> lens.step("Caught step", () -> assertVisible(lens, "Caught target", true)));

        String section = section(finish(lens, new IllegalStateException("Independent final failure")));

        field(section, "Assertion correlation", "UNKNOWN");
        unknownStep(section);
        assertFalse(section.contains("Caught step"));
        assertFalse(section.contains("Caught target"));
        assertFalse(section.contains("toBeVisible"));
    }

    @Test void stepAndTargetNamesAreRedactedThenEscapedInTheReport() throws Exception {
        String secret = "sensor-step-html-sensitive-canary";
        var policy = RedactionPolicy.builder().secret(secret).build();
        TestLens lens = lens(policy);
        sensor(lens);
        var error = assertThrows(UiAssertionError.class, () -> lens.step("Save <em>order</em> & " + secret,
                () -> assertVisible(lens, "Target <b>status</b> & " + secret, true)));

        String html = finish(lens, error);
        String section = section(html);

        assertFalse(html.contains(secret));
        assertTrue(section.contains("Save &lt;em&gt;order&lt;/em&gt; &amp;"));
        assertTrue(section.contains("Target &lt;b&gt;status&lt;/b&gt; &amp;"));
        assertFalse(section.contains("<em>"));
        assertFalse(section.contains("<b>"));
        assertTrue(section.contains(policy.replacement()));
        assertEquals(1, occurrences(section, "<li>"));
    }

    @Test void timedOutAssertionKeepsItsStepAndSeparatesMeasuredTimeFromConfiguredLimit() throws Exception {
        TestLens lens = lens(RedactionPolicy.defaults());
        var session = sensor(lens);
        var error = assertThrows(UiAssertionError.class, () -> lens.step("Await status",
                () -> assertVisible(lens, "Status", false)));

        String section = section(finish(lens, error));
        var failure = session.sensorFailure().orElseThrow();

        field(section, "Assertion outcome", "TIMED_OUT");
        field(section, "Confirmed step", "Await status");
        field(section, "Configured timeout", "25 ms");
        field(section, "Measured execution time", failure.assertion().orElseThrow().elapsed().orElseThrow().toMillis() + " ms");
        assertPath(section, "Await status");
    }

    @Test void ordinaryPassedSkippedAndActiveSessionsHaveNoFinalFailureSection() throws Exception {
        for (String status : List.of("ordinary", "passed", "skipped", "active")) {
            TestLens lens = lens(RedactionPolicy.defaults());
            var session = status.equals("ordinary") ? lens.startSession("ordinary") : sensor(lens);
            var caught = assertThrows(UiAssertionError.class, () -> lens.step("Caught step",
                    () -> assertVisible(lens, "Status", true)));
            String html = switch (status) {
                case "ordinary" -> finish(lens, caught);
                case "passed" -> Files.readString(lens.finishPassed().htmlReport());
                case "skipped" -> Files.readString(lens.finishSkipped("Fixture skipped").htmlReport());
                default -> session.exportHtml();
            };
            assertFalse(html.contains(SECTION), status);
            assertTrue(session.sensorFailure().isEmpty(), status);
        }
    }

    private static void assertNoIdentityLeak(UiTestLensSession session, String html) {
        String json = session.exportJson();
        String suite = new TraceHtmlExporter().exportSuite(List.of(session));
        assertFalse(suite.contains(SECTION));
        for (String field : List.of("stepPath", "stepPathComplete", "executionId", "sensorFailure")) {
            assertFalse(json.contains("\"" + field + "\""), field);
        }
        for (var step : session.sensorFailure().orElseThrow().stepPath()) {
            assertFalse(html.contains(step.executionId()), "Single-session HTML exposed an execution ID");
            assertFalse(json.contains(step.executionId()), "JSON exposed an execution ID");
            assertFalse(suite.contains(step.executionId()), "Suite HTML exposed an execution ID");
        }
    }

    private static void unknownStep(String section) {
        field(section, "Confirmed step", "Unknown");
        field(section, "Step path availability", "Unknown");
        field(section, "Step path", "Unknown");
        assertFalse(section.contains(PATH));
    }

    private static void assertPath(String section, String... names) {
        assertTrue(section.contains("<dt>Step path</dt><dd>" + PATH
                + java.util.Arrays.stream(names).map(name -> "<li>" + name + "</li>").collect(java.util.stream.Collectors.joining())
                + "</ol></dd>"), "Missing ordered confirmed step path");
        assertEquals(1, occurrences(section, PATH));
    }

    private static void field(String section, String label, String value) {
        assertTrue(section.contains("<dt>" + label + "</dt><dd>" + value + "</dd>"), "Missing field: " + label);
    }

    private static int occurrences(String value, String needle) {
        return (value.length() - value.replace(needle, "").length()) / needle.length();
    }

    private static String section(String html) {
        assertEquals(1, occurrences(html, SECTION), "Expected one final sensor failure section");
        int start = html.indexOf(SECTION);
        int end = html.indexOf("</section>", start);
        assertTrue(end > start, "Unclosed final sensor failure section");
        return html.substring(start, end);
    }

    private String finish(TestLens lens, Throwable error) throws Exception {
        var result = lens.finishFailed(error);
        assertTrue(result.fullySuccessful(), result.diagnosticFailures().toString());
        return Files.readString(result.htmlReport());
    }

    private static UiTestLensSession sensor(TestLens lens) {
        var session = lens.startSession("step HTML fixture");
        session.markSensor(SensorMetadata.builder("step-html", "Step HTML").build());
        return session;
    }

    private static void assertVisible(TestLens lens, String target, boolean failFast) {
        lens.locator(By.id("status"), target).expect(options(failFast)).toBeVisible();
    }

    private static UiAssertionOptions options(boolean failFast) {
        return UiAssertionOptions.builder().timeout(Duration.ofMillis(25)).pollInterval(Duration.ofMillis(1))
                .failFastOnMissingElement(failFast).build();
    }

    private TestLens lens(RedactionPolicy policy) {
        WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "findElement" -> throw new NoSuchElementException("Fixture element missing");
                    case "findElements" -> List.of();
                    case "toString" -> "sensor-step-html-driver";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> null;
                });
        return TestLens.attach(driver, TestLensOptions.builder().outputRoot(output)
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false).failureBundleOptions(FailureBundleOptions.builder().enabled(false).build())
                .redactionPolicy(policy).build());
    }
}
