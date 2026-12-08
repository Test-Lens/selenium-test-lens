package io.github.testlens.core.trace;

import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensStatus;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SensorStepHtmlRetentionTest {
    @Test void retainedSuffixIsRenderedAsPartialWithoutReconstructingLostAncestor() {
        var session = failedSession(5);
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertEquals("Inner retained step", failure.step().orElseThrow().name());
        assertFalse(failure.stepPathComplete());
        assertEquals(1, failure.stepPath().size());
        assertFalse(session.events().stream().anyMatch(e -> "Outer lost step".equals(e.attributes().get("metadata.stepName"))));
        String section = section(session.exportHtml());
        assertTrue(section.contains("<dt>Confirmed step</dt><dd>Inner retained step</dd>"));
        assertTrue(section.contains("Partial retained scope chain"));
        assertTrue(section.contains("<li>Inner retained step</li>"));
        assertFalse(section.contains("Outer lost step"));
        assertFalse(section.contains("Complete retained scope chain"));
        assertFalse(section.contains(failure.step().orElseThrow().executionId()));
        assertEquals(session.sensorFailure().orElseThrow(), failure, "rendering must not replace the snapshot");
    }

    @Test void lostLeafRemainsUnknownWhileConfirmedAssertionAndTimingStayVisible() {
        var session = failedSession(4);
        var failure = session.sensorFailure().orElseThrow();
        assertEquals(SensorFailure.Correlation.CONFIRMED, failure.correlation());
        assertTrue(failure.step().isEmpty());
        assertTrue(failure.stepPath().isEmpty());
        String section = section(session.exportHtml());
        assertTrue(section.contains("<dt>Confirmed step</dt><dd>Unknown</dd>"));
        assertTrue(section.contains("<dt>Step path availability</dt><dd>Unknown</dd>"));
        assertTrue(section.contains("toBeVisible"));
        assertTrue(section.contains("TIMED_OUT"));
        assertTrue(section.contains("<dt>Configured timeout</dt><dd>500 ms</dd>"));
        assertTrue(section.contains("<dt>Measured execution time</dt><dd>7 ms</dd>"));
        assertFalse(section.contains("Outer lost step"));
        assertFalse(section.contains("Inner retained step"));
    }

    private static UiTestLensSession failedSession(int maxEvents) {
        var session = UiTestLensSession.start("retained step rendering", RetryOutcomePolicy.REPORT_ONLY, 0, null,
                TraceRetentionOptions.builder().maxEvents(maxEvents).build());
        session.markSensor(SensorMetadata.builder("step-html", "Step HTML").build());
        var sink = new TraceLogSink(session);
        try (var outer = session.openDiagnosticStepScope()) {
            sink.accept(start("Outer lost step"));
            outer.bodyStarted();
            try (var inner = session.openDiagnosticStepScope()) {
                sink.accept(start("Inner retained step"));
                inner.bodyStarted();
                sink.accept(UiTestLensLogEntry.builder().eventType(UiTestLensEventType.ASSERTION_TIMED_OUT)
                        .status(UiTestLensStatus.FAILED).action("assert.toBeVisible")
                        .metadata("assertion", "toBeVisible").metadata("operationId", "retention-assertion")
                        .metadata("durationMs", "7").metadata("configuredTimeout", "PT0.5S").build());
            }
        }
        session.finishFailed(new AssertionFailure());
        return session;
    }

    private static UiTestLensLogEntry start(String name) {
        return UiTestLensLogEntry.builder().eventType(UiTestLensEventType.STEP_STARTED)
                .status(UiTestLensStatus.STARTED).step(name).action("step").metadata("stepName", name).build();
    }

    private static String section(String html) {
        int start = html.indexOf("<section id=\"sensor-final-failure\"");
        assertTrue(start >= 0);
        return html.substring(start, html.indexOf("</section>", start));
    }

    private static final class AssertionFailure extends AssertionError implements TraceAssertionFailure {
        @Override public String assertionOperationId() { return "retention-assertion"; }
    }
}
