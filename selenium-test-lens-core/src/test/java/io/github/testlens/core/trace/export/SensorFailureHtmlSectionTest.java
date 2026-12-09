package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SensorFailureHtmlSectionTest {
    @Test void absentSnapshotAddsNothingAndSourceIsReadOnce() {
        AtomicInteger reads = new AtomicInteger();
        StringBuilder out = new StringBuilder("existing");
        SensorFailureHtmlSection.appendTo(out, () -> {
            reads.incrementAndGet();
            return Optional.empty();
        });
        assertEquals(1, reads.get());
        assertEquals("existing", out.toString());
    }

    @Test void snapshotIsReadOnceAndExportErrorKeepsExistingContractAndSessionOutcome() {
        var session = UiTestLensSession.start("sensor");
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());
        session.finishFailed(null);
        var metadata = session.metadata();
        var events = session.events();
        AtomicInteger reads = new AtomicInteger();
        StringBuilder out = new StringBuilder();
        SensorFailureHtmlSection.appendTo(out, () -> {
            reads.incrementAndGet();
            return session.sensorFailure();
        });
        assertEquals(1, reads.get());
        assertTrue(out.toString().contains("No final exception was supplied"));
        assertTrue(out.toString().contains("UNKNOWN"));
        RuntimeException original = new IllegalStateException("fixture export problem");
        StringBuilder failed = new StringBuilder("existing");
        assertSame(original, assertThrows(RuntimeException.class,
                () -> SensorFailureHtmlSection.appendTo(failed, () -> { throw original; })));
        assertEquals("existing", failed.toString());
        assertSame(metadata, session.metadata());
        assertEquals(events, session.events());
    }
}
