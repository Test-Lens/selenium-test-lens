package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.SensorDiagnostics;
import io.github.testlens.core.trace.TraceStatus;

import java.util.Optional;
import java.util.function.Supplier;

/** Presentation of the existing core snapshot, not a separate event analyzer. */
final class SensorDiagnosticsHtmlSection {
    private SensorDiagnosticsHtmlSection() { }

    // Runtime failures intentionally follow the existing HTML export failure contract.
    static void appendTo(StringBuilder out, Supplier<Optional<SensorDiagnostics>> source) {
        Optional<SensorDiagnostics> snapshot = source.get();
        if (snapshot.isEmpty()) return;
        SensorDiagnostics diagnostics = snapshot.orElseThrow();
        StringBuilder section = new StringBuilder(5_000);
        section.append("<section id=\"sensor-diagnostics\" aria-labelledby=\"sensor-diagnostics-title\" data-session-status=\"")
                .append(escape(diagnostics.sessionStatus().name()))
                .append("\" data-trace-availability=\"").append(escape(diagnostics.traceAvailability().name()))
                .append("\"><h2 id=\"sensor-diagnostics-title\">Sensor diagnostics</h2>")
                .append("<p>This snapshot summarizes retained diagnostic events, not test coverage. ")
                .append("Event counts are not operation counts.</p><dl class=\"kv\">");
        value(section, "Snapshot session status", diagnostics.sessionStatus().name());
        value(section, "Trace availability", availabilityLabel(diagnostics.traceAvailability()));
        value(section, "Retained events", String.valueOf(diagnostics.retainedEventCount()));
        value(section, "Other retained events", String.valueOf(diagnostics.otherRetainedEventCount()));
        section.append("</dl><p class=\"muted\">")
                .append(escape(availabilityExplanation(diagnostics.traceAvailability())))
                .append("</p><div class=\"table-wrap\" role=\"region\" aria-label=\"Sensor diagnostic event evidence\" tabindex=\"0\">")
                .append("<table><thead><tr><th scope=\"col\">Category</th><th scope=\"col\">Observation</th>")
                .append("<th scope=\"col\">Retained events</th><th scope=\"col\">Label information</th>")
                .append("<th scope=\"col\">Timing information</th><th scope=\"col\">Event statuses</th></tr></thead><tbody>");
        for (SensorDiagnostics.Kind kind : SensorDiagnostics.Kind.values()) {
            SensorDiagnostics.Evidence evidence = diagnostics.evidence(kind);
            section.append("<tr data-sensor-kind=\"").append(escape(kind.name())).append("\">");
            cell(section, kindLabel(kind));
            cell(section, switch (evidence.presence()) {
                case CONFIRMED -> "Confirmed";
                case UNKNOWN -> "Unknown";
            });
            cell(section, String.valueOf(evidence.recordedEvents()));
            if (evidence.recordedEvents() == 0) {
                cell(section, "Unknown — no retained event to inspect");
                cell(section, "Unknown — no retained event to inspect");
                cell(section, "Unknown — no retained event to inspect");
            } else {
                section.append("<td>");
                line(section, "Available", evidence.namedEvents());
                line(section, "Missing field", evidence.missingNameEvents());
                line(section, "Unknown", evidence.unknownNameEvents());
                section.append("</td><td>");
                line(section, "Recorded", evidence.eventsWithTiming());
                line(section, "Unknown", evidence.recordedEvents() - evidence.eventsWithTiming());
                section.append("</td><td>");
                for (TraceStatus status : TraceStatus.values()) {
                    Integer count = evidence.recordedStatuses().get(status);
                    if (count != null) line(section, status.name(), count);
                }
                section.append("</td>");
            }
            section.append("</tr>");
        }
        section.append("</tbody></table></div>")
                .append("<p class=\"muted\">No retained event does not prove an operation was not executed. ")
                .append("Raw Selenium, JavaScript and external JUnit/TestNG assertions may be unobserved. ")
                .append("Unknown is missing knowledge, not a user error.</p>")
                .append("<p class=\"muted\">Event statuses describe retained entries, not a new assessment of the session result. ")
                .append("Polling retries and caught failures do not determine final test failure.</p>")
                .append("<details class=\"details\"><summary>How to read these observations</summary><ul>")
                .append("<li>Confirmed means that an event in the category was retained. Other retained events include ")
                .append("session bookkeeping and categories not classified by SensorDiagnostics.</li>")
                .append("<li>Available means a nonempty recorded step name or target label, not a judgment about its business meaning. ")
                .append("Missing field means an explicitly empty supported field. Unknown includes absent or wholly redacted fields.</li>")
                .append("<li>Timing counts reflect recorded timing fields, not summed durations. Default zero duration alone ")
                .append("does not prove a measured zero-length operation.</li>")
                .append("<li>Closed snapshots exclude callbacks arriving after closure. Events are not assigned to a parent step ")
                .append("or treated as a failure cause by this summary.</li></ul></details></section>");
        out.append(section);
    }

    private static String kindLabel(SensorDiagnostics.Kind kind) {
        return switch (kind) {
            case STEPS -> "Steps";
            case LOCATOR_OPERATIONS -> "Locator operations";
            case NATIVE_OPERATIONS -> "Observed native operations";
            case ASSERTIONS -> "Assertions";
            case TECHNICAL_OBSERVATIONS -> "Technical observations";
            case ASSERTION_POLLING -> "Assertion polling";
            case RECOVERY_RETRIES -> "Recovery retry events";
        };
    }

    private static String availabilityLabel(SensorDiagnostics.TraceAvailability availability) {
        return switch (availability) {
            case IN_PROGRESS -> "In progress";
            case NO_RECORDED_LOSS -> "No recorded loss";
            case INCOMPLETE -> "Incomplete retained trace";
            case SUMMARY_ONLY -> "Summary only";
            case UNKNOWN -> "Unknown";
        };
    }

    private static String availabilityExplanation(SensorDiagnostics.TraceAvailability availability) {
        return switch (availability) {
            case IN_PROGRESS -> "The session is still active. This is an interim diagnostics snapshot; the final outcome "
                    + "and final recorder completeness are not yet known.";
            case NO_RECORDED_LOSS -> "The closed recorder reported no loss at its snapshot boundary. "
                    + "This does not establish that Lens observed the whole test.";
            case INCOMPLETE -> "The closed recorder reports missing, truncated or partial evidence. Counts cover retained "
                    + "fragments only; absent events do not establish that code was not executed.";
            case SUMMARY_ONLY -> "Passed-session detail was reduced to the configured summary. Missing event categories "
                    + "cannot establish which operations or assertions ran.";
            case UNKNOWN -> "The recorder information needed to assess retained trace availability is unavailable. "
                    + "This is not a test failure.";
        };
    }

    private static void value(StringBuilder out, String label, String value) {
        out.append("<dt>").append(escape(label)).append("</dt><dd>").append(escape(value)).append("</dd>");
    }

    private static void cell(StringBuilder out, String value) {
        out.append("<td>").append(escape(value)).append("</td>");
    }

    private static void line(StringBuilder out, String label, int count) {
        out.append("<div>").append(escape(label)).append(": ").append(escape(String.valueOf(count))).append("</div>");
    }

    private static String escape(String value) { return TraceHtmlEscaper.escape(value); }
}
