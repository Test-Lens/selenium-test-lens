package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.SensorFailure;

import java.util.Optional;
import java.util.function.Supplier;

/** Presentation of the existing final-failure snapshot, without event correlation or inference. */
final class SensorFailureHtmlSection {
    private SensorFailureHtmlSection() { }

    static void appendTo(StringBuilder out, Supplier<Optional<SensorFailure>> source) {
        Optional<SensorFailure> snapshot = source.get();
        if (snapshot.isEmpty()) return;
        SensorFailure failure = snapshot.orElseThrow();
        StringBuilder section = new StringBuilder(2_000);
        section.append("<section id=\"sensor-final-failure\" aria-labelledby=\"sensor-final-failure-title\" data-correlation=\"")
                .append(escape(failure.correlation().name())).append("\"><h2 id=\"sensor-final-failure-title\">Final sensor failure</h2>")
                .append("<dl class=\"kv\">");
        value(section, "Session status", failure.sessionStatus().name());
        value(section, "Assertion correlation", failure.correlation().name());
        if (failure.assertion().isPresent()) {
            var assertion = failure.assertion().orElseThrow();
            value(section, "Assertion operation", assertion.operation());
            value(section, "Assertion outcome", assertion.outcome().name());
            value(section, "Target label", assertion.targetLabel().orElse("Unknown"));
            value(section, "Label origin", switch (assertion.targetOrigin()) {
                case EXPLICIT_USER -> "Explicit author label";
                case INHERITED_USER -> "Inherited author label";
                case UNKNOWN -> "Unknown";
            });
            value(section, "Measured execution time", assertion.elapsed()
                    .map(duration -> duration.toMillis() + " ms").orElse("Unknown"));
            value(section, "Configured timeout", failure.configuredTimeout()
                    .map(SensorFailureHtmlSection::configuredLimit).orElse("Unknown"));
            appendStep(section, failure);
            section.append("</dl><p class=\"muted\">The final error is linked to this retained assertion. ")
                    .append("This does not establish a business root cause or a server-side outcome. ")
                    .append("The recorded condition was not confirmed; no claim about every moment or execution path is made.</p>");
        } else {
            value(section, "Configured timeout", "Unknown");
            appendStep(section, failure);
            section.append("</dl><p>The final error could not be uniquely linked to a retained assertion.</p>")
                    .append("<p class=\"muted\">").append(escape(explanation(failure.reason()))).append("</p>");
        }
        section.append("<p class=\"muted\">Elapsed is measured execution time, not a configured timeout. ")
                .append("A configured limit does not establish an effective overall deadline, time actually waited, ")
                .append("or that timeout exhaustion caused an immediate FAILED outcome. ")
                .append("Polling entries are not separate final failures. No last timeline error is selected when correlation is unknown.</p>")
                .append("<p class=\"muted\">Step path completeness refers only to retained synchronous managed scopes, not the whole test. ")
                .append("Missing step information does not prove that no step ran. ")
                .append("No ancestor or last timeline step is substituted for an unknown leaf.</p></section>");
        out.append(section);
    }

    private static void appendStep(StringBuilder out, SensorFailure failure) {
        var step = failure.step();
        value(out, "Confirmed step", step.map(SensorFailure.StepExecution::name).orElse("Unknown"));
        var path = failure.stepPath();
        if (step.isEmpty() || path.isEmpty()) {
            value(out, "Step path availability", "Unknown");
            value(out, "Step path", "Unknown");
            return;
        }
        value(out, "Step path availability", failure.stepPathComplete()
                ? "Complete retained scope chain" : "Partial retained scope chain");
        out.append("<dt>Step path</dt><dd><ol aria-label=\"Confirmed step path\">");
        for (var entry : path) out.append("<li>").append(escape(entry.name())).append("</li>");
        out.append("</ol>");
        if (!failure.stepPathComplete()) {
            out.append("<p class=\"muted\">Only a contiguous retained suffix is available. Missing ancestors are not reconstructed.</p>");
        }
        out.append("</dd>");
    }

    private static String explanation(SensorFailure.Reason reason) {
        return switch (reason) {
            case NO_FINAL_THROWABLE -> "No final exception was supplied to session finalization.";
            case NO_ASSERTION_REFERENCE -> "The final exception's cause chain has no usable Lens assertion reference.";
            case AMBIGUOUS_CAUSE_CHAIN -> "The final exception's cause chain contains more than one assertion reference.";
            case INCOMPLETE_CAUSE_CHAIN -> "The final exception's cause chain could not be followed unambiguously within the diagnostic limit.";
            case NO_RETAINED_ASSERTION -> "No matching terminal assertion event is retained in this session; evidence may be absent or removed by retention.";
            case AMBIGUOUS_RETAINED_ASSERTION -> "More than one matching terminal assertion event is retained.";
            case DIAGNOSTIC_UNAVAILABLE -> "Required diagnostic information is unavailable or incomplete.";
            case MATCHED_ASSERTION -> "The snapshot does not provide assertion details.";
        };
    }

    private static void value(StringBuilder out, String label, String value) {
        out.append("<dt>").append(escape(label)).append("</dt><dd>").append(escape(value)).append("</dd>");
    }

    private static String configuredLimit(java.time.Duration duration) {
        return java.math.BigDecimal.valueOf(duration.getSeconds()).movePointRight(3)
                .add(java.math.BigDecimal.valueOf(duration.getNano(), 6)).stripTrailingZeros().toPlainString() + " ms";
    }

    private static String escape(String value) { return TraceHtmlEscaper.escape(value); }
}
