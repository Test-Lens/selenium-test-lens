package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.SensorDiagnostics;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.TraceRetentionOptions;
import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class SensorDiagnosticsHtmlTest {
    @Test
    void markedSessionIncludesSensorDiagnosticsSection() {
        UiTestLensSession session = UiTestLensSession.start("sensor report");
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());

        String html = new TraceHtmlExporter().export(session);

        assertTrue(html.contains("<section id=\"sensor-diagnostics\""));
    }

    @Test void emptyActiveSensorReportsUnknownEvidenceAndHonestLimitations() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        String section = section(session.exportHtml());
        assertTrue(section.contains("aria-labelledby=\"sensor-diagnostics-title\""));
        assertTrue(section.contains("<h2 id=\"sensor-diagnostics-title\">Sensor diagnostics</h2>"));
        assertSnapshot(section, session.sensorDiagnostics().orElseThrow());
        for (String heading : List.of("Category", "Observation", "Retained events", "Label information",
                "Timing information", "Event statuses")) assertTrue(Pattern.compile("<th[^>]*>" + heading + "</th>").matcher(section).find());
        for (SensorDiagnostics.Kind kind : SensorDiagnostics.Kind.values()) {
            String row = row(section, kind);
            assertTrue(row.contains("Unknown"));
            assertTrue(row.toLowerCase().contains("no retained event to inspect"));
        }
        String prose = text(section).toLowerCase();
        assertTrue(prose.contains("events"));
        assertTrue(prose.contains("operation"));
        assertTrue(prose.contains("polling"));
        assertTrue(prose.contains("caught"));
        assertTrue(prose.contains("selenium"));
        assertTrue(prose.contains("javascript"));
        assertTrue(Pattern.compile("external[^.]*assertions").matcher(prose).find());
        assertFalse(section.contains("%"));
    }

    @Test void finalSnapshotsKeepPassedAndFailedOutcomesAndOriginalFailureUnchanged() {
        for (boolean failed : List.of(false, true)) {
            UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
            session.addEvent(TraceEvent.failed(TraceEventType.ACTION_FAILED, "caught failure",
                    new IllegalArgumentException("caught"), Duration.ofMillis(2)));
            AssertionError cause = new AssertionError("primary cause");
            IllegalStateException original = new IllegalStateException("original", cause);
            if (failed) session.finishFailed(original); else session.finishPassed();
            var metadata = session.metadata();
            var events = session.events();
            String json = normalizedJson(session.exportJson());
            var snapshot = session.sensorDiagnostics().orElseThrow();

            String section = section(session.exportHtml());

            assertSnapshot(section, snapshot);
            assertEquals(failed ? TraceStatus.FAILED : TraceStatus.PASSED, snapshot.sessionStatus());
            assertTrue(text(row(section, SensorDiagnostics.Kind.LOCATOR_OPERATIONS)).contains("FAILED"));
            assertSame(metadata, session.metadata());
            assertEquals(events, session.events());
            assertEquals(json, normalizedJson(session.exportJson()));
            assertSame(cause, original.getCause());
            assertFalse(json.contains("sensorDiagnostics"));
        }
    }

    @Test void labelsTimingAndStatusesUseSnapshotCountersWithoutExposingRawFields() {
        String secret = "<script>private-form-selector-exception</script>";
        UiTestLensSession session = UiTestLensSession.start(secret, RetryOutcomePolicy.REPORT_ONLY, 0, RedactionPolicy.disabled());
        session.markSensor(SensorMetadata.builder("private-sensor-id-canary", secret).description(secret).environment(secret).build());
        session.addEvent(TraceEvent.failed(TraceEventType.ACTION_FAILED, secret,
                new IllegalArgumentException(secret), Duration.ofMillis(2)).toBuilder()
                .attribute("target.label", secret).attribute("selector", secret).attribute("value", secret).build());
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_PASSED, TraceStatus.PASSED, secret)
                .attribute("target.label", " ").attribute("metadata.durationMs", "0").build());
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_PASSED, TraceStatus.PASSED, secret).build());
        var snapshot = session.sensorDiagnostics().orElseThrow();
        assertEquals(1, snapshot.evidence(SensorDiagnostics.Kind.LOCATOR_OPERATIONS).namedEvents());
        assertEquals(1, snapshot.evidence(SensorDiagnostics.Kind.LOCATOR_OPERATIONS).missingNameEvents());
        assertEquals(1, snapshot.evidence(SensorDiagnostics.Kind.LOCATOR_OPERATIONS).unknownNameEvents());
        String section = section(session.exportHtml());
        String action = text(row(section, SensorDiagnostics.Kind.LOCATOR_OPERATIONS));
        for (String expected : List.of("Confirmed", "Available: 1", "Missing field: 1", "Unknown: 1", "Recorded: 2", "PASSED: 2", "FAILED: 1"))
            assertTrue(action.contains(expected), expected + " in " + action);
        assertFalse(row(section, SensorDiagnostics.Kind.LOCATOR_OPERATIONS).contains("badge"));
        for (String raw : List.of(secret, "private-sensor-id-canary", "private-form-selector-exception", "<script", "&lt;script")) assertFalse(section.contains(raw));
    }

    @Test void evictionTruncationAndSummaryOnlyReportTheActualRetainedSnapshot() {
        List<TraceRetentionOptions> limits = List.of(
                TraceRetentionOptions.builder().maxEvents(3).build(),
                TraceRetentionOptions.builder().maxBytes(8_000).maxEventBytes(700).build(),
                TraceRetentionOptions.builder().passedSessionRetention(PassedTraceRetention.SUMMARY_ONLY).build());
        for (TraceRetentionOptions retention : limits) {
            UiTestLensSession session = sensor(retention);
            for (int i = 0; i < 10; i++) session.addEvent(TraceEvent.builder(TraceEventType.STEP_PASSED,
                    TraceStatus.PASSED, "step").message("large detail ".repeat(200)).build());
            session.finishPassed();
            SensorDiagnostics snapshot = session.sensorDiagnostics().orElseThrow();
            assertEquals(retention.passedSessionRetention() == PassedTraceRetention.SUMMARY_ONLY
                    ? SensorDiagnostics.TraceAvailability.SUMMARY_ONLY : SensorDiagnostics.TraceAvailability.INCOMPLETE,
                    snapshot.traceAvailability());
            assertSnapshot(section(session.exportHtml()), snapshot);
        }
    }

    @Test void sectionIsIndependentOfSummaryAndJsonOptionsAndNeverAddedToSuiteOrOrdinaryReports() {
        UiTestLensSession sensor = sensor(TraceRetentionOptions.defaults());
        String html = sensor.exportHtml(TraceHtmlExportOptions.builder().includeEventTypeSummary(false).includeJsonPayload(false).build());
        assertSnapshot(section(html), sensor.sensorDiagnostics().orElseThrow());
        assertFalse(html.contains("Raw JSON"));
        UiTestLensSession ordinary = UiTestLensSession.start("ordinary");
        for (String report : List.of(ordinary.exportHtml(), new TraceHtmlExporter().exportSuite(List.of()),
                new TraceHtmlExporter().exportSuite(List.of(sensor, ordinary)))) {
            assertFalse(report.contains("sensor-diagnostics"));
            assertFalse(report.contains("Sensor diagnostics"));
        }
    }

    @Test void rendererReadsOneImmutableSnapshotAndPropagatesDiagnosticFailureWithoutPartialOutput() {
        UiTestLensSession session = sensor(TraceRetentionOptions.defaults());
        SensorDiagnostics snapshot = session.sensorDiagnostics().orElseThrow();
        session.finishPassed();
        AtomicInteger calls = new AtomicInteger();
        StringBuilder output = new StringBuilder();
        SensorDiagnosticsHtmlSection.appendTo(output, () -> { calls.incrementAndGet(); return Optional.of(snapshot); });
        assertEquals(1, calls.get());
        assertSnapshot(output.toString(), snapshot);
        StringBuilder absent = new StringBuilder("existing");
        SensorDiagnosticsHtmlSection.appendTo(absent, Optional::empty);
        assertEquals("existing", absent.toString());
        RuntimeException failure = new IllegalStateException("diagnostic failure");
        var metadata = session.metadata();
        var events = session.events();
        StringBuilder failed = new StringBuilder("existing");
        assertSame(failure, assertThrows(RuntimeException.class, () -> SensorDiagnosticsHtmlSection.appendTo(failed,
                () -> { session.sensorDiagnostics(); throw failure; })));
        assertEquals("existing", failed.toString());
        assertSame(metadata, session.metadata());
        assertEquals(events, session.events());
    }

    private static UiTestLensSession sensor(TraceRetentionOptions retention) {
        UiTestLensSession session = UiTestLensSession.start("sensor report", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.defaults(), retention);
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());
        return session;
    }

    private static String section(String html) {
        int start = html.indexOf("<section id=\"sensor-diagnostics\"");
        assertTrue(start >= 0, "sensor section missing");
        assertEquals(start, html.lastIndexOf("<section id=\"sensor-diagnostics\""), "one section per session report");
        int end = html.indexOf("</section>", start);
        assertTrue(end > start, "sensor section must close");
        return html.substring(start, end + "</section>".length());
    }

    private static String row(String section, SensorDiagnostics.Kind kind) {
        var match = Pattern.compile("<tr[^>]*data-sensor-kind=\"" + kind.name() + "\"[^>]*>(.*?)</tr>", Pattern.DOTALL).matcher(section);
        assertTrue(match.find(), "missing category " + kind);
        return match.group(1);
    }

    private static void assertSnapshot(String section, SensorDiagnostics snapshot) {
        assertTrue(section.contains("data-session-status=\"" + snapshot.sessionStatus() + "\""));
        assertTrue(section.contains("data-trace-availability=\"" + snapshot.traceAvailability() + "\""));
        String availability = switch (snapshot.traceAvailability()) {
            case IN_PROGRESS -> "In progress";
            case NO_RECORDED_LOSS -> "No recorded loss";
            case INCOMPLETE -> "Incomplete retained trace";
            case SUMMARY_ONLY -> "Summary only";
            case UNKNOWN -> "Unknown";
        };
        assertTrue(section.contains("<dd>" + availability + "</dd>"));
        String plain = text(section);
        for (String label : List.of("Snapshot session status", "Trace availability", "Retained events", "Other retained events")) assertTrue(plain.contains(label));
        assertTrue(Pattern.compile("Retained events\\s+" + snapshot.retainedEventCount() + "\\b").matcher(plain).find(), plain);
        assertTrue(Pattern.compile("Other retained events\\s+" + snapshot.otherRetainedEventCount() + "\\b").matcher(plain).find(), plain);
        int previous = -1;
        for (SensorDiagnostics.Kind kind : SensorDiagnostics.Kind.values()) {
            int position = section.indexOf("data-sensor-kind=\"" + kind + "\"");
            assertTrue(position > previous, "categories follow enum order");
            previous = position;
            String row = row(section, kind);
            var evidence = snapshot.evidence(kind);
            assertEquals(6, Pattern.compile("<td(?:\\s[^>]*)?>").matcher(row).results().count());
            assertTrue(text(row).contains(snapshot.evidence(kind).presence() == SensorDiagnostics.Observation.CONFIRMED ? "Confirmed" : "Unknown"));
            assertTrue(Pattern.compile("<td[^>]*>\\s*" + snapshot.evidence(kind).recordedEvents() + "\\s*</td>").matcher(row).find(), row);
            if (evidence.recordedEvents() > 0) {
                String plainRow = text(row);
                for (String count : List.of("Available: " + evidence.namedEvents(), "Missing field: " + evidence.missingNameEvents(),
                        "Unknown: " + evidence.unknownNameEvents(), "Recorded: " + evidence.eventsWithTiming(),
                        "Unknown: " + (evidence.recordedEvents() - evidence.eventsWithTiming()))) assertTrue(plainRow.contains(count), count);
                evidence.recordedStatuses().forEach((status, count) -> assertTrue(plainRow.contains(status.name() + ": " + count)));
            }
        }
    }

    private static String text(String html) { return html.replaceAll("<[^>]*>", " ").replaceAll("\\s+", " ").trim(); }
    private static String normalizedJson(String json) { return json.replaceAll("\"generatedAt\"\\s*:\\s*\"[^\"]*\"", "\"generatedAt\":\"normalized\""); }
}
