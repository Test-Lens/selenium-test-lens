package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.SensorFailure;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.export.StepTimelineModel.Kind;
import io.github.testlens.core.trace.export.StepTimelineModel.Row;

import java.time.Duration;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static io.github.testlens.core.trace.export.ReportFormat.escape;

/**
 * The answer of the "Why it failed" panel, derived only from recorded evidence. The sensor's confirmed final
 * failure wins, then a page health failure, then the first failed operation. A failed network request is reported
 * as a time correlation within the failed step, never as the confirmed cause.
 */
final class FailureExplanation {
    record Fact(String term, String valueHtml, String plainValue) {}

    final String sentenceHtml;
    final String sentencePlain;
    final List<Fact> facts;
    final TraceFailure failure;
    final Row failedRow;
    final Row failedStep;
    final Row failedRequest;
    final Row pageHealth;
    /** How the reported request relates to the failure; null when no failed request is reported. */
    final NetworkRelation relation;

    /**
     * Strength of the link between a network observation and the failure. A request is never promoted to the cause:
     * the strongest claim a request can earn is "potentially related".
     */
    enum NetworkRelation {
        POTENTIALLY_RELATED("Potentially related: it overlapped the failed operation. Not a confirmed cause.",
                "potentially related, not a confirmed cause"),
        TIME_CORRELATION("Time correlation only, not a confirmed cause.", "time correlation only");

        final String caveat;
        final String plain;

        NetworkRelation(String caveat, String plain) {
            this.caveat = caveat;
            this.plain = plain;
        }
    }

    private FailureExplanation(String sentenceHtml, String sentencePlain, List<Fact> facts, TraceFailure failure,
                               Row failedRow, Row failedStep, Row failedRequest, Row pageHealth,
                               NetworkRelation relation) {
        this.relation = relation;
        this.sentenceHtml = sentenceHtml;
        this.sentencePlain = sentencePlain;
        this.facts = List.copyOf(facts);
        this.failure = failure;
        this.failedRow = failedRow;
        this.failedStep = failedStep;
        this.failedRequest = failedRequest;
        this.pageHealth = pageHealth;
    }

    static FailureExplanation of(UiTestLensSession session, StepTimelineModel model, int maxMessageLength) {
        Optional<SensorFailure> sensor = sensorFailure(session);
        TraceFailure failure = sessionFailure(session.events());
        Row pageHealth = model.rows.stream()
                .filter(row -> row.kind == Kind.PAGE_HEALTH && row.status == TraceStatus.FAILED)
                .findFirst().orElse(null);
        Row failedRow = sensor.flatMap(value -> confirmedRow(model, value)).orElseGet(() -> firstFailedOperation(model));
        Row failedStep = failedRow != null ? innermostStep(failedRow) : deepestFailedStep(model);
        Row lastPassed = failedRow == null ? null : lastPassedActionBefore(model, failedRow);
        Row request = failedRequestNear(model, failedRow, failedStep);

        String finalMessage = firstLine(failure == null ? sessionMessage(session.events()) : failure.message());
        StringBuilder html = new StringBuilder();
        StringBuilder plain = new StringBuilder();
        boolean pageHealthStopped = pageHealth != null
                && (failure == null || failure.exceptionType().endsWith("PageHealthException") || failedRow != null);
        if (pageHealthStopped) {
            String summary = pageHealth.pageHealthSummary();
            sentence(html, plain, "The page was unhealthy: " + summary + ".");
            if (failedRow != null) {
                sentence(html, plain, " Test Lens stopped " + failedRow.name() + " early instead of waiting for its timeout.");
            }
        } else if (failedRow != null) {
            sentence(html, plain, operationSentence(failedRow, finalMessage, sensor));
        } else if (!finalMessage.isBlank()) {
            sentence(html, plain, finalMessage.endsWith(".") ? finalMessage : finalMessage + ".");
        } else {
            sentence(html, plain, "The test failed without a recorded failed operation.");
        }

        List<Fact> facts = new ArrayList<>();
        OperationDiagnostics operation = OperationDiagnostics.ofFinalFailure(model, failedRow, failure);
        NetworkRelation relation = request == null ? null : relation(request, failedRow);
        if (failedRow != null) {
            String term = switch (failedRow.kind) {
                case ASSERTION -> "Failed assertion";
                case WAIT -> "Failed wait";
                default -> "Failed action";
            };
            String timing = timing(failedRow, sensor);
            facts.add(new Fact(term, "<code>" + escape(failedRow.name()) + "</code>"
                    + (timing.isEmpty() ? "" : " <span class=\"tl-fact-note\">&middot; " + escape(timing) + "</span>"),
                    failedRow.name() + (timing.isEmpty() ? "" : " · " + timing)));
        }
        String stepPath = stepPath(failedStep, sensor);
        if (!stepPath.isEmpty()) facts.add(new Fact("Failed step", escape(stepPath), stepPath));
        if (!operation.authStage.isEmpty()) {
            String stage = "Managed Auth State · " + operation.authStage
                    + (operation.authReason.isEmpty() ? "" : " (" + operation.authReason + ")");
            facts.add(new Fact("Lifecycle stage", escape(stage), stage));
        }
        // What the test tried, on which element, what it expected, what was observed, why it failed.
        if (!operation.action.isEmpty()) facts.add(code("Action", operation.action));
        if (!operation.locator.isEmpty()) facts.add(code("Locator", operation.locator));
        if (!operation.expected.isEmpty()) facts.add(text("Expected", operation.expected));
        if (operation.timeoutMs >= 0) facts.add(text("Timeout", operation.timeoutMs + " ms"));
        if (operation.elapsedMs >= 0 && !operation.action.isEmpty()) facts.add(text("Elapsed", operation.elapsedMs + " ms"));
        if (!operation.outcome.isEmpty()) facts.add(text("Outcome", OperationDiagnostics.outcomeText(operation.outcome)));
        if (operation.hasObservation()) {
            List<String> observed = new ArrayList<>();
            if (!operation.lastState.isEmpty()) observed.add(operation.lastStateText());
            if (!operation.matched.isEmpty()) observed.add("matched elements: " + operation.matched);
            if (!operation.firstMatchVisible.isEmpty()) {
                observed.add("first match visible: " + ("true".equals(operation.firstMatchVisible) ? "yes" : "no"));
            }
            if (!operation.firstMatchEnabled.isEmpty()) {
                observed.add("first match enabled: " + ("true".equals(operation.firstMatchEnabled) ? "yes" : "no"));
            }
            facts.add(text("Last observed state", String.join(" · ", observed)));
        }
        if (lastPassed != null) {
            facts.add(new Fact("Last passed action", "<code>" + escape(lastPassed.name()) + "</code>", lastPassed.name()));
        }
        appendCauses(facts, causesBelow(failure, failedRow), maxMessageLength);
        if (failedRow == null && failure != null && !pageHealthStopped) {
            String boundary = boundary(session, failure);
            facts.add(new Fact("Observability", "<span class=\"tl-fact-caveat\">" + escape(boundary) + "</span>", boundary));
        }
        if (request != null) {
            String duration = request.duration == null ? "" : ReportFormat.duration(request.duration);
            facts.add(new Fact(relation == NetworkRelation.POTENTIALLY_RELATED ? "Related network observation" : "First failed request",
                    "<code class=\"tl-fail-text\">" + escape(request.name()) + "</code>"
                    + (duration.isEmpty() ? "" : " <span class=\"tl-fact-note\">&middot; " + escape(duration) + "</span>")
                    + "<span class=\"tl-fact-caveat\">" + escape(relation.caveat) + "</span>",
                    request.name() + (duration.isEmpty() ? "" : " · " + duration) + " (" + relation.plain + ")"));
        }
        if (pageHealth != null) {
            String details = pageHealthDetails(pageHealth);
            facts.add(new Fact("Page health", escape(pageHealth.pageHealthSummary())
                    + (details.isEmpty() ? "" : " <span class=\"tl-fact-note\">&middot; " + escape(details) + "</span>"),
                    pageHealth.pageHealthSummary() + (details.isEmpty() ? "" : " · " + details)));
            String url = pageHealth.attribute("metadata.pageHealthUrl");
            if (!url.isEmpty()) facts.add(new Fact("Page", "<code>" + escape(url) + "</code>", url));
        }
        sensor.ifPresent(value -> {
            String text = value.correlation() == SensorFailure.Correlation.CONFIRMED
                    ? "Confirmed: the thrown failure matches this assertion"
                    : "Not correlated with a recorded assertion (" + value.reason().name() + ")";
            facts.add(new Fact("Final failure", escape(text), text));
        });
        return new FailureExplanation(html.toString(), plain.toString(), facts, failure, failedRow, failedStep, request,
                pageHealth, relation);
    }

    /** Plain-text summary for the "Copy failure summary" button. */
    String plainSummary(UiTestLensSession session, String totalDuration, int maxMessageLength) {
        StringBuilder out = new StringBuilder();
        out.append("FAILED ").append(session.metadata().name());
        if (!totalDuration.isEmpty()) out.append(" (").append(totalDuration).append(')');
        out.append('\n').append(sentencePlain).append('\n');
        for (Fact fact : facts) out.append(fact.term()).append(": ").append(fact.plainValue()).append('\n');
        if (failure != null) {
            out.append("Exception: ").append(exceptionLine(failure, maxMessageLength)).append('\n');
        }
        return out.toString();
    }

    static String simpleType(TraceFailure failure) {
        String type = failure.exceptionType() == null ? "" : failure.exceptionType();
        int dot = type.lastIndexOf('.');
        return dot >= 0 ? type.substring(dot + 1) : type;
    }

    static String exceptionLine(TraceFailure failure, int maxMessageLength) {
        String type = failure.exceptionType() == null ? "" : failure.exceptionType();
        int dot = type.lastIndexOf('.');
        String simple = dot >= 0 ? type.substring(dot + 1) : type;
        String message = ReportFormat.preview(failure.message(), maxMessageLength);
        if (simple.isEmpty()) return message;
        return message.isEmpty() ? simple : simple + ": " + message;
    }

    /** The first stack frame outside the JDK, test frameworks, Selenium and Test Lens. */
    static String firstApplicationFrame(String stackTrace) {
        if (stackTrace == null) return "";
        for (String line : stackTrace.split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.startsWith("at ")) continue;
            String frame = trimmed.substring(3);
            if (frame.startsWith("java.") || frame.startsWith("javax.") || frame.startsWith("jdk.")
                    || frame.startsWith("sun.") || frame.startsWith("org.junit.") || frame.startsWith("org.testng.")
                    || frame.startsWith("org.openqa.") || frame.startsWith("io.github.testlens.")
                    || frame.startsWith("org.apache.maven.") || frame.startsWith("org.opentest4j.")) continue;
            return trimmed;
        }
        return "";
    }

    private static Optional<SensorFailure> sensorFailure(UiTestLensSession session) {
        try {
            return session.sensorFailure();
        } catch (RuntimeException ignored) {
            return Optional.empty();
        }
    }

    /** What is known about a failure that no Lens operation reported. */
    private static String boundary(UiTestLensSession session, TraceFailure failure) {
        CommandReport commands = CommandReport.of(session, "", 0);
        CommandEntry last = commands.lastFailure();
        // An incomplete history can still name a failed command, but only a complete one proves that none failed.
        if (!commands.complete() && !(commands.observed() && last != null && fromSelenium(failure))) {
            return "No failed Test Lens operation was recorded. The failing command ran outside the Lens "
                    + "observability boundary (for example through the raw WebDriver), so the details above come "
                    + "from the exception only.";
        }
        if (last == null || !fromSelenium(failure)) {
            return "No Test Lens operation failed, so the details above come from the exception. "
                    + "The WebDriver commands of the test are listed in this report.";
        }
        return "No Test Lens operation failed, so the details above come from the exception. The last WebDriver command "
                + "answered with an error was " + CommandReport.actionName(last) + " at "
                + ReportFormat.offset(last.offset()) + (last.error().isEmpty() ? "" : ": " + last.error()) + ".";
    }

    private static boolean fromSelenium(TraceFailure failure) {
        return failure.exceptionType().startsWith("org.openqa.selenium.")
                || failure.rootCause().filter(root -> root.exceptionType().startsWith("org.openqa.selenium.")).isPresent();
    }

    private static Optional<Row> confirmedRow(StepTimelineModel model, SensorFailure sensor) {
        if (sensor.correlation() != SensorFailure.Correlation.CONFIRMED || sensor.assertion().isEmpty()) return Optional.empty();
        SensorFailure.AssertionDetails details = sensor.assertion().get();
        Row match = null;
        for (Row row : model.rows) {
            if (row.kind != Kind.ASSERTION || !row.failed()) continue;
            String assertion = row.attribute("metadata.assertion");
            if (!assertion.isEmpty() && !details.operation().endsWith(assertion) && !assertion.endsWith(details.operation())) continue;
            if (details.targetLabel().isPresent() && !details.targetLabel().get().equals(row.targetLabel())) continue;
            match = row;
        }
        return Optional.ofNullable(match);
    }

    private static Row firstFailedOperation(StepTimelineModel model) {
        for (Row row : model.rows) {
            if (row.failed() && (row.kind == Kind.ACTION || row.kind == Kind.ASSERTION || row.kind == Kind.WAIT
                    || row.kind == Kind.SCREENSHOT)) return row;
        }
        return null;
    }

    private static Row innermostStep(Row row) {
        Row current = row.parent;
        while (current != null && current.kind != Kind.STEP) current = current.parent;
        return current;
    }

    private static Row deepestFailedStep(StepTimelineModel model) {
        Row best = null;
        for (Row row : model.rows) {
            if (row.kind == Kind.STEP && row.failed() && (best == null || row.depth >= best.depth)) best = row;
        }
        return best;
    }

    private static Row lastPassedActionBefore(StepTimelineModel model, Row failed) {
        Row last = null;
        for (Row row : model.rows) {
            if (row == failed) break;
            if (row.kind == Kind.ACTION && row.status == TraceStatus.PASSED) last = row;
        }
        return last;
    }

    /**
     * The failed request to report next to the failure. A request that overlapped the failed operation itself is
     * preferred over one that merely happened earlier in the same step; the choice never implies causation.
     */
    private static Row failedRequestNear(StepTimelineModel model, Row failedRow, Row failedStep) {
        if (failedRow != null) {
            for (Row reference : failedRow.networkRefs) {
                if (reference.failed() && relation(reference, failedRow) == NetworkRelation.POTENTIALLY_RELATED) return reference;
            }
        }
        java.time.Instant to = failedRow != null && failedRow.end != null ? failedRow.end
                : failedStep != null && failedStep.end != null ? failedStep.end : null;
        // The failed step first, then the stages and steps that enclose it: the nearest context that saw a failure wins.
        Row scope = failedStep;
        do {
            java.time.Instant from = scope != null && scope.start != null ? scope.start : model.sessionStart;
            for (Row row : model.rows) {
                if (row.kind != Kind.NETWORK || !row.failed() || row.start == null) continue;
                // A request that belongs to a step outside this context, such as a step of another thread, is not
                // reported next to this failure even when the two overlapped in time.
                if (scope != null && row.owner != null && !inside(row.owner, scope)) continue;
                if (row.start.isBefore(from)) continue;
                if (to != null && row.start.isAfter(to)) continue;
                return row;
            }
            scope = scope == null ? null : scope.parent;
        } while (scope != null);
        return null;
    }

    private static boolean inside(Row row, Row scope) {
        for (Row current = row; current != null; current = current.parent) {
            if (current == scope) return true;
        }
        return false;
    }

    /**
     * A request is "potentially related" only when it was assigned to an execution context, overlapped the failed
     * operation itself and carried page or data traffic. Static sub-resources and requests that merely share the
     * step window stay a time correlation.
     */
    static NetworkRelation relation(Row request, Row failedRow) {
        if (failedRow == null || request.owner == null || !failedRow.networkRefs.contains(request)) {
            return NetworkRelation.TIME_CORRELATION;
        }
        String type = request.attribute("metadata.resourceType").toLowerCase(Locale.ROOT);
        boolean pageOrData = type.equals("document") || type.equals("xhr") || type.equals("fetch")
                || type.equals("xmlhttprequest") || type.equals("websocket");
        return pageOrData ? NetworkRelation.POTENTIALLY_RELATED : NetworkRelation.TIME_CORRELATION;
    }

    private static Fact code(String term, String value) {
        return new Fact(term, "<code>" + escape(value) + "</code>", value);
    }

    private static Fact text(String term, String value) {
        return new Fact(term, escape(value), value);
    }

    /** Lists the exceptions below the reported failure, so a wrapper never hides the real error. */
    private static void appendCauses(List<Fact> facts, List<TraceFailure.Cause> causes, int maxMessageLength) {
        if (causes.isEmpty()) return;
        StringBuilder html = new StringBuilder("<ol class=\"tl-causes\">");
        StringBuilder plain = new StringBuilder();
        for (TraceFailure.Cause cause : causes) {
            String type = cause.exceptionType();
            String simple = type.substring(type.lastIndexOf('.') + 1);
            String message = ReportFormat.preview(firstLine(cause.message()), maxMessageLength);
            html.append("<li><span class=\"tl-exception-type\">").append(escape(simple)).append("</span>");
            if (!message.isEmpty() && !message.equals(simple)) html.append(": ").append(escape(message));
            html.append("</li>");
            if (plain.length() > 0) plain.append(" <- ");
            plain.append(simple);
            if (!message.isEmpty() && !message.equals(simple)) plain.append(": ").append(message);
        }
        html.append("</ol>");
        facts.add(new Fact(causes.size() == 1 ? "Cause" : "Cause chain", html.toString(), plain.toString()));
    }

    /**
     * The exceptions below the reported failure. When the reported failure carries no cause, the exception of the
     * failed operation and its own causes are the real error and are listed instead.
     */
    private static List<TraceFailure.Cause> causesBelow(TraceFailure failure, Row failedRow) {
        if (failure != null && !failure.causes().isEmpty()) return failure.causes();
        TraceFailure own = failedRow == null || failedRow.terminal == null ? null : failedRow.terminal.failure();
        if (own == null) return List.of();
        List<TraceFailure.Cause> causes = new ArrayList<>();
        boolean same = failure != null && failure.exceptionType().equals(own.exceptionType())
                && firstLine(failure.message()).equals(firstLine(own.message()));
        if (failure != null && !same) causes.add(new TraceFailure.Cause(own.exceptionType(), own.message()));
        causes.addAll(own.causes());
        return causes;
    }

    private static String operationSentence(Row row, String finalMessage, Optional<SensorFailure> sensor) {
        boolean canceled = finalMessage.toLowerCase(Locale.ROOT).contains("canceled by thread interruption")
                || finalMessage.toLowerCase(Locale.ROOT).contains("interrupted");
        if (canceled) return row.name() + " was canceled because the test thread was interrupted.";
        String label = row.targetLabel();
        String within = configuredTimeout(row, sensor).map(value -> " within " + ReportFormat.duration(value)).orElse("");
        boolean timedOut = "ASSERTION_TIMED_OUT".equals(StepTimelineModel.uiType(row.terminal == null ? row.primary : row.terminal))
                || "TIMEOUT".equals(row.attribute("metadata.reason"))
                || "TIMEOUT".equals(row.attribute("metadata.waitOutcome"))
                || sensor.flatMap(SensorFailure::assertion).map(value -> value.outcome() == SensorFailure.Outcome.TIMED_OUT).orElse(false);
        switch (row.kind) {
            case ASSERTION -> {
                String subject = label.isEmpty() ? "The page" : label;
                String phrase = assertionPhrase(row.attribute("metadata.assertion"));
                if (timedOut) return subject + " never " + phrase + within + ".";
                String reason = firstLine(row.terminal == null ? "" : row.terminal.message());
                return subject + " failed " + row.assertion() + (reason.isEmpty() ? "." : ": " + reason + ".");
            }
            case WAIT -> {
                String duration = row.duration == null ? "" : " after " + ReportFormat.duration(row.duration);
                return "Wait for " + row.waitLabel() + (timedOut ? " timed out" + duration : " failed" + duration) + ".";
            }
            default -> {
                String target = label.isEmpty() ? "" : " on " + label;
                String reason = firstLine(finalMessage);
                return row.verb() + target + " failed" + (reason.isEmpty() ? "." : ": " + trimSentence(reason) + ".");
            }
        }
    }

    private static String assertionPhrase(String assertion) {
        return switch (assertion == null ? "" : assertion) {
            case "toBeVisible" -> "became visible";
            case "toBeHidden", "toBeInvisible" -> "became hidden";
            case "toHaveText", "toContainText" -> "showed the expected text";
            case "toHaveValue" -> "had the expected value";
            case "toBeEnabled" -> "became enabled";
            case "toBeDisabled" -> "became disabled";
            case "toBeChecked" -> "became checked";
            case "toHaveAttribute" -> "had the expected attribute";
            case "toHaveCount" -> "reached the expected count";
            case "toHaveUrl", "toHaveURL" -> "reached the expected URL";
            case "toHaveTitle" -> "had the expected title";
            default -> "satisfied " + (assertion == null || assertion.isEmpty() ? "the assertion" : assertion + "()");
        };
    }

    private static String timing(Row row, Optional<SensorFailure> sensor) {
        List<String> parts = new ArrayList<>();
        boolean timedOut = "ASSERTION_TIMED_OUT".equals(StepTimelineModel.uiType(row.terminal == null ? row.primary : row.terminal))
                || "TIMEOUT".equals(row.attribute("metadata.reason"))
                || "TIMEOUT".equals(row.attribute("metadata.waitOutcome"));
        if (row.duration != null) parts.add((timedOut ? "timed out after " : "failed after ") + ReportFormat.duration(row.duration));
        configuredTimeout(row, sensor).ifPresent(value -> parts.add("timeout " + ReportFormat.duration(value)));
        if (row.retries() > 0) parts.add(ReportFormat.plural(row.retries(), "recovery retry", "recovery retries"));
        return String.join(" · ", parts);
    }

    private static Optional<Duration> configuredTimeout(Row row, Optional<SensorFailure> sensor) {
        String configured = row.attribute("metadata.configuredTimeout");
        if (!configured.isEmpty()) {
            try {
                return Optional.of(Duration.parse(configured));
            } catch (DateTimeParseException ignored) {
                // Fall back to the other sources.
            }
        }
        String timeoutMs = row.attribute("metadata.timeoutMs");
        if (!timeoutMs.isEmpty()) {
            try {
                return Optional.of(Duration.ofMillis(Long.parseLong(timeoutMs.trim())));
            } catch (NumberFormatException ignored) {
                // Not a measured limit.
            }
        }
        return sensor.flatMap(SensorFailure::configuredTimeout);
    }

    private static String stepPath(Row step, Optional<SensorFailure> sensor) {
        if (sensor.isPresent() && !sensor.get().stepPath().isEmpty()) {
            List<String> names = sensor.get().stepPath().stream().map(SensorFailure.StepExecution::name).toList();
            return (sensor.get().stepPathComplete() ? "" : "… › ") + String.join(" › ", names);
        }
        if (step == null) return "";
        List<String> names = new ArrayList<>();
        for (Row current = step; current != null; current = current.parent) {
            if (current.kind == Kind.STEP) names.add(0, current.name());
        }
        return String.join(" › ", names);
    }

    private static String pageHealthDetails(Row row) {
        List<String> parts = new ArrayList<>();
        String category = row.attribute("metadata.pageHealthCategory");
        String confidence = row.attribute("metadata.pageHealthConfidence");
        String source = row.attribute("metadata.pageHealthSource");
        if (!category.isEmpty()) parts.add("category " + category);
        if (!confidence.isEmpty()) parts.add("confidence " + confidence);
        if (!source.isEmpty()) parts.add("source " + source);
        return String.join(" · ", parts);
    }

    private static TraceFailure sessionFailure(List<TraceEvent> events) {
        TraceFailure accepted = null;
        for (TraceEvent event : events) {
            if (event.failure() == null) continue;
            if (event.type() == TraceEventType.SESSION_FINISHED) return event.failure();
            if ("Terminal failure accepted".equals(event.name())) accepted = event.failure();
        }
        if (accepted != null) return accepted;
        for (TraceEvent event : events) {
            if (event.failure() != null && TraceReportSupport.isFailedOrError(event)) return event.failure();
        }
        return null;
    }

    private static String sessionMessage(List<TraceEvent> events) {
        for (int index = events.size() - 1; index >= 0; index--) {
            TraceEvent event = events.get(index);
            if (event.type() == TraceEventType.SESSION_FINISHED && event.status() != TraceStatus.PASSED) {
                return event.message() == null ? "" : event.message();
            }
        }
        return "";
    }

    private static void sentence(StringBuilder html, StringBuilder plain, String text) {
        html.append(escape(text));
        plain.append(text);
    }

    private static String firstLine(String value) {
        if (value == null) return "";
        String trimmed = value.strip();
        int newline = trimmed.indexOf('\n');
        return (newline >= 0 ? trimmed.substring(0, newline) : trimmed).strip();
    }

    private static String trimSentence(String value) {
        String result = value;
        while (result.endsWith(".")) result = result.substring(0, result.length() - 1);
        return result;
    }
}
