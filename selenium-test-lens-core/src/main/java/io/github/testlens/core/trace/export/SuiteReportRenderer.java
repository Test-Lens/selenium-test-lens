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
    private record Entry(UiTestLensSession session, TraceStatus status, boolean flaky, Duration duration, long steps,
                         StepTimelineModel model, int index) {
        int rank() {
            if (status == TraceStatus.FAILED || status == TraceStatus.ERROR) return 0;
            if (flaky) return 1;
            if (status == TraceStatus.PASSED) return 2;
            if (status == TraceStatus.STARTED) return 3;
            return 4;
        }
    }

    private final TraceHtmlExportOptions options;
    private final ReportArtifacts artifacts;
    private int commandRows;
    private final LegacyReportSections legacy = new LegacyReportSections();

    SuiteReportRenderer(TraceHtmlExportOptions options, ReportArtifacts artifacts) {
        this.options = options == null ? TraceHtmlExportOptions.defaults() : options;
        this.artifacts = artifacts == null ? ReportArtifacts.unpackaged() : artifacts;
    }

    String render(List<UiTestLensSession> sessions) {
        List<Entry> entries = new ArrayList<>();
        // One page holds all sessions, so they share its row limit.
        commandRows = options.maxCommandRows() / Math.max(1, sessions.size());
        for (UiTestLensSession session : sessions) {
            TraceStatus status = TraceReportSupport.sessionStatus(session);
            RetrySummary retries = session.retrySummary();
            boolean flaky = status == TraceStatus.PASSED && retries.totalRetries() > 0;
            Duration duration = session.metadata().startedAt() == null || session.metadata().finishedAt() == null
                    ? Duration.ZERO : Duration.between(session.metadata().startedAt(), session.metadata().finishedAt());
            StepTimelineModel model = StepTimelineModel.of(session);
            long steps = model.count(row -> row.kind == Kind.STEP);
            // Every artifact is verified and packaged before a single link is written.
            artifacts.resolveAll(session);
            entries.add(new Entry(session, status, flaky, duration.isNegative() ? Duration.ZERO : duration, steps, model,
                    entries.size()));
        }
        StringBuilder out = new StringBuilder(128_000);
        ReportParts.head(out, options);
        out.append("<body>");
        ReportParts.topbarStart(out, options, null);
        ReportParts.topbarEnd(out);
        out.append("<main class=\"tl-main\" id=\"main\">");
        appendHeader(out, sessions, entries);
        appendFailed(out, entries);
        appendExecutions(out, entries);
        appendFlakyAndSlowest(out, entries);
        appendAllTests(out, entries);
        appendTechnicalDetails(out, sessions);
        out.append(SessionReportRenderer.ZOOM_DIALOG).append("</main>").append(ReportScript.script()).append("</body></html>");
        return artifacts.portable(out.toString());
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
            FailureExplanation explanation = FailureExplanation.of(entry.session(), entry.model(), options.maxMessageLength());
            out.append("<li><div class=\"tl-list-title\"><a href=\"#").append(escape(executionAnchor(entry.session())))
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

    static String executionAnchor(UiTestLensSession session) {
        return "tl-exec-" + TraceReportSupport.sessionAnchor(session);
    }

    /** Sessions that executed the same test, in attempt order. */
    private record TestGroup(String name, List<Entry> attempts, boolean identified) {
        Entry last() {
            return attempts.get(attempts.size() - 1);
        }

        /**
         * The execution that decides the status of the group. Recorded attempts of one test end with the last
         * attempt. Sessions that only share a name are not known to be attempts, so one failure fails the group.
         */
        Entry verdict() {
            if (identified) return last();
            Entry worst = attempts.get(0);
            for (Entry attempt : attempts) {
                if (attempt.rank() < worst.rank()) worst = attempt;
            }
            return worst;
        }

        boolean anyFailed() {
            return attempts.stream().anyMatch(entry -> entry.rank() == 0);
        }
    }

    private static int attemptNumber(Entry entry) {
        try {
            return Integer.parseInt(entry.session().metadata().labels().getOrDefault(UiTestLensSession.TEST_ATTEMPT_LABEL, ""));
        } catch (NumberFormatException absent) {
            return -1;
        }
    }

    /** Groups sessions by the recorded test identity, or by an identical session name when none was recorded. */
    private static List<TestGroup> group(List<Entry> entries) {
        Map<String, List<Entry>> byTest = new java.util.LinkedHashMap<>();
        for (Entry entry : entries) {
            String id = entry.session().metadata().labels().getOrDefault(UiTestLensSession.TEST_ID_LABEL, "");
            String key = id.isBlank() ? "name:" + entry.session().metadata().name() : "id:" + id;
            byTest.computeIfAbsent(key, ignored -> new ArrayList<>()).add(entry);
        }
        List<TestGroup> groups = new ArrayList<>();
        for (Map.Entry<String, List<Entry>> group : byTest.entrySet()) {
            List<Entry> attempts = new ArrayList<>(group.getValue());
            attempts.sort(Comparator.comparingInt((Entry entry) -> attemptNumber(entry) < 0 ? Integer.MAX_VALUE : attemptNumber(entry))
                    .thenComparing(entry -> entry.session().metadata().startedAt() == null
                            ? Instant.MAX : entry.session().metadata().startedAt())
                    .thenComparingInt(Entry::index));
            String id = attempts.get(0).session().metadata().labels().getOrDefault(UiTestLensSession.TEST_ID_LABEL, "");
            // Attempts of one test carry distinct numbers. Sessions that repeat a number are separate executions that
            // happen to share an identity, so they are not read as "the last one decides".
            boolean numbered = attempts.stream().map(SuiteReportRenderer::attemptNumber).filter(value -> value > 0).distinct().count()
                    == attempts.size();
            groups.add(new TestGroup(id.isBlank() ? attempts.get(0).session().metadata().name() : id, attempts,
                    !id.isBlank() && numbered));
        }
        groups.sort(Comparator.comparingInt((TestGroup group) -> group.verdict().rank())
                .thenComparingInt(group -> group.attempts().get(0).index()));
        return groups;
    }

    /**
     * Suite → test → attempt → step → action. The failed test and its failed attempt are open on load, with the
     * failure explained before the flow; passed tests stay one line.
     */
    private void appendExecutions(StringBuilder out, List<Entry> entries) {
        if (entries.isEmpty()) return;
        List<TestGroup> groups = group(entries);
        long failed = groups.stream().filter(TestGroup::anyFailed).count();
        long requests = entries.stream().mapToLong(entry -> entry.model().networkRows.size()).sum();
        out.append("<section class=\"tl-panel tl-section tl-flow tl-suite-flow\" data-flow aria-labelledby=\"tl-exec-title\">")
                .append("<div class=\"tl-flow-head\"><h2 class=\"tl-h2\" id=\"tl-exec-title\">Test executions</h2>")
                .append("<div class=\"tl-flow-tools tl-js-only\" role=\"group\" aria-label=\"Test flow controls\">")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-action=\"expand\">Expand all</button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-action=\"collapse\">Collapse all</button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"failures\" aria-pressed=\"false\"")
                .append(failed == 0 ? " disabled" : "").append(">Failures only <span class=\"tl-count\">").append(failed).append("</span></button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"diagnostics\" aria-pressed=\"true\">Diagnostics</button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"network\" aria-pressed=\"true\">Network events <span class=\"tl-count\">")
                .append(requests).append("</span></button>")
                .append("<label class=\"tl-search\"><span class=\"tl-sr\">Search tests, steps, operations and selectors</span>")
                .append("<input type=\"search\" data-flow-search placeholder=\"Search test, step, operation, selector\" autocomplete=\"off\"></label>")
                .append("</div></div><p class=\"tl-flow-none tl-empty\" role=\"status\" hidden>No test, step or operation matches.</p>")
                .append("<ol class=\"tl-tree tl-suite-tree\">");
        int number = 0;
        for (TestGroup group : groups) {
            number++;
            Entry last = group.verdict();
            boolean open = group.anyFailed();
            long failedAttempts = group.attempts().stream().filter(entry -> entry.rank() == 0).count();
            Duration total = Duration.ZERO;
            for (Entry attempt : group.attempts()) total = total.plus(attempt.duration());
            String statusKey = last.flaky() ? "retried" : ReportParts.statusKey(last.status());
            out.append("<li class=\"tl-node is-test ").append(ReportParts.statusKey(last.status())).append("\" id=\"tl-test-").append(number)
                    .append("\" data-kind=\"test\" data-failed=\"").append(open).append("\" data-search=\"")
                    .append(escape(group.name().toLowerCase(java.util.Locale.ROOT))).append("\"><details").append(open ? " open" : "")
                    .append("><summary class=\"tl-node-sum\"><span class=\"tl-node-main\">").append(ReportParts.ICON_CHEVRON)
                    .append("<span class=\"tl-kind\">Test</span><span class=\"tl-node-name\">").append(escape(group.name()))
                    .append("</span></span><span class=\"tl-node-meta\">");
            if (group.attempts().size() > 1) {
                out.append("<span class=\"tl-counter").append(failedAttempts > 0 ? " has-failed" : "").append("\">")
                        .append(group.attempts().size()).append(group.identified() ? " attempts" : " executions").append(failedAttempts > 0 ? " &middot; " + failedAttempts + " failed" : "")
                        .append("</span>");
            }
            out.append("<span class=\"tl-status ").append(statusKey).append("\">")
                    .append(escape(last.flaky() ? "Flaky" : ReportParts.statusWord(last.status()))).append("</span><span class=\"tl-time\">")
                    .append(escape(ReportFormat.duration(total))).append("</span></span></summary><div class=\"tl-node-body\"><ol class=\"tl-tree\">");
            int position = 0;
            for (Entry attempt : group.attempts()) appendAttempt(out, group, attempt, ++position);
            out.append("</ol></div></details></li>");
        }
        out.append("</ol></section>");
    }

    private void appendAttempt(StringBuilder out, TestGroup group, Entry entry, int position) {
        UiTestLensSession session = entry.session();
        boolean failed = entry.rank() == 0;
        int recorded = attemptNumber(entry);
        String label = group.identified() && recorded > 0 ? "Attempt " + recorded
                : group.attempts().size() > 1 ? "Execution " + position + " of " + group.attempts().size() : "Execution";
        // The same scope as the technical details of this session, so both sections can link each other.
        String scope = TraceReportSupport.sessionAnchor(session) + "-";
        String statusKey = entry.flaky() ? "retried" : ReportParts.statusKey(entry.status());
        out.append("<li class=\"tl-node is-attempt ").append(ReportParts.statusKey(entry.status())).append("\" id=\"")
                .append(escape(executionAnchor(session))).append("\" data-kind=\"attempt\" data-failed=\"").append(failed)
                .append("\" data-search=\"").append(escape((label + " " + session.metadata().name()).toLowerCase(java.util.Locale.ROOT)))
                .append("\"><details").append(failed ? " open" : "").append("><summary class=\"tl-node-sum\"><span class=\"tl-node-main\">")
                .append(ReportParts.ICON_CHEVRON).append("<span class=\"tl-kind\">Attempt</span><span class=\"tl-node-name\">")
                .append(escape(label)).append("</span><span class=\"tl-node-note\">").append(escape(session.metadata().name()))
                .append("</span></span><span class=\"tl-node-meta\">");
        if (entry.steps() > 0) {
            out.append("<span class=\"tl-counter\">").append(escape(ReportFormat.plural(entry.steps(), "step", "steps"))).append("</span>");
        }
        out.append("<span class=\"tl-status ").append(statusKey).append("\">")
                .append(escape(entry.flaky() ? "Flaky" : ReportParts.statusWord(entry.status()))).append("</span><span class=\"tl-time\">")
                .append(escape(ReportFormat.duration(entry.duration()))).append("</span></span></summary><div class=\"tl-node-body\">");
        StepTimelineModel model = entry.model();
        CommandReport commands = CommandReport.of(session, scope, commandRows);
        FlowRenderer flow = new FlowRenderer(options, artifacts, scope, commands);
        StepTimelineModel.Row focus = null;
        List<ReportArtifacts.Entry> failureShots = List.of();
        if (failed) {
            FailureExplanation explanation = FailureExplanation.of(session, model, options.maxMessageLength());
            focus = explanation.failedRow != null ? explanation.failedRow : explanation.failedStep;
            out.append("<div class=\"tl-attempt-why\"><p class=\"tl-sentence\">").append(explanation.sentenceHtml).append("</p>");
            if (!explanation.facts.isEmpty()) {
                out.append("<dl class=\"tl-facts\">");
                for (FailureExplanation.Fact fact : explanation.facts) {
                    out.append("<dt>").append(escape(fact.term())).append("</dt><dd>").append(fact.valueHtml()).append("</dd>");
                }
                out.append("</dl>");
            }
            out.append("</div>");
            if (options.includeArtifacts()) {
                failureShots = session.artifacts().stream()
                        .filter(artifact -> artifact != null && StepTimelineModel.isScreenshot(artifact)
                                && StepTimelineModel.isFailureScreenshot(artifact))
                        .map(artifact -> artifacts.entry(session, artifact)).toList();
                if (focus == null) {
                    // No step or operation to attach the screenshot to: show it with the attempt itself.
                    out.append("<div class=\"tl-shot-row\">");
                    for (ReportArtifacts.Entry shot : failureShots) ArtifactMarkup.figure(out, shot, options.includeArtifactPreview(), "is-thumb");
                    out.append("</div>");
                }
            }
        }
        flow.render(out, session, model, focus, failureShots, "", false);
        NetworkCaptureNotice.of(session).ifPresent(notice -> notice.render(out, scope));
        commands.appendTiming(out);
        commands.appendNotice(out);
        commands.appendAxis(out);
        new SessionReportRenderer(options, artifacts).appendTelemetry(out, model, flow, scope);
        out.append("</div></details></li>");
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
                out.append("<li><div class=\"tl-list-title\"><a href=\"#").append(escape(executionAnchor(entry.session())))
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
                out.append("<li class=\"tl-slow\"><a href=\"#").append(escape(executionAnchor(entry.session())))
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
                    .append(escape(executionAnchor(session))).append("\">").append(escape(session.metadata().name()))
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
        legacy.appendSuiteDetails(out, sessions, options, artifacts);
        out.append("</div></details>");
    }
}
