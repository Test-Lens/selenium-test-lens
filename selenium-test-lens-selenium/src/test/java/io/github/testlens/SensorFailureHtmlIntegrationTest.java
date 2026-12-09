package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.SensorFailure;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceRetentionOptions;
import io.github.testlens.core.trace.TraceStatus;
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
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SensorFailureHtmlIntegrationTest {
    private static final String SECTION = "<section id=\"sensor-final-failure\"";
    private static final String UNKNOWN = "The final error could not be uniquely linked to a retained assertion.";
    @TempDir Path output;

    @Test void finalAssertionIsRenderedWithoutChangingOriginalFailureOrStatus() throws Exception {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var original = failure(lens, "Save status", true);
        String message = original.getMessage();
        Throwable cause = original.getCause();
        assertFalse(session.exportHtml().contains(SECTION));

        String html = finish(lens, original);

        String section = section(html);
        var details = session.sensorFailure().orElseThrow().assertion().orElseThrow();
        assertTrue(section.contains("Final sensor failure"));
        assertTrue(section.contains("CONFIRMED"));
        assertTrue(section.contains("toBeVisible"));
        assertTrue(section.contains("FAILED"));
        assertTrue(section.contains("Save status"));
        assertTrue(section.contains("Measured execution time"));
        assertTrue(section.contains(details.elapsed().orElseThrow().toMillis() + " ms"));
        assertEquals(assertionOptions(true).timeout(), session.sensorFailure().orElseThrow().configuredTimeout().orElseThrow());
        assertTrue(section.contains("<dt>Configured timeout</dt><dd>" + assertionOptions(true).timeout().toMillis() + " ms</dd>"));
        assertFalse(section.contains("Step name"));
        assertTrue(html.indexOf("id=\"sensor-diagnostics\"") < html.indexOf(SECTION));
        assertEquals(TraceStatus.FAILED, session.metadata().status());
        assertEquals(message, original.getMessage());
        assertSame(cause, original.getCause());
        var terminal = session.events().stream().filter(e -> e.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow();
        assertEquals(original.getClass().getName(), terminal.failure().exceptionType());
        assertEquals(message, terminal.failure().message());
        assertFalse(session.exportJson().contains("sensorFailure"));
        assertFalse(session.exportJson().contains("sensor-final-failure"));
        assertFalse(new TraceHtmlExporter().exportSuite(List.of(session)).contains(SECTION));
    }

    @Test void timedOutPollingUsesTerminalAssertionDespiteStartedAndRetryEvidence() throws Exception {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var original = assertThrows(UiAssertionError.class, () -> lens.step("Unrecorded failure step",
                () -> lens.locator(By.id("status"), "Inherited status").first()
                        .expect(assertionOptions(false)).toBeVisible()));
        var terminal = session.events().stream().filter(e -> e.type() == TraceEventType.ASSERTION_FAILED)
                .findFirst().orElseThrow();
        String operationId = terminal.attributes().get("metadata.operationId");
        assertNotNull(operationId);
        for (String eventType : List.of("ASSERTION_STARTED", "ASSERTION_RETRY")) {
            assertTrue(session.events().stream().anyMatch(e -> eventType.equals(e.attributes().get("uiEventType"))
                    && operationId.equals(e.attributes().get("metadata.operationId"))), eventType);
        }

        String section = section(finish(lens, original));

        assertEquals(SensorFailure.Correlation.CONFIRMED, session.sensorFailure().orElseThrow().correlation());
        assertTrue(section.contains("TIMED_OUT"));
        assertTrue(section.contains("Inherited status"));
        assertTrue(section.toLowerCase().contains("inherited"));
        assertTrue(section.contains("<dt>Confirmed step</dt><dd>Unrecorded failure step</dd>"));
        assertEquals(assertionOptions(false).timeout(), session.sensorFailure().orElseThrow().configuredTimeout().orElseThrow());
        assertTrue(section.contains("<dt>Configured timeout</dt><dd>" + assertionOptions(false).timeout().toMillis() + " ms</dd>"));
    }

    @Test void generatedTargetIsUnknownAndExplicitAuthorLabelHasProvenance() throws Exception {
        for (boolean named : List.of(false, true)) {
            Fixture fixture = new Fixture();
            fixture.missing = true;
            TestLens lens = lens(fixture);
            sensor(lens);
            var error = assertThrows(UiAssertionError.class, () -> (named
                    ? lens.locator(By.id("status"), "Author status") : lens.locator(By.id("status")))
                    .expect(assertionOptions(true)).toBeVisible());
            String section = section(finish(lens, error));
            if (named) {
                assertTrue(section.contains("Author status"));
                assertTrue(section.toLowerCase().contains("explicit"));
            } else {
                assertTrue(section.contains("Unknown"));
                assertFalse(section.contains("By.id"));
            }
        }
    }

    @Test void caughtAssertionDoesNotExplainIndependentFinalError() throws Exception {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        failure(lens, "Caught target must not be guessed", true);

        String section = section(finish(lens, new IllegalStateException("Independent error")));

        assertUnknown(section, session, SensorFailure.Reason.NO_ASSERTION_REFERENCE);
        assertFalse(section.contains("Caught target must not be guessed"));
        assertFalse(section.contains("toBeVisible"));
    }

    @Test void nullFinalThrowableIsUnknownEvenWithRetainedFailure() throws Exception {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        failure(lens, "Caught target", true);
        assertUnknown(section(finish(lens, null)), session, SensorFailure.Reason.NO_FINAL_THROWABLE);
    }

    @Test void droppedTerminalEvidenceIsUnknownInsteadOfRecoveredFromThrowable() throws Exception {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture, RedactionPolicy.defaults(),
                TraceRetentionOptions.builder().maxEvents(1).maxBytes(1).maxEventBytes(1).build());
        var session = sensor(lens);
        var original = failure(lens, "Lost target", true);
        assertUnknown(section(finish(lens, original)), session, SensorFailure.Reason.NO_RETAINED_ASSERTION);
    }

    @Test void duplicateTerminalEvidenceRemainsUnknownInHtml() throws Exception {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var original = failure(lens, "Duplicate target", true);
        session.addEvent(session.events().stream().filter(e -> e.type() == TraceEventType.ASSERTION_FAILED)
                .findFirst().orElseThrow());
        assertUnknown(section(finish(lens, original)), session, SensorFailure.Reason.AMBIGUOUS_RETAINED_ASSERTION);
    }

    @Test void finalTargetIsEscapedAndCustomSecretIsRedacted() throws Exception {
        String secret = "html-sensitive-label-canary";
        var policy = RedactionPolicy.builder().secret(secret).build();
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture, policy, TraceRetentionOptions.defaults());
        sensor(lens);
        var original = failure(lens, "Save <em>status</em> & " + secret, true);

        String html = finish(lens, original);
        String section = section(html);

        assertTrue(section.contains("&lt;em&gt;status&lt;/em&gt; &amp;"));
        assertFalse(section.contains("<em>"));
        assertFalse(html.contains(secret));
        assertTrue(section.contains(policy.replacement()));
    }

    @Test void eventualPollingSuccessProducesNoFinalFailureSection() throws Exception {
        Fixture fixture = new Fixture();
        fixture.firstText = "Loading";
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var result = lens.locator(By.id("status"), "Save status").expect(assertionOptions(false)).toHaveText("Saved");
        assertTrue(result.attempts() >= 2);
        var finished = lens.finishPassed();
        assertTrue(finished.fullySuccessful(), finished.diagnosticFailures().toString());
        assertFalse(Files.readString(finished.htmlReport()).contains(SECTION));
        assertTrue(session.sensorFailure().isEmpty());
        assertEquals(TraceStatus.PASSED, session.metadata().status());
    }

    @Test void ordinaryAndNonFailedSensorSessionsOmitSection() throws Exception {
        for (String status : List.of("ordinary", "active", "passed", "skipped")) {
            Fixture fixture = new Fixture();
            fixture.missing = true;
            TestLens lens = lens(fixture);
            var session = status.equals("ordinary") ? lens.startSession("ordinary") : sensor(lens);
            var original = failure(lens, "Caught status", true);
            switch (status) {
                case "ordinary" -> assertFalse(finish(lens, original).contains(SECTION));
                case "passed" -> assertFalse(Files.readString(lens.finishPassed().htmlReport()).contains(SECTION));
                case "skipped" -> assertFalse(Files.readString(lens.finishSkipped("Fixture skipped").htmlReport()).contains(SECTION));
                default -> assertFalse(session.exportHtml().contains(SECTION));
            }
            assertTrue(session.sensorFailure().isEmpty(), status);
        }
    }

    private static void assertUnknown(String section, UiTestLensSession session, SensorFailure.Reason reason) {
        var snapshot = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.UNKNOWN, snapshot.correlation());
        assertEquals(reason, snapshot.reason());
        assertTrue(section.contains("UNKNOWN"));
        assertTrue(section.contains(UNKNOWN));
        assertFalse(section.contains("CONFIRMED"));
        assertFalse(section.contains("Measured execution time"));
        assertFalse(section.contains("toBeVisible"));
        if (reason == SensorFailure.Reason.NO_FINAL_THROWABLE) {
            assertTrue(section.contains("No final exception was supplied to session finalization."));
        } else if (reason == SensorFailure.Reason.NO_RETAINED_ASSERTION) {
            assertTrue(section.contains("No matching terminal assertion event is retained in this session"));
        }
    }

    private static String section(String html) {
        int start = html.indexOf(SECTION);
        assertTrue(start >= 0, "Missing final sensor failure section");
        int end = html.indexOf("</section>", start);
        assertTrue(end > start, "Unclosed final sensor failure section");
        assertEquals(-1, html.indexOf(SECTION, start + SECTION.length()), "Duplicate final failure section");
        return html.substring(start, end);
    }

    private static UiTestLensSession sensor(TestLens lens) {
        var session = lens.startSession("sensor failure HTML fixture");
        session.markSensor(SensorMetadata.builder("save-sensor", "Save sensor").build());
        return session;
    }

    private String finish(TestLens lens, Throwable original) throws Exception {
        var result = lens.finishFailed(original);
        assertTrue(result.fullySuccessful(), result.diagnosticFailures().toString());
        assertTrue(Files.isRegularFile(result.htmlReport()));
        assertTrue(Files.isRegularFile(result.jsonReport()));
        return Files.readString(result.htmlReport());
    }

    private TestLens lens(Fixture fixture) {
        return lens(fixture, RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
    }

    private TestLens lens(Fixture fixture, RedactionPolicy redaction, TraceRetentionOptions retention) {
        return TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(output)
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false).failureBundleOptions(FailureBundleOptions.builder().enabled(false).build())
                .redactionPolicy(redaction).traceRetention(retention).build());
    }

    private static UiAssertionError failure(TestLens lens, String label, boolean failFast) {
        return assertThrows(UiAssertionError.class,
                () -> lens.locator(By.id("status"), label).expect(assertionOptions(failFast)).toBeVisible());
    }

    private static UiAssertionOptions assertionOptions(boolean failFast) {
        return UiAssertionOptions.builder().timeout(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(1))
                .failFastOnMissingElement(failFast).build();
    }

    private static final class Fixture {
        boolean missing;
        String firstText = "Saved";
        final AtomicInteger textReads = new AtomicInteger();
        final WebElement element = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "isDisplayed", "isEnabled" -> true;
                    case "getText" -> textReads.getAndIncrement() == 0 ? firstText : "Saved";
                    case "findElement" -> proxy;
                    case "findElements" -> List.of(proxy);
                    case "toString" -> "sensor-failure-html-element";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
        final WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "findElement" -> {
                        if (missing) throw new NoSuchElementException("Fixture element missing");
                        yield element;
                    }
                    case "findElements" -> missing ? List.of() : List.of(element);
                    case "toString" -> "sensor-failure-html-driver";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });

        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == long.class) return 0L;
            if (type == double.class) return 0D;
            return null;
        }
    }
}
