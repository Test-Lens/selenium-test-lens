package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.SensorFailure;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEvent;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SensorConfiguredTimeoutTest {
    private static final String TIMEOUT = "metadata.configuredTimeout";

    @Test void defaultExpectRecordsItsActualDefaultEvenWhenAssertionFailsImmediately() {
        Fixture fixture = new Fixture();
        fixture.failure = new InvalidSelectorException("fixture invalid selector");
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var error = assertThrows(UiAssertionError.class,
                () -> lens.locator(By.id("status"), "Status").expect().toBeVisible());
        session.finishFailed(error);

        var failure = confirmed(session, Duration.ofSeconds(3));
        assertEquals(SensorFailure.Outcome.FAILED, failure.assertion().orElseThrow().outcome());
        assertSame(fixture.failure, error.getCause());
        assertEquals("PT3S", terminal(session).attributes().get(TIMEOUT));
    }

    @Test void explicitPollingTimeoutIsRetainedIndependentlyOfMeasuredDuration() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        Duration limit = Duration.ofMillis(15);
        var error = fail(lens, "Status", limit, false);
        session.finishFailed(error);

        var failure = confirmed(session, limit);
        assertEquals(SensorFailure.Outcome.TIMED_OUT, failure.assertion().orElseThrow().outcome());
        assertTrue(failure.assertion().orElseThrow().elapsed().isPresent());
        assertEquals(limit, Duration.parse(terminal(session).attributes().get(TIMEOUT)));
    }

    @Test void pageAssertionRecordsDefaultAndExplicitLimitsWhenReadingPageFails() {
        for (boolean useDefault : List.of(true, false)) {
            Fixture fixture = new Fixture();
            fixture.failure = new InvalidSelectorException("fixture page unavailable");
            TestLens lens = lens(fixture);
            var session = sensor(lens);
            Duration limit = useDefault ? Duration.ofSeconds(3) : Duration.ofMillis(41);
            var expect = useDefault ? lens.expectPage() : lens.expectPage(options(limit, false));
            var error = assertThrows(UiAssertionError.class, () -> expect.toHaveTitle("Saved"));
            session.finishFailed(error);

            var failure = confirmed(session, limit);
            assertEquals("toHaveTitle", failure.assertion().orElseThrow().operation());
            assertEquals(SensorFailure.Outcome.FAILED, failure.assertion().orElseThrow().outcome());
            assertSame(fixture.failure, error.getCause());
        }
    }

    @Test void pageAssertionTimeoutUsesItsOwnConfiguredLimit() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        Duration limit = Duration.ofMillis(13);
        var error = assertThrows(UiAssertionError.class,
                () -> lens.expectPage(options(limit, false)).toHaveTitle("Saved"));
        session.finishFailed(error);

        assertEquals(SensorFailure.Outcome.TIMED_OUT,
                confirmed(session, limit).assertion().orElseThrow().outcome());
    }

    @Test void originalAssertionDetailsRecordConstructorAndComponentsRemainCompatible() {
        var details = new SensorFailure.AssertionDetails("toBeVisible", SensorFailure.Outcome.FAILED,
                Optional.of("Status"), SensorFailure.TargetOrigin.EXPLICIT_USER,
                Optional.of(Duration.ofMillis(2)));
        assertEquals(List.of("operation", "outcome", "targetLabel", "targetOrigin", "elapsed"),
                java.util.Arrays.stream(SensorFailure.AssertionDetails.class.getRecordComponents())
                        .map(java.lang.reflect.RecordComponent::getName).toList());
        assertEquals(Optional.of(Duration.ofMillis(2)), details.elapsed());
        assertTrue(details.configuredTimeout().isEmpty());
    }

    @Test void finalAssertionUsesItsOwnOverrideRatherThanEarlierAssertionOrDefault() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        fail(lens, "Caught earlier", Duration.ofSeconds(7), true);
        var error = fail(lens, "Final", Duration.ofMillis(37), true);
        session.finishFailed(error);

        assertEquals(Optional.of("Final"), confirmed(session, Duration.ofMillis(37))
                .assertion().orElseThrow().targetLabel());
        assertEquals(List.of("PT7S", "PT0.037S"), session.events().stream()
                .filter(e -> e.type() == TraceEventType.ASSERTION_FAILED)
                .map(e -> e.attributes().get(TIMEOUT)).toList());
    }

    @Test void reusedExpectKeepsItsOptionsAndCreatesUnambiguousInvocationEvidence() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        Duration limit = Duration.ofSeconds(8);
        var expect = lens.locator(By.id("status"), "Status").expect(options(limit, true));
        var caught = assertThrows(UiAssertionError.class, expect::toBeVisible);
        var finalError = assertThrows(UiAssertionError.class, expect::toBeVisible);
        assertNotSame(caught, finalError);
        session.finishFailed(finalError);

        confirmed(session, limit);
        var ids = session.events().stream().filter(e -> e.type() == TraceEventType.ASSERTION_FAILED)
                .map(e -> e.attributes().get("metadata.operationId")).toList();
        assertEquals(2, ids.size());
        assertNotEquals(ids.get(0), ids.get(1));
    }

    @Test void failFastReportsLimitWithoutClaimingItWaitedForTheLimit() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        Duration limit = Duration.ofDays(1);
        var error = fail(lens, "Status", limit, true);
        String message = error.getMessage();
        Throwable cause = error.getCause();
        session.finishFailed(error);

        var details = confirmed(session, limit).assertion().orElseThrow();
        assertEquals(SensorFailure.Outcome.FAILED, details.outcome());
        assertTrue(details.elapsed().orElseThrow().compareTo(limit) < 0);
        String section = section(session);
        assertTrue(section.contains("FAILED"));
        assertFalse(section.contains("TIMED_OUT"));
        assertEquals(message, error.getMessage());
        assertSame(cause, error.getCause());
        assertEquals(TraceStatus.FAILED, session.metadata().status());
    }

    @Test void subMillisecondLimitIsPreservedWithoutRoundingToZero() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        Duration limit = Duration.ofNanos(123456);
        session.finishFailed(fail(lens, "Status", limit, true));

        confirmed(session, limit);
        assertEquals("PT0.000123456S", terminal(session).attributes().get(TIMEOUT));
        assertTrue(section(session).contains("0.123456 ms"));
    }

    @Test void caughtAssertionDoesNotGiveUnrelatedFinalFailureATimeout() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        fail(lens, "Caught", Duration.ofSeconds(9), true);
        session.finishFailed(new IllegalStateException("unrelated"));

        unknown(session);
        String section = section(session);
        assertTrue(section.contains("Configured timeout"));
        assertTrue(section.contains("Unknown"));
        assertFalse(section.contains("9000 ms"));
    }

    @Test void eventualPollingSuccessHasNoFinalFailureOrConfiguredFailureLimit() {
        Fixture fixture = new Fixture();
        fixture.firstText = "Loading";
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var result = lens.locator(By.id("status"), "Status")
                .expect(options(Duration.ofSeconds(1), false)).toHaveText("Saved");
        assertTrue(result.attempts() >= 2);
        session.finishPassed();

        assertEquals(TraceStatus.PASSED, session.metadata().status());
        assertTrue(session.sensorFailure().isEmpty());
        assertFalse(session.exportHtml().contains("id=\"sensor-final-failure\""));
    }

    @Test void legacyTerminalWithoutOptionalAttributeKeepsCorrelationButTimeoutUnknown() {
        Captured captured = captured();
        var attributes = new LinkedHashMap<>(captured.terminal().attributes());
        attributes.remove(TIMEOUT);
        var session = replay(captured, captured.terminal().toBuilder().attributes(attributes).build());

        assertEquals(SensorFailure.Correlation.CONFIRMED, session.sensorFailure().orElseThrow().correlation());
        assertTrue(session.sensorFailure().orElseThrow().configuredTimeout().isEmpty());
        assertTrue(section(session).contains("Configured timeout"));
        assertTrue(section(session).contains("Unknown"));
    }

    @Test void invalidNonPositiveOverflowingAndTruncatedValuesAreUnknownWithoutLosingCorrelation() {
        Captured captured = captured();
        for (String value : List.of("", "37", "not-a-duration", "PT0S", "PT-1S", "PT0.037",
                "PT99999999999999999999999999999S", "PT" + "0".repeat(1024) + "1S")) {
            var changed = captured.terminal().toBuilder().attribute(TIMEOUT, value).build();
            var failure = replay(captured, changed).sensorFailure().orElseThrow();
            assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation(), value);
            assertTrue(failure.configuredTimeout().isEmpty(), value);
        }
    }

    @Test void redactedTimeoutIsUnknownAndNeverRecoveredFromOriginalThrowable() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        var policy = RedactionPolicy.builder().secret("PT0.037S").build();
        TestLens lens = lens(fixture, policy, TraceRetentionOptions.defaults());
        var session = sensor(lens);
        session.finishFailed(fail(lens, "Status", Duration.ofMillis(37), true));

        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertTrue(failure.configuredTimeout().isEmpty());
        assertFalse(session.exportJson().contains("PT0.037S"));
        assertFalse(session.exportHtml().contains("PT0.037S"));
    }

    @Test void duplicateTerminalEvidenceCannotProvideAConfiguredTimeout() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var error = fail(lens, "Status", Duration.ofMillis(37), true);
        session.addEvent(terminal(session));
        session.finishFailed(error);
        unknown(session);
    }

    @Test void validIsoDurationUsedAsRedactionReplacementIsStillUnknown() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        var policy = RedactionPolicy.builder().secret("PT0.037S").replacement("PT1S").build();
        TestLens lens = lens(fixture, policy, TraceRetentionOptions.defaults());
        var session = sensor(lens);
        session.finishFailed(fail(lens, "Status", Duration.ofMillis(37), true));

        assertEquals("PT1S", terminal(session).attributes().get(TIMEOUT));
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertTrue(failure.configuredTimeout().isEmpty());
        String section = section(session);
        assertTrue(section.contains("Configured timeout"));
        assertTrue(section.contains("Unknown"));
        assertFalse(section.contains("1000 ms"));
    }

    @Test void droppedTerminalEvidenceCannotProvideAConfiguredTimeout() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture, RedactionPolicy.defaults(), TraceRetentionOptions.builder()
                .maxEvents(1).maxBytes(1).maxEventBytes(1).build());
        var session = sensor(lens);
        session.finishFailed(fail(lens, "Status", Duration.ofMillis(37), true));
        assertFalse(session.events().stream().anyMatch(e -> e.type() == TraceEventType.ASSERTION_FAILED));
        unknown(session);
    }

    @Test void concurrentSessionsKeepDifferentConfiguredLimitsSeparate() {
        var first = CompletableFuture.supplyAsync(() -> failedSession(Duration.ofMillis(37)));
        var second = CompletableFuture.supplyAsync(() -> failedSession(Duration.ofSeconds(9)));
        confirmed(first.join(), Duration.ofMillis(37));
        confirmed(second.join(), Duration.ofSeconds(9));
    }

    @Test void htmlSeparatesConfiguredLimitFromElapsedAndEscapesTarget() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        session.finishFailed(fail(lens, "<em>Status & save</em>", Duration.ofDays(1), true));

        var failure = confirmed(session, Duration.ofDays(1));
        String section = section(session);
        assertTrue(section.contains("Configured timeout"));
        assertTrue(section.contains("86400000 ms"));
        assertTrue(section.contains("Measured execution time"));
        assertTrue(section.contains(failure.assertion().orElseThrow().elapsed().orElseThrow().toMillis() + " ms"));
        assertTrue(section.contains("&lt;em&gt;Status &amp; save&lt;/em&gt;"));
        assertFalse(section.contains("<em>Status"));
    }

    @Test void jsonUsesOptionalIsoAttributeWithoutIntroducingFailureObjectOrChangingSchema() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        String schemaBefore = schema(session.exportJson());
        session.finishFailed(fail(lens, "Status", Duration.ofMillis(37), true));

        String json = session.exportJson();
        assertEquals(schemaBefore, schema(json));
        assertTrue(json.contains("\"metadata.configuredTimeout\":\"PT0.037S\""));
        assertFalse(json.contains("\"sensorFailure\""));
        assertFalse(json.contains("\"configuredTimeout\": {"));
    }

    @Test void passiveTimeoutReadsPreserveEventsFinalStatusAndOriginalFailure() {
        Fixture fixture = new Fixture();
        fixture.failure = new InvalidSelectorException("fixture invalid selector");
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var error = fail(lens, "Status", Duration.ofMillis(37), true);
        String message = error.getMessage();
        Throwable cause = error.getCause();
        session.finishFailed(error);
        var events = session.events();
        var finished = session.metadata().finishedAt();
        int calls = fixture.calls.get();

        confirmed(session, Duration.ofMillis(37));
        session.exportHtml();
        session.exportJson();
        confirmed(session, Duration.ofMillis(37));
        assertEquals(events, session.events());
        assertEquals(finished, session.metadata().finishedAt());
        assertEquals(TraceStatus.FAILED, session.metadata().status());
        assertEquals(calls, fixture.calls.get());
        assertEquals(message, error.getMessage());
        assertSame(cause, error.getCause());
        var finishedEvent = events.stream().filter(e -> e.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow();
        assertEquals(error.getClass().getName(), finishedEvent.failure().exceptionType());
        assertEquals(message, finishedEvent.failure().message());
    }

    private static String schema(String json) {
        var matcher = java.util.regex.Pattern.compile("\"schemaVersion\"\\s*:\\s*(\"[^\"]*\"|[0-9]+)").matcher(json);
        assertTrue(matcher.find());
        return matcher.group(1);
    }

    private static SensorFailure confirmed(UiTestLensSession session, Duration expected) {
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertEquals(Optional.of(expected), failure.configuredTimeout());
        // The original public record shape and legacy accessor remain compatible.
        assertTrue(failure.assertion().orElseThrow().configuredTimeout().isEmpty());
        return failure;
    }

    private static void unknown(UiTestLensSession session) {
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.UNKNOWN, failure.correlation());
        assertTrue(failure.assertion().isEmpty());
        assertTrue(failure.configuredTimeout().isEmpty());
    }

    private static String section(UiTestLensSession session) {
        String html = session.exportHtml();
        int start = html.indexOf("<section id=\"sensor-final-failure\"");
        assertTrue(start >= 0);
        int end = html.indexOf("</section>", start);
        assertTrue(end > start);
        return html.substring(start, end);
    }

    private static TraceEvent terminal(UiTestLensSession session) {
        return session.events().stream().filter(e -> e.type() == TraceEventType.ASSERTION_FAILED)
                .findFirst().orElseThrow();
    }

    private record Captured(TestLens lens, UiAssertionError error, TraceEvent terminal) { }

    private static Captured captured() {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        var error = fail(lens, "Status", Duration.ofMillis(37), true);
        var terminal = terminal(session);
        session.finishFailed(error);
        return new Captured(lens, error, terminal);
    }

    private static UiTestLensSession replay(Captured captured, TraceEvent terminal) {
        var session = sensor(captured.lens());
        session.addEvent(terminal);
        session.finishFailed(captured.error());
        return session;
    }

    private static UiTestLensSession failedSession(Duration timeout) {
        Fixture fixture = new Fixture();
        fixture.missing = true;
        TestLens lens = lens(fixture);
        var session = sensor(lens);
        session.finishFailed(fail(lens, "Status", timeout, true));
        return session;
    }

    private static UiAssertionError fail(TestLens lens, String label, Duration timeout, boolean failFast) {
        return assertThrows(UiAssertionError.class,
                () -> lens.locator(By.id("status"), label).expect(options(timeout, failFast)).toBeVisible());
    }

    private static UiAssertionOptions options(Duration timeout, boolean failFast) {
        return UiAssertionOptions.builder().timeout(timeout).pollInterval(Duration.ofMillis(1))
                .failFastOnMissingElement(failFast).build();
    }

    private static UiTestLensSession sensor(TestLens lens) {
        var session = lens.startSession("configured timeout fixture");
        session.markSensor(SensorMetadata.builder("timeout-sensor", "Timeout sensor").build());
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
        boolean missing;
        RuntimeException failure;
        String firstText = "Saved";
        final AtomicInteger textReads = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        final WebElement element = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "isDisplayed", "isEnabled" -> true;
                        case "getText" -> textReads.getAndIncrement() == 0 ? firstText : "Saved";
                        case "findElement" -> proxy;
                        case "findElements" -> List.of(proxy);
                        case "toString" -> "configured-timeout-element";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> defaultValue(method.getReturnType());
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
                        case "getTitle" -> {
                            if (failure != null) throw failure;
                            yield "Loading";
                        }
                        case "toString" -> "configured-timeout-driver";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> defaultValue(method.getReturnType());
                    };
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
