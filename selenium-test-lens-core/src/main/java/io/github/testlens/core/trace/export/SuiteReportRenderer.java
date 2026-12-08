package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.RetrySummary;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.StepTimelineModel.Kind;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import static io.github.testlens.core.trace.export.ReportFormat.escape;

/**
 * The suite report: counts and a stacked bar first, then failed, flaky and slowest tests, a sortable table of all
 * tests, and the previous suite sections with every per-test detail inside a collapsed "Technical details".
 */
final class SuiteReportRenderer {
    private record Entry(UiTestLensSession session, TraceStatus status, boolean flaky, Duration duration, long steps) {
        int rank() {
            if (status == TraceStatus.FAILED || status == TraceStatus.ERROR) return 0;
            if (flaky) return 1;
            if (status == TraceStatus.PASSED) return 2;
            if (status == TraceStatus.STARTED) return 3;
            return 4;
        }
    }

    private final TraceHtmlExportOptions options;
    private final Path base;
    private final Map<String, String> overrides;
    private final LegacyReportSections legacy = new LegacyReportSections();

    SuiteReportRenderer(TraceHtmlExportOptions options, Path base, Map<String, String> overrides) {
        this.options = options == null ? TraceHtmlExportOptions.defaults() : options;
        this.base = base;
        this.overrides = overrides == null ? Map.of() : overrides;
    }

    String render(List<UiTestLensSession> sessions) {
        List<Entry> entries = new ArrayList<>();
        for (UiTestLensSession session : sessions) {
            TraceStatus status = TraceReportSupport.sessionStatus(session);
            RetrySummary retries = session.retrySummary();
            boolean flaky = status == TraceStatus.PASSED && retries.totalRetries() > 0;
            Duration duration = session.metadata().startedAt() == null || session.metadata().finishedAt() == null
                    ? Duration.ZERO : Duration.between(session.metadata().startedAt(), session.metadata().finishedAt());
            long steps = StepTimelineModel.of(session).count(row -> row.kind == Kind.STEP);
            entries.add(new Entry(session, status, flaky, duration.isNegative() ? Duration.ZERO : duration, steps));
        }
        StringBuilder out = new StringBuilder(128_000);
        ReportParts.head(out, options);
        out.append("<body>");
        ReportParts.topbarStart(out, options, null);
        ReportParts.topbarEnd(out);
        out.append("<main class=\"tl-main\" id=\"main\">");
        appendHeader(out, sessions, entries);
        appendFailed(out, entries);
        appendFlakyAndSlowest(out, entries);
        appendAllTests(out, entries);
        appendTechnicalDetails(out, sessions);
        out.append("</main>").append(ReportScript.script()).append("</body></html>");
        return out.toString();
    }

    private void appendHeader(StringBuilder out, List<UiTestLensSession> sessions, List<Entry> entries) {
        long failed = entries.stream().filter(entry -> entry.rank() == 0).count();
        long flaky = entries.stream().filter(Entry::flaky).count();
        long passed = entries.stream().filter(entry -> entry.rank() == 2).count();
        long started = entries.stream().filter(entry -> entry.status() == TraceStatus.STARTED).count();
        long other = entries.size() - failed - flaky - passed - started;
        String title = options.title() == null || options.title().isBlank() ? ReportParts.DEFAULT_TITLE : options.title();
        out.append("<section class=\"tl-header\" aria-labelledby=\"tl-suite-title\"><div class=\"tl-title-row\">")
                .append(ReportParts.pill(TraceReportSupport.suiteStatus(sessions)))
                .append("<h1 id=\"tl-suite-title\">").append(escape(title)).append("</h1></div><ul class=\"tl-meta\">")
                .append("<li><strong>").append(entries.size()).append("</strong> ").append(entries.size() == 1 ? "test" : "tests").append("</li>");
        Duration total = TraceReportSupport.totalSessionDuration(sessions);
        out.append("<li><strong>").append(escape(ReportFormat.duration(total))).append("</strong> total</li>");
        for (UiTestLensSession session : sessions) {
            List<String> labels = ReportParts.runtimeLabels(session);
            if (labels.isEmpty()) continue;
            for (String label : labels) out.append("<li>").append(escape(label)).append("</li>");
            break;
        }
        Instant start = sessions.stream().map(session -> session.metadata().startedAt()).filter(java.util.Objects::nonNull)
                .min(Instant::compareTo).orElse(null);
        if (start != null) out.append("<li>").append(ReportFormat.time(start)).append("</li>");
        out.append("</ul>");
        List<String> counts = new ArrayList<>();
        if (failed > 0 || entries.isEmpty()) counts.add("<span class=\"failed\">" + failed + " failed</span>");
        if (flaky > 0) counts.add("<span class=\"flaky\">" + flaky + " flaky</span>");
        counts.add("<span class=\"passed\">" + passed + " passed</span>");
        if (started > 0) counts.add("<span class=\"other\">" + started + " incomplete</span>");
        if (other > 0) counts.add("<span class=\"other\">" + other + " skipped</span>");
        out.append("<p class=\"tl-counts\">").append(String.join(" &middot; ", counts)).append("</p>");
        if (!entries.isEmpty()) {
            out.append("<div class=\"tl-stack-bar\" role=\"img\" aria-label=\"")
                    .append(escape(failed + " failed, " + flaky + " flaky, " + passed + " passed, " + (started + other) + " other"))
                    .append("\">");
            segment(out, "seg-passed", passed, entries.size());
            segment(out, "seg-flaky", flaky, entries.size());
            segment(out, "seg-failed", failed, entries.size());
            segment(out, "seg-other", started + other, entries.size());
            out.append("</div>");
        }
        if (started > 0) {
            out.append("<p class=\"flaky-warning\" style=\"margin:14px 0 0\">This suite contains ").append(started)
                    .append(started == 1 ? " session that has not been finalized. " : " sessions that have not been finalized. ")
                    .append("The report is incomplete and must not be treated as passed.</p>");
        }
        out.append("</section>");
    }

    private static void segment(StringBuilder out, String css, long count, int total) {
        if (count <= 0) return;
        out.append("<span class=\"").append(css).append("\" style=\"width:").append(ReportFormat.percent(100.0d * count / total)).append("\"></span>");
    }

    private void appendFailed(StringBuilder out, List<Entry> entries) {
        List<Entry> failed = entries.stream().filter(entry -> entry.rank() == 0).toList();
        if (failed.isEmpty()) return;
        out.append("<section class=\"tl-panel tl-section\" aria-labelledby=\"tl-failed-title\"><div class=\"tl-section-head\">")
                .append("<h2 class=\"tl-h2\" id=\"tl-failed-title\">Failed tests</h2><span class=\"muted\">").append(failed.size())
                .append("</span></div><ul class=\"tl-list\">");
        for (Entry entry : failed) {
            StepTimelineModel model = StepTimelineModel.of(entry.session());
            FailureExplanation explanation = FailureExplanation.of(entry.session(), model, options.maxMessageLength());
            out.append("<li><div class=\"tl-list-title\"><a href=\"#").append(escape(TraceReportSupport.sessionAnchor(entry.session())))
                    .append("\">").append(escape(entry.session().metadata().name())).append("</a><span class=\"tl-time\">")
                    .append(escape(ReportFormat.duration(entry.duration()))).append("</span></div><div>")
                    .append(explanation.sentenceHtml).append("</div>");
            if (explanation.failedStep != null) {
                out.append("<div class=\"tl-sub\">Failed step: ").append(escape(explanation.failedStep.name())).append("</div>");
            }
            out.append("</li>");
        }
        out.append("</ul></section>");
    }

    private void appendFlakyAndSlowest(StringBuilder out, List<Entry> entries) {
        List<Entry> flaky = entries.stream().filter(Entry::flaky).toList();
        List<Entry> slowest = entries.stream().sorted(Comparator.comparing(Entry::duration).reversed()).limit(5).toList();
        if (flaky.isEmpty() && slowest.isEmpty()) return;
        out.append("<div class=\"tl-two\">");
        out.append("<section class=\"tl-panel\" aria-labelledby=\"tl-flaky-title\"><div class=\"tl-section-head\"><h2 class=\"tl-h2\" id=\"tl-flaky-title\">Flaky tests</h2>")
                .append("<span class=\"muted\">").append(flaky.size()).append("</span></div>");
        if (flaky.isEmpty()) {
            out.append("<p class=\"tl-empty\">No test needed a recovery retry to pass.</p>");
        } else {
            out.append("<ul class=\"tl-list\">");
            for (Entry entry : flaky) {
                RetrySummary summary = entry.session().retrySummary();
                out.append("<li><div class=\"tl-list-title\"><a href=\"#").append(escape(TraceReportSupport.sessionAnchor(entry.session())))
                        .append("\">").append(escape(entry.session().metadata().name())).append("</a><span class=\"tl-status retried\">")
                        .append(escape(ReportFormat.plural(summary.totalRetries(), "retry", "retries"))).append("</span></div>")
                        .append("<div class=\"tl-sub\">").append(escape(ReportFormat.duration(summary.timeLost()))).append(" lost");
                if (!summary.byAction().isEmpty()) {
                    out.append(" &middot; retried: <code>").append(escape(String.join(", ", summary.byAction().keySet()))).append("</code>");
                }
                out.append("</div></li>");
            }
            out.append("</ul>");
        }
        out.append("</section><section class=\"tl-panel\" aria-labelledby=\"tl-slow-title\"><div class=\"tl-section-head\"><h2 class=\"tl-h2\" id=\"tl-slow-title\">Slowest tests</h2></div>");
        if (slowest.isEmpty()) {
            out.append("<p class=\"tl-empty\">No tests recorded.</p>");
        } else {
            long max = Math.max(1L, slowest.get(0).duration().toMillis());
            out.append("<ul class=\"tl-list\">");
            for (Entry entry : slowest) {
                out.append("<li class=\"tl-slow\"><a href=\"#").append(escape(TraceReportSupport.sessionAnchor(entry.session())))
                        .append("\">").append(escape(entry.session().metadata().name())).append("</a><div class=\"tl-track\" aria-hidden=\"true\"><span class=\"tl-bar\" style=\"left:0;width:")
                        .append(ReportFormat.percent(100.0d * entry.duration().toMillis() / max)).append("\"></span></div><span class=\"tl-time\" style=\"text-align:right\">")
                        .append(escape(ReportFormat.duration(entry.duration()))).append("</span></li>");
            }
            out.append("</ul>");
        }
        out.append("</section></div>");
    }

    private void appendAllTests(StringBuilder out, List<Entry> entries) {
        List<Entry> sorted = entries.stream()
                .sorted(Comparator.comparingInt(Entry::rank).thenComparing(Comparator.comparing(Entry::duration).reversed()))
                .toList();
        out.append("<section class=\"tl-panel tl-section\" aria-labelledby=\"tl-all-title\"><div class=\"tl-section-head\">")
                .append("<h2 class=\"tl-h2\" id=\"tl-all-title\">All tests</h2></div><div class=\"tl-table-scroll\">")
                .append("<table class=\"tl-table\" data-sortable><caption class=\"tl-sr\">All tests, failed first</caption><thead><tr>")
                .append(header("Test", "text", "")).append(header("Status", "number", ""))
                .append(header("Duration", "number", " num")).append(header("Retries", "number", " num"))
                .append(header("Steps", "number", " num")).append("</tr></thead><tbody>");
        for (Entry entry : sorted) {
            UiTestLensSession session = entry.session();
            long retries = session.retrySummary().totalRetries();
            String statusKey = entry.flaky() ? "retried" : ReportParts.statusKey(entry.status());
            String statusText = entry.flaky() ? "Flaky" : ReportParts.statusWord(entry.status());
            out.append("<tr><td data-sort-value=\"").append(escape(session.metadata().name())).append("\"><a href=\"#")
                    .append(escape(TraceReportSupport.sessionAnchor(session))).append("\">").append(escape(session.metadata().name()))
                    .append("</a></td><td data-sort-value=\"").append(entry.rank()).append("\"><span class=\"tl-status ").append(statusKey)
                    .append("\">").append(escape(statusText)).append("</span></td><td class=\"num\" data-sort-value=\"")
                    .append(entry.duration().toMillis()).append("\">").append(escape(ReportFormat.duration(entry.duration())))
                    .append("</td><td class=\"num\" data-sort-value=\"").append(retries).append("\">").append(retries)
                    .append("</td><td class=\"num\" data-sort-value=\"").append(entry.steps()).append("\">").append(entry.steps()).append("</td></tr>");
        }
        if (entries.isEmpty()) out.append("<tr><td colspan=\"5\" class=\"muted\">No Test Lens sessions recorded.</td></tr>");
        out.append("</tbody></table></div></section>");
    }

    private static String header(String label, String type, String css) {
        return "<th scope=\"col\" class=\"" + css.trim() + "\" data-sort-type=\"" + type + "\"><button type=\"button\" class=\"tl-sort\">"
                + escape(label) + "</button></th>";
    }

    private void appendTechnicalDetails(StringBuilder out, List<UiTestLensSession> sessions) {
        out.append("<details class=\"tl-panel tl-tech tl-section\" id=\"technical-details\"><summary>Technical details</summary><div class=\"tl-tech-body\">")
                .append("<section aria-labelledby=\"tl-suite-meta-title\"><h2 id=\"tl-suite-meta-title\">Suite</h2><div class=\"metadata-grid\">");
        legacy.metadata(out, "Sessions", String.valueOf(sessions.size()));
        legacy.metadata(out, "Generated", legacy.shortInstant(Instant.now()));
        legacy.metadataHtml(out, "Overall status", legacy.badge(TraceReportSupport.suiteStatus(sessions)));
        legacy.metadata(out, "Theme", (options.theme() == null ? HtmlReportTheme.AUTO : options.theme()).name());
        out.append("</div></section>");
        legacy.appendSuiteSummary(out, sessions);
        legacy.appendSuiteFailures(out, sessions, options);
        legacy.appendSuiteTable(out, sessions);
        legacy.appendSuiteDetails(out, sessions, options, base, overrides);
        out.append("</div></details>");
    }
}
