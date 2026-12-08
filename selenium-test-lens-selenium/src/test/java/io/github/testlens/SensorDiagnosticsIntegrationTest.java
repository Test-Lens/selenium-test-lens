package io.github.testlens;

import io.github.testlens.core.trace.SensorDiagnostics;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static io.github.testlens.core.trace.SensorDiagnostics.Kind.*;
import static io.github.testlens.core.trace.SensorDiagnostics.Observation.*;
import static org.junit.jupiter.api.Assertions.*;

class SensorDiagnosticsIntegrationTest {
    @Test void realLensPreservesNamedStepsActionsAndAssertionTargets() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);

        lens.step("Update contact", () -> lens.locator(By.id("contact"), "Contact address").fill("user input"));
        lens.locator(By.id("contact"), "Contact address").expect(assertionOptions()).toHaveText("Saved");
        session.finishPassed();

        SensorDiagnostics result = diagnostics(session);
        assertEquals(2, result.evidence(STEPS).recordedEvents(), "start and terminal are separate retained events");
        assertEquals(2, result.evidence(STEPS).namedEvents());
        assertEquals(2, result.evidence(LOCATOR_OPERATIONS).recordedEvents());
        assertEquals(2, result.evidence(LOCATOR_OPERATIONS).namedEvents());
        assertEquals(2, result.evidence(ASSERTIONS).recordedEvents());
        assertEquals(2, result.evidence(ASSERTIONS).namedEvents());
        assertEquals(0, result.evidence(ASSERTIONS).missingNameEvents());
        assertEquals(0, result.evidence(ASSERTIONS).unknownNameEvents());
        var assertionEvents = session.events().stream()
                .filter(event -> event.type() == io.github.testlens.core.trace.TraceEventType.ASSERTION_STARTED
                        || event.type() == io.github.testlens.core.trace.TraceEventType.ASSERTION_PASSED).toList();
        assertEquals(2, assertionEvents.size());
        assertTrue(assertionEvents.stream().allMatch(event ->
                event.attributes().getOrDefault("metadata.locator", "").contains("Contact address")
                        && event.attributes().containsKey("target.label")
                        && event.attributes().get("target.label").equals("Contact address")
                        && event.attributes().get("target.metadata.labelProvenance").equals("EXPLICIT_USER")));
        assertEquals(0, result.evidence(NATIVE_OPERATIONS).recordedEvents());
        assertEquals(TraceStatus.PASSED, result.sessionStatus());
        assertEquals(1, fixture.fills.get());
    }

    @Test void observedNativeActionsAreVisibleAndRawDriverActionsRemainUnknown() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);
        int before = session.events().size();

        lens.driver().findElement(By.id("raw")).click();

        assertEquals(before, session.events().size());
        assertEquals(UNKNOWN, diagnostics(session).evidence(NATIVE_OPERATIONS).presence());
        lens.observe(fixture.element, "Save form").click();
        SensorDiagnostics result = diagnostics(session);
        assertEquals(CONFIRMED, result.evidence(NATIVE_OPERATIONS).presence());
        assertEquals(2, result.evidence(NATIVE_OPERATIONS).recordedEvents());
        assertEquals(2, result.evidence(NATIVE_OPERATIONS).namedEvents());
        assertEquals(0, result.evidence(LOCATOR_OPERATIONS).recordedEvents());
        assertEquals(2, fixture.clicks.get());
    }

    @Test void caughtNativeExceptionRetainsFailedEventButDoesNotChangePassedSessionOutcome() {
        Fixture fixture = new Fixture();
        fixture.clickFailure = new ElementClickInterceptedException("caught application failure");
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);

        assertSame(fixture.clickFailure, assertThrows(ElementClickInterceptedException.class,
                () -> lens.observe(fixture.element, "Save").click()));
        assertEquals(TraceStatus.STARTED, diagnostics(session).sessionStatus());
        session.finishPassed();

        SensorDiagnostics result = diagnostics(session);
        assertEquals(TraceStatus.PASSED, result.sessionStatus());
        assertEquals(1, result.evidence(NATIVE_OPERATIONS).recordedStatuses().get(TraceStatus.FAILED));
        assertEquals(1, fixture.clicks.get());
        assertEquals(UNKNOWN, result.evidence(RECOVERY_RETRIES).presence());
    }

    @Test void transientAssertionMismatchIsPollingEvidenceAndCanEndPassedWithoutRecoveryRetries() {
        Fixture fixture = new Fixture();
        fixture.firstText = "Loading";
        TestLens lens = lens(fixture);
        UiTestLensSession session = sensor(lens);

        var assertion = lens.locator(By.id("status"), "Save status")
                .expect(assertionOptions()).toHaveText("Saved");
        assertTrue(assertion.attempts() >= 2);
        session.finishPassed();

        SensorDiagnostics result = diagnostics(session);
        assertEquals(TraceStatus.PASSED, result.sessionStatus());
        assertEquals(CONFIRMED, result.evidence(ASSERTION_POLLING).presence());
        assertTrue(result.evidence(ASSERTION_POLLING).recordedEvents() >= 1);
        assertEquals(2, result.evidence(ASSERTIONS).recordedEvents());
        assertEquals(1, result.evidence(ASSERTIONS).recordedStatuses().get(TraceStatus.PASSED));
        assertFalse(result.evidence(ASSERTIONS).recordedStatuses().containsKey(TraceStatus.FAILED));
        assertEquals(0, result.evidence(RECOVERY_RETRIES).recordedEvents());
        assertEquals(0, session.retrySummary().totalRetries());
    }

    @Test void facadeDiagnosticsReadCausesNoDriverCallsOrAutomationAndOrdinarySessionStaysEmpty() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        UiTestLensSession ordinary = lens.startSession("ordinary");
        assertTrue(ordinary.sensorDiagnostics().isEmpty());
        ordinary.finishPassed();
        UiTestLensSession sensor = sensor(lens);
        int calls = fixture.calls.get();
        var events = sensor.events();

        SensorDiagnostics first = diagnostics(sensor);
        SensorDiagnostics second = diagnostics(sensor);

        assertEquals(calls, fixture.calls.get());
        assertEquals(events, sensor.events());
        assertEquals(first.retainedEventCount(), second.retainedEventCount());
        assertEquals(TraceStatus.STARTED, second.sessionStatus());
        assertTrue(ordinary.sensorDiagnostics().isEmpty());
    }

    private static TestLens lens(Fixture fixture) {
        return TestLens.attach(fixture.driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false)
                .locatorOptions(UiLocatorOptions.builder().timeout(Duration.ofSeconds(1))
                        .pollInterval(Duration.ofMillis(1)).maxRetries(1).build())
                .build());
    }

    private static UiAssertionOptions assertionOptions() {
        return UiAssertionOptions.builder().timeout(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(1)).build();
    }

    private static UiTestLensSession sensor(TestLens lens) {
        UiTestLensSession session = lens.startSession("sensor flow");
        session.markSensor(SensorMetadata.builder("contact-sensor", "Contact sensor").build());
        return session;
    }

    private static SensorDiagnostics diagnostics(UiTestLensSession session) {
        return session.sensorDiagnostics().orElseThrow();
    }

    private static final class Fixture {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger clicks = new AtomicInteger();
        final AtomicInteger fills = new AtomicInteger();
        final AtomicInteger textReads = new AtomicInteger();
        RuntimeException clickFailure;
        String firstText = "Saved";
        final WebElement element = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "click" -> { clicks.incrementAndGet(); if (clickFailure != null) throw clickFailure; yield null; }
                        case "sendKeys" -> { fills.incrementAndGet(); yield null; }
                        case "getText" -> textReads.getAndIncrement() == 0 ? firstText : "Saved";
                        case "isDisplayed", "isEnabled" -> true;
                        case "toString" -> "sensor-fixture-element";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> primitiveDefault(method.getReturnType());
                    };
                });
        final WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "findElement" -> element;
                        case "findElements" -> List.of(element);
                        case "toString" -> "sensor-fixture-driver";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> primitiveDefault(method.getReturnType());
                    };
                });

        private static Object primitiveDefault(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == long.class) return 0L;
            if (type == double.class) return 0D;
            if (type == float.class) return 0F;
            if (type == short.class) return (short) 0;
            if (type == byte.class) return (byte) 0;
            if (type == char.class) return '\0';
            return null;
        }
    }
}
