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
import io.github.testlens.selenium.steps.UiStepOptions;
import io.github.testlens.selenium.steps.UiStepStatus;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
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
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class SensorStepFailureTest {
    @Test void finalAssertionIdentifiesStepWithoutChangingThrowableOrLegacyProjection() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var error = stepFailure(lens, "Save order");
        String message = error.getMessage();
        Throwable cause = error.getCause();
        session.finishFailed(error);
        var failure = confirmed(session);
        assertPath(failure, "Save order");
        assertTrue(failure.assertion().orElseThrow().stepName().isEmpty());
        assertEquals(Optional.of(Duration.ofSeconds(1)), failure.configuredTimeout());
        assertEquals(message, error.getMessage());
        assertSame(cause, error.getCause());
        assertEquals(TraceStatus.FAILED, session.metadata().status());
    }

    @Test void nestedStepsProduceOrderedDistinctPhysicalExecutions() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        var error = assertThrows(UiAssertionError.class, () -> lens.step("Checkout", () ->
                lens.step("Save", () -> lens.step("Check status", () -> assertVisible(lens)))));
        session.finishFailed(error);
        var failure = confirmed(session);
        assertPath(failure, "Checkout", "Save", "Check status");
        assertEquals(3, failure.stepPath().stream().map(SensorFailure.StepExecution::executionId).distinct().count());
        assertThrows(UnsupportedOperationException.class, () -> failure.stepPath().clear());
    }

    @Test void sameNamedNestedStepsRemainSeparateExecutions() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        var error = assertThrows(UiAssertionError.class,
                () -> lens.step("Check", () -> lens.step("Check", () -> assertVisible(lens))));
        session.finishFailed(error);
        var failure = confirmed(session);
        assertPath(failure, "Check", "Check");
        assertNotEquals(failure.stepPath().get(0).executionId(), failure.stepPath().get(1).executionId());
    }

    @Test void finalAssertionOutsideStepHasNoStepAfterAnEarlierCaughtStep() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        stepFailure(lens, "Earlier caught step");
        session.finishFailed(assertThrows(UiAssertionError.class, () -> assertVisible(lens)));
        noStep(confirmed(session));
    }

    @Test void caughtAssertionsInsideOrOutsideStepsCannotExplainIndependentFailure() {
        for (boolean inside : new boolean[]{true, false}) {
            TestLens lens = lens(new Fixture());
            var session = sensor(lens);
            if (inside) lens.step("Catch locally", () -> assertThrows(UiAssertionError.class, () -> assertVisible(lens)));
            else stepFailure(lens, "Catch outside");
            session.finishFailed(new IllegalStateException("independent"));
            unknown(session);
        }
    }

    @Test void locallyFailedNonFailFastStepCanFinishPassedOrExplicitlyFailWithOriginalCause() {
        for (boolean failSession : new boolean[]{false, true}) {
            TestLens lens = lens(new Fixture());
            var session = sensor(lens);
            var result = lens.step("Soft step", UiStepOptions.builder().failFast(false).build(), () -> assertVisible(lens));
            assertEquals(UiStepStatus.FAILED, result.status());
            assertInstanceOf(UiAssertionError.class, result.failure().cause());
            if (failSession) {
                session.finishFailed(result.failure().cause());
                assertPath(confirmed(session), "Soft step");
            } else {
                session.finishPassed();
                assertEquals(TraceStatus.PASSED, session.metadata().status());
                assertTrue(session.sensorFailure().isEmpty());
            }
        }
    }

    @Test void eventualPollingSuccessInsideStepProducesNoSensorFailure() {
        Fixture fixture = new Fixture();
        fixture.missing = false;
        fixture.firstText = "Loading";
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        lens.step("Wait for save", () -> assertTrue(lens.locator(By.id("status"), "Status")
                .expect(options(false)).toHaveText("Saved").attempts() >= 2));
        session.finishPassed();
        assertTrue(session.sensorFailure().isEmpty());
    }

    @Test void wrapperKeepsOriginalStepAndIgnoresSuppressedAssertion() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        var original = stepFailure(lens, "Original step");
        var wrapper = new IllegalStateException("wrapper", original);
        wrapper.addSuppressed(stepFailure(lens, "Suppressed step"));
        session.finishFailed(wrapper);
        assertPath(confirmed(session), "Original step");
        assertSame(original, wrapper.getCause());
    }

    @Test void ambiguousAssertionCauseChainHasNoStep() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        var first = stepFailure(lens, "First");
        var second = stepFailure(lens, "Second");
        second.initCause(first);
        session.finishFailed(second);
        unknown(session);
    }

    @Test void secretStepNameUsesActualSessionRedaction() {
        String secret = "step-fixture-sensitive-name";
        var policy = RedactionPolicy.builder().secret(secret).build();
        TestLens lens = lens(new Fixture(), policy, TraceRetentionOptions.defaults());
        var session = sensor(lens);
        session.finishFailed(stepFailure(lens, "Save " + secret));
        var failure = confirmed(session);
        assertPath(failure, "Save " + policy.replacement());
        assertFalse(failure.stepPath().toString().contains(secret));
        assertFalse(session.exportJson().contains(secret));
        assertFalse(session.exportHtml().contains(secret));
    }

    @Test void newSessionStartedInsideStepDoesNotInheritOldSessionScope() {
        TestLens lens = lens(new Fixture());
        sensor(lens);
        AtomicReference<UiTestLensSession> current = new AtomicReference<>();
        AtomicReference<UiAssertionError> error = new AtomicReference<>();
        lens.step("Old session step", () -> {
            current.set(sensor(lens));
            error.set(assertThrows(UiAssertionError.class, () -> assertVisible(lens)));
        });
        current.get().finishFailed(error.get());
        noStep(confirmed(current.get()));
    }

    @Test void newLensAttachedInsideStepDoesNotInheritScope() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        sensor(lens);
        AtomicReference<UiTestLensSession> current = new AtomicReference<>();
        lens.step("Old attachment", () -> {
            TestLens reattached = lens(fixture);
            current.set(sensor(reattached));
            current.get().finishFailed(assertThrows(UiAssertionError.class, () -> assertVisible(reattached)));
        });
        noStep(confirmed(current.get()));
    }

    @Test void childThreadDoesNotInheritParentStepButCanOpenItsOwnStep() {
        for (boolean ownStep : new boolean[]{false, true}) {
            TestLens lens = lens(new Fixture());
            var session = sensor(lens);
            AtomicReference<UiAssertionError> error = new AtomicReference<>();
            lens.step("Parent thread", () -> {
                var workerResult = new CompletableFuture<UiAssertionError>();
                Thread worker = new Thread(() -> {
                    try {
                        workerResult.complete(ownStep ? stepFailure(lens, "Worker step")
                                : assertThrows(UiAssertionError.class, () -> assertVisible(lens)));
                    } catch (Throwable failure) {
                        workerResult.completeExceptionally(failure);
                    }
                }, "sensor-step-fixture-worker");
                worker.start();
                error.set(workerResult.join());
            });
            session.finishFailed(error.get());
            if (ownStep) assertPath(confirmed(session), "Worker step");
            else noStep(confirmed(session));
        }
    }

    @Test void concurrentLensesKeepNamesAndExecutionIdentitiesSeparate() {
        var first = CompletableFuture.supplyAsync(() -> failedSession("First worker"));
        var second = CompletableFuture.supplyAsync(() -> failedSession("Second worker"));
        var firstFailure = confirmed(first.join());
        var secondFailure = confirmed(second.join());
        assertPath(firstFailure, "First worker");
        assertPath(secondFailure, "Second worker");
        assertNotEquals(firstFailure.step().orElseThrow().executionId(), secondFailure.step().orElseThrow().executionId());
    }

    @Test void previousAttemptThrowableCannotAcquireCurrentAttemptStep() {
        TestLens lens = lens(new Fixture());
        var previous = sensor(lens);
        var original = stepFailure(lens, "Previous attempt");
        previous.finishFailed(original);
        var current = sensor(lens);
        stepFailure(lens, "Current caught step");
        current.finishFailed(original);
        unknown(current);
        assertPath(confirmed(previous), "Previous attempt");
    }

    @Test void excessiveNestingDoesNotGuessAStep() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        session.finishFailed(assertThrows(UiAssertionError.class, () -> nested(lens, 65)));
        noStep(confirmed(session));
    }

    @Test void nestingAtTheSupportedBoundaryRetainsTheWholePath() {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        session.finishFailed(assertThrows(UiAssertionError.class, () -> nested(lens, 64)));
        var failure = confirmed(session);
        assertEquals(64, failure.stepPath().size());
        assertTrue(failure.stepPathComplete());
        assertEquals("Nested 64", failure.stepPath().get(0).name());
        assertEquals("Nested 1", failure.step().orElseThrow().name());
    }

    @Test void droppedAssertionEvidenceCannotRetainStepAttribution() {
        TestLens lens = lens(new Fixture(), RedactionPolicy.defaults(),
                TraceRetentionOptions.builder().maxEvents(1).maxBytes(1).maxEventBytes(1).build());
        var session = sensor(lens);
        session.finishFailed(stepFailure(lens, "Dropped evidence"));
        assertFalse(session.events().stream().anyMatch(event -> event.type() == TraceEventType.ASSERTION_FAILED));
        unknown(session);
    }

    @Test void ordinarySessionsKeepTheirExistingFailureOutcome() {
        TestLens lens = lens(new Fixture());
        var session = lens.startSession("ordinary");
        session.finishFailed(stepFailure(lens, "Ordinary step"));
        assertEquals(TraceStatus.FAILED, session.metadata().status());
        assertTrue(session.sensorFailure().isEmpty());
    }

    @Test void passiveStepReadsDoNotMutateEventsExportsOrDriverCalls() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        session.finishFailed(stepFailure(lens, "Save"));
        var events = session.events();
        String json = stableJson(session.exportJson());
        String html = stableHtml(session.exportHtml());
        int calls = fixture.calls.get();
        var failure = confirmed(session);
        assertPath(failure, "Save");
        assertEquals(failure.stepPath(), confirmed(session).stepPath());
        assertEquals(events, session.events());
        assertEquals(calls, fixture.calls.get());
        assertEquals(json, stableJson(session.exportJson()));
        assertEquals(html, stableHtml(session.exportHtml()));
        assertFalse(json.contains("stepPath"));
        assertFalse(json.contains("executionId"));
        assertFalse(html.contains("stepPath"));
    }

    private static void nested(TestLens lens, int remaining) {
        if (remaining == 0) assertVisible(lens);
        else lens.step("Nested " + remaining, () -> nested(lens, remaining - 1));
    }

    private static String stableJson(String json) {
        return json.replaceAll("\"generatedAt\":\"[^\"]*\"", "\"generatedAt\":\"\"");
    }

    private static String stableHtml(String html) {
        return html.replaceAll("(<span>Generated</span><strong>)[^<]*(</strong>)", "$1$2")
                .replaceAll("(&quot;generatedAt&quot;:&quot;)[^&]*(&quot;)", "$1$2");
    }

    private static void assertPath(SensorFailure failure, String... names) {
        assertEquals(List.of(names), failure.stepPath().stream().map(SensorFailure.StepExecution::name).toList());
        assertTrue(failure.stepPathComplete());
        assertEquals(failure.stepPath().get(failure.stepPath().size() - 1), failure.step().orElseThrow());
        failure.stepPath().forEach(step -> assertFalse(step.executionId().isBlank()));
    }

    private static void noStep(SensorFailure failure) {
        assertTrue(failure.step().isEmpty());
        assertTrue(failure.stepPath().isEmpty());
        assertFalse(failure.stepPathComplete());
    }

    private static SensorFailure confirmed(UiTestLensSession session) {
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertTrue(failure.assertion().isPresent());
        return failure;
    }

    private static void unknown(UiTestLensSession session) {
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.UNKNOWN, failure.correlation());
        assertTrue(failure.assertion().isEmpty());
        noStep(failure);
    }

    private static UiTestLensSession failedSession(String step) {
        TestLens lens = lens(new Fixture());
        var session = sensor(lens);
        session.finishFailed(stepFailure(lens, step));
        return session;
    }

    private static UiAssertionError stepFailure(TestLens lens, String name) {
        return assertThrows(UiAssertionError.class, () -> lens.step(name, () -> assertVisible(lens)));
    }

    private static void assertVisible(TestLens lens) {
        lens.locator(By.id("status"), "Status").expect(options(true)).toBeVisible();
    }

    private static UiAssertionOptions options(boolean failFast) {
        return UiAssertionOptions.builder().timeout(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(1))
                .failFastOnMissingElement(failFast).build();
    }

    private static UiTestLensSession sensor(TestLens lens) {
        var session = lens.startSession("step sensor fixture");
        session.markSensor(SensorMetadata.builder("step-sensor", "Step sensor").build());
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
        boolean missing = true;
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
