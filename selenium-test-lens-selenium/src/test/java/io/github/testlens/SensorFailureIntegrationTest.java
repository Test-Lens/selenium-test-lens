package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.SensorFailure;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceRetentionOptions;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.assertions.UiAssertionError;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.InvalidSelectorException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SensorFailureIntegrationTest {
    @Test void namedFinalAssertionDescribesOnlyItsRetainedSafeEvidence() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        UiAssertionError error = failure(lens, "Save status", true);
        String message = error.getMessage();
        Throwable cause = error.getCause();
        assertTrue(session.sensorFailure().isEmpty(), "an active session has no final failure");

        session.finishFailed(error);

        var details = confirmed(session);
        assertEquals("toBeVisible", details.operation());
        assertEquals("FAILED", details.outcome().name());
        assertEquals(Optional.of("Save status"), details.targetLabel());
        assertEquals("EXPLICIT_USER", details.targetOrigin().name());
        assertTrue(details.elapsed().isPresent());
        assertFalse(details.elapsed().orElseThrow().isNegative());
        assertTrue(details.stepName().isEmpty());
        assertTrue(details.configuredTimeout().isEmpty());
        assertEquals(message, error.getMessage());
        assertSame(cause, error.getCause());
        var terminal = session.events().stream().filter(event -> event.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow();
        assertEquals(UiAssertionError.class.getName(), terminal.failure().exceptionType());
        assertEquals(message, terminal.failure().message());
    }

    @Test void timeoutAndInheritedTargetAreReportedWithoutInventingStepOrTimeoutConfiguration() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        UiAssertionError error = assertThrows(UiAssertionError.class, () -> lens.step("Check saved state",
                () -> lens.locator(By.id("status"), "Save status").first().expect(options(false)).toBeVisible()));
        session.finishFailed(error);

        var details = confirmed(session);
        assertEquals("TIMED_OUT", details.outcome().name());
        assertEquals(Optional.of("Save status"), details.targetLabel());
        assertEquals("INHERITED_USER", details.targetOrigin().name());
        assertTrue(details.stepName().isEmpty());
        assertTrue(details.configuredTimeout().isEmpty());
    }

    @Test void generatedLocatorDescriptionNeverBecomesUserLabel() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var error = assertThrows(UiAssertionError.class,
                () -> lens.locator(By.id("status")).expect(options(true)).toBeVisible());
        session.finishFailed(error);
        var details = confirmed(session);
        assertTrue(details.targetLabel().isEmpty());
        assertEquals("UNKNOWN", details.targetOrigin().name());
    }

    @Test void labelUsesSessionRedactionEvenWhenThrowableContainsOriginalLabel() {
        String secret = "sensor-fixture-sensitive-label";
        var policy = RedactionPolicy.builder().secret(secret).build();
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture, policy, TraceRetentionOptions.defaults());
        UiTestLensSession session = sensor(lens);
        var error = failure(lens, "Save " + secret, true);
        session.finishFailed(error);

        var details = confirmed(session);
        assertEquals(Optional.of("Save " + policy.replacement()), details.targetLabel());
        assertFalse(details.toString().contains(secret));
        assertFalse(session.sensorFailure().orElseThrow().toString().contains(secret));
        assertFalse(session.exportJson().contains(secret));
        assertFalse(session.exportHtml().contains(secret));
    }

    @Test void caughtAssertionCannotExplainAnIndependentFinalFailure() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        failure(lens, "Caught assertion", true);
        session.finishFailed(new IllegalStateException("independent final failure"));
        unknown(session);
    }

    @Test void eventualPollingSuccessHasNoFinalFailure() {
        Fixture fixture = new Fixture();
        fixture.firstText = "Loading";
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var result = lens.locator(By.id("status"), "Save status").expect(options(false)).toHaveText("Saved");
        assertTrue(result.attempts() >= 2);
        session.finishPassed();
        assertTrue(session.sensorFailure().isEmpty());
        assertEquals(TraceStatus.PASSED, session.metadata().status());
    }

    @Test void oneAssertionInFinalCauseChainIsConfirmedAndSuppressedAssertionsAreIgnored() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var finalAssertion = failure(lens, "Final assertion", true);
        var caughtAssertion = failure(lens, "Suppressed assertion", true);
        var wrapper = new RuntimeException("wrapper", finalAssertion);
        wrapper.addSuppressed(caughtAssertion);
        session.finishFailed(wrapper);
        assertEquals(Optional.of("Final assertion"), confirmed(session).targetLabel());
        assertSame(finalAssertion, wrapper.getCause());
        assertSame(caughtAssertion, wrapper.getSuppressed()[0]);
    }

    @Test void suppressedAssertionAloneCannotExplainFinalFailure() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var wrapper = new RuntimeException("independent final failure");
        wrapper.addSuppressed(failure(lens, "Suppressed assertion", true));
        session.finishFailed(wrapper);
        unknown(session);
    }

    @Test void multipleAssertionMarkersInCauseChainAreAmbiguous() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var inner = failure(lens, "Inner assertion", true);
        var outer = failure(lens, "Outer assertion", true);
        outer.initCause(inner);
        session.finishFailed(outer);
        unknown(session);
    }

    @Test void cyclicAndExcessivelyLongCauseChainsDoNotGuessAnAssertion() {
        for (boolean cyclic : new boolean[]{true, false}) {
            Fixture fixture = new Fixture();
            fixture.missing = true;
            TestLens lens = lens(fixture);
            UiTestLensSession session = sensor(lens);
            Throwable assertion = failure(lens, "Hidden assertion", true);
            Throwable finalFailure;
            if (cyclic) {
                RuntimeException first = new RuntimeException("first");
                RuntimeException second = new RuntimeException("second", first);
                first.initCause(second);
                finalFailure = first;
            } else {
                finalFailure = assertion;
                for (int i = 0; i < 1024; i++) finalFailure = new RuntimeException("wrapper", finalFailure);
            }
            session.finishFailed(finalFailure);
            unknown(session);
        }
    }

    @Test void legacyReconstructedAssertionHasNoCorrelationEvenWithMatchingResult() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var actual = failure(lens, "Save status", true);
        session.finishFailed(new UiAssertionError(actual.result()));
        unknown(session);
    }

    @Test void ordinarySessionsAndNonFailedSensorsHaveNoFailureDescription() {
        for (String status : List.of("active", "passed", "skipped", "failed")) {
            Fixture fixture = new Fixture();
            fixture.missing = true;
            TestLens lens = lens(fixture);
            UiTestLensSession ordinary = lens.startSession("ordinary");
            var error = failure(lens, "Save status", true);
            ordinary.finishFailed(error);
            assertTrue(ordinary.sensorFailure().isEmpty());
            UiTestLensSession sensor = sensor(lens);
            var sensorError = failure(lens, "Save status", true);
            switch (status) {
                case "passed" -> sensor.finishPassed();
                case "skipped" -> sensor.finishSkipped("fixture skipped");
                case "failed" -> sensor.finishFailed(null);
                default -> { }
            }
            if (status.equals("failed")) unknown(sensor);
            else assertTrue(sensor.sensorFailure().isEmpty(), status);
            assertNotNull(sensorError);
        }
    }

    @Test void reusedThrowableInNewSessionHasNoMatchingEvidence() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession previous = sensor(lens);
        var error = failure(lens, "Previous assertion", true);
        previous.finishFailed(error);
        confirmed(previous);
        UiTestLensSession current = sensor(lens);
        failure(lens, "Current caught assertion", true);
        current.finishFailed(error);
        unknown(current);
    }

    @Test void droppedAssertionEventCannotBeRecoveredFromThrowableResult() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture, RedactionPolicy.defaults(),
                TraceRetentionOptions.builder().maxEvents(1).maxBytes(1).maxEventBytes(1).build());
        UiTestLensSession session = sensor(lens);
        var error = failure(lens, "Dropped assertion", true);
        session.finishFailed(error);
        assertFalse(session.events().stream().anyMatch(event -> event.type() == TraceEventType.ASSERTION_FAILED));
        unknown(session);
    }

    @Test void duplicateRetainedTerminalEvidenceIsAmbiguous() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var error = failure(lens, "Duplicate assertion", true);
        var terminal = session.events().stream()
                .filter(event -> event.type() == TraceEventType.ASSERTION_FAILED).findFirst().orElseThrow();
        session.addEvent(terminal);
        session.finishFailed(error);
        unknown(session);
    }

    @Test void concurrentSessionsKeepFailureTargetsSeparate() {
        var first = CompletableFuture.supplyAsync(() -> failedSession("First target"));
        var second = CompletableFuture.supplyAsync(() -> failedSession("Second target"));
        assertEquals(Optional.of("First target"), confirmed(first.join()).targetLabel());
        assertEquals(Optional.of("Second target"), confirmed(second.join()).targetLabel());
    }

    @Test void passiveReadsPreserveTraceExportsDriverCallsAndFinalOutcome() {
        Fixture fixture = new Fixture();
        fixture.failure = new InvalidSelectorException("fixture invalid selector");
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        var error = failure(lens, "Save status", true);
        assertSame(fixture.failure, error.getCause());
        session.finishFailed(error);
        var events = session.events();
        var metadata = session.metadata();
        String json = session.exportJson();
        String html = session.exportHtml();
        int calls = fixture.calls.get();
        var snapshot = session.sensorFailure().orElseThrow();
        confirmed(session);
        session.finishPassed();
        session.finishFailed(new IllegalStateException("later failure"));
        assertEquals(snapshot.assertion(), session.sensorFailure().orElseThrow().assertion());
        assertEquals(events, session.events());
        assertEquals(metadata.status(), session.metadata().status());
        assertEquals(metadata.finishedAt(), session.metadata().finishedAt());
        assertEquals(metadata.labels(), session.metadata().labels());
        assertEquals(calls, fixture.calls.get());
        // Export generation time changes on every export, independently of passive reads.
        assertEquals(withoutJsonGenerationTime(json), withoutJsonGenerationTime(session.exportJson()));
        assertEquals(withoutHtmlGenerationTime(html), withoutHtmlGenerationTime(session.exportHtml()));
        assertFalse(json.contains("sensorFailure"));
        assertFalse(html.contains("sensorFailure"));
        assertSame(fixture.failure, error.getCause());
    }

    private static String withoutJsonGenerationTime(String json) {
        return json.replaceAll("\"generatedAt\":\"[^\"]*\"", "\"generatedAt\":\"\"");
    }

    private static String withoutHtmlGenerationTime(String html) {
        return html.replaceAll("(<span>Generated</span><strong>)[^<]*(</strong>)", "$1$2")
                .replaceAll("(&quot;generatedAt&quot;:&quot;)[^&]*(&quot;)", "$1$2");
    }

    private static UiTestLensSession failedSession(String label) {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        session.finishFailed(failure(lens, label, true));
        return session;
    }

    private static SensorFailure.AssertionDetails confirmed(UiTestLensSession session) {
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(TraceStatus.FAILED, failure.sessionStatus());
        assertEquals("CONFIRMED", failure.correlation().name());
        assertNotNull(failure.reason());
        return failure.assertion().orElseThrow();
    }

    private static void unknown(UiTestLensSession session) {
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(TraceStatus.FAILED, failure.sessionStatus());
        assertEquals("UNKNOWN", failure.correlation().name());
        assertNotNull(failure.reason());
        assertTrue(failure.assertion().isEmpty());
    }

    private static UiAssertionError failure(TestLens lens, String label, boolean failFast) {
        return assertThrows(UiAssertionError.class,
                () -> lens.locator(By.id("status"), label).expect(options(failFast)).toBeVisible());
    }

    private static UiAssertionOptions options(boolean failFast) {
        return UiAssertionOptions.builder().timeout(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(1))
                .failFastOnMissingElement(failFast).build();
    }

    private static UiTestLensSession sensor(TestLens lens) {
        var session = lens.startSession("sensor failure fixture");
        session.markSensor(SensorMetadata.builder("save-sensor", "Save sensor").build());
        return session;
    }

    private static TestLens lens(Fixture fixture) {
        return lens(fixture, RedactionPolicy.defaults(), TraceRetentionOptions.defaults());
    }

    private static TestLens lens(Fixture fixture, RedactionPolicy redaction, TraceRetentionOptions retention) {
        return TestLens.attach(fixture.driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .redactionPolicy(redaction).traceRetention(retention).screenshotOnFailure(false).build());
    }

    private static final class Fixture {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger textReads = new AtomicInteger();
        boolean missing;
        String firstText = "Saved";
        RuntimeException failure;
        final WebElement element = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "isDisplayed", "isEnabled" -> true;
                        case "getText" -> textReads.getAndIncrement() == 0 ? firstText : "Saved";
                        case "findElement" -> proxy;
                        case "findElements" -> List.of(proxy);
                        case "toString" -> "sensor-failure-element";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> null;
                    };
                });
        final WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "findElement" -> {
                            if (failure != null) throw failure;
                            if (missing) throw new NoSuchElementException("fixture element missing");
                            yield element;
                        }
                        case "findElements" -> {
                            if (failure != null) throw failure;
                            yield missing ? List.of() : List.of(element);
                        }
                        case "toString" -> "sensor-failure-driver";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> null;
                    };
                });
    }
}
