package io.github.testlens.core.trace;

import org.junit.jupiter.api.Test;

import java.lang.ref.WeakReference;
import java.util.AbstractMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SensorStepEvidenceTest {
    @Test void fullPathUsesExecutionIdentityRatherThanDuplicateNames() {
        var outer = start("outer-event", "Same name");
        var inner = start("inner-event", "Same name");
        var resolved = proof(outer, inner).resolve(List.of(outer, inner), "[REDACTED]");
        assertEquals(List.of("execution-0", "execution-1"), resolved.path().stream().map(SensorFailure.StepExecution::executionId).toList());
        assertEquals(List.of("Same name", "Same name"), resolved.path().stream().map(SensorFailure.StepExecution::name).toList());
        assertTrue(resolved.complete());
    }

    @Test void onlyContiguousRetainedSuffixIsReturnedAfterAncestorLoss() {
        var outer = start("outer", "Outer");
        var middle = start("middle", "Middle");
        var leaf = start("leaf", "Leaf");
        var evidence = proof(outer, middle, leaf);
        var partial = evidence.resolve(List.of(outer, leaf), "[REDACTED]");
        assertEquals(List.of("Leaf"), partial.path().stream().map(SensorFailure.StepExecution::name).toList());
        assertFalse(partial.complete());
        assertTrue(evidence.resolve(List.of(outer, middle), "[REDACTED]").path().isEmpty(), "unknown leaf is not replaced by its ancestor");
    }

    @Test void replayedSameIdCannotRestoreMissingEvidenceAndRedactionIsRespected() {
        var actual = start("duplicate-id", "Actual");
        var replay = start("duplicate-id", "Unrelated");
        assertTrue(proof(actual).resolve(List.of(replay), "[REDACTED]").path().isEmpty());
        var redacted = start("redacted", "[REDACTED]");
        assertTrue(proof(redacted).resolve(List.of(redacted), "[REDACTED]").path().isEmpty());
    }

    @Test void evictionDoesNotKeepAnAssertionProofInClosedStore() {
        var store = new BoundedTraceStore(TraceRetentionOptions.builder().maxEvents(1)
                .maxBytes(10_000).maxEventBytes(5_000).build());
        var step = start("step", "Step");
        var failed = store.add(assertion(), proof(step));
        assertNotNull(failed);
        store.add(TraceEvent.builder(TraceEventType.SESSION_FINISHED, TraceStatus.FAILED, "Finished").build());
        store.close(TraceStatus.FAILED);
        assertFalse(store.events().contains(failed));
        assertTrue(store.stepEvidence().isEmpty());
    }

    @Test void stepCollectionFailureDoesNotEraseConfirmedAssertion() {
        var terminal = assertion();
        Map<TraceEvent, StepEvidence> broken = new AbstractMap<>() {
            @Override public Set<Entry<TraceEvent, StepEvidence>> entrySet() { return Set.of(); }
            @Override public StepEvidence get(Object key) { throw new AssertionError("optional step diagnostics failure"); }
        };
        var failure = SensorFailure.describe(new ReferencedFailure(), List.of(terminal), "[REDACTED]", broken);
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertTrue(failure.assertion().isPresent());
        assertTrue(failure.step().isEmpty());
        assertFalse(failure.stepPathComplete());
    }

    @Test void normalizedDroppedOrAbsentStartCannotBeReplacedByLaterManualStart() {
        for (int mode = 0; mode < 3; mode++) {
            var session = UiTestLensSession.start("start boundary", RetryOutcomePolicy.REPORT_ONLY, 0, null,
                    TraceRetentionOptions.builder().maxEvents(20).maxBytes(50_000).maxEventBytes(1_500).build());
            session.markSensor(SensorMetadata.builder("boundary", "Boundary").build());
            try (var scope = session.openDiagnosticStepScope()) {
                if (mode == 0) session.addLogEvent(start("normalized", "Original").toBuilder().message("large ".repeat(2_000)).build());
                if (mode == 1) session.addLogEvent(start("dropped", "Original").toBuilder()
                        .attribute("metadata.operationId", "x".repeat(5_000)).build());
                scope.bodyStarted();
                session.addLogEvent(start("manual", "Unrelated later start"));
                session.addLogEvent(assertion());
            }
            session.finishFailed(new ReferencedFailure());
            assertEquals(SensorFailure.Correlation.CONFIRMED, session.sensorFailure().orElseThrow().correlation());
            assertTrue(session.events().stream().anyMatch(event -> "Unrelated later start".equals(event.attributes().get("metadata.stepName"))));
            assertTrue(session.sensorFailure().orElseThrow().step().isEmpty(), "mode=" + mode);
        }
    }

    @Test void artifactPressurePreservesProofOnlyWithTheProtectedRetainedAssertion() {
        var store = new BoundedTraceStore(TraceRetentionOptions.builder().maxEvents(1)
                .maxBytes(10_000).maxEventBytes(5_000).build());
        var evidence = proof(start("step", "Step"));
        var failed = store.add(assertion(), evidence);
        assertNull(store.addArtifact(TraceArtifact.screenshot("fixture", java.nio.file.Path.of("fixture.png"))));
        store.close(TraceStatus.FAILED);
        assertTrue(store.events().contains(failed), "existing retention protects the failed assertion before an artifact");
        assertTrue(store.artifacts().isEmpty());
        assertSame(evidence, store.stepEvidence().get(failed));
    }

    @Test void manuallyReplayedTraceDoesNotAcquireTheActiveStepsProducerProof() {
        var session = UiTestLensSession.start("manual replay");
        session.markSensor(SensorMetadata.builder("replay", "Replay").build());
        try (var scope = session.openDiagnosticStepScope()) {
            session.addLogEvent(start("step", "Active step"));
            scope.bodyStarted();
            session.addEvent(assertion());
        }
        session.finishFailed(new ReferencedFailure());
        assertEquals(SensorFailure.Correlation.CONFIRMED, session.sensorFailure().orElseThrow().correlation());
        assertTrue(session.sensorFailure().orElseThrow().step().isEmpty());
    }

    @Test void unregisteredNestedStepDoesNotPromoteItsManagedAncestorToTheLeaf() {
        var session = UiTestLensSession.start("unregistered nested scope");
        session.markSensor(SensorMetadata.builder("unregistered", "Unregistered").build());
        try (var scope = session.openDiagnosticStepScope()) {
            session.addLogEvent(start("parent", "Managed ancestor"));
            scope.bodyStarted();
            session.addLogEvent(start("unregistered", "Unregistered child"));
            session.addLogEvent(assertion());
        }
        session.finishFailed(new ReferencedFailure());
        assertEquals(SensorFailure.Correlation.CONFIRMED, session.sensorFailure().orElseThrow().correlation());
        assertTrue(session.sensorFailure().orElseThrow().step().isEmpty());
        assertFalse(session.sensorFailure().orElseThrow().stepPathComplete());
    }

    private static TraceEvent start(String id, String name) {
        return TraceEvent.builder(TraceEventType.STEP_STARTED, TraceStatus.STARTED, name).id(id)
                .attribute("uiEventType", "STEP_STARTED").attribute("metadata.stepName", name).build();
    }

    private static StepEvidence proof(TraceEvent... starts) {
        var links = new java.util.ArrayList<StepEvidence.Link>();
        for (int i = 0; i < starts.length; i++) links.add(new StepEvidence.Link("execution-" + i, new WeakReference<>(starts[i])));
        return new StepEvidence(links);
    }

    private static TraceEvent assertion() {
        return TraceEvent.builder(TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED, "Assertion")
                .attribute("metadata.operationId", "assertion-invocation")
                .attribute("metadata.assertion", "toBeVisible").attribute("uiEventType", "ASSERTION_FAILED").build();
    }

    private static final class ReferencedFailure extends RuntimeException implements TraceAssertionFailure {
        @Override public String assertionOperationId() { return "assertion-invocation"; }
    }
}
