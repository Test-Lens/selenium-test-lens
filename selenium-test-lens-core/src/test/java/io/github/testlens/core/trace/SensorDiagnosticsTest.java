package io.github.testlens.core.trace;

import io.github.testlens.core.redaction.RedactionPolicy;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import static io.github.testlens.core.trace.SensorDiagnostics.Kind.*;
import static io.github.testlens.core.trace.SensorDiagnostics.Observation.CONFIRMED;
import static io.github.testlens.core.trace.SensorDiagnostics.Observation.UNKNOWN;
import static io.github.testlens.core.trace.SensorDiagnostics.TraceAvailability.IN_PROGRESS;
import static io.github.testlens.core.trace.SensorDiagnostics.TraceAvailability.INCOMPLETE;
import static io.github.testlens.core.trace.SensorDiagnostics.TraceAvailability.NO_RECORDED_LOSS;
import static io.github.testlens.core.trace.SensorDiagnostics.TraceAvailability.SUMMARY_ONLY;
import static org.junit.jupiter.api.Assertions.*;

class SensorDiagnosticsTest {
    @Test void ordinarySessionsHaveNoSensorDiagnostics() {
        UiTestLensSession session = UiTestLensSession.start("ordinary");
        assertTrue(session.sensorDiagnostics().isEmpty());
        session.finishPassed();
        assertTrue(session.sensorDiagnostics().isEmpty());
    }

    @Test void readingAnEmptySensorAddsNoEventsAndDoesNotClaimAbsenceOfOperations() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        List<TraceEvent> before = session.events();
        SensorDiagnostics diagnostics = diagnostics(session);
        assertEquals(before, session.events());
        assertEquals(session.id(), diagnostics.sessionId());
        assertEquals(TraceStatus.STARTED, diagnostics.sessionStatus());
        assertEquals(IN_PROGRESS, diagnostics.traceAvailability());
        for (SensorDiagnostics.Kind kind : SensorDiagnostics.Kind.values()) {
            assertEquals(0, diagnostics.evidence(kind).recordedEvents());
            assertEquals(UNKNOWN, diagnostics.evidence(kind).presence());
        }
    }

    @Test void countsRetainedEventsAndSeparatesBusinessPollingTechnicalAndRecoveryEvidence() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        add(session, TraceEventType.STEP_STARTED, TraceStatus.STARTED, Map.of("step", "Checkout"));
        add(session, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of("step", "Checkout"));
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("target.label", "Pay"));
        add(session, TraceEventType.LOCATOR_ACTION, TraceStatus.PASSED,
                Map.of("logEventType", "ACTION", "action", "selenium.click", "target.label", "Save"));
        add(session, TraceEventType.LOCATOR_ACTION, TraceStatus.INFO, Map.of("action", "custom"));
        add(session, TraceEventType.ASSERTION_STARTED, TraceStatus.STARTED, Map.of("metadata.retryKind", "poll"));
        add(session, TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED, Map.of("logEventType", "ASSERTION_RETRY"));
        add(session, TraceEventType.ASSERTION_PASSED, TraceStatus.PASSED, Map.of("target.label", "Receipt"));
        add(session, TraceEventType.BUSINESS_ASSERTION_PASSED, TraceStatus.PASSED, Map.of());
        add(session, TraceEventType.LOCATOR_RESOLVE, TraceStatus.PASSED, Map.of());
        add(session, TraceEventType.ACTIONABILITY_CHECK, TraceStatus.PASSED, Map.of());
        add(session, TraceEventType.RETRY, TraceStatus.INFO, Map.of("metadata.retryKind", "recovery"));
        SensorDiagnostics result = diagnostics(session);
        assertEquals(2, result.evidence(STEPS).recordedEvents());
        assertEquals(1, result.evidence(LOCATOR_OPERATIONS).recordedEvents());
        assertEquals(1, result.evidence(NATIVE_OPERATIONS).recordedEvents());
        assertEquals(2, result.evidence(ASSERTIONS).recordedEvents());
        assertEquals(2, result.evidence(ASSERTION_POLLING).recordedEvents());
        assertEquals(2, result.evidence(TECHNICAL_OBSERVATIONS).recordedEvents());
        assertEquals(1, result.evidence(RECOVERY_RETRIES).recordedEvents());
        assertEquals(CONFIRMED, result.evidence(ASSERTION_POLLING).presence());
        assertEquals(1, result.evidence(ASSERTION_POLLING).recordedStatuses().get(TraceStatus.FAILED));
        assertEquals(session.events().size(), result.retainedEventCount());
        assertEquals(result.retainedEventCount(), result.otherRetainedEventCount()
                + result.evidence().values().stream().mapToInt(SensorDiagnostics.Evidence::recordedEvents).sum());
    }

    @Test void namingDistinguishesRecordedBlankLabelsFromMissingNamingInformation() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("target.label", "Save"));
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("target.label", "  "));
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of());
        add(session, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of());
        add(session, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of("step", " "));
        SensorDiagnostics.Evidence actions = diagnostics(session).evidence(LOCATOR_OPERATIONS);
        assertEquals(1, actions.namedEvents());
        assertEquals(1, actions.missingNameEvents());
        assertEquals(1, actions.unknownNameEvents(), "generic event names cannot establish a business target label");
        assertEquals(1, diagnostics(session).evidence(STEPS).namedEvents());
        assertEquals(1, diagnostics(session).evidence(STEPS).missingNameEvents());
    }

    @Test void explicitZeroTimingIsKnownButDefaultDurationAndInvalidMetadataAreUnknown() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of());
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("metadata.durationMs", "0"));
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("metadata.elapsedMs", "0"));
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("metadata.durationMs", "-1"));
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("metadata.durationMs", "invalid"));
        session.addEvent(TraceEvent.passed(TraceEventType.ACTION_PASSED, "positive duration", Duration.ofNanos(1)));
        assertEquals(6, diagnostics(session).evidence(LOCATOR_OPERATIONS).recordedEvents());
        assertEquals(3, diagnostics(session).evidence(LOCATOR_OPERATIONS).eventsWithTiming());
    }

    @Test void fullyRedactedNamesAreUnknownAndNetworkAssertionsRemainAssertionEvidence() {
        String secret = "redacted-business-name-canary";
        UiTestLensSession session = UiTestLensSession.start("redacted", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.builder().secret(secret).build());
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());
        add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("target.label", secret));
        add(session, TraceEventType.NETWORK_EVENT, TraceStatus.PASSED,
                Map.of("logEventType", "NETWORK_ASSERTION_PASSED"));
        add(session, TraceEventType.NETWORK_EVENT, TraceStatus.INFO, Map.of("logEventType", "NETWORK_REQUEST"));
        assertEquals(0, diagnostics(session).evidence(LOCATOR_OPERATIONS).namedEvents());
        assertEquals(1, diagnostics(session).evidence(LOCATOR_OPERATIONS).unknownNameEvents());
        assertEquals(1, diagnostics(session).evidence(ASSERTIONS).recordedEvents());
    }

    @Test void finalSessionStatusIsIndependentFromFailedEventStatuses() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        add(session, TraceEventType.ACTION_FAILED, TraceStatus.FAILED, Map.of("target.label", "Caught action"));
        session.finishPassed();
        SensorDiagnostics result = diagnostics(session);
        assertEquals(TraceStatus.PASSED, result.sessionStatus());
        assertEquals(1, result.evidence(LOCATOR_OPERATIONS).recordedStatuses().get(TraceStatus.FAILED));
        assertEquals(NO_RECORDED_LOSS, result.traceAvailability());
    }

    @Test void countEvictionAndOversizedEventProduceIncompleteAvailability() {
        UiTestLensSession countLimited = sensor(TraceRetentionOptions.builder().maxEvents(3).build());
        for (int i = 0; i < 10; i++) add(countLimited, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of());
        assertEquals(IN_PROGRESS, diagnostics(countLimited).traceAvailability());
        countLimited.finishPassed();
        assertEquals(INCOMPLETE, diagnostics(countLimited).traceAvailability());
        assertEquals(countLimited.events().size(), diagnostics(countLimited).retainedEventCount());

        UiTestLensSession oversized = sensor(TraceRetentionOptions.builder().maxBytes(8_000).maxEventBytes(700).build());
        oversized.addEvent(TraceEvent.info("large", "detail ".repeat(200)));
        oversized.finishPassed();
        assertEquals(INCOMPLETE, diagnostics(oversized).traceAvailability());
    }

    @Test void summaryOnlyReportsRetainedEvidenceAndNeverInfersMissingOperations() {
        UiTestLensSession session = sensor(TraceRetentionOptions.builder()
                .passedSessionRetention(PassedTraceRetention.SUMMARY_ONLY).build());
        add(session, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of());
        session.finishPassed();
        SensorDiagnostics result = diagnostics(session);
        assertEquals(SUMMARY_ONLY, result.traceAvailability());
        assertEquals(0, result.evidence(STEPS).recordedEvents());
        assertEquals(UNKNOWN, result.evidence(STEPS).presence());
        assertEquals(session.events().size(), result.retainedEventCount());
    }

    @Test void snapshotsAndNestedMapsAreImmutableAndFinalSnapshotExcludesLateCallbacks() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        SensorDiagnostics before = diagnostics(session);
        add(session, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of());
        session.finishPassed();
        SensorDiagnostics finished = diagnostics(session);
        assertEquals(0, before.evidence(STEPS).recordedEvents());
        assertEquals(TraceStatus.STARTED, before.sessionStatus());
        assertEquals(1, finished.evidence(STEPS).recordedEvents());
        assertThrows(UnsupportedOperationException.class, () -> finished.evidence().clear());
        assertThrows(UnsupportedOperationException.class, () -> finished.evidence(STEPS).recordedStatuses().clear());
        session.addEvent(TraceEvent.info("late callback", "discarded"));
        SensorDiagnostics afterLate = diagnostics(session);
        assertEquals(finished.retainedEventCount(), afterLate.retainedEventCount());
        assertEquals(finished.traceAvailability(), afterLate.traceAvailability());
    }

    @Test void diagnosticValuesContainNoRawContentEvenWhenRedactionIsDisabled() {
        String canary = "private-sensor-and-event-canary";
        UiTestLensSession session = UiTestLensSession.start(canary, RetryOutcomePolicy.REPORT_ONLY, 0, RedactionPolicy.disabled());
        session.markSensor(SensorMetadata.builder(canary, canary).description(canary).environment(canary).build());
        session.addEvent(TraceEvent.failed(TraceEventType.ACTION_FAILED, canary,
                new IllegalStateException(canary), Duration.ofMillis(1)).toBuilder()
                .attribute("target.label", canary).attribute("selector", canary).attribute("value", canary).build());
        SensorDiagnostics result = diagnostics(session);
        assertFalse(result.toString().contains(canary));
        assertFalse(result.evidence().toString().contains(canary));
        assertFalse(result.evidence(LOCATOR_OPERATIONS).toString().contains(canary));
        assertEquals(1, result.evidence(LOCATOR_OPERATIONS).namedEvents());
    }

    @Test void concurrentSessionsWithTheSameSensorIdentityRemainIsolated() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        try {
            var futures = executor.invokeAll(List.of(
                    () -> { var session = sensor(TraceRetentionOptions.defaults());
                        add(session, TraceEventType.STEP_PASSED, TraceStatus.PASSED, Map.of());
                        session.finishPassed(); return diagnostics(session); },
                    () -> { var session = sensor(TraceRetentionOptions.defaults());
                        add(session, TraceEventType.ACTION_FAILED, TraceStatus.FAILED, Map.of());
                        session.finishFailed(new IllegalStateException("failure")); return diagnostics(session); }));
            SensorDiagnostics first = (SensorDiagnostics) futures.get(0).get();
            SensorDiagnostics second = (SensorDiagnostics) futures.get(1).get();
            assertNotEquals(first.sessionId(), second.sessionId());
            assertEquals(TraceStatus.PASSED, first.sessionStatus());
            assertEquals(TraceStatus.FAILED, second.sessionStatus());
            assertEquals(0, first.evidence(LOCATOR_OPERATIONS).recordedEvents());
            assertEquals(0, second.evidence(STEPS).recordedEvents());
        } finally { executor.shutdownNow(); }
    }

    @Test void concurrentAppendReadAndFinishProduceConsistentImmutableSnapshots() throws Exception {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        var executor = Executors.newFixedThreadPool(3);
        CountDownLatch ready = new CountDownLatch(3);
        CountDownLatch start = new CountDownLatch(1);
        try {
            var writer = executor.submit(() -> {
                ready.countDown(); start.await();
                for (int i = 0; i < 24; i++) {
                    add(session, TraceEventType.ACTION_PASSED, TraceStatus.PASSED, Map.of("target.label", "Save"));
                }
                return null;
            });
            var reader = executor.submit(() -> {
                ready.countDown(); start.await();
                List<SensorDiagnostics> snapshots = new ArrayList<>();
                for (int i = 0; i < 24; i++) snapshots.add(diagnostics(session));
                return snapshots;
            });
            var finisher = executor.submit(() -> {
                ready.countDown(); start.await(); session.finishPassed(); return null;
            });
            ready.await(); start.countDown();
            writer.get(); finisher.get();
            SensorDiagnostics finished = diagnostics(session);
            for (SensorDiagnostics snapshot : reader.get()) {
                assertEquals(session.id(), snapshot.sessionId());
                assertTrue(snapshot.retainedEventCount() <= finished.retainedEventCount());
                assertEquals(snapshot.retainedEventCount(), snapshot.otherRetainedEventCount()
                        + snapshot.evidence().values().stream().mapToInt(SensorDiagnostics.Evidence::recordedEvents).sum());
                assertEquals(snapshot.sessionStatus() == TraceStatus.STARTED ? IN_PROGRESS : NO_RECORDED_LOSS,
                        snapshot.traceAvailability());
                SensorDiagnostics.Evidence actions = snapshot.evidence(LOCATOR_OPERATIONS);
                assertEquals(actions.recordedEvents(), actions.namedEvents());
                assertEquals(actions.recordedEvents(), actions.recordedStatuses().values().stream().mapToInt(Integer::intValue).sum());
            }
            assertEquals(TraceStatus.PASSED, finished.sessionStatus());
            assertEquals(session.events().size(), finished.retainedEventCount());
        } finally { start.countDown(); executor.shutdownNow(); }
    }

    private static UiTestLensSession sensor(TraceRetentionOptions options) {
        UiTestLensSession session = UiTestLensSession.start("sensor", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.defaults(), options);
        session.markSensor(SensorMetadata.builder("same-sensor", "Same sensor").build());
        return session;
    }

    private static SensorDiagnostics diagnostics(UiTestLensSession session) {
        return session.sensorDiagnostics().orElseThrow();
    }

    private static void add(UiTestLensSession session, TraceEventType type, TraceStatus status, Map<String, String> attributes) {
        session.addEvent(TraceEvent.builder(type, status, "generic event name").attributes(attributes).build());
    }
}
