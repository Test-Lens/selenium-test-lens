package io.github.testlens.core.trace;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SensorFailureTest {
    @Test void brokenOptionalCarrierCannotReplaceTheTerminalOutcome() {
        for (int kind : List.of(0, 1, 2)) {
            UiTestLensSession session = sensor();
            BrokenFailure original = new BrokenFailure(kind);
            assertDoesNotThrow(() -> session.finishFailed(original));
            assertEquals(TraceStatus.FAILED, session.metadata().status());
            var report = session.sensorFailure().orElseThrow();
            assertEquals(SensorFailure.Correlation.UNKNOWN, report.correlation());
            assertEquals(SensorFailure.Reason.DIAGNOSTIC_UNAVAILABLE, report.reason());
            assertTrue(report.assertion().isEmpty());
            assertEquals("original failure", original.getMessage());
            assertTrue(session.events().stream().anyMatch(event -> event.type() == TraceEventType.SESSION_FINISHED
                    && event.failure().message().equals("original failure")));
            session.finishPassed();
            assertSame(report, session.sensorFailure().orElseThrow(), "first terminal call fixes the immutable result");
        }
    }

    @Test void cyclicOrExcessivelyDeepCausesAreUnknownAndNeverLoop() {
        RuntimeException cycle = new RuntimeException("cycle") {
            @Override public synchronized Throwable getCause() { return this; }
        };
        Throwable deep = new RuntimeException("leaf");
        for (int i = 0; i < 65; i++) deep = new RuntimeException("wrapper", deep);
        for (Throwable original : List.of(cycle, deep)) {
            UiTestLensSession session = sensor();
            session.finishFailed(original);
            assertEquals(SensorFailure.Reason.INCOMPLETE_CAUSE_CHAIN, session.sensorFailure().orElseThrow().reason());
        }
    }

    @Test void failedSessionWithoutThrowableIsNotGuessedFromAnUnrelatedFailedEvent() {
        UiTestLensSession session = sensor();
        session.addEvent(TraceEvent.builder(TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED, "earlier assertion")
                .attribute("metadata.assertion", "toBeVisible").build());
        session.finishFailed(null);
        assertEquals(SensorFailure.Reason.NO_FINAL_THROWABLE, session.sensorFailure().orElseThrow().reason());
        assertTrue(session.sensorFailure().orElseThrow().assertion().isEmpty());
        assertFalse(session.exportJson().contains("sensorFailure"));
        assertFalse(session.exportHtml().contains("MATCHED_ASSERTION"));
    }

    @Test void matchingIdentityInTruncatedEventDoesNotInventMissingClassificationFields() {
        var session = UiTestLensSession.start("truncated", RetryOutcomePolicy.REPORT_ONLY, 0, null,
                TraceRetentionOptions.builder().maxEvents(20).maxBytes(20_000).maxEventBytes(1_000).build());
        session.markSensor(SensorMetadata.builder("truncated", "Truncated").build());
        var failure = new ReferencedFailure();
        session.addEvent(TraceEvent.builder(TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED, "assertion")
                .message("large event ".repeat(2_000)).attribute("metadata.operationId", failure.assertionOperationId())
                .attribute("metadata.assertion", "toBeVisible").attribute("uiEventType", "ASSERTION_FAILED").build());
        session.finishFailed(failure);
        assertTrue(session.events().stream().anyMatch(event -> event.type() == TraceEventType.ASSERTION_FAILED
                && failure.assertionOperationId().equals(event.attributes().get("metadata.operationId"))));
        assertEquals(SensorDiagnostics.TraceAvailability.INCOMPLETE, session.sensorDiagnostics().orElseThrow().traceAvailability());
        assertEquals(SensorFailure.Reason.DIAGNOSTIC_UNAVAILABLE, session.sensorFailure().orElseThrow().reason());
    }

    private static UiTestLensSession sensor() {
        var session = UiTestLensSession.start("sensor failure");
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());
        return session;
    }

    private static final class BrokenFailure extends RuntimeException implements TraceAssertionFailure {
        private final int kind;
        private BrokenFailure(int kind) { super("original failure"); this.kind = kind; }
        @Override public String assertionOperationId() {
            if (kind == 0) throw new IllegalStateException("diagnostic carrier failure");
            if (kind == 1) throw new NoSuchMethodError("diagnostic carrier linkage failure");
            throw new AssertionError("diagnostic carrier assertion failure");
        }
    }

    private static final class ReferencedFailure extends RuntimeException implements TraceAssertionFailure {
        @Override public String assertionOperationId() { return "fixture-physical-invocation"; }
    }
}
