package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceJsonExportOptions;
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
 * The detailed sections of the 0.6 report. They stay available, unchanged in content, inside "Technical details"
 * of the single-test report and the per-test details of the suite report.
 */
final class LegacyReportSections {
    static final String SELECTOR_PREFIX = "metadata.testlens.selector.";
    static final String DIRECT_SELECTOR_PREFIX = "testlens.selector.";

    enum EventCategory {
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

        final String label;

        EventCategory(String label) {
            this.label = label;
        }
    }

    void appendSuiteHeader(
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

    void appendSuiteSummary(StringBuilder out, List<UiTestLensSession> sessions) {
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

    void appendSuiteFailures(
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

    void appendSuiteTable(StringBuilder out, List<UiTestLensSession> sessions) {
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

    void appendSuiteDetails(
            StringBuilder out,
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            ReportArtifacts artifacts) {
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
            appendFailureBundle(out, session.events(), artifacts);
            appendTimeline(out, session.events(), options, eventScope);
            if (options.includeArtifacts()) {
                appendArtifacts(out, session, options, artifacts);
            }
            out.append("</article>");
        }
        out.append("</section>");
    }

    void appendHeader(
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

    void appendSummary(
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

    void appendRetention(StringBuilder out, UiTestLensSession session) {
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

    void appendEventTypeSummary(StringBuilder out, List<TraceEvent> events) {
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

    void appendFlakiness(StringBuilder out, UiTestLensSession session) {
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

    void appendRetryGroup(StringBuilder out, String title, Map<String, Long> values) {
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

    void appendFailureBundle(StringBuilder out, List<TraceEvent> events, ReportArtifacts artifacts) {
        List<TraceEvent> captures =
                events.stream()
                        .filter(event -> event.type() == TraceEventType.FAILURE_BUNDLE)
                        .toList();
        if (captures.isEmpty()) return;
        String archive = captures.get(0).attributes().getOrDefault("archive", "failure-bundle.zip");
        out.append("<section><h2>Failure bundle</h2><p>");
        String archiveLink = artifacts.component(archive);
        if (archiveLink != null) {
            out.append("<a class=\"mono\" href=\"")
                    .append(escape(archiveLink))
                    .append("\">Download failure-bundle.zip</a>");
        } else {
            out.append("<span class=\"mono\">failure-bundle.zip</span> <span class=\"muted\">not part of this report package</span>");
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
                                        .append(componentPath(event.attributes().getOrDefault("path", ""), artifacts))
                                        .append("</td><td>")
                                        .append(escape(event.message()))
                                        .append("</td></tr>"));
        out.append("</tbody></table></div></section>");
    }

    /** A component file is linked through the report package; a file outside it is named, not linked. */
    private String componentPath(String recorded, ReportArtifacts artifacts) {
        if (recorded == null || recorded.isBlank()) return "";
        String link = artifacts.component(recorded);
        if (link == null) return escape(recorded);
        String label = java.net.URLDecoder.decode(link.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
        return "<a href=\"" + escape(link) + "\">" + escape(label) + "</a>";
    }

    void appendTimeline(
            StringBuilder out,
            List<TraceEvent> events,
            TraceHtmlExportOptions options,
            String eventScope) {
        out.append("<section><h2>Timeline</h2>");
        // A recorded request has one place in the report: the step that issued it, indexed by session telemetry.
        // Repeating thousands of them here would only make the report heavier.
        long exchanges = events.stream().filter(LegacyReportSections::recordedExchange).count();
        if (exchanges > 0) {
            events = events.stream().filter(event -> !recordedExchange(event)).toList();
            out.append("<p class=\"muted\">").append(exchanges).append(exchanges == 1 ? " network event is" : " network events are")
                    .append(" listed with the step that issued them and in <a href=\"#").append(escape(eventScope))
                    .append("tl-telemetry\">Session telemetry</a>, not repeated here.</p>");
        }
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

    private static boolean recordedExchange(TraceEvent event) {
        if (event.type() != TraceEventType.NETWORK_EVENT) return false;
        String type = event.attributes().getOrDefault("uiEventType", "");
        return type.equals("NETWORK_REQUEST_RECORDED") || type.equals("NETWORK_RESPONSE_RECORDED")
                || type.equals("NETWORK_FAILURE_RECORDED") || type.equals("NETWORK_BODY_RECORDED");
    }

    List<TraceEvent> filteredTimelineEvents(
            List<TraceEvent> events, TraceHtmlExportOptions options) {
        return events.stream()
                .filter(
                        event ->
                                !(options.collapsePassedEvents()
                                        && event.status() == TraceStatus.PASSED))
                .toList();
    }

    void appendTimelineTable(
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

    Map<String, String> visibleAttributes(Map<String, String> attributes) {
        Map<String, String> visible = new java.util.LinkedHashMap<>();
        if (attributes != null)
            attributes.forEach(
                    (key, value) -> {
                        if ("metadata.requestBodyText".equals(key) || "metadata.responseBodyText".equals(key)) {
                            // The text is shown once, with its request; repeating it here would double the page.
                            visible.put(key, "shown with the request, in its network details");
                        } else if (key == null
                                || (!key.startsWith(SELECTOR_PREFIX)
                                        && !key.startsWith(DIRECT_SELECTOR_PREFIX))) {
                            visible.put(key, value);
                        }
                    });
        return visible;
    }

    void appendLocatorObservation(StringBuilder out, Map<String, String> attributes) {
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

    void appendSteps(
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

    void appendFailureSummary(
            StringBuilder out, List<TraceEvent> events, TraceHtmlExportOptions options) {
        appendFailureSummary(out, events, options, "");
    }

    void appendFailureSummary(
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

    /**
     * Lists every artifact with its verified status. A file is linked only through the report package; the path
     * recorded on the machine that produced the artifact is never written.
     */
    void appendArtifacts(StringBuilder out, UiTestLensSession session, TraceHtmlExportOptions options,
                         ReportArtifacts artifacts) {
        List<TraceArtifact> recorded = session.artifacts();
        out.append("<section><h2>Artifacts</h2>");
        if (recorded.isEmpty()) {
            out.append("<p class=\"muted\">No artifacts attached.</p></section>");
            return;
        }
        out.append("<div class=\"table-wrap\"><table class=\"tl-artifact-table\"><thead><tr>")
                .append("<th>Name</th><th>Type</th><th>Status</th><th>File in report package</th><th>Size</th>")
                .append("<th>SHA-256</th><th>Created</th><th>Details</th></tr></thead><tbody>");
        for (TraceArtifact artifact : recorded) {
            if (artifact == null) continue;
            ReportArtifacts.Entry entry = artifacts.entry(session, artifact);
            out.append("<tr data-artifact-id=\"").append(escape(artifact.id())).append("\"><td>").append(escape(artifact.name()))
                    .append("</td><td>").append(artifactBadge(artifact.type())).append("</td><td>");
            if (entry.linkable()) {
                out.append("<span class=\"tl-ev-status captured\" data-artifact-status=\"CAPTURED\">")
                        .append(entry.embedded() ? "Captured, embedded" : "Captured").append("</span>");
            } else {
                out.append(ArtifactMarkup.status(entry));
            }
            out.append("</td><td>");
            if (entry.linkable() && !entry.embedded()) {
                String label = entry.packagePath().isEmpty() ? entry.href() : entry.packagePath();
                out.append("<a class=\"mono\" href=\"").append(escape(entry.href())).append("\">").append(escape(label)).append("</a>");
                if (entry.image() && options.includeArtifactPreview()) {
                    out.append("<img class=\"artifact-thumb\" src=\"").append(escape(entry.href())).append("\" alt=\"")
                            .append(escape("Screenshot " + artifact.name())).append("\" loading=\"lazy\">");
                }
            } else {
                out.append("<span class=\"muted\">-</span>");
            }
            out.append("</td><td>").append(escape(ArtifactMarkup.sizeLabel(entry.sizeBytes()))).append("</td><td class=\"mono\">")
                    .append(escape(entry.sha256().isEmpty() ? "" : entry.sha256().substring(0, Math.min(16, entry.sha256().length())) + "…"))
                    .append("</td><td>").append(escape(shortInstant(artifact.createdAt()))).append("</td><td>");
            Map<String, String> details = new java.util.TreeMap<>(artifact.metadata());
            if (!artifact.mediaType().isBlank()) details.put("mediaType", artifact.mediaType());
            appendDetailsMap(out, "Metadata", details);
            out.append("</td></tr>");
        }
        out.append("</tbody></table></div></section>");
    }

    void appendArtifactLink(StringBuilder out, String label, String value) {
        if (value == null || value.isBlank()) {
            return;
        }
        out.append("<p><span class=\"muted\">")
                .append(escape(label))
                .append(":</span> ")
                .append(linkOrText(value))
                .append("</p>");
    }

    void appendRawJson(
            StringBuilder out, UiTestLensSession session, TraceHtmlExportOptions options) {
        // The command history has its own section; repeating it here would double the page.
        out.append("<section><details><summary>Raw JSON</summary><pre>")
                .append(
                        escape(
                                new TraceJsonExporter()
                                        .export(session, TraceJsonExportOptions.builder()
                                                .includeStackTraces(options.includeStackTraces())
                                                .includeCommandHistory(false)
                                                // A body is shown once, with its request.
                                                .includeNetworkBodies(false).build())))
                .append("</pre></details></section>");
    }

    void appendFailureBlock(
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

    void appendMap(StringBuilder out, Map<String, String> map, boolean compact) {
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

    void appendDetailsMap(StringBuilder out, String summary, Map<String, String> map) {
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

    void metadata(StringBuilder out, String label, String value) {
        out.append("<div class=\"meta\"><span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(escape(value == null || value.isBlank() ? "-" : value))
                .append("</strong></div>");
    }

    void metadataHtml(StringBuilder out, String label, String html) {
        out.append("<div class=\"meta\"><span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(html == null || html.isBlank() ? "-" : html)
                .append("</strong></div>");
    }

    void card(StringBuilder out, String label, String value) {
        out.append("<div class=\"card\"><span>")
                .append(escape(label))
                .append("</span><strong>")
                .append(escape(value))
                .append("</strong></div>");
    }

    String badge(TraceStatus status) {
        TraceStatus effectiveStatus = status == null ? TraceStatus.INFO : status;
        return "<span class=\"badge status "
                + cssClass(effectiveStatus)
                + "\">"
                + escape(statusLabel(effectiveStatus))
                + "</span>";
    }

    String typeBadge(TraceEventType type) {
        TraceEventType effectiveType = type == null ? TraceEventType.CUSTOM : type;
        return "<span class=\"badge type\">" + escape(effectiveType.name()) + "</span>";
    }

    String categoryBadge(EventCategory category) {
        EventCategory effectiveCategory = category == null ? EventCategory.OTHER : category;
        return "<span class=\"badge category category-"
                + effectiveCategory.name().toLowerCase(java.util.Locale.ROOT)
                + "\">"
                + escape(effectiveCategory.label)
                + "</span>";
    }

    String artifactBadge(TraceArtifactType type) {
        TraceArtifactType effectiveType = type == null ? TraceArtifactType.CUSTOM_FILE : type;
        return "<span class=\"badge artifact artifact-"
                + effectiveType.name().toLowerCase(java.util.Locale.ROOT)
                + "\">"
                + escape(effectiveType.name())
                + "</span>";
    }

    /**
     * Accepts web links and links that stay inside the report package. Absolute local paths, drive letters,
     * {@code file:} URLs, parent-directory escapes and executable schemes are never linked: they either do not
     * exist on the reader's machine or do not belong in a report.
     */
    static boolean safeArtifactLink(String value) {
        // Browsers strip ASCII whitespace/control characters when parsing URL schemes.
        String normalized = value.replaceAll("[\\x00-\\x20]", "").replace('\\', '/');
        if (normalized.isEmpty() || normalized.startsWith("/")) return false;
        int colon = normalized.indexOf(':');
        int slash = normalized.indexOf('/');
        if (colon < 0 || slash >= 0 && slash < colon) {
            return !normalized.equals("..") && !normalized.startsWith("../") && !normalized.contains("/../")
                    && !normalized.endsWith("/..");
        }
        String scheme = normalized.substring(0, colon).toLowerCase(java.util.Locale.ROOT);
        return scheme.equals("http") || scheme.equals("https");
    }

    String linkOrText(String value) {
        if (value == null || value.isBlank()) {
            return "<span class=\"muted\">-</span>";
        }
        String escaped = escape(value);
        if (!safeArtifactLink(value)) return "<span class=\"mono\">" + escaped + "</span>";
        return "<a class=\"mono\" href=\"" + escaped + "\">" + escaped + "</a>";
    }


    Map<EventCategory, List<TraceEvent>> groupedEvents(List<TraceEvent> events) {
        Map<EventCategory, List<TraceEvent>> grouped = new EnumMap<>(EventCategory.class);
        for (TraceEvent event : events == null ? List.<TraceEvent>of() : events) {
            grouped.computeIfAbsent(categoryFor(event), ignored -> new ArrayList<>()).add(event);
        }
        return grouped;
    }

    EventCategory categoryFor(TraceEvent event) {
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

    boolean isStepEvent(TraceEvent event) {
        return event.type() == TraceEventType.STEP_STARTED
                || event.type() == TraceEventType.STEP_PASSED
                || event.type() == TraceEventType.STEP_FAILED;
    }

    boolean isFailedOrError(TraceEvent event) {
        return event.status() == TraceStatus.FAILED || event.status() == TraceStatus.ERROR;
    }

    boolean isFailedOrErrorStatus(TraceStatus status) {
        return TraceReportSupport.isFailedOrErrorStatus(status);
    }

    TraceStatus suiteStatus(List<UiTestLensSession> sessions) {
        return TraceReportSupport.suiteStatus(sessions);
    }

    TraceStatus suiteSessionStatus(UiTestLensSession session) {
        return TraceReportSupport.sessionStatus(session);
    }

    boolean hasWarning(UiTestLensSession session) {
        return TraceReportSupport.hasWarning(session);
    }

    long failureCount(UiTestLensSession session) {
        return TraceReportSupport.failureCount(session);
    }

    Duration totalSessionDuration(List<UiTestLensSession> sessions) {
        return TraceReportSupport.totalSessionDuration(sessions);
    }

    String sessionAnchor(UiTestLensSession session) {
        return TraceReportSupport.sessionAnchor(session);
    }

    long count(List<TraceEvent> events, TraceEventType type, TraceStatus status) {
        return events.stream()
                .filter(event -> event.type() == type && event.status() == status)
                .count();
    }

    Duration totalDuration(List<TraceEvent> events) {
        Duration total = Duration.ZERO;
        for (TraceEvent event : events) {
            if (event.duration() != null) {
                total = total.plus(event.duration());
            }
        }
        return total;
    }

    String slowestEvent(List<TraceEvent> events) {
        return events.stream()
                .filter(event -> event.duration() != null)
                .max(Comparator.comparing(TraceEvent::duration))
                .map(event -> event.name() + " / " + duration(event.duration()))
                .orElse("-");
    }

    String cssClass(TraceStatus status) {
        return switch (status) {
            case PASSED -> "passed";
            case FAILED, ERROR -> "failed";
            case WARNING -> "warning";
            case SKIPPED -> "skipped";
            case STARTED -> "started";
            case INFO -> "info";
        };
    }

    String statusLabel(TraceStatus status) {
        return switch (status) {
            case PASSED -> "PASS";
            case FAILED, ERROR -> "FAIL";
            case WARNING -> "WARN";
            case SKIPPED -> "SKIPPED";
            case STARTED -> "STARTED";
            case INFO -> "INFO";
        };
    }

    String duration(Instant startedAt, Instant finishedAt) {
        if (startedAt == null || finishedAt == null) {
            return "-";
        }
        return duration(Duration.between(startedAt, finishedAt));
    }

    String duration(Duration duration) {
        if (duration == null) {
            return "-";
        }
        return Math.max(0, duration.toMillis()) + " ms";
    }

    String offset(Instant firstTimestamp, Instant timestamp) {
        if (firstTimestamp == null || timestamp == null) {
            return "-";
        }
        return "+" + Math.max(0, Duration.between(firstTimestamp, timestamp).toMillis()) + " ms";
    }

    boolean isImagePath(String value) {
        String lower = value == null ? "" : value.toLowerCase(java.util.Locale.ROOT);
        return lower.endsWith(".png")
                || lower.endsWith(".jpg")
                || lower.endsWith(".jpeg")
                || lower.endsWith(".gif")
                || lower.endsWith(".webp");
    }

    String shortInstant(Instant instant) {
        if (instant == null) {
            return "";
        }
        String text = instant.toString();
        return text.endsWith("Z") ? text.replace("T", " ").replace("Z", " UTC") : text;
    }

    String preview(String value, int maxLength) {
        String safe = value == null ? "" : value;
        int effectiveLimit = Math.max(0, maxLength);
        if (safe.length() <= effectiveLimit) {
            return safe;
        }
        return safe.substring(0, effectiveLimit) + "...";
    }

    String escape(String value) {
        return TraceHtmlEscaper.escape(value);
    }
}
