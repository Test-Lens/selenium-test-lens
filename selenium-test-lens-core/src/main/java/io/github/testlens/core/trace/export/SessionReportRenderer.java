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
    private final ReportArtifacts artifacts;
    private final LegacyReportSections legacy = new LegacyReportSections();

    SessionReportRenderer(TraceHtmlExportOptions options, ReportArtifacts artifacts) {
        this.options = options == null ? TraceHtmlExportOptions.defaults() : options;
        this.artifacts = artifacts == null ? ReportArtifacts.unpackaged() : artifacts;
    }

    String render(UiTestLensSession session) {
        TraceMetadata metadata = session.metadata();
        TraceStatus status = metadata.status();
        boolean failed = status == TraceStatus.FAILED || status == TraceStatus.ERROR;
        StepTimelineModel model = StepTimelineModel.of(session);
        FailureExplanation explanation = failed ? FailureExplanation.of(session, model, options.maxMessageLength()) : null;
        List<TraceEvent> bundle = session.events().stream().filter(event -> event.type() == TraceEventType.FAILURE_BUNDLE).toList();
        // Every artifact is verified and packaged before a single link is written.
        artifacts.resolveAll(session);
        List<ReportArtifacts.Entry> shots = options.includeArtifacts() ? screenshots(session) : List.of();
        List<ReportArtifacts.Entry> failureShots = shots.stream()
                .filter(entry -> StepTimelineModel.isFailureScreenshot(entry.artifact())).toList();
        String total = totalDuration(metadata);
        StringBuilder out = new StringBuilder(96_000);
        ReportParts.head(out, options);
        out.append("<body>");
        ReportParts.topbarStart(out, options, metadata.name());
        if (explanation != null) {
            out.append("<button type=\"button\" class=\"tl-btn tl-js-only\" data-copy-target=\"tl-copy-text\" data-copy-status=\"tl-copy-status\">Copy failure summary</button>");
        }
        if (!bundle.isEmpty()) {
            String archive = artifacts.component(bundle.get(0).attributes().getOrDefault("archive", "failure-bundle.zip"));
            if (archive != null) {
                out.append("<a class=\"tl-btn tl-btn-strong\" href=\"").append(escape(archive))
                        .append("\" download>Download evidence (.zip)</a>");
            }
        }
        ReportParts.topbarEnd(out);
        out.append("<main class=\"tl-main\" id=\"main\">");
        appendHeader(out, session, total);
        Row focus = null;
        if (explanation != null) {
            focus = explanation.failedRow != null ? explanation.failedRow : explanation.failedStep;
            appendWhy(out, session, model, explanation, failureShots);
            out.append("<pre id=\"tl-copy-text\" hidden>")
                    .append(escape(explanation.plainSummary(session, total, options.maxMessageLength()))).append("</pre>")
                    .append("<span id=\"tl-copy-status\" class=\"tl-sr\" role=\"status\" aria-live=\"polite\"></span>");
        } else {
            appendResult(out, session, total);
        }
        out.append("<div class=\"tl-grid\">");
        CommandReport commands = CommandReport.of(session, "", options.maxCommandRows());
        FlowRenderer flow = new FlowRenderer(options, artifacts, "", commands);
        flow.render(out, session, model, focus, failureShots, explanation == null ? "" : "tl-why-shot", true);
        appendFlakiness(out, session, model);
        if (!bundle.isEmpty()) appendEvidence(out, bundle, session);
        appendTechnicalDetails(out, session);
        out.append("</div>");
        // Failure screenshots already sit in "Why it failed"; the gallery lists the remaining captures.
        appendGallery(out, model, explanation == null ? shots
                : shots.stream().filter(entry -> !StepTimelineModel.isFailureScreenshot(entry.artifact())).toList());
        NetworkCaptureNotice.of(session).ifPresent(notice -> notice.render(out, ""));
        commands.appendTiming(out);
        commands.appendNotice(out);
        commands.appendAxis(out);
        appendTelemetry(out, model, flow, "");
        out.append(ZOOM_DIALOG).append("</main>").append(ReportScript.script()).append("</body></html>");
        return artifacts.portable(out.toString());
    }

    static final String ZOOM_DIALOG = "<dialog class=\"tl-lightbox\" id=\"tl-lightbox\" aria-label=\"Screenshot\">"
            + "<form method=\"dialog\"><button type=\"submit\" class=\"tl-btn\">Close</button></form>"
            + "<img alt=\"\"></dialog>";

    /** Screenshots of the session, resolved once: failure screenshots first. */
    private List<ReportArtifacts.Entry> screenshots(UiTestLensSession session) {
        List<ReportArtifacts.Entry> failure = new ArrayList<>();
        List<ReportArtifacts.Entry> other = new ArrayList<>();
        for (TraceArtifact artifact : session.artifacts()) {
            if (artifact == null || !StepTimelineModel.isScreenshot(artifact)) continue;
            ReportArtifacts.Entry entry = artifacts.entry(session, artifact);
            if (StepTimelineModel.isFailureScreenshot(artifact)) failure.add(entry); else other.add(entry);
        }
        failure.addAll(other);
        return failure;
    }

    private void appendHeader(StringBuilder out, UiTestLensSession session, String total) {
        TraceMetadata metadata = session.metadata();
        out.append("<section class=\"tl-header\" aria-labelledby=\"tl-test-title\"><div class=\"tl-title-row\">")
                .append(ReportParts.pill(metadata.status()))
                .append("<h1 id=\"tl-test-title\">").append(escape(metadata.name())).append("</h1></div><ul class=\"tl-meta\">");
        if (!total.isEmpty()) out.append("<li><strong>").append(escape(total)).append("</strong> total</li>");
        for (String label : ReportParts.runtimeLabels(session)) out.append("<li>").append(escape(label)).append("</li>");
        if (metadata.startedAt() != null) out.append("<li>").append(ReportFormat.time(metadata.startedAt())).append("</li>");
        // Which execution of the test this is, when the runner reported it: a rerun is not mistaken for the first run.
        String attempt = metadata.labels().getOrDefault(UiTestLensSession.TEST_ATTEMPT_LABEL, "");
        if (attempt.matches("\\d{1,6}")) out.append("<li class=\"tl-meta-attempt\">Attempt ").append(attempt).append("</li>");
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

    private void appendWhy(StringBuilder out, UiTestLensSession session, StepTimelineModel model, FailureExplanation explanation,
                           List<ReportArtifacts.Entry> failureShots) {
        out.append("<section class=\"tl-panel tl-why\" id=\"tl-why\" aria-labelledby=\"tl-why-title\"")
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
        Row target = explanation.failedRow != null ? explanation.failedRow : explanation.failedStep;
        if (target != null) {
            out.append("<p class=\"tl-why-jump\"><a href=\"#tl-").append(target.id).append("\">Show in the test flow</a></p>");
        }
        out.append("</div>");
        if (options.includeArtifacts()) {
            out.append("<div class=\"tl-why-side\" id=\"tl-why-shot\">");
            appendFailureScreenshots(out, session, model, explanation, failureShots);
            out.append("</div>");
        }
        out.append("</section>");
    }

    private void appendFailureScreenshots(StringBuilder out, UiTestLensSession session, StepTimelineModel model,
                                          FailureExplanation explanation, List<ReportArtifacts.Entry> shots) {
        ReportArtifacts.Entry hud = shots.stream().filter(shot -> !StepTimelineModel.isCleanFailureScreenshot(shot.artifact())).findFirst().orElse(null);
        ReportArtifacts.Entry clean = shots.stream().filter(shot -> StepTimelineModel.isCleanFailureScreenshot(shot.artifact())).findFirst().orElse(null);
        boolean hudShown = hud != null && hud.linkable();
        boolean cleanShown = clean != null && clean.linkable();
        out.append("<div class=\"tl-shot-head\"><h2>Screenshot at failure</h2>");
        if (hudShown && cleanShown && options.includeArtifactPreview()) {
            out.append("<div class=\"tl-seg tl-js-only\" role=\"group\" aria-label=\"Screenshot variant\" data-shot-group=\"why\">")
                    .append("<button type=\"button\" data-variant=\"hud\" aria-pressed=\"true\">With HUD</button>")
                    .append("<button type=\"button\" data-variant=\"clean\" aria-pressed=\"false\">Clean</button></div>");
        }
        out.append("</div>");
        if (hud == null && clean == null) {
            out.append("<p class=\"muted\" data-artifact-status=\"NOT_RECORDED\">").append(escape(noScreenshotReason(session))).append("</p>");
            return;
        }
        List<ReportArtifacts.Entry> ordered = new ArrayList<>();
        if (hud != null) ordered.add(hud);
        if (clean != null) ordered.add(clean);
        // An artifact that is not available is explained with its status and reason; it is never linked.
        for (ReportArtifacts.Entry shot : ordered) {
            if (shot.linkable()) continue;
            out.append("<p class=\"tl-artifact-missing\"><strong>").append(escape(shot.artifact().name())).append("</strong> ")
                    .append(ArtifactMarkup.status(shot)).append("</p>");
        }
        List<ReportArtifacts.Entry> available = ordered.stream().filter(ReportArtifacts.Entry::linkable).toList();
        if (available.isEmpty()) return;
        if (!options.includeArtifactPreview()) {
            out.append("<ul class=\"tl-gallery-links\" style=\"padding:0\">");
            for (ReportArtifacts.Entry shot : available) out.append("<li>").append(ArtifactMarkup.link(shot)).append("</li>");
            out.append("</ul>");
            return;
        }
        String url = pageUrl(model, explanation);
        out.append("<div class=\"tl-frame\"><div class=\"tl-frame-bar\" aria-hidden=\"true\"><span class=\"tl-dot\"></span><span class=\"tl-dot\"></span>");
        if (!url.isEmpty()) out.append("<span class=\"tl-frame-url\">").append(escape(url)).append("</span>");
        out.append("</div>");
        for (ReportArtifacts.Entry shot : available) {
            String variant = shot == clean ? "clean" : "hud";
            String alt = shot == clean ? "Screenshot at failure without the Test Lens HUD" : "Screenshot at failure with the Test Lens HUD";
            if (shot.embedded()) {
                out.append("<button type=\"button\" class=\"tl-shot tl-zoom\" data-zoom data-shot-group=\"why\" data-variant=\"").append(variant)
                        .append("\" aria-label=\"Zoom screenshot\"><img src=\"").append(escape(shot.href())).append("\" alt=\"")
                        .append(escape(alt)).append("\"></button>");
            } else {
                out.append("<a class=\"tl-shot tl-zoom\" data-zoom data-shot-group=\"why\" data-variant=\"").append(variant).append("\" href=\"")
                        .append(escape(shot.href())).append("\"><img src=\"").append(escape(shot.href())).append("\" alt=\"")
                        .append(escape(alt)).append("\"></a>");
            }
        }
        out.append("</div><p class=\"tl-shot-caption\">");
        for (int index = 0; index < available.size(); index++) {
            ReportArtifacts.Entry shot = available.get(index);
            if (index > 0) out.append(" &middot; ");
            out.append("<span data-shot-name data-shot-group=\"why\" data-variant=\"").append(shot == clean ? "clean" : "hud").append("\">");
            String label = ArtifactMarkup.purposeLabel(shot);
            String owner = ArtifactMarkup.ownerLabel(shot);
            if (shot.embedded()) out.append(escape(label));
            else out.append("<a href=\"").append(escape(shot.href())).append("\">").append(escape(label)).append("</a>");
            if (!owner.isEmpty()) out.append(" &middot; ").append(escape(owner));
            out.append("</span>");
        }
        out.append("</p>");
    }

    /** Why no failure screenshot exists, taken from the failure-bundle component status when one was recorded. */
    private static String noScreenshotReason(UiTestLensSession session) {
        for (TraceEvent event : session.events()) {
            if (event.type() != TraceEventType.FAILURE_BUNDLE) continue;
            if (!"diagnosticScreenshot".equals(event.attributes().get("component"))) continue;
            String status = event.attributes().getOrDefault("componentStatus", "");
            String message = event.message() == null ? "" : event.message().strip();
            if (status.equals("SKIPPED")) return "No failure screenshot: skipped by configuration" + (message.isEmpty() ? "." : " (" + message + ").");
            if (!status.isEmpty() && !status.equals("CAPTURED")) {
                return "No failure screenshot: " + status.toLowerCase(java.util.Locale.ROOT).replace('_', ' ')
                        + (message.isEmpty() ? "." : " (" + message + ").");
            }
        }
        return "No failure screenshot was recorded for this test.";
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
                String trace = artifacts.component("trace.json");
                if (trace != null) {
                    out.append("<li><a href=\"").append(escape(trace)).append("\">").append(escape(EVIDENCE_LABELS.get(key)))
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
        // A component is linked only when its file is inside this report package.
        String link = "captured".equals(display[1]) ? artifacts.component(component.attributes().getOrDefault("path", "")) : null;
        out.append("<li>");
        if (link != null) {
            out.append("<a href=\"").append(escape(link)).append("\">").append(escape(label)).append("</a>");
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
        legacy.appendFailureBundle(out, session.events(), artifacts);
        if (options.includeFailureSummary()) legacy.appendFailureSummary(out, session.events(), options);
        if (options.includeEventTypeSummary()) legacy.appendEventTypeSummary(out, session.events());
        legacy.appendTimeline(out, session.events(), options, "");
        legacy.appendSteps(out, session.events(), options);
        if (options.includeArtifacts()) legacy.appendArtifacts(out, session, options, artifacts);
        if (options.includeJsonPayload()) legacy.appendRawJson(out, session, options);
        out.append("</div></details>");
    }

    private void appendGallery(StringBuilder out, StepTimelineModel model, List<ReportArtifacts.Entry> images) {
        if (images.isEmpty()) return;
        out.append("<section class=\"tl-panel tl-section tl-gallery\" aria-labelledby=\"tl-gallery-title\"><div class=\"tl-section-head\">")
                .append("<h2 class=\"tl-h2\" id=\"tl-gallery-title\">Screenshots</h2><span class=\"muted\">")
                .append(images.size()).append(images.size() == 1 ? " image" : " images").append("</span></div>");
        if (!options.includeArtifactPreview()) {
            out.append("<ul class=\"tl-gallery-links\">");
            for (ReportArtifacts.Entry image : images) {
                out.append("<li>").append(ArtifactMarkup.link(image)).append(" <span class=\"muted\">").append(escape(caption(model, image))).append("</span></li>");
            }
            out.append("</ul></section>");
            return;
        }
        out.append("<div class=\"tl-gallery-grid\">");
        for (ReportArtifacts.Entry image : images) ArtifactMarkup.figure(out, image, true, caption(model, image).isEmpty() ? "" : "has-step");
        out.append("</div></section>");
    }

    private String caption(StepTimelineModel model, ReportArtifacts.Entry image) {
        List<String> parts = new ArrayList<>();
        TraceArtifact artifact = image.artifact();
        for (Row row : model.rows) {
            if (!row.screenshots.contains(artifact)) continue;
            Row step = row.kind == Kind.STEP ? row : row.parent;
            while (step != null && step.kind != Kind.STEP) step = step.parent;
            if (step != null) parts.add(step.name());
            break;
        }
        if (artifact.createdAt() != null && !artifact.createdAt().isBefore(model.sessionStart)) {
            parts.add(ReportFormat.offset(Duration.between(model.sessionStart, artifact.createdAt())));
        }
        return String.join(" · ", parts);
    }

    /**
     * The session telemetry view: every request in chronological order, as an index. Each line links to the one
     * place where the request is stored in the test flow, and that place links back here.
     */
    void appendTelemetry(StringBuilder out, StepTimelineModel model, FlowRenderer flow, String scope) {
        if (model.networkRows.isEmpty()) return;
        long failed = model.networkRows.stream().filter(Row::failed).count();
        // The window or tab column only helps when the session used more than one.
        boolean contexts = model.networkRows.stream().map(row -> row.attribute("metadata.browsingContext"))
                .filter(value -> !value.isEmpty()).distinct().count() > 1;
        String tableId = scope + "tl-telemetry-table";
        out.append("<details class=\"tl-panel tl-section tl-telemetry\" id=\"").append(scope).append("tl-telemetry\"><summary>")
                .append("Session telemetry <span class=\"tl-diag-count\">").append(escape(ReportFormat.plural(model.networkRows.size(), "request", "requests")))
                .append(failed > 0 ? ", " + failed + " failed" : "").append("</span></summary><div class=\"tl-telemetry-body\">")
                .append("<p class=\"tl-diag-note\">Full network chronology of the browser session, as recorded through WebDriver BiDi. ")
                .append("It is context for the test flow above, not its cause; follow a row to the step it belongs to.</p>")
                .append("<div class=\"tl-flow-tools tl-js-only\" role=\"group\" aria-label=\"Telemetry filters\">")
                .append("<button type=\"button\" class=\"tl-chip\" data-telemetry=\"").append(tableId).append("\" data-telemetry-filter=\"all\" aria-pressed=\"true\">All <span class=\"tl-count\">")
                .append(model.networkRows.size()).append("</span></button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-telemetry=\"").append(tableId).append("\" data-telemetry-filter=\"failed\" aria-pressed=\"false\"")
                .append(failed == 0 ? " disabled" : "").append(">Failed <span class=\"tl-count\">").append(failed).append("</span></button>")
                .append("<label class=\"tl-search\"><span class=\"tl-sr\">Search requests</span><input type=\"search\" data-telemetry-search=\"")
                .append(tableId).append("\" placeholder=\"Search method, URL, status\" autocomplete=\"off\"></label></div>")
                .append("<div class=\"tl-table-scroll\"><table class=\"tl-table tl-telemetry-table\" id=\"").append(tableId).append("\">")
                .append("<caption class=\"tl-sr\">Network requests in chronological order</caption><thead><tr><th scope=\"col\">Time</th>")
                .append("<th scope=\"col\">Request</th><th scope=\"col\">Result</th><th scope=\"col\">Type</th><th scope=\"col\">Duration</th>")
                .append(contexts ? "<th scope=\"col\">Window / tab</th>" : "")
                .append("<th scope=\"col\">Step</th></tr></thead><tbody>");
        for (Row request : model.networkRows) {
            String name = FlowRenderer.requestName(request);
            String result = !request.httpStatus.isEmpty() ? request.httpStatus
                    : request.failed() ? "failed" : request.status == TraceStatus.STARTED ? "pending" : "";
            out.append("<tr id=\"").append(flow.telemetryId(request)).append("\" data-failed=\"").append(request.failed())
                    .append("\" data-search=\"").append(escape((name + " " + result).toLowerCase(java.util.Locale.ROOT))).append("\"><td class=\"tl-time\">")
                    .append(escape(ReportFormat.offset(request.offset))).append("</td><td><code>").append(escape(name)).append("</code></td><td>")
                    .append("<span class=\"tl-status ").append(request.failed() ? "failed" : request.status == TraceStatus.STARTED ? "started" : "passed")
                    .append("\">").append(escape(result)).append("</span></td><td>").append(escape(request.attribute("metadata.resourceType")))
                    .append("</td><td class=\"tl-time\">").append(request.duration == null ? "&mdash;" : escape(ReportFormat.duration(request.duration)))
                    .append("</td>");
            if (contexts) {
                String context = request.attribute("metadata.browsingContext");
                out.append("<td><code title=\"").append(escape(context)).append("\">")
                        .append(escape(context.length() > 8 ? "…" + context.substring(context.length() - 8) : context))
                        .append("</code></td>");
            }
            out.append("<td>");
            if (request.owner != null) {
                out.append("<a href=\"#").append(flow.networkId(request)).append("\">").append(escape(request.owner.name())).append("</a>");
            } else {
                out.append("<a href=\"#").append(flow.networkId(request)).append("\">Background / Unassigned</a>");
            }
            out.append("</td></tr>");
        }
        out.append("</tbody></table></div></div></details>");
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

}
