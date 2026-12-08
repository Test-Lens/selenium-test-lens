package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.RetrySummary;
import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceMetadata;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.StepTimelineModel.Kind;
import io.github.testlens.core.trace.export.StepTimelineModel.Row;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static io.github.testlens.core.trace.export.ReportFormat.escape;

/**
 * The single-test report: the answer first (why it failed, with the failure screenshot), then the step waterfall
 * with flakiness and evidence, and every section of the previous report inside a collapsed "Technical details".
 */
final class SessionReportRenderer {
    private static final List<String> EVIDENCE_ORDER = List.of("screenshots", "trace", "networkSummary", "context",
            "failure", "diagnostics", "runtime", "configuration", "browserConsole", "pageSource");
    private static final Map<String, String> EVIDENCE_LABELS = Map.ofEntries(
            Map.entry("trace", "Trace (trace.json)"), Map.entry("networkSummary", "Network summary"),
            Map.entry("context", "Page context"), Map.entry("failure", "Failure details"),
            Map.entry("diagnostics", "Diagnostics"), Map.entry("runtime", "Runtime"),
            Map.entry("configuration", "Configuration"), Map.entry("browserConsole", "Browser console"),
            Map.entry("pageSource", "Page source"));

    private final TraceHtmlExportOptions options;
    private final Path base;
    private final Map<String, String> overrides;
    private final LegacyReportSections legacy = new LegacyReportSections();

    SessionReportRenderer(TraceHtmlExportOptions options, Path base, Map<String, String> overrides) {
        this.options = options == null ? TraceHtmlExportOptions.defaults() : options;
        this.base = base;
        this.overrides = overrides == null ? Map.of() : overrides;
    }

    String render(UiTestLensSession session) {
        TraceMetadata metadata = session.metadata();
        TraceStatus status = metadata.status();
        boolean failed = status == TraceStatus.FAILED || status == TraceStatus.ERROR;
        StepTimelineModel model = StepTimelineModel.of(session);
        FailureExplanation explanation = failed ? FailureExplanation.of(session, model, options.maxMessageLength()) : null;
        List<TraceEvent> bundle = session.events().stream().filter(event -> event.type() == TraceEventType.FAILURE_BUNDLE).toList();
        List<TraceArtifact> images = options.includeArtifacts() ? images(session, failed) : List.of();
        String total = totalDuration(metadata);

        StringBuilder out = new StringBuilder(96_000);
        ReportParts.head(out, options);
        out.append("<body>");
        ReportParts.topbarStart(out, options, metadata.name());
        if (explanation != null) {
            out.append("<button type=\"button\" class=\"tl-btn tl-js-only\" data-copy-target=\"tl-copy-text\" data-copy-status=\"tl-copy-status\">Copy failure summary</button>");
        }
        if (!bundle.isEmpty()) {
            String archive = bundle.get(0).attributes().getOrDefault("archive", "failure-bundle.zip");
            if (LegacyReportSections.safeArtifactLink(archive)) {
                out.append("<a class=\"tl-btn tl-btn-strong\" href=\"").append(escape(archive))
                        .append("\" download>Download evidence (.zip)</a>");
            }
        }
        ReportParts.topbarEnd(out);
        out.append("<main class=\"tl-main\" id=\"main\">");
        appendHeader(out, session, total);
        if (explanation != null) {
            appendWhy(out, session, model, explanation);
            out.append("<pre id=\"tl-copy-text\" hidden>")
                    .append(escape(explanation.plainSummary(session, total, options.maxMessageLength()))).append("</pre>")
                    .append("<span id=\"tl-copy-status\" class=\"tl-sr\" role=\"status\" aria-live=\"polite\"></span>");
        } else {
            appendResult(out, session, total);
            appendGallery(out, model, images, false);
        }
        out.append("<div class=\"tl-grid\">");
        appendSteps(out, model);
        appendFlakiness(out, session, model);
        if (!bundle.isEmpty()) appendEvidence(out, bundle, session);
        appendTechnicalDetails(out, session);
        out.append("</div>");
        // Failure screenshots already sit in "Why it failed"; below the grid only the remaining captures are listed.
        if (explanation != null) appendGallery(out, model, images.stream().filter(image -> !StepTimelineModel.isFailureScreenshot(image)).toList(), true);
        out.append("</main>").append(ReportScript.script()).append("</body></html>");
        return out.toString();
    }

    private void appendHeader(StringBuilder out, UiTestLensSession session, String total) {
        TraceMetadata metadata = session.metadata();
        out.append("<section class=\"tl-header\" aria-labelledby=\"tl-test-title\"><div class=\"tl-title-row\">")
                .append(ReportParts.pill(metadata.status()))
                .append("<h1 id=\"tl-test-title\">").append(escape(metadata.name())).append("</h1></div><ul class=\"tl-meta\">");
        if (!total.isEmpty()) out.append("<li><strong>").append(escape(total)).append("</strong> total</li>");
        for (String label : ReportParts.runtimeLabels(session)) out.append("<li>").append(escape(label)).append("</li>");
        if (metadata.startedAt() != null) out.append("<li>").append(ReportFormat.time(metadata.startedAt())).append("</li>");
        long retries = retrySummary(session).totalRetries();
        if (retries > 0) {
            out.append("<li class=\"tl-meta-retry\">").append(escape(ReportFormat.plural(retries, "recovery retry", "recovery retries"))).append("</li>");
        }
        out.append("</ul></section>");
    }

    private void appendResult(StringBuilder out, UiTestLensSession session, String total) {
        TraceStatus status = session.metadata().status();
        long retries = retrySummary(session).totalRetries();
        out.append("<section class=\"tl-panel tl-result\" aria-label=\"Result\"><p>");
        switch (status == null ? TraceStatus.STARTED : status) {
            case PASSED -> {
                out.append("<strong class=\"tl-status passed\">Passed</strong>");
                if (!total.isEmpty()) out.append(" in ").append(escape(total));
                out.append(retries > 0
                        ? " &middot; <span class=\"tl-status retried\">" + escape(ReportFormat.plural(retries, "recovery retry", "recovery retries")) + "</span>"
                        : " &middot; no recovery retries");
            }
            case SKIPPED -> {
                out.append("<strong class=\"tl-status skipped\">Skipped</strong>");
                String reason = finishMessage(session);
                if (!reason.isBlank()) out.append(": ").append(escape(ReportFormat.preview(reason, options.maxMessageLength())));
            }
            case STARTED -> out.append("<strong class=\"tl-status started\">Incomplete.</strong> This session has not been finalized. ")
                    .append("The report is incomplete and must not be treated as passed.");
            default -> out.append("<strong class=\"tl-status ").append(ReportParts.statusKey(status)).append("\">")
                    .append(escape(ReportParts.statusWord(status))).append("</strong>");
        }
        out.append("</p></section>");
    }

    private void appendWhy(StringBuilder out, UiTestLensSession session, StepTimelineModel model, FailureExplanation explanation) {
        List<TraceArtifact> failureShots = options.includeArtifacts()
                ? session.artifacts().stream().filter(artifact -> artifact != null && StepTimelineModel.isScreenshot(artifact)
                        && StepTimelineModel.isFailureScreenshot(artifact)).toList()
                : List.of();
        out.append("<section class=\"tl-panel tl-why\" aria-labelledby=\"tl-why-title\"")
                .append(options.includeArtifacts() ? "" : " style=\"grid-template-columns:minmax(0,1fr)\"")
                .append("><div class=\"tl-why-main\"><h2 class=\"tl-eyebrow\" id=\"tl-why-title\">Why it failed</h2>")
                .append("<p class=\"tl-sentence\">").append(explanation.sentenceHtml).append("</p>");
        if (!explanation.facts.isEmpty()) {
            out.append("<dl class=\"tl-facts\">");
            for (FailureExplanation.Fact fact : explanation.facts) {
                out.append("<dt>").append(escape(fact.term())).append("</dt><dd>").append(fact.valueHtml()).append("</dd>");
            }
            out.append("</dl>");
        }
        if (explanation.failure != null) {
            String stack = explanation.failure.stackTrace();
            String frame = options.includeStackTraces() ? FailureExplanation.firstApplicationFrame(stack) : "";
            String type = FailureExplanation.simpleType(explanation.failure);
            String message = ReportFormat.preview(explanation.failure.message(), options.maxMessageLength());
            out.append("<pre class=\"tl-code\">");
            if (!type.isEmpty()) out.append("<span class=\"tl-exception-type\">").append(escape(type)).append("</span>").append(message.isEmpty() ? "" : ": ");
            int lineEnd = message.indexOf('\n');
            String rest = lineEnd < 0 ? "" : message.substring(lineEnd + 1).strip();
            out.append(escape(rest.isEmpty() ? message : message.substring(0, lineEnd).stripTrailing()));
            if (!frame.isEmpty()) out.append("\n  ").append(escape(frame));
            out.append("</pre>");
            if (!rest.isEmpty()) {
                // Multi-line diagnostics (for example Page Health details) stay one click away instead of crowding the panel.
                out.append("<details class=\"tl-stack\"><summary>Full message</summary><pre class=\"tl-code\">")
                        .append(escape(message)).append("</pre></details>");
            }
            if (options.includeStackTraces() && stack != null && !stack.isBlank()) {
                out.append("<details class=\"tl-stack\"><summary>Full stack trace</summary><pre class=\"tl-code\">")
                        .append(escape(stack)).append("</pre></details>");
            }
        }
        out.append("</div>");
        if (options.includeArtifacts()) {
            out.append("<div class=\"tl-why-side\">");
            appendFailureScreenshots(out, session, model, explanation, failureShots);
            out.append("</div>");
        }
        out.append("</section>");
    }

    private void appendFailureScreenshots(StringBuilder out, UiTestLensSession session, StepTimelineModel model,
                                          FailureExplanation explanation, List<TraceArtifact> shots) {
        TraceArtifact hud = shots.stream().filter(shot -> !StepTimelineModel.isCleanFailureScreenshot(shot)).findFirst().orElse(null);
        TraceArtifact clean = shots.stream().filter(StepTimelineModel::isCleanFailureScreenshot).findFirst().orElse(null);
        out.append("<div class=\"tl-shot-head\"><h2>Screenshot at failure</h2>");
        if (hud != null && clean != null && options.includeArtifactPreview()) {
            out.append("<div class=\"tl-seg tl-js-only\" role=\"group\" aria-label=\"Screenshot variant\" data-shot-group=\"why\">")
                    .append("<button type=\"button\" data-variant=\"hud\" aria-pressed=\"true\">With HUD</button>")
                    .append("<button type=\"button\" data-variant=\"clean\" aria-pressed=\"false\">Clean</button></div>");
        }
        out.append("</div>");
        if (hud == null && clean == null) {
            out.append("<p class=\"muted\">No failure screenshot was captured.</p>");
            return;
        }
        List<TraceArtifact> ordered = new ArrayList<>();
        if (hud != null) ordered.add(hud);
        if (clean != null) ordered.add(clean);
        if (!options.includeArtifactPreview()) {
            out.append("<ul class=\"tl-gallery-links\" style=\"padding:0\">");
            for (TraceArtifact shot : ordered) out.append("<li>").append(fileLink(shot)).append("</li>");
            out.append("</ul>");
            return;
        }
        String url = pageUrl(model, explanation);
        out.append("<div class=\"tl-frame\"><div class=\"tl-frame-bar\" aria-hidden=\"true\"><span class=\"tl-dot\"></span><span class=\"tl-dot\"></span>");
        if (!url.isEmpty()) out.append("<span class=\"tl-frame-url\">").append(escape(url)).append("</span>");
        out.append("</div>");
        for (TraceArtifact shot : ordered) {
            ReportParts.Link link = ReportParts.artifactLink(shot.path(), base, overrides);
            String variant = shot == clean ? "clean" : "hud";
            String alt = shot == clean ? "Screenshot at failure without the Test Lens HUD" : "Screenshot at failure with the Test Lens HUD";
            if (link == null || !link.exists()) {
                out.append("<p class=\"tl-shot muted\" data-shot-group=\"why\" data-variant=\"").append(variant).append("\" style=\"padding:12px\">")
                        .append(fileLink(shot)).append("</p>");
                continue;
            }
            out.append("<a class=\"tl-shot\" data-shot-group=\"why\" data-variant=\"").append(variant).append("\" href=\"")
                    .append(escape(link.href())).append("\"><img src=\"").append(escape(link.href())).append("\" alt=\"")
                    .append(escape(alt)).append("\"></a>");
        }
        out.append("</div><p class=\"tl-shot-caption\">");
        for (int index = 0; index < ordered.size(); index++) {
            if (index > 0) out.append(" &middot; ");
            out.append("<span data-shot-name data-shot-group=\"why\" data-variant=\"")
                    .append(ordered.get(index) == clean ? "clean" : "hud").append("\">")
                    .append(escape(ReportFormat.fileName(ordered.get(index).path()))).append("</span>");
        }
        out.append("</p>");
    }

    private void appendSteps(StringBuilder out, StepTimelineModel model) {
        out.append("<section class=\"tl-panel tl-steps-panel\" aria-labelledby=\"tl-steps-title\"><div class=\"tl-steps-head\">")
                .append("<h2 class=\"tl-h2\" id=\"tl-steps-title\">Steps</h2>");
        if (model.rows.isEmpty()) {
            out.append("</div><p class=\"tl-empty\">No steps or operations were recorded.</p></section>");
            return;
        }
        long failures = model.count(Row::failed);
        long retries = model.count(row -> row.retries() > 0);
        long network = model.count(row -> row.kind == Kind.NETWORK);
        out.append("<div class=\"tl-chips tl-js-only\" role=\"group\" aria-label=\"Filter steps\">");
        chip(out, "all", "All", model.rows.size(), true);
        chip(out, "failures", "Failures", failures, false);
        chip(out, "retries", "Retries", retries, false);
        chip(out, "network", "Network", network, false);
        out.append("</div></div><div class=\"tl-steps-scroll\"><table class=\"tl-steps\" id=\"tl-steps-table\">")
                .append("<caption class=\"tl-sr\">Steps and operations with status, duration and position on the session timeline</caption>")
                .append("<thead><tr><th scope=\"col\" class=\"c-name\">Step / action</th><th scope=\"col\" class=\"c-status\">Status</th>")
                .append("<th scope=\"col\" class=\"c-time\">Time</th><th scope=\"col\" class=\"c-bar\"><span class=\"tl-sr\">Timeline</span>")
                .append("<span class=\"tl-axis\" aria-hidden=\"true\"><span>0 s</span><span>")
                .append(escape(ReportFormat.axisTick(model.total.dividedBy(2)))).append("</span><span>")
                .append(escape(ReportFormat.axisTick(model.total))).append("</span></span></th></tr></thead><tbody>");
        for (Row row : model.rows) appendRow(out, model, row);
        out.append("</tbody></table></div></section>");
    }

    private void chip(StringBuilder out, String filter, String label, long count, boolean pressed) {
        out.append("<button type=\"button\" class=\"tl-chip\" data-table=\"tl-steps-table\" data-filter=\"").append(filter)
                .append("\" aria-pressed=\"").append(pressed).append("\"")
                .append(count == 0 && !pressed ? " disabled" : "").append(">").append(escape(label))
                .append(" <span class=\"tl-count\">").append(count).append("</span></button>");
    }

    private void appendRow(StringBuilder out, StepTimelineModel model, Row row) {
        String status = ReportParts.statusKey(row.status);
        boolean retried = row.retries() > 0;
        List<String> parents = new ArrayList<>();
        for (Row parent = row.parent; parent != null; parent = parent.parent) parents.add(0, rowId(parent));
        boolean step = row.kind == Kind.STEP;
        boolean collapsed = step && options.collapsePassedEvents() && row.status == TraceStatus.PASSED && !row.children.isEmpty();
        out.append("<tr id=\"").append(rowId(row)).append("\" class=\"tl-row ").append(step ? "is-step" : "is-op").append(' ').append(status)
                .append("\" data-parents=\"").append(String.join(" ", parents)).append("\" data-failed=\"").append(row.failed())
                .append("\" data-retried=\"").append(retried).append("\" data-network=\"").append(row.kind == Kind.NETWORK).append('"');
        if (collapsed) out.append(" data-collapsed=\"true\"");
        out.append("><td class=\"c-name\"><div class=\"tl-name\" style=\"--depth:").append(row.depth).append("\">");
        if (step && !row.children.isEmpty()) {
            List<String> descendants = new ArrayList<>();
            collectDescendants(row, descendants);
            out.append("<button type=\"button\" class=\"tl-toggle\" aria-expanded=\"").append(!collapsed).append("\" aria-controls=\"")
                    .append(String.join(" ", descendants)).append("\">").append(ReportParts.ICON_CHEVRON)
                    .append("<span>").append(escape(row.name())).append("</span></button>");
        } else if (step) {
            out.append("<span>").append(escape(row.name())).append("</span>");
        } else if (options.includeAttributes() && !options.compactTimeline()) {
            out.append("<details class=\"tl-attrs\"><summary><span class=\"tl-op-name\">").append(escape(row.name()))
                    .append("</span></summary>");
            appendAttributes(out, model, row);
            out.append("</details>");
        } else {
            out.append("<span class=\"tl-op-name\">").append(escape(row.name())).append("</span>");
        }
        for (TraceArtifact shot : row.screenshots) appendRowShot(out, shot);
        out.append("</div></td><td class=\"c-status\"><span class=\"tl-status ").append(retried && row.status == TraceStatus.PASSED ? "retried" : status)
                .append("\">").append(escape(statusText(row))).append("</span></td><td class=\"c-time tl-time\">");
        if (row.duration == null) {
            out.append("<span title=\"Not measured\">&mdash;</span><span class=\"tl-sr\">not measured</span>");
        } else {
            out.append(escape(ReportFormat.duration(row.duration)));
        }
        String barClass = row.kind == Kind.NETWORK ? "network" : retried && row.status == TraceStatus.PASSED ? "retried" : status;
        out.append("</td><td class=\"c-bar\"><div class=\"tl-track\"><span class=\"tl-bar ").append(barClass)
                .append(step ? " is-step" : "").append(row.duration == null ? " unmeasured" : "")
                .append("\" style=\"left:").append(ReportFormat.percent(model.leftPercent(row)))
                .append(";width:").append(ReportFormat.percent(model.widthPercent(row))).append("\"></span></div></td></tr>");
    }

    private static void collectDescendants(Row row, List<String> ids) {
        for (Row child : row.children) {
            ids.add(rowId(child));
            collectDescendants(child, ids);
        }
    }

    private static String rowId(Row row) {
        return "tl-" + row.id;
    }

    private String statusText(Row row) {
        String word = switch (row.status == null ? TraceStatus.STARTED : row.status) {
            case PASSED -> "Passed";
            case FAILED, ERROR -> "Failed";
            case SKIPPED -> "Skipped";
            case WARNING -> "Warning";
            case INFO -> "Info";
            case STARTED -> row.kind == Kind.NETWORK ? "Pending" : "Not finished";
        };
        int retries = row.retries();
        return retries > 0 ? word + " · " + ReportFormat.plural(retries, "retry", "retries") : word;
    }

    private void appendAttributes(StringBuilder out, StepTimelineModel model, Row row) {
        out.append("<dl class=\"tl-attr-list\">");
        attribute(out, "Started", ReportFormat.offset(row.offset));
        attribute(out, "Duration", row.duration == null ? "not measured" : ReportFormat.duration(row.duration));
        TraceEvent source = row.terminal != null ? row.terminal : row.primary;
        if (source.message() != null && !source.message().isBlank()) {
            attribute(out, "Message", ReportFormat.preview(source.message(), options.maxMessageLength()));
        }
        if (source.failure() != null) {
            attribute(out, "Failure", ReportFormat.preview(source.failure().message(), options.maxMessageLength()));
            attribute(out, "Exception", source.failure().exceptionType());
        }
        for (TraceEvent retry : row.retryEvents) {
            String exception = retry.attributes().getOrDefault("retry.exceptionType", "");
            attribute(out, "Recovery retry", (exception.isEmpty() ? "retry" : exception) + " after " + ReportFormat.duration(retry.duration()));
        }
        Map<String, String> visible = legacy.visibleAttributes(source.attributes());
        for (Map.Entry<String, String> entry : new TreeMap<>(visible).entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) continue;
            attribute(out, entry.getKey(), entry.getValue());
        }
        out.append("</dl>");
        boolean hasLocator = source.attributes().keySet().stream().anyMatch(key -> key.startsWith(LegacyReportSections.SELECTOR_PREFIX)
                || key.startsWith(LegacyReportSections.DIRECT_SELECTOR_PREFIX));
        if (hasLocator) legacy.appendLocatorObservation(out, source.attributes());
    }

    private static void attribute(StringBuilder out, String term, String value) {
        out.append("<dt>").append(escape(term)).append("</dt><dd>").append(escape(value)).append("</dd>");
    }

    private void appendRowShot(StringBuilder out, TraceArtifact shot) {
        ReportParts.Link link = ReportParts.artifactLink(shot.path(), base, overrides);
        if (link == null) return;
        out.append("<a class=\"tl-row-shot\" href=\"").append(escape(link.href())).append("\" title=\"")
                .append(escape("Screenshot: " + shot.name())).append("\">").append(ReportParts.ICON_CAMERA);
        if (options.includeArtifactPreview() && link.exists()) {
            out.append("<img class=\"tl-row-thumb\" src=\"").append(escape(link.href())).append("\" alt=\"")
                    .append(escape("Screenshot " + shot.name())).append("\" loading=\"lazy\">");
        } else {
            out.append("<span>").append(escape(shot.name())).append("</span>");
        }
        out.append("</a>");
    }

    private void appendFlakiness(StringBuilder out, UiTestLensSession session, StepTimelineModel model) {
        RetrySummary summary = retrySummary(session);
        out.append("<section class=\"tl-panel tl-panel-body tl-flaky\" aria-labelledby=\"tl-flaky-title\"><h2 class=\"tl-h2\" id=\"tl-flaky-title\">Flakiness</h2>");
        if (!summary.flakyCandidate()) {
            out.append("<p class=\"tl-flaky-text muted\" style=\"margin-top:12px\">No recovery retries were recorded.</p>");
        } else {
            out.append("<div class=\"tl-flaky-stats\"><div class=\"tl-stat retry\"><strong>").append(summary.totalRetries())
                    .append("</strong><span>").append(summary.totalRetries() == 1 ? "recovery retry" : "recovery retries")
                    .append("</span></div><div class=\"tl-stat\"><strong>").append(escape(ReportFormat.duration(summary.timeLost())))
                    .append("</strong><span>time lost</span></div></div>");
            boolean described = false;
            for (Row row : model.rows) {
                if (row.kind == Kind.STEP || row.retryEvents.isEmpty()) continue;
                described = true;
                out.append("<p class=\"tl-flaky-text\">").append(escape(retrySentence(row))).append("</p>");
            }
            if (!described) {
                for (Map.Entry<String, Long> entry : summary.byAction().entrySet()) {
                    out.append("<p class=\"tl-flaky-text\">").append(escape(entry.getKey() + " was retried " + times(entry.getValue()) + "."))
                            .append("</p>");
                }
            }
        }
        out.append("<p class=\"tl-flaky-text").append(summary.policyTriggered() ? " tl-fail-text" : " muted").append("\">Policy: <code>")
                .append(escape(summary.policy().name())).append("</code>");
        if (summary.policyTriggered()) out.append(". The retry policy failed this otherwise successful session.");
        out.append("</p></section>");
    }

    private String retrySentence(Row row) {
        List<String> exceptions = new ArrayList<>();
        for (TraceEvent retry : row.retryEvents) {
            String type = retry.attributes().getOrDefault("retry.exceptionType", "");
            int dot = type.lastIndexOf('.');
            String simple = dot >= 0 ? type.substring(dot + 1) : type;
            if (!simple.isEmpty() && !exceptions.contains(simple)) exceptions.add(simple);
        }
        String outcome = row.status == TraceStatus.PASSED ? ", then succeeded." : row.failed() ? " and still failed." : ".";
        return "“" + row.name() + "” failed " + times(row.retryEvents.size())
                + (exceptions.isEmpty() ? "" : " with " + String.join(", ", exceptions)) + outcome;
    }

    private static String times(long count) {
        return count == 1 ? "once" : count == 2 ? "twice" : count + " times";
    }

    private void appendEvidence(StringBuilder out, List<TraceEvent> bundle, UiTestLensSession session) {
        Map<String, TraceEvent> components = new LinkedHashMap<>();
        for (TraceEvent event : bundle) components.put(event.attributes().getOrDefault("component", ""), event);
        out.append("<section class=\"tl-panel tl-panel-body tl-evidence-panel\" aria-labelledby=\"tl-evidence-title\"><h2 class=\"tl-h2\" id=\"tl-evidence-title\">Evidence</h2><ul class=\"tl-evidence\">");
        for (String key : EVIDENCE_ORDER) {
            if (key.equals("screenshots")) {
                TraceEvent hud = components.get("diagnosticScreenshot");
                TraceEvent clean = components.get("cleanScreenshot");
                if (hud == null && clean == null) continue;
                int captured = (captured(hud) ? 1 : 0) + (captured(clean) ? 1 : 0);
                TraceEvent first = captured(hud) ? hud : captured(clean) ? clean : hud != null ? hud : clean;
                evidenceItem(out, "Screenshots (" + captured + ")", first, captured > 0 ? "CAPTURED" : first.attributes().getOrDefault("componentStatus", ""));
                continue;
            }
            TraceEvent component = components.get(key);
            if (component == null && key.equals("trace")) {
                ReportParts.Link trace = ReportParts.componentLink("trace.json", base);
                if (trace != null) {
                    out.append("<li><a href=\"").append(escape(trace.href())).append("\">").append(escape(EVIDENCE_LABELS.get(key)))
                            .append("</a><span class=\"tl-ev-status captured\">Captured</span></li>");
                }
                continue;
            }
            if (component == null) continue;
            evidenceItem(out, EVIDENCE_LABELS.get(key), component, component.attributes().getOrDefault("componentStatus", ""));
        }
        out.append("</ul></section>");
    }

    private static boolean captured(TraceEvent event) {
        if (event == null) return false;
        String status = event.attributes().getOrDefault("componentStatus", "");
        return status.equals("CAPTURED") || status.equals("TRUNCATED");
    }

    private void evidenceItem(StringBuilder out, String label, TraceEvent component, String status) {
        String[] display = switch (status) {
            case "CAPTURED" -> new String[] {"Captured", "captured"};
            case "TRUNCATED" -> new String[] {"Truncated", "captured"};
            case "EMPTY" -> new String[] {"Empty", "off"};
            case "SKIPPED_TOO_LARGE" -> new String[] {"Too large", "off"};
            case "UNSUPPORTED" -> new String[] {"Unsupported", "off"};
            case "FAILED" -> new String[] {"Failed", "failed"};
            default -> new String[] {"Off", "off"};
        };
        ReportParts.Link link = "captured".equals(display[1])
                ? ReportParts.componentLink(component.attributes().getOrDefault("path", ""), base) : null;
        out.append("<li>");
        if (link != null) {
            out.append("<a href=\"").append(escape(link.href())).append("\">").append(escape(label)).append("</a>");
        } else {
            out.append("<span>").append(escape(label)).append("</span>");
        }
        out.append("<span class=\"tl-ev-status ").append(display[1]).append("\"");
        if (component.message() != null && !component.message().isBlank()) out.append(" title=\"").append(escape(component.message())).append('"');
        out.append(">").append(display[0]).append("</span></li>");
    }

    private void appendTechnicalDetails(StringBuilder out, UiTestLensSession session) {
        TraceMetadata metadata = session.metadata();
        out.append("<details class=\"tl-panel tl-tech\" id=\"technical-details\"><summary>Technical details</summary><div class=\"tl-tech-body\">")
                .append("<section aria-labelledby=\"tl-session-title\"><h2 id=\"tl-session-title\">Session</h2><div class=\"metadata-grid\">");
        legacy.metadata(out, "Session", metadata.name());
        legacy.metadata(out, "Session ID", metadata.sessionId());
        legacy.metadataHtml(out, "Status", legacy.badge(metadata.status()));
        legacy.metadata(out, "Started", legacy.shortInstant(metadata.startedAt()));
        legacy.metadata(out, "Finished", legacy.shortInstant(metadata.finishedAt()));
        legacy.metadata(out, "Duration", legacy.duration(metadata.startedAt(), metadata.finishedAt()));
        legacy.metadata(out, "Generated", legacy.shortInstant(Instant.now()));
        legacy.metadata(out, "Environment", metadata.environment());
        out.append("</div>");
        if (!metadata.labels().isEmpty()) {
            out.append("<h3>Labels</h3>");
            legacy.appendMap(out, metadata.labels(), false);
        }
        out.append("</section>");
        legacy.appendRetention(out, session);
        legacy.appendSummary(out, session, options);
        SensorDiagnosticsHtmlSection.appendTo(out, session::sensorDiagnostics);
        SensorFailureHtmlSection.appendTo(out, session::sensorFailure);
        legacy.appendFlakiness(out, session);
        legacy.appendFailureBundle(out, session.events());
        if (options.includeFailureSummary()) legacy.appendFailureSummary(out, session.events(), options);
        if (options.includeEventTypeSummary()) legacy.appendEventTypeSummary(out, session.events());
        legacy.appendTimeline(out, session.events(), options, "");
        legacy.appendSteps(out, session.events(), options);
        if (options.includeArtifacts()) legacy.appendArtifacts(out, session.artifacts(), options, base, overrides);
        if (options.includeJsonPayload()) legacy.appendRawJson(out, session, options);
        out.append("</div></details>");
    }

    private void appendGallery(StringBuilder out, StepTimelineModel model, List<TraceArtifact> images, boolean failed) {
        if (images.isEmpty()) return;
        out.append("<section class=\"tl-panel tl-section tl-gallery\" aria-labelledby=\"tl-gallery-title\"><div class=\"tl-section-head\">")
                .append("<h2 class=\"tl-h2\" id=\"tl-gallery-title\">Screenshots</h2><span class=\"muted\">")
                .append(images.size()).append(images.size() == 1 ? " image" : " images").append("</span></div>");
        if (!options.includeArtifactPreview()) {
            out.append("<ul class=\"tl-gallery-links\">");
            for (TraceArtifact image : images) {
                out.append("<li>").append(fileLink(image)).append(" <span class=\"muted\">").append(escape(caption(model, image))).append("</span></li>");
            }
            out.append("</ul></section>");
            return;
        }
        out.append("<div class=\"tl-gallery-grid\">");
        for (TraceArtifact image : images) {
            ReportParts.Link link = ReportParts.artifactLink(image.path(), base, overrides);
            out.append("<figure>");
            if (link != null && link.exists()) {
                out.append("<a href=\"").append(escape(link.href())).append("\"><img src=\"").append(escape(link.href()))
                        .append("\" alt=\"").append(escape("Screenshot " + image.name())).append("\" loading=\"lazy\"></a>");
            } else {
                out.append("<p class=\"muted\" style=\"margin:0;padding:12px\">").append(fileLink(image)).append("</p>");
            }
            out.append("<figcaption><strong>").append(escape(image.name())).append("</strong><span>")
                    .append(escape(caption(model, image))).append("</span></figcaption></figure>");
        }
        out.append("</div></section>");
    }

    private String caption(StepTimelineModel model, TraceArtifact image) {
        List<String> parts = new ArrayList<>();
        if (StepTimelineModel.isFailureScreenshot(image)) {
            parts.add(StepTimelineModel.isCleanFailureScreenshot(image) ? "At failure, clean" : "At failure, with HUD");
        } else {
            for (Row row : model.rows) {
                if (!row.screenshots.contains(image)) continue;
                Row step = row.kind == Kind.STEP ? row : row.parent;
                while (step != null && step.kind != Kind.STEP) step = step.parent;
                if (step != null) parts.add(step.name());
                break;
            }
        }
        if (image.createdAt() != null && !image.createdAt().isBefore(model.sessionStart)) {
            parts.add(ReportFormat.offset(Duration.between(model.sessionStart, image.createdAt())));
        }
        return String.join(" · ", parts);
    }

    private String fileLink(TraceArtifact artifact) {
        ReportParts.Link link = ReportParts.artifactLink(artifact.path(), base, overrides);
        String label = artifact.name() == null || artifact.name().isBlank() ? ReportFormat.fileName(artifact.path()) : artifact.name();
        if (link == null) return "<span class=\"mono\">" + escape(label) + "</span>";
        String html = "<a href=\"" + escape(link.href()) + "\">" + escape(label) + "</a>";
        return link.exists() ? html : html + " <span class=\"artifact-warning\">missing file</span>";
    }

    private static List<TraceArtifact> images(UiTestLensSession session, boolean failureFirst) {
        List<TraceArtifact> failure = new ArrayList<>();
        List<TraceArtifact> other = new ArrayList<>();
        for (TraceArtifact artifact : session.artifacts()) {
            if (artifact == null || !StepTimelineModel.isScreenshot(artifact) || !ReportFormat.isImagePath(artifact.path())) continue;
            if (StepTimelineModel.isFailureScreenshot(artifact)) failure.add(artifact); else other.add(artifact);
        }
        List<TraceArtifact> ordered = new ArrayList<>();
        if (failureFirst) {
            ordered.addAll(failure);
            ordered.addAll(other);
        } else {
            ordered.addAll(other);
            ordered.addAll(failure);
        }
        return ordered;
    }

    private static String pageUrl(StepTimelineModel model, FailureExplanation explanation) {
        if (explanation.pageHealth != null) {
            String url = explanation.pageHealth.attribute("metadata.pageHealthUrl");
            if (!url.isEmpty()) return stripScheme(url);
        }
        Instant until = explanation.failedRow != null ? explanation.failedRow.end : null;
        String url = "";
        for (Row row : model.rows) {
            if (row.kind != Kind.NETWORK) continue;
            if (until != null && row.start != null && row.start.isAfter(until)) break;
            if ("document".equalsIgnoreCase(row.attribute("metadata.resourceType"))) url = row.attribute("metadata.url");
        }
        return stripScheme(url);
    }

    private static String stripScheme(String url) {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        return scheme < 0 ? url : url.substring(scheme + 3);
    }

    private static RetrySummary retrySummary(UiTestLensSession session) {
        return session.retrySummary();
    }

    private static String finishMessage(UiTestLensSession session) {
        List<TraceEvent> events = session.events();
        for (int index = events.size() - 1; index >= 0; index--) {
            if (events.get(index).type() == TraceEventType.SESSION_FINISHED) {
                String message = events.get(index).message();
                return message == null ? "" : message;
            }
        }
        return "";
    }

    static String totalDuration(TraceMetadata metadata) {
        if (metadata.startedAt() == null || metadata.finishedAt() == null) return "";
        return ReportFormat.duration(Duration.between(metadata.startedAt(), metadata.finishedAt()));
    }

    static boolean hasFile(Path base, String relative) {
        try {
            return base != null && Files.exists(base.resolve(relative));
        } catch (RuntimeException invalid) {
            return false;
        }
    }
}
