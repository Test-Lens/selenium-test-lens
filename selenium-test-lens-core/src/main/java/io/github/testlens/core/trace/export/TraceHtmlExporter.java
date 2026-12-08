package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceJsonExporter;
import io.github.testlens.core.trace.TraceMetadata;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.RetrySummary;
import io.github.testlens.core.trace.RetryOutcomePolicy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

/**
 * Exports a {@link UiTestLensSession} as a standalone HTML trace report.
 *
 * <p>The exporter renders metadata, categorized timeline events, failures, artifacts, and optional raw JSON.
 * CSS and progressive-enhancement JavaScript are embedded so the report remains portable over {@code file://}
 * and HTTP. Core content and native attribute details remain available when JavaScript is disabled.
 */
public final class TraceHtmlExporter {
    private static final String SELECTOR_PREFIX = "metadata.testlens.selector.";
    private static final String DIRECT_SELECTOR_PREFIX = "testlens.selector.";
    public static final Path DEFAULT_OUTPUT_PATH =
            Path.of("target", "ui-test-lens-report", "index.html");

    private enum EventCategory {
        SESSION("Session"),
        STEPS("Steps"),
        LOCATORS("Locators"),
        ACTIONS("Actions"),
        ACTIONABILITY("Actionability"),
        ASSERTIONS("Assertions"),
        BUSINESS("Business"),
        OVERLAYS("Overlays"),
        EVIDENCE("Evidence"),
        NETWORK("Network"),
        FLAKINESS("Flakiness"),
        OTHER("Other");

        private final String label;

        EventCategory(String label) {
            this.label = label;
        }
    }

    public String export(UiTestLensSession session) {
        return export(session, TraceHtmlExportOptions.defaults());
    }

    public String export(UiTestLensSession session, TraceHtmlExportOptions options) {
        return export(session, options, null);
    }

    private String export(
            UiTestLensSession session, TraceHtmlExportOptions options, Path artifactBaseDirectory) {
        if (session == null) {
            return emptyReport(options);
        }
        TraceHtmlExportOptions effectiveOptions =
                options == null ? TraceHtmlExportOptions.defaults() : options;
        StringBuilder out = new StringBuilder(48_000);
        out.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<title>")
                .append(escape(effectiveOptions.title()))
                .append("</title>")
                .append("<style>")
                .append(css(effectiveOptions.theme()))
                .append("</style></head><body>");
        appendHeader(out, session, effectiveOptions);
        appendRetention(out, session);
        appendSummary(out, session, effectiveOptions);
        SensorDiagnosticsHtmlSection.appendTo(out, session::sensorDiagnostics);
        SensorFailureHtmlSection.appendTo(out, session::sensorFailure);
        appendFlakiness(out, session);
        appendFailureBundle(out, session.events());
        if (effectiveOptions.includeFailureSummary()) {
            appendFailureSummary(out, session.events(), effectiveOptions);
        }
        if (effectiveOptions.includeEventTypeSummary()) {
            appendEventTypeSummary(out, session.events());
        }
        appendTimeline(out, session.events(), effectiveOptions, "");
        appendSteps(out, session.events(), effectiveOptions);
        if (effectiveOptions.includeArtifacts()) {
            appendArtifacts(
                    out, session.artifacts(), effectiveOptions, artifactBaseDirectory, Map.of());
        }
        if (effectiveOptions.includeJsonPayload()) {
            appendRawJson(out, session, effectiveOptions);
        }
        appendReportBehavior(out);
        out.append("</body></html>");
        return out.toString();
    }

    public Path exportTo(UiTestLensSession session, Path outputPath) {
        return exportTo(session, outputPath, TraceHtmlExportOptions.defaults());
    }

    public Path exportTo(
            UiTestLensSession session, Path outputPath, TraceHtmlExportOptions options) {
        if (outputPath == null) {
            throw new IllegalArgumentException("outputPath must not be null");
        }
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    outputPath,
                    export(session, options, parent),
                    java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path exportToDefault(UiTestLensSession session) {
        return exportTo(session, DEFAULT_OUTPUT_PATH, TraceHtmlExportOptions.defaults());
    }

    public Path exportToDefault(UiTestLensSession session, TraceHtmlExportOptions options) {
        return exportTo(session, DEFAULT_OUTPUT_PATH, options);
    }

    public String exportSuite(List<UiTestLensSession> sessions) {
        return exportSuite(sessions, TraceHtmlExportOptions.defaults());
    }

    public String exportSuite(List<UiTestLensSession> sessions, TraceHtmlExportOptions options) {
        return exportSuite(sessions, options, (Path) null);
    }

    String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Map<String, String> artifactPathOverrides) {
        return exportSuite(sessions, options, null, artifactPathOverrides);
    }

    private String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory) {
        return exportSuite(sessions, options, artifactBaseDirectory, Map.of());
    }

    private String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides) {
        TraceHtmlExportOptions effectiveOptions =
                options == null ? TraceHtmlExportOptions.defaults() : options;
        List<UiTestLensSession> safeSessions =
                sessions == null ? List.of() : sessions.stream().filter(Objects::nonNull).toList();
        Map<String, String> safeOverrides =
                artifactPathOverrides == null ? Map.of() : Map.copyOf(artifactPathOverrides);
        StringBuilder out = new StringBuilder(96_000);
        out.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<title>")
                .append(escape(effectiveOptions.title()))
                .append("</title>")
                .append("<style>")
                .append(css(effectiveOptions.theme()))
                .append("</style></head><body>");
        appendSuiteHeader(out, safeSessions, effectiveOptions);
        appendSuiteSummary(out, safeSessions);
        appendSuiteFailures(out, safeSessions, effectiveOptions);
        appendSuiteTable(out, safeSessions);
        appendSuiteDetails(
                out, safeSessions, effectiveOptions, artifactBaseDirectory, safeOverrides);
        appendReportBehavior(out);
        out.append("</body></html>");
        return out.toString();
    }

    public Path exportSuiteTo(List<UiTestLensSession> sessions, Path outputPath) {
        return exportSuiteTo(sessions, outputPath, TraceHtmlExportOptions.defaults());
    }

    public Path exportSuiteTo(
            List<UiTestLensSession> sessions, Path outputPath, TraceHtmlExportOptions options) {
        if (outputPath == null) {
            throw new IllegalArgumentException("outputPath must not be null");
        }
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    outputPath,
                    exportSuite(sessions, options, parent),
                    java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path exportSuiteToDefault(List<UiTestLensSession> sessions) {
        return exportSuiteTo(sessions, DEFAULT_OUTPUT_PATH, TraceHtmlExportOptions.defaults());
    }

    public Path exportSuiteToDefault(
            List<UiTestLensSession> sessions, TraceHtmlExportOptions options) {
        return exportSuiteTo(sessions, DEFAULT_OUTPUT_PATH, options);
    }

    private String emptyReport(TraceHtmlExportOptions options) {
        TraceHtmlExportOptions effectiveOptions =
                options == null ? TraceHtmlExportOptions.defaults() : options;
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>"
                + escape(effectiveOptions.title())
                + "</title></head><body><h1>"
                + escape(effectiveOptions.title())
                + "</h1><p>No Test Lens session available.</p></body></html>";
    }

    private void appendSuiteHeader(
            StringBuilder out, List<UiTestLensSession> sessions, TraceHtmlExportOptions options) {
        out.append("<header class=\"hero\"><p class=\"eyebrow\">Test Lens suite report</p><h1>")
                .append(escape(options.title()))
                .append("</h1><div class=\"metadata-grid\">");
        metadata(out, "Sessions", String.valueOf(sessions.size()));
        metadata(out, "Generated", shortInstant(Instant.now()));
        metadataHtml(out, "Overall status", badge(suiteStatus(sessions)));
        metadata(out, "Theme", options.theme().name());
        out.append("</div></header>");
    }

    private void appendSuiteSummary(StringBuilder out, List<UiTestLensSession> sessions) {
        long passed =
                sessions.stream()
                        .filter(session -> suiteSessionStatus(session) == TraceStatus.PASSED)
                        .count();
        long failed =
                sessions.stream()
                        .filter(session -> isFailedOrErrorStatus(suiteSessionStatus(session)))
                        .count();
        long started =
                sessions.stream()
                        .filter(session -> session.metadata().status() == TraceStatus.STARTED)
                        .count();
        long warning = sessions.stream().filter(this::hasWarning).count();
        long artifacts = TraceReportSupport.artifactCount(sessions);
        long screenshots = TraceReportSupport.screenshotCount(sessions);
        long events = TraceReportSupport.eventCount(sessions);
        out.append("<section><h2>Suite summary</h2><div class=\"cards\">");
        card(out, "Total tests", String.valueOf(sessions.size()));
        card(out, "Passed", String.valueOf(passed));
        card(out, "Failed", String.valueOf(failed));
        card(out, "Started / incomplete", String.valueOf(started));
        card(out, "Warnings", String.valueOf(warning));
        card(out, "Total events", String.valueOf(events));
        card(out, "Artifacts", String.valueOf(artifacts));
        card(out, "Screenshots", String.valueOf(screenshots));
        card(out, "Total duration", duration(totalSessionDuration(sessions)));
        out.append("</div>");
        if (started > 0) {
            out.append("<p class=\"flaky-warning\">This suite contains ")
                    .append(started)
                    .append(
                            started == 1
                                    ? " session that has not been finalized. "
                                    : " sessions that have not been finalized. ")
                    .append("The report is incomplete and must not be treated as passed.</p>");
        }
        out.append("</section>");
    }

    private void appendSuiteFailures(
            StringBuilder out, List<UiTestLensSession> sessions, TraceHtmlExportOptions options) {
        List<UiTestLensSession> failedSessions =
                sessions.stream()
                        .filter(
                                session ->
                                        isFailedOrErrorStatus(suiteSessionStatus(session))
                                                || failureCount(session) > 0)
                        .toList();
        out.append("<section><h2>Suite failures</h2>");
        if (failedSessions.isEmpty()) {
            out.append("<p class=\"ok-line\">No failed sessions recorded.</p></section>");
            return;
        }
        out.append("<div class=\"event-list\">");
        for (UiTestLensSession session : failedSessions) {
            String anchor = sessionAnchor(session);
            out.append("<article class=\"event-card failure\"><div class=\"event-title\"><strong>")
                    .append(escape(session.metadata().name()))
                    .append("</strong>")
                    .append(badge(suiteSessionStatus(session)))
                    .append("</div><p><a href=\"#")
                    .append(escape(anchor))
                    .append("\">Open test details</a></p>");
            List<TraceEvent> failures =
                    session.events().stream()
                            .filter(event -> event.failure() != null || isFailedOrError(event))
                            .toList();
            if (failures.isEmpty()) {
                out.append(
                        "<p class=\"muted\">Session status is failed but no failed timeline event was recorded.</p>");
            } else {
                for (TraceEvent event : failures) {
                    out.append("<p>")
                            .append(typeBadge(event.type()))
                            .append(" <strong>")
                            .append(escape(event.name()))
                            .append("</strong> ")
                            .append(escape(preview(event.message(), options.maxMessageLength())))
                            .append("</p>");
                    appendFailureBlock(out, event.failure(), options);
                }
            }
            out.append("</article>");
        }
        out.append("</div></section>");
    }

    private void appendSuiteTable(StringBuilder out, List<UiTestLensSession> sessions) {
        out.append("<section><h2>Tests</h2><div class=\"table-wrap\"><table><thead><tr>")
                .append(
                        "<th>Test</th><th>Status</th><th>Duration</th><th>Events</th><th>Failures</th><th>Artifacts</th><th>Details</th>")
                .append("</tr></thead><tbody>");
        for (UiTestLensSession session : sessions) {
            String anchor = sessionAnchor(session);
            out.append("<tr><td><strong>")
                    .append(escape(session.metadata().name()))
                    .append("</strong><br><span class=\"muted mono\">")
                    .append(escape(session.id()))
                    .append("</span></td><td>")
                    .append(badge(suiteSessionStatus(session)))
                    .append("</td><td class=\"mono\">")
                    .append(
                            escape(
                                    duration(
                                            session.metadata().startedAt(),
                                            session.metadata().finishedAt())))
                    .append("</td><td>")
                    .append(session.events().size())
                    .append("</td><td>")
                    .append(failureCount(session))
                    .append("</td><td>")
                    .append(session.artifacts().size())
                    .append("</td><td><a href=\"#")
                    .append(escape(anchor))
                    .append("\">Open</a></td></tr>");
        }
        if (sessions.isEmpty()) {
            out.append(
                    "<tr><td colspan=\"7\" class=\"muted\">No Test Lens sessions recorded.</td></tr>");
        }
        out.append("</tbody></table></div></section>");
    }

    private void appendSuiteDetails(
            StringBuilder out,
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides) {
        out.append("<section><h2>Test details</h2>");
        if (sessions.isEmpty()) {
            out.append("<p class=\"muted\">No session details available.</p></section>");
            return;
        }
        for (UiTestLensSession session : sessions) {
            String eventScope = sessionAnchor(session) + "-";
            out.append("<article class=\"session-detail\" id=\"")
                    .append(escape(sessionAnchor(session)))
                    .append("\"><div class=\"event-title\"><h3>")
                    .append(escape(session.metadata().name()))
                    .append("</h3>")
                    .append(badge(suiteSessionStatus(session)))
                    .append("</div><div class=\"metadata-grid\">");
            metadata(out, "Session ID", session.id());
            metadata(out, "Started", shortInstant(session.metadata().startedAt()));
            metadata(out, "Finished", shortInstant(session.metadata().finishedAt()));
            metadata(
                    out,
                    "Duration",
                    duration(session.metadata().startedAt(), session.metadata().finishedAt()));
            metadata(out, "Events", String.valueOf(session.events().size()));
            metadata(out, "Artifacts", String.valueOf(session.artifacts().size()));
            out.append("</div>");
            if (!session.metadata().labels().isEmpty()) {
                out.append("<details class=\"details\"><summary>Session labels</summary>");
                appendMap(out, session.metadata().labels(), true);
                out.append("</details>");
            }
            appendFailureSummary(out, session.events(), options, eventScope);
            appendRetention(out, session);
            appendFlakiness(out, session);
            appendFailureBundle(out, session.events());
            appendTimeline(out, session.events(), options, eventScope);
            if (options.includeArtifacts()) {
                appendArtifacts(
                        out,
                        session.artifacts(),
                        options,
                        artifactBaseDirectory,
                        artifactPathOverrides);
            }
            out.append("</article>");
        }
        out.append("</section>");
    }

    private void appendHeader(
            StringBuilder out, UiTestLensSession session, TraceHtmlExportOptions options) {
        TraceMetadata metadata = session.metadata();
        out.append("<header class=\"hero\"><p class=\"eyebrow\">Test Lens trace</p><h1>")
                .append(escape(options.title()))
                .append("</h1><div class=\"metadata-grid\">");
        metadata(out, "Session", metadata.name());
        metadata(out, "Session ID", metadata.sessionId());
        metadataHtml(out, "Status", badge(metadata.status()));
        metadata(out, "Started", shortInstant(metadata.startedAt()));
        metadata(out, "Finished", shortInstant(metadata.finishedAt()));
        metadata(out, "Duration", duration(metadata.startedAt(), metadata.finishedAt()));
        metadata(out, "Generated", shortInstant(Instant.now()));
        metadata(out, "Environment", metadata.environment());
        out.append("</div>");
        if (!metadata.labels().isEmpty()) {
            out.append("<h2>Labels</h2>");
            appendMap(out, metadata.labels(), false);
        }
        out.append("</header>");
    }

    private void appendSummary(
            StringBuilder out, UiTestLensSession session, TraceHtmlExportOptions options) {
        List<TraceEvent> events = session.events();
        long failed = events.stream().filter(this::isFailedOrError).count();
        long warnings =
                events.stream().filter(event -> event.status() == TraceStatus.WARNING).count();
        long passed = events.stream().filter(event -> event.status() == TraceStatus.PASSED).count();
        long info = events.stream().filter(event -> event.status() == TraceStatus.INFO).count();
        long skipped =
                events.stream().filter(event -> event.status() == TraceStatus.SKIPPED).count();
        long stepPassed = count(events, TraceEventType.STEP_PASSED, TraceStatus.PASSED);
        long stepFailed =
                count(events, TraceEventType.STEP_FAILED, TraceStatus.FAILED)
                        + count(events, TraceEventType.STEP_FAILED, TraceStatus.ERROR);
        long assertionPassed = count(events, TraceEventType.ASSERTION_PASSED, TraceStatus.PASSED);
        long assertionFailed =
                count(events, TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED)
                        + count(events, TraceEventType.ASSERTION_FAILED, TraceStatus.ERROR);
        long locatorFailures =
                events.stream()
                        .filter(
                                event ->
                                        (event.type() == TraceEventType.LOCATOR_RESOLVE
                                                        || event.type()
                                                                == TraceEventType.LOCATOR_ACTION
                                                        || event.type()
                                                                == TraceEventType.ACTION_FAILED)
                                                && isFailedOrError(event))
                        .count();
        long networkFailures =
                events.stream()
                        .filter(
                                event ->
                                        (event.type() == TraceEventType.NETWORK_EVENT
                                                        || event.type()
                                                                == TraceEventType.NETWORK_WAIT)
                                                && isFailedOrError(event))
                        .count();
        long screenshots =
                session.artifacts().stream()
                        .filter(artifact -> artifact.type() == TraceArtifactType.SCREENSHOT)
                        .count();
        long videos =
                session.artifacts().stream()
                        .filter(artifact -> artifact.type() == TraceArtifactType.VIDEO)
                        .count();
        out.append("<section><h2>Summary</h2><div class=\"cards\">");
        card(out, "Total events", String.valueOf(events.size()));
        card(out, "PASS", String.valueOf(passed));
        card(out, "Failed/Error events", String.valueOf(failed));
        card(out, "WARN", String.valueOf(warnings));
        card(out, "INFO", String.valueOf(info));
        card(out, "SKIPPED", String.valueOf(skipped));
        card(out, "Steps passed/failed", stepPassed + " / " + stepFailed);
        card(out, "Assertions passed/failed", assertionPassed + " / " + assertionFailed);
        card(out, "Locator/action failures", String.valueOf(locatorFailures));
        card(out, "Network failures/waits", String.valueOf(networkFailures));
        card(out, "Artifacts", String.valueOf(session.artifacts().size()));
        card(out, "Screenshots", String.valueOf(screenshots));
        card(out, "Videos", String.valueOf(videos));
        if (options.includeDurationSummary()) {
            card(out, "Total event duration", duration(totalDuration(events)));
            card(out, "Slowest event", slowestEvent(events));
        }
        out.append("</div></section>");
    }

    private void appendRetention(StringBuilder out, UiTestLensSession session) {
        Map<String, String> labels = session.metadata().labels();
        if (!labels.containsKey("testlens.retention.snapshotClosedAt")) return;
        boolean complete =
                Boolean.parseBoolean(labels.getOrDefault("testlens.retention.complete", "true"));
        out.append(
                        "<section aria-label=\"Trace completeness\"><h2>Trace completeness</h2><p class=\"")
                .append(complete ? "ok-line" : "flaky-warning")
                .append("\">");
        if (complete) {
            out.append("Trace complete as of ")
                    .append(escape(labels.get("testlens.retention.snapshotClosedAt")));
        } else {
            out.append("Partial trace &mdash; ")
                    .append(escape(labels.getOrDefault("testlens.retention.evictedEvents", "0")))
                    .append(" events evicted; issues: ")
                    .append(escape(labels.getOrDefault("testlens.retention.issues", "unknown")));
        }
        out.append("</p></section>");
    }

    private void appendEventTypeSummary(StringBuilder out, List<TraceEvent> events) {
        Map<EventCategory, List<TraceEvent>> grouped = groupedEvents(events);
        out.append(
                        "<section><h2>Event type summary</h2><div class=\"table-wrap\"><table><thead><tr>")
                .append(
                        "<th>Category</th><th>Total</th><th>Passed</th><th>Failed/Error</th><th>Warnings</th>")
                .append("</tr></thead><tbody>");
        for (EventCategory category : EventCategory.values()) {
            List<TraceEvent> categoryEvents = grouped.getOrDefault(category, List.of());
            if (categoryEvents.isEmpty()) {
                continue;
            }
            out.append("<tr><td>")
                    .append(categoryBadge(category))
                    .append("</td>")
                    .append("<td>")
                    .append(categoryEvents.size())
                    .append("</td>")
                    .append("<td>")
                    .append(
                            categoryEvents.stream()
                                    .filter(event -> event.status() == TraceStatus.PASSED)
                                    .count())
                    .append("</td>")
                    .append("<td>")
                    .append(categoryEvents.stream().filter(this::isFailedOrError).count())
                    .append("</td>")
                    .append("<td>")
                    .append(
                            categoryEvents.stream()
                                    .filter(event -> event.status() == TraceStatus.WARNING)
                                    .count())
                    .append("</td></tr>");
        }
        out.append("</tbody></table></div></section>");
    }

    private void appendFlakiness(StringBuilder out, UiTestLensSession session) {
        RetrySummary summary = session.retrySummary();
        String cssClass =
                summary.policyTriggered()
                        ? "flaky-failure"
                        : summary.flakyCandidate() && summary.policy() == RetryOutcomePolicy.WARN
                                ? "flaky-warning"
                                : "flaky-info";
        out.append("<section><h2>Flakiness</h2><div class=\"").append(cssClass).append("\">");
        if (!summary.flakyCandidate()) {
            out.append("<p>No recovery retries were recorded.</p>");
        } else if (summary.policyTriggered()) {
            out.append(
                    "<p><strong>Retry policy failed this otherwise successful session.</strong></p>");
        } else if (summary.policy() == RetryOutcomePolicy.WARN) {
            out.append("<p><strong>Warning: this session is a flaky candidate.</strong></p>");
        } else {
            out.append("<p>This session is a flaky candidate and remains report-only.</p>");
        }
        out.append("<div class=\"cards\">");
        card(out, "Recovery retries", String.valueOf(summary.totalRetries()));
        card(out, "Time lost", duration(summary.timeLost()));
        card(out, "Policy", summary.policy().name());
        card(out, "Policy triggered", String.valueOf(summary.policyTriggered()));
        out.append("</div>");
        appendRetryGroup(out, "By action", summary.byAction());
        appendRetryGroup(out, "By locator", summary.byLocator());
        appendRetryGroup(out, "By exception", summary.byException());
        out.append("</div></section>");
    }

    private void appendRetryGroup(StringBuilder out, String title, Map<String, Long> values) {
        out.append("<h3>").append(escape(title)).append("</h3>");
        if (values.isEmpty()) {
            out.append("<p class=\"muted\">No entries.</p>");
            return;
        }
        out.append(
                "<div class=\"table-wrap\"><table><thead><tr><th>Value</th><th>Retries</th></tr></thead><tbody>");
        for (Map.Entry<String, Long> entry : new TreeMap<>(values).entrySet()) {
            out.append("<tr><td class=\"mono\">")
                    .append(escape(entry.getKey()))
                    .append("</td><td>")
                    .append(entry.getValue())
                    .append("</td></tr>");
        }
        out.append("</tbody></table></div>");
    }

    private void appendFailureBundle(StringBuilder out, List<TraceEvent> events) {
        List<TraceEvent> captures =
                events.stream()
                        .filter(event -> event.type() == TraceEventType.FAILURE_BUNDLE)
                        .toList();
        if (captures.isEmpty()) return;
        String archive = captures.get(0).attributes().getOrDefault("archive", "failure-bundle.zip");
        out.append("<section><h2>Failure bundle</h2><p>");
        if (safeArtifactLink(archive)) {
            out.append("<a class=\"mono\" href=\"")
                    .append(escape(archive))
                    .append("\">Download failure-bundle.zip</a>");
        } else {
            out.append("<span class=\"mono\">").append(escape(archive)).append("</span>");
        }
        out.append("</p><div class=\"table-wrap\"><table><thead><tr>")
                .append(
                        "<th>Component</th><th>Status</th><th>Size</th><th>Path</th><th>Message</th>")
                .append("</tr></thead><tbody>");
        captures.stream()
                .sorted(
                        Comparator.comparing(
                                event -> event.attributes().getOrDefault("component", "")))
                .forEach(
                        event ->
                                out.append("<tr><td>")
                                        .append(
                                                escape(
                                                        event.attributes()
                                                                .getOrDefault("component", "")))
                                        .append("</td><td>")
                                        .append(
                                                escape(
                                                        event.attributes()
                                                                .getOrDefault(
                                                                        "componentStatus", "")))
                                        .append("</td><td>")
                                        .append(
                                                escape(
                                                        event.attributes()
                                                                .getOrDefault("sizeBytes", "")))
                                        .append("</td><td class=\"mono\">")
                                        .append(escape(event.attributes().getOrDefault("path", "")))
                                        .append("</td><td>")
                                        .append(escape(event.message()))
                                        .append("</td></tr>"));
        out.append("</tbody></table></div></section>");
    }

    private void appendTimeline(
            StringBuilder out,
            List<TraceEvent> events,
            TraceHtmlExportOptions options,
            String eventScope) {
        out.append("<section><h2>Timeline</h2>");
        if (options.groupTimelineByCategory()) {
            Map<EventCategory, List<TraceEvent>> grouped =
                    groupedEvents(filteredTimelineEvents(events, options));
            for (EventCategory category : EventCategory.values()) {
                List<TraceEvent> categoryEvents = grouped.getOrDefault(category, List.of());
                if (categoryEvents.isEmpty()) {
                    continue;
                }
                out.append("<h3>").append(escape(category.label)).append("</h3>");
                appendTimelineTable(out, categoryEvents, options, eventScope);
            }
        } else {
            appendTimelineTable(out, filteredTimelineEvents(events, options), options, eventScope);
        }
        out.append("</section>");
    }

    private List<TraceEvent> filteredTimelineEvents(
            List<TraceEvent> events, TraceHtmlExportOptions options) {
        return events.stream()
                .filter(
                        event ->
                                !(options.collapsePassedEvents()
                                        && event.status() == TraceStatus.PASSED))
                .toList();
    }

    private void appendTimelineTable(
            StringBuilder out,
            List<TraceEvent> events,
            TraceHtmlExportOptions options,
            String eventScope) {
        boolean showAttributes = options.includeAttributes() && !options.compactTimeline();
        int messageLimit =
                options.compactTimeline()
                        ? Math.min(options.maxMessageLength(), 160)
                        : options.maxMessageLength();
        Instant firstTimestamp =
                events.stream()
                        .map(TraceEvent::timestamp)
                        .filter(timestamp -> timestamp != null)
                        .min(Instant::compareTo)
                        .orElse(null);
        String timelineId =
                "timeline-" + eventScope + (events.isEmpty() ? "empty" : events.get(0).id());
        out.append("<div class=\"table-wrap timeline-wrap\" id=\"")
                .append(escape(timelineId))
                .append("\"><table class=\"timeline\"><thead><tr>")
                .append("<th class=\"col-time\">Time</th><th class=\"col-offset\">Offset</th>")
                .append("<th class=\"col-category\">Category</th><th class=\"col-type\">Type</th>")
                .append("<th class=\"col-status\">Status</th><th class=\"col-name\">Name</th>")
                .append(
                        "<th class=\"col-message\">Message</th><th class=\"col-duration\">Duration</th>")
                .append("<th class=\"col-parent\">Parent</th>");
        if (showAttributes) {
            out.append("<th class=\"col-details\">Details</th>");
        }
        out.append("</tr></thead><tbody>");
        for (TraceEvent event : events) {
            String eventAnchor = eventScope + "event-" + event.id();
            String detailsId = eventAnchor + "-attributes";
            Map<String, String> visibleAttributes = visibleAttributes(event.attributes());
            boolean hasLocator =
                    event.attributes().keySet().stream()
                            .anyMatch(
                                    key ->
                                            key.startsWith(SELECTOR_PREFIX)
                                                    || key.startsWith(DIRECT_SELECTOR_PREFIX));
            boolean hasAttributes = showAttributes && (!visibleAttributes.isEmpty() || hasLocator);
            out.append("<tr class=\"timeline-event-row\" id=\"")
                    .append(escape(eventAnchor))
                    .append("\" data-event-id=\"")
                    .append(escape(event.id()))
                    .append("\"><td class=\"mono col-time\">")
                    .append(escape(shortInstant(event.timestamp())))
                    .append("</td>")
                    .append("<td class=\"mono col-offset\">")
                    .append(escape(offset(firstTimestamp, event.timestamp())))
                    .append("</td>")
                    .append("<td class=\"col-category\">")
                    .append(categoryBadge(categoryFor(event)))
                    .append("</td>")
                    .append("<td class=\"col-type\">")
                    .append(typeBadge(event.type()))
                    .append("</td>")
                    .append("<td class=\"col-status\">")
                    .append(badge(event.status()))
                    .append("</td>")
                    .append("<td class=\"col-name\"><strong>")
                    .append(escape(event.name()))
                    .append("</strong></td>")
                    .append("<td class=\"col-message\">")
                    .append(escape(preview(event.message(), messageLimit)))
                    .append("</td>")
                    .append("<td class=\"mono col-duration\">")
                    .append(escape(duration(event.duration())))
                    .append("</td>")
                    .append("<td class=\"muted mono col-parent\">")
                    .append(escape(event.parentId()))
                    .append("</td>");
            if (showAttributes) {
                out.append("<td class=\"col-details\">");
                if (hasAttributes) {
                    out.append(
                                    "<button class=\"details-toggle\" type=\"button\" aria-expanded=\"false\" aria-controls=\"")
                            .append(escape(detailsId))
                            .append("\">Show attributes</button>");
                } else {
                    out.append("<span class=\"muted\">-</span>");
                }
                out.append("</td>");
            }
            out.append("</tr>");
            if (hasAttributes) {
                out.append("<tr class=\"event-details-row\" id=\"")
                        .append(escape(detailsId))
                        .append("\"><td colspan=\"10\"><div class=\"event-details-panel\">")
                        .append(
                                "<details class=\"details event-attributes\"><summary>Attributes for ")
                        .append(escape(event.name()))
                        .append("</summary>");
                if (hasLocator) appendLocatorObservation(out, event.attributes());
                if (!visibleAttributes.isEmpty()) appendMap(out, visibleAttributes, true);
                out.append("</details></div></td></tr>");
            }
        }
        if (events.isEmpty()) {
            int colspan = showAttributes ? 10 : 9;
            out.append("<tr><td colspan=\"")
                    .append(colspan)
                    .append("\" class=\"muted\">No timeline events recorded.</td></tr>");
        }
        out.append("</tbody></table></div>");
    }

    private Map<String, String> visibleAttributes(Map<String, String> attributes) {
        Map<String, String> visible = new java.util.LinkedHashMap<>();
        if (attributes != null)
            attributes.forEach(
                    (key, value) -> {
                        if (key == null
                                || (!key.startsWith(SELECTOR_PREFIX)
                                        && !key.startsWith(DIRECT_SELECTOR_PREFIX))) {
                            visible.put(key, value);
                        }
                    });
        return visible;
    }

    private void appendLocatorObservation(StringBuilder out, Map<String, String> attributes) {
        String strategy = attributes.getOrDefault(SELECTOR_PREFIX + "locator.strategy", "unknown");
        String value = attributes.get(SELECTOR_PREFIX + "locator.value");
        String display = attributes.getOrDefault(SELECTOR_PREFIX + "locator.display", "locator");
        String outcome = attributes.getOrDefault(SELECTOR_PREFIX + "outcome", "UNKNOWN");
        String context = attributes.getOrDefault(SELECTOR_PREFIX + "context.knowledge", "UNKNOWN");
        String count = attributes.get(SELECTOR_PREFIX + "matchCount.value");
        out.append(
                        "<div class=\"locator-observation\"><strong>Locator observation</strong><p class=\"mono\">")
                .append(escape(strategy))
                .append(": ")
                .append(escape(value == null || value.isBlank() ? display : value))
                .append("</p><p class=\"muted\">Outcome: ")
                .append(escape(outcome))
                .append("; context: ")
                .append(escape(context));
        if (count != null && !count.isBlank()) out.append("; matches: ").append(escape(count));
        out.append("</p></div>");
    }

    private void appendSteps(
            StringBuilder out, List<TraceEvent> events, TraceHtmlExportOptions options) {
        out.append("<section><h2>Steps</h2><div class=\"event-list\">");
        int written = 0;
        for (TraceEvent event : events) {
            if (!isStepEvent(event)) {
                continue;
            }
            written++;
            out.append("<article class=\"event-card\"><div class=\"event-title\"><strong>")
                    .append(escape(event.name()))
                    .append("</strong>")
                    .append(badge(event.status()))
                    .append("</div><p>")
                    .append(escape(preview(event.message(), options.maxMessageLength())))
                    .append("</p><p class=\"muted mono\">")
                    .append(escape(event.type().name()))
                    .append(" / ")
                    .append(escape(duration(event.duration())))
                    .append("</p>");
            appendFailureBlock(out, event.failure(), options);
            out.append("</article>");
        }
        if (written == 0) {
            out.append("<p class=\"muted\">No step events recorded.</p>");
        }
        out.append("</div></section>");
    }

    private void appendFailureSummary(
            StringBuilder out, List<TraceEvent> events, TraceHtmlExportOptions options) {
        appendFailureSummary(out, events, options, "");
    }

    private void appendFailureSummary(
            StringBuilder out,
            List<TraceEvent> events,
            TraceHtmlExportOptions options,
            String eventScope) {
        List<TraceEvent> failures =
                events.stream()
                        .filter(event -> event.failure() != null || isFailedOrError(event))
                        .toList();
        out.append("<section><h2>Failure summary</h2>");
        if (failures.isEmpty()) {
            out.append("<p class=\"ok-line\">No failures recorded.</p></section>");
            return;
        }
        out.append("<div class=\"event-list\">");
        for (TraceEvent event : failures) {
            out.append("<article class=\"event-card failure\"><div class=\"event-title\"><strong>")
                    .append(typeBadge(event.type()))
                    .append(" ")
                    .append(escape(event.name()))
                    .append("</strong>")
                    .append(badge(event.status()))
                    .append("</div><p>")
                    .append(escape(preview(event.message(), options.maxMessageLength())))
                    .append("</p><p><a href=\"#")
                    .append(escape(eventScope))
                    .append("event-")
                    .append(escape(event.id()))
                    .append("\">Open timeline event</a></p>");
            appendFailureBlock(out, event.failure(), options);
            out.append("</article>");
        }
        out.append("</div></section>");
    }

    private void appendArtifacts(
            StringBuilder out,
            List<TraceArtifact> artifacts,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides) {
        out.append("<section><h2>Artifacts</h2>");
        if (artifacts.isEmpty()) {
            out.append("<p class=\"muted\">No artifacts attached.</p></section>");
            return;
        }
        if (options.includeArtifactPreview()) {
            out.append("<div class=\"artifact-grid\">");
            for (TraceArtifact artifact : artifacts) {
                out.append("<article class=\"artifact-card\"><div class=\"event-title\"><strong>")
                        .append(escape(artifact.name()))
                        .append("</strong>")
                        .append(artifactBadge(artifact.type()))
                        .append("</div><p class=\"muted\">")
                        .append(escape(artifact.mediaType()))
                        .append("</p>");
                appendArtifactFileLink(
                        out, "Path", artifact.path(), artifactBaseDirectory, artifactPathOverrides);
                appendArtifactLink(out, "URL", artifact.url());
                appendDetailsMap(out, "Metadata", artifact.metadata());
                out.append("</article>");
            }
            out.append("</div>");
        } else {
            out.append("<div class=\"table-wrap\"><table><thead><tr>")
                    .append(
                            "<th>Name</th><th>Type</th><th>Path</th><th>URL</th><th>Media type</th><th>Created</th><th>Metadata</th>")
                    .append("</tr></thead><tbody>");
            for (TraceArtifact artifact : artifacts) {
                out.append("<tr><td>")
                        .append(escape(artifact.name()))
                        .append("</td>")
                        .append("<td>")
                        .append(artifactBadge(artifact.type()))
                        .append("</td>")
                        .append("<td>")
                        .append(
                                fileLinkOrText(
                                        artifact.path(),
                                        artifactBaseDirectory,
                                        artifactPathOverrides))
                        .append("</td>")
                        .append("<td>")
                        .append(linkOrText(artifact.url()))
                        .append("</td>")
                        .append("<td>")
                        .append(escape(artifact.mediaType()))
                        .append("</td>")
                        .append("<td>")
                        .append(escape(shortInstant(artifact.createdAt())))
                        .append("</td><td>");
                appendDetailsMap(out, "Metadata", artifact.metadata());
                out.append("</td></tr>");
            }
            out.append("</tbody></table></div>");
        }
        out.append("</section>");
    }

    private void appendArtifactFileLink(
            StringBuilder out,
            String label,
            String value,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides) {
        if (value == null || value.isBlank()) {
            return;
        }
        out.append("<p><span class=\"muted\">")
                .append(escape(label))
                .append(":</span> ")
                .append(fileLinkOrText(value, artifactBaseDirectory, artifactPathOverrides))
                .append("</p>");
    }

    private void appendArtifactLink(StringBuilder out, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        out.append("<p><span class=\"muted\">")
                .append(escape(label))
                .append(":</span> ")
                .append(linkOrText(value))
                .append("</p>");
    }

    private void appendRawJson(
            StringBuilder out, UiTestLensSession session, TraceHtmlExportOptions options) {
        out.append("<section><details><summary>Raw JSON</summary><pre>")
                .append(
                        escape(
                                new TraceJsonExporter()
                                        .export(session, options.includeStackTraces())))
                .append("</pre></details></section>");
    }

    private void appendFailureBlock(
            StringBuilder out, TraceFailure failure, TraceHtmlExportOptions options) {
        if (failure == null) {
            return;
        }
        out.append("<div class=\"failure-box\"><p><strong>Failure:</strong> ")
                .append(escape(failure.message()))
                .append("</p><p><strong>Exception:</strong> <span class=\"mono\">")
                .append(escape(failure.exceptionType()))
                .append("</span></p>");
        appendDetailsMap(out, "Failure details", failure.details());
        if (options.includeStackTraces() && !failure.stackTrace().isBlank()) {
            out.append("<details><summary>Stack trace</summary><pre>")
                    .append(escape(failure.stackTrace()))
                    .append("</pre></details>");
        }
        out.append("</div>");
    }

    private void appendMap(StringBuilder out, Map<String, String> map, boolean compact) {
        if (map == null || map.isEmpty()) {
            out.append("<span class=\"muted\">-</span>");
            return;
        }
        out.append("<dl class=\"kv").append(compact ? " compact" : "").append("\">");
        for (Map.Entry<String, String> entry : new TreeMap<>(map).entrySet()) {
            out.append("<dt>")
                    .append(escape(entry.getKey()))
                    .append("</dt><dd>")
                    .append(escape(entry.getValue()))
                    .append("</dd>");
        }
        out.append("</dl>");
    }

    private void appendDetailsMap(StringBuilder out, String summary, Map<String, String> map) {
        if (map == null || map.isEmpty()) {
            out.append("<span class=\"muted\">-</span>");
            return;
        }
        out.append("<details class=\"details\"><summary>")
                .append(escape(summary))
                .append("</summary>");
        appendMap(out, map, true);
        out.append("</details>");
    }

    private void appendReportBehavior(StringBuilder out) {
        out.append(
                """
                <script>
                (() => {
                  const root = document.documentElement;
                  root.classList.add('report-enhanced');

                  const updateDetailsButton = (button, expanded) => {
                    button.setAttribute('aria-expanded', String(expanded));
                    button.textContent = expanded ? 'Hide attributes' : 'Show attributes';
                  };
                  document.querySelectorAll('.details-toggle').forEach(button => {
                    const row = document.getElementById(button.getAttribute('aria-controls'));
                    const details = row?.querySelector('.event-attributes');
                    if (!row || !details) return;
                    row.classList.add('is-collapsed');
                    details.open = false;
                    updateDetailsButton(button, false);
                    button.addEventListener('click', () => {
                      const expanded = button.getAttribute('aria-expanded') !== 'true';
                      row.classList.toggle('is-collapsed', !expanded);
                      details.open = expanded;
                      updateDetailsButton(button, expanded);
                      requestAnimationFrame(refreshScrollProxy);
                    });
                    details.addEventListener('toggle', () => {
                      row.classList.toggle('is-collapsed', !details.open);
                      updateDetailsButton(button, details.open);
                      requestAnimationFrame(refreshScrollProxy);
                    });
                  });

                  const proxy = document.createElement('div');
                  proxy.className = 'timeline-scroll-proxy';
                  proxy.setAttribute('role', 'scrollbar');
                  proxy.setAttribute('aria-label', 'Horizontal timeline scroll');
                  proxy.setAttribute('aria-orientation', 'horizontal');
                  proxy.tabIndex = 0;
                  const proxyContent = document.createElement('div');
                  proxyContent.className = 'timeline-scroll-proxy-content';
                  proxy.append(proxyContent);
                  document.body.append(proxy);

                  const timelines = Array.from(document.querySelectorAll('.timeline-wrap'));
                  let activeTimeline = null;
                  let synchronizing = false;

                  const maximumScroll = element => Math.max(0, element.scrollWidth - element.clientWidth);
                  const scrollRatio = element => {
                    const maximum = maximumScroll(element);
                    return maximum === 0 ? 0 : element.scrollLeft / maximum;
                  };

                  const visibleHeight = rect => Math.max(0,
                    Math.min(innerHeight, rect.bottom) - Math.max(0, rect.top));
                  const chooseTimeline = () => timelines
                    .filter(timeline => timeline.scrollWidth > timeline.clientWidth + 1)
                    .map(timeline => ({timeline, rect: timeline.getBoundingClientRect()}))
                    .filter(entry => entry.rect.bottom > 0 && entry.rect.top < innerHeight)
                    .sort((left, right) => {
                      const height = visibleHeight(right.rect) - visibleHeight(left.rect);
                      if (height !== 0) return height;
                      return Math.abs(left.rect.top) - Math.abs(right.rect.top);
                    })[0];

                  function refreshScrollProxy() {
                    timelines.forEach(timeline => timeline.style.setProperty(
                      '--timeline-visible-width', `${timeline.clientWidth}px`));
                    const selected = chooseTimeline();
                    activeTimeline = selected?.timeline || null;
                    if (!selected) {
                      proxy.hidden = true;
                      document.body.classList.remove('has-scroll-proxy');
                      return;
                    }
                    const left = Math.max(8, selected.rect.left);
                    const right = Math.min(innerWidth - 8, selected.rect.right);
                    proxy.style.left = `${left}px`;
                    proxy.style.width = `${Math.max(0, right - left)}px`;
                    proxyContent.style.width = `${activeTimeline.scrollWidth}px`;
                    synchronizing = true;
                    proxy.scrollLeft = scrollRatio(activeTimeline) * maximumScroll(proxy);
                    synchronizing = false;
                    proxy.setAttribute('aria-valuemin', '0');
                    proxy.setAttribute('aria-valuemax', String(
                      Math.max(0, activeTimeline.scrollWidth - activeTimeline.clientWidth)));
                    proxy.setAttribute('aria-valuenow', String(Math.round(activeTimeline.scrollLeft)));
                    proxy.setAttribute('aria-controls', activeTimeline.id);
                    proxy.dataset.activeTimeline = activeTimeline.id;
                    proxy.hidden = false;
                    document.body.classList.add('has-scroll-proxy');
                  }

                  proxy.addEventListener('scroll', () => {
                    if (!activeTimeline || synchronizing) return;
                    synchronizing = true;
                    activeTimeline.scrollLeft = scrollRatio(proxy) * maximumScroll(activeTimeline);
                    proxy.setAttribute('aria-valuenow', String(Math.round(proxy.scrollLeft)));
                    synchronizing = false;
                  }, {passive: true});
                  timelines.forEach(timeline => timeline.addEventListener('scroll', () => {
                    if (timeline !== activeTimeline || synchronizing) return;
                    synchronizing = true;
                    proxy.scrollLeft = scrollRatio(timeline) * maximumScroll(proxy);
                    proxy.setAttribute('aria-valuenow', String(Math.round(timeline.scrollLeft)));
                    synchronizing = false;
                  }, {passive: true}));
                  addEventListener('scroll', refreshScrollProxy, {passive: true});
                  addEventListener('resize', refreshScrollProxy, {passive: true});
                  if ('ResizeObserver' in window) {
                    const observer = new ResizeObserver(refreshScrollProxy);
                    timelines.forEach(timeline => {
                      observer.observe(timeline);
                      const table = timeline.querySelector('table');
                      if (table) observer.observe(table);
                    });
                  }
                  addEventListener('hashchange', () => {
                    const target = document.getElementById(location.hash.slice(1));
                    if (target?.classList.contains('event-details-row')) {
                      target.previousElementSibling?.querySelector('.details-toggle')?.click();
                    }
                  });
                  refreshScrollProxy();
                })();
                </script>
                """);
    }

    private void metadata(StringBuilder out, String label, String value) {
        out.append("<div class=\"meta\"><span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(escape(value == null || value.isBlank() ? "-" : value))
                .append("</strong></div>");
    }

    private void metadataHtml(StringBuilder out, String label, String html) {
        out.append("<div class=\"meta\"><span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(html == null || html.isBlank() ? "-" : html)
                .append("</strong></div>");
    }

    private void card(StringBuilder out, String label, String value) {
        out.append("<div class=\"card\"><span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(escape(value))
                .append("</strong></div>");
    }

    private String badge(TraceStatus status) {
        TraceStatus effectiveStatus = status == null ? TraceStatus.INFO : status;
        return "<span class=\"badge status "
                + cssClass(effectiveStatus)
                + "\">"
                + escape(statusLabel(effectiveStatus))
                + "</span>";
    }

    private String typeBadge(TraceEventType type) {
        TraceEventType effectiveType = type == null ? TraceEventType.CUSTOM : type;
        return "<span class=\"badge type\">" + escape(effectiveType.name()) + "</span>";
    }

    private String categoryBadge(EventCategory category) {
        EventCategory effectiveCategory = category == null ? EventCategory.OTHER : category;
        return "<span class=\"badge category category-"
                + effectiveCategory.name().toLowerCase(java.util.Locale.ROOT)
                + "\">"
                + escape(effectiveCategory.label)
                + "</span>";
    }

    private String artifactBadge(TraceArtifactType type) {
        TraceArtifactType effectiveType = type == null ? TraceArtifactType.CUSTOM_FILE : type;
        return "<span class=\"badge artifact artifact-"
                + effectiveType.name().toLowerCase(java.util.Locale.ROOT)
                + "\">"
                + escape(effectiveType.name())
                + "</span>";
    }

    private static boolean safeArtifactLink(String value) {
        // Browsers strip ASCII whitespace/control characters when parsing URL schemes.
        String normalized = value.replaceAll("[\\x00-\\x20]", "").replace('\\', '/');
        int colon = normalized.indexOf(':');
        int slash = normalized.indexOf('/');
        if (colon < 0 || slash >= 0 && slash < colon) return true;
        String scheme = normalized.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
        return scheme.equals("http")
                || scheme.equals("https")
                || scheme.equals("file")
                || scheme.length() == 1
                        && Character.isLetter(scheme.charAt(0))
                        && colon + 1 < normalized.length()
                        && normalized.charAt(colon + 1) == '/';
    }

    private String linkOrText(String value) {
        if (value == null || value.isBlank()) {
            return "<span class=\"muted\">-</span>";
        }
        String escaped = escape(value);
        if (!safeArtifactLink(value)) return "<span class=\"mono\">" + escaped + "</span>";
        return "<a class=\"mono\" href=\"" + escaped + "\">" + escaped + "</a>";
    }

    private String fileLinkOrText(String value, Path artifactBaseDirectory) {
        return fileLinkOrText(value, artifactBaseDirectory, Map.of());
    }

    private String fileLinkOrText(
            String value, Path artifactBaseDirectory, Map<String, String> artifactPathOverrides) {
        if (value == null || value.isBlank()) {
            return "<span class=\"muted\">-</span>";
        }

        Path artifactPath;
        try {
            artifactPath = Path.of(value);
        } catch (RuntimeException e) {
            return linkOrText(value);
        }

        String override =
                artifactPathOverrides == null ? "" : artifactPathOverrides.getOrDefault(value, "");
        Path absolutePath =
                artifactPath.isAbsolute()
                        ? artifactPath.normalize()
                        : Path.of("").toAbsolutePath().resolve(artifactPath).normalize();
        boolean exists = Files.exists(absolutePath);
        String href = override == null || override.isBlank() ? value : override;
        if ((override == null || override.isBlank()) && artifactBaseDirectory != null) {
            try {
                href =
                        artifactBaseDirectory
                                .toAbsolutePath()
                                .normalize()
                                .relativize(absolutePath)
                                .toString();
            } catch (IllegalArgumentException ignored) {
                href = value;
            }
        }
        href = href.replace('\\', '/');
        if (!safeArtifactLink(href)) return "<span class=\"mono\">" + escape(value) + "</span>";
        String escapedHref = escape(href);
        String escapedLabel = escape(override == null || override.isBlank() ? value : href);
        String link = "<a class=\"mono\" href=\"" + escapedHref + "\">" + escapedLabel + "</a>";
        if (!exists) {
            return link + " <span class=\"artifact-warning\">missing file</span>";
        }
        if (isImagePath(value)) {
            return link
                    + "<img class=\"artifact-thumb\" src=\""
                    + escapedHref
                    + "\" alt=\""
                    + escapedLabel
                    + "\">";
        }
        return link;
    }

    private Map<EventCategory, List<TraceEvent>> groupedEvents(List<TraceEvent> events) {
        Map<EventCategory, List<TraceEvent>> grouped = new EnumMap<>(EventCategory.class);
        for (TraceEvent event : events == null ? List.<TraceEvent>of() : events) {
            grouped.computeIfAbsent(categoryFor(event), ignored -> new ArrayList<>()).add(event);
        }
        return grouped;
    }

    private EventCategory categoryFor(TraceEvent event) {
        if (event == null || event.type() == null) {
            return EventCategory.OTHER;
        }
        return switch (event.type()) {
            case SESSION_STARTED, SESSION_FINISHED -> EventCategory.SESSION;
            case STEP_STARTED, STEP_PASSED, STEP_FAILED -> EventCategory.STEPS;
            case LOCATOR_RESOLVE, LOCATOR_ACTION -> EventCategory.LOCATORS;
            case ACTION_STARTED, ACTION_PASSED, ACTION_FAILED -> EventCategory.ACTIONS;
            case ACTIONABILITY_CHECK -> EventCategory.ACTIONABILITY;
            case ASSERTION_STARTED, ASSERTION_PASSED, ASSERTION_FAILED -> EventCategory.ASSERTIONS;
            case BUSINESS_ASSERTION_STARTED, BUSINESS_ASSERTION_PASSED, BUSINESS_ASSERTION_FAILED ->
                    EventCategory.BUSINESS;
            case OVERLAY_DETECTED, OVERLAY_HANDLED -> EventCategory.OVERLAYS;
            case SCREENSHOT, VIDEO, ARTIFACT_ATTACHED, FAILURE_BUNDLE -> EventCategory.EVIDENCE;
            case NETWORK_EVENT, NETWORK_WAIT -> EventCategory.NETWORK;
            case RETRY, RETRY_SUMMARY -> EventCategory.FLAKINESS;
            case CUSTOM -> EventCategory.OTHER;
        };
    }

    private boolean isStepEvent(TraceEvent event) {
        return event.type() == TraceEventType.STEP_STARTED
                || event.type() == TraceEventType.STEP_PASSED
                || event.type() == TraceEventType.STEP_FAILED;
    }

    private boolean isFailedOrError(TraceEvent event) {
        return event.status() == TraceStatus.FAILED || event.status() == TraceStatus.ERROR;
    }

    private boolean isFailedOrErrorStatus(TraceStatus status) {
        return TraceReportSupport.isFailedOrErrorStatus(status);
    }

    private TraceStatus suiteStatus(List<UiTestLensSession> sessions) {
        return TraceReportSupport.suiteStatus(sessions);
    }

    private TraceStatus suiteSessionStatus(UiTestLensSession session) {
        return TraceReportSupport.sessionStatus(session);
    }

    private boolean hasWarning(UiTestLensSession session) {
        return TraceReportSupport.hasWarning(session);
    }

    private long failureCount(UiTestLensSession session) {
        return TraceReportSupport.failureCount(session);
    }

    private Duration totalSessionDuration(List<UiTestLensSession> sessions) {
        return TraceReportSupport.totalSessionDuration(sessions);
    }

    private String sessionAnchor(UiTestLensSession session) {
        return TraceReportSupport.sessionAnchor(session);
    }

    private long count(List<TraceEvent> events, TraceEventType type, TraceStatus status) {
        return events.stream()
                .filter(event -> event.type() == type && event.status() == status)
                .count();
    }

    private Duration totalDuration(List<TraceEvent> events) {
        Duration total = Duration.ZERO;
        for (TraceEvent event : events) {
            if (event.duration() != null) {
                total = total.plus(event.duration());
            }
        }
        return total;
    }

    private String slowestEvent(List<TraceEvent> events) {
        return events.stream()
                .filter(event -> event.duration() != null)
                .max(Comparator.comparing(TraceEvent::duration))
                .map(event -> event.name() + " / " + duration(event.duration()))
                .orElse("-");
    }

    private String cssClass(TraceStatus status) {
        return switch (status) {
            case PASSED -> "passed";
            case FAILED, ERROR -> "failed";
            case WARNING -> "warning";
            case SKIPPED -> "skipped";
            case STARTED -> "started";
            case INFO -> "info";
        };
    }

    private String statusLabel(TraceStatus status) {
        return switch (status) {
            case PASSED -> "PASS";
            case FAILED, ERROR -> "FAIL";
            case WARNING -> "WARN";
            case SKIPPED -> "SKIPPED";
            case STARTED -> "STARTED";
            case INFO -> "INFO";
        };
    }

    private String duration(Instant startedAt, Instant finishedAt) {
        if (startedAt == null || finishedAt == null) {
            return "-";
        }
        return duration(Duration.between(startedAt, finishedAt));
    }

    private String duration(Duration duration) {
        if (duration == null) {
            return "-";
        }
        return Math.max(0, duration.toMillis()) + " ms";
    }

    private String offset(Instant firstTimestamp, Instant timestamp) {
        if (firstTimestamp == null || timestamp == null) {
            return "-";
        }
        return "+" + Math.max(0, Duration.between(firstTimestamp, timestamp).toMillis()) + " ms";
    }

    private boolean isImagePath(String value) {
        String lower = value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".gif")
                || lower.endsWith(".webp");
    }

    private String shortInstant(Instant instant) {
        if (instant == null) {
            return "";
        }
        String text = instant.toString();
        return text.endsWith("Z") ? text.replace("T", " ").replace("Z", " UTC") : text;
    }

    private String preview(String value, int maxLength) {
        String safe = value == null ? "" : value;
        int effectiveLimit = Math.max(0, maxLength);
        if (safe.length() <= effectiveLimit) {
            return safe;
        }
        return safe.substring(0, effectiveLimit) + "...";
    }

    private String escape(String value) {
        return TraceHtmlEscaper.escape(value);
    }

    private String css(HtmlReportTheme theme) {
        return themeVariables(theme == null ? HtmlReportTheme.AUTO : theme)
                + """
                *{box-sizing:border-box}html{min-width:0}body{margin:0;max-width:100%;overflow-x:hidden;background:var(--bg);color:var(--text);font:14px/1.5 system-ui,-apple-system,BlinkMacSystemFont,"Segoe UI",sans-serif}body:before{content:"";display:block;height:4px;background:linear-gradient(90deg,var(--success),var(--accent),var(--info),var(--warning),var(--danger))}
                body>.hero,body>section{width:calc(100% - 32px);margin:18px auto;padding:22px;background:var(--panel);border:1px solid var(--border);border-radius:8px;box-shadow:var(--shadow)}body>.hero{width:100%;margin-top:0;border-radius:0 0 8px 8px}.session-detail{min-width:0;margin:18px 0;padding:18px;border:1px solid var(--border);border-radius:8px;background:var(--panel-muted)}.session-detail>section{min-width:0;margin:16px 0;padding:16px;background:var(--panel);border:1px solid var(--border);border-radius:8px;box-shadow:none}
                .eyebrow{margin:0 0 4px;color:var(--accent);text-transform:uppercase;font-size:12px;letter-spacing:.08em}h1{margin:0 0 18px;font-size:28px;letter-spacing:0}h2{margin:0 0 14px;font-size:19px;letter-spacing:0}h3{margin:18px 0 10px;font-size:15px;color:var(--heading);letter-spacing:0}
                .metadata-grid,.cards{display:grid;grid-template-columns:repeat(auto-fit,minmax(170px,1fr));gap:12px}.meta,.card{min-width:0;padding:12px;border:1px solid var(--border);border-radius:8px;background:var(--panel-muted)}.meta span,.card span{display:block;color:var(--muted);font-size:12px}.meta strong,.card strong{display:block;margin-top:4px;overflow-wrap:anywhere}
                .badge{display:inline-flex;align-items:center;gap:4px;margin:0 4px 0 0;padding:2px 8px;border-radius:999px;font-size:12px;font-weight:800;white-space:nowrap;border:1px solid transparent}.status.passed{background:var(--success-bg);border-color:var(--success-border);color:var(--success-text)}.status.failed{background:var(--danger-bg);border-color:var(--danger-border);color:var(--danger-text)}.status.warning{background:var(--warning-bg);border-color:var(--warning-border);color:var(--warning-text)}.status.skipped,.status.info{background:var(--badge-bg);color:var(--badge-text)}.status.started{background:var(--info-bg);border-color:var(--info-border);color:var(--info-text)}.type{background:var(--type-bg);color:var(--type-text)}.category{background:var(--category-bg);color:var(--category-text)}.category-network{background:var(--network-bg);color:var(--network-text)}.category-evidence{background:var(--evidence-bg);color:var(--evidence-text)}.artifact{background:var(--artifact-bg);color:var(--artifact-text)}
                .table-wrap{max-width:100%;overflow:auto;border:1px solid var(--border);border-radius:8px;background:var(--panel-muted)}.timeline-wrap{max-height:min(70vh,720px);scrollbar-gutter:stable}table{width:100%;border-collapse:collapse}th,td{padding:9px;border-bottom:1px solid var(--border-soft);vertical-align:top;text-align:left}tr:hover>td{background:var(--row-hover)}th{position:sticky;top:0;background:var(--table-head);color:var(--table-head-text);font-size:12px;text-transform:uppercase;z-index:2}
                .timeline{width:max-content;min-width:100%}.timeline .col-time,.timeline .col-offset,.timeline .col-category,.timeline .col-type,.timeline .col-status,.timeline .col-duration,.timeline .col-details{white-space:nowrap}.timeline .col-name{min-width:180px;max-width:320px}.timeline .col-message{min-width:320px;max-width:42vw;overflow-wrap:anywhere}.timeline .col-parent{min-width:180px;max-width:300px;overflow-wrap:anywhere}.timeline .col-details{min-width:130px}.details-toggle{appearance:none;padding:5px 9px;border:1px solid var(--border);border-radius:6px;background:var(--panel);color:var(--link);font:inherit;font-weight:700;cursor:pointer}.report-enhanced .event-details-row.is-collapsed{display:none}.event-details-row>td{padding:0;background:var(--panel)}.event-details-panel{position:sticky;left:0;width:calc(var(--timeline-visible-width,100vw) - 20px);max-width:calc(100vw - 52px);padding:14px 16px;background:var(--panel);border-left:4px solid var(--accent)}.event-attributes{min-width:0}.event-list{display:grid;gap:12px}.event-card,.artifact-card{min-width:0;padding:14px;border:1px solid var(--border);border-radius:8px;background:var(--panel-muted);overflow-wrap:anywhere}.event-card.failure{border-color:var(--danger-border);background:var(--danger-bg)}.event-title{display:flex;align-items:flex-start;justify-content:space-between;gap:8px}.artifact-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(260px,1fr));gap:12px}
                .failure-box{min-width:0;margin-top:10px;padding:12px;border-left:4px solid var(--danger);background:var(--code-bg);color:var(--code-text)}.failure-box .muted{color:var(--code-muted)}.failure-box .details summary,.failure-box details>summary,.failure-box a{color:var(--code-link)}.failure-box pre{border-color:var(--code-border)}.ok-line{padding:10px 12px;border:1px solid var(--success-border);background:var(--success-bg);border-radius:8px;color:var(--success-text)}.muted{color:var(--muted)}.mono{font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;font-size:12px}.kv{min-width:0;margin:0;display:grid;grid-template-columns:minmax(8rem,min(28%,18rem)) minmax(0,1fr);gap:6px 14px}.kv.compact{margin-top:8px}.kv dt{min-width:0;font-weight:700;overflow-wrap:anywhere}.kv dd{min-width:0;margin:0;overflow-wrap:anywhere;word-break:normal}.details summary{cursor:pointer;color:var(--heading);font-weight:700}pre{max-width:100%;white-space:pre;overflow:auto;background:var(--code-bg);color:var(--code-text);padding:14px;border-radius:8px;border:1px solid var(--border)}a{color:var(--link);overflow-wrap:anywhere}.artifact-warning{display:inline-flex;margin-left:6px;padding:1px 6px;border-radius:999px;background:var(--warning-bg);color:var(--warning-text);font-size:12px;font-weight:700}.artifact-thumb{display:block;max-width:100%;max-height:180px;margin-top:10px;border:1px solid var(--border);border-radius:8px;object-fit:contain;background:var(--code-bg)}
                .flaky-info,.flaky-warning,.flaky-failure{padding:14px;border:1px solid var(--border);border-radius:8px}.flaky-info{background:var(--info-bg);color:var(--info-text)}.flaky-warning{background:var(--warning-bg);border-color:var(--warning-border);color:var(--warning-text)}.flaky-failure{background:var(--danger-bg);border-color:var(--danger-border);color:var(--danger-text)}
                .timeline-scroll-proxy{position:fixed;right:auto;bottom:0;height:22px;overflow-x:auto;overflow-y:hidden;border:1px solid var(--border);border-radius:7px 7px 0 0;background:var(--panel);box-shadow:0 -4px 14px rgba(15,23,42,.16);z-index:30}.timeline-scroll-proxy[hidden]{display:none}.timeline-scroll-proxy-content{height:1px}.has-scroll-proxy{padding-bottom:24px}.details-toggle:focus-visible,a:focus-visible,summary:focus-visible,.timeline-scroll-proxy:focus-visible{outline:3px solid var(--focus);outline-offset:2px}
                @media (max-width:720px){body>.hero,body>section{width:calc(100% - 20px);margin:10px;padding:14px}.session-detail{padding:12px}.session-detail>section{padding:12px}.event-title{display:block}.badge{margin-top:4px}.kv{grid-template-columns:minmax(0,1fr);gap:2px}.kv dd{margin:0 0 8px}.timeline .col-message{max-width:75vw}.event-details-panel{max-width:calc(100vw - 40px)}}@media print{body{overflow:visible;background:#fff;color:#111}.hero,section,.session-detail{box-shadow:none;break-inside:avoid}.table-wrap{max-height:none;overflow:visible}th{position:static}.timeline-scroll-proxy{display:none!important}.has-scroll-proxy{padding-bottom:0}}
                """;
    }

    private String themeVariables(HtmlReportTheme theme) {
        return switch (theme) {
            case LIGHT -> lightVariables();
            case DARK -> darkVariables();
            case AUTO ->
                    lightVariables()
                            + "@media (prefers-color-scheme: dark){"
                            + darkVariables()
                            + "}";
        };
    }

    private String lightVariables() {
        return ":root{" + lightVariableBody() + "}";
    }

    private String darkVariables() {
        return ":root{" + darkVariableBody() + "}";
    }

    private String lightVariableBody() {
        return "color-scheme:light;--bg:#f5f7fb;--panel:#ffffff;--panel-muted:#f8fafc;--text:#172033;--muted:#667085;--border:#d8dee9;--border-soft:#e8edf5;--accent:#2563eb;--success:#16a34a;--warning:#ca8a04;--danger:#dc2626;--info:#0891b2;--code-bg:#111827;--code-text:#f9fafb;--code-muted:#cbd5e1;--code-link:#93c5fd;--code-border:#475569;--heading:#27364a;--focus:#2563eb;--shadow:0 10px 28px rgba(15,23,42,.08);--success-bg:#dcfce7;--success-border:#86efac;--success-text:#166534;--danger-bg:#fee2e2;--danger-border:#fecaca;--danger-text:#991b1b;--warning-bg:#fef3c7;--warning-border:#fde68a;--warning-text:#92400e;--info-bg:#dbeafe;--info-border:#93c5fd;--info-text:#1d4ed8;--badge-bg:#e5e7eb;--badge-text:#374151;--type-bg:#eef2ff;--type-text:#3730a3;--category-bg:#f1f5f9;--category-text:#334155;--network-bg:#ccfbf1;--network-text:#115e59;--evidence-bg:#ede9fe;--evidence-text:#5b21b6;--artifact-bg:#ecfeff;--artifact-text:#155e75;--table-head:#f9fafb;--table-head-text:#374151;--row-hover:#f8fbff;--link:#1d4ed8;";
    }

    private String darkVariableBody() {
        return "color-scheme:dark;--bg:#070b12;--panel:#101722;--panel-muted:#0c121b;--text:#e6edf7;--muted:#93a4b8;--border:#273244;--border-soft:#1c2635;--accent:#38bdf8;--success:#39ff14;--warning:#facc15;--danger:#ff4d6d;--info:#2dd4bf;--code-bg:#05070b;--code-text:#e6edf7;--code-muted:#aab8ca;--code-link:#7dd3fc;--code-border:#334155;--heading:#c8d4e3;--focus:#38bdf8;--shadow:0 18px 44px rgba(0,0,0,.32);--success-bg:rgba(57,255,20,.12);--success-border:rgba(57,255,20,.45);--success-text:#9cff8d;--danger-bg:rgba(255,77,109,.14);--danger-border:rgba(255,77,109,.5);--danger-text:#ff9aad;--warning-bg:rgba(250,204,21,.14);--warning-border:rgba(250,204,21,.45);--warning-text:#fde68a;--info-bg:rgba(56,189,248,.14);--info-border:rgba(56,189,248,.45);--info-text:#7dd3fc;--badge-bg:#243044;--badge-text:#cbd5e1;--type-bg:#172554;--type-text:#bfdbfe;--category-bg:#172033;--category-text:#cbd5e1;--network-bg:rgba(45,212,191,.14);--network-text:#99f6e4;--evidence-bg:rgba(192,132,252,.16);--evidence-text:#e9d5ff;--artifact-bg:rgba(56,189,248,.12);--artifact-text:#bae6fd;--table-head:#121b29;--table-head-text:#aab8ca;--row-hover:#121b29;--link:#7dd3fc;";
    }
}
