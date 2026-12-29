package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TraceHtmlExporterTest {
    @Test
    void rendersFailureBundleLinkAndEscapedComponentStatuses() {
        UiTestLensSession session = UiTestLensSession.start("bundle");
        session.addEvent(TraceEvent.builder(TraceEventType.FAILURE_BUNDLE, TraceStatus.INFO, "capture")
                .message("unavailable <reason>")
                .attribute("component", "browserConsole")
                .attribute("componentStatus", "UNSUPPORTED")
                .attribute("archive", "failure-bundle.zip")
                .build());
        session.finishFailed(new AssertionError("expected"));

        String html = new TraceHtmlExporter().export(session);

        assertTrue(html.contains("<h2>Failure bundle</h2>"));
        assertFalse(html.contains("href=\"failure-bundle.zip\""), "an archive nobody verified is named, never linked");
        assertTrue(html.contains("failure-bundle.zip</span> <span class=\"muted\">not part of this report package</span>"));
        assertTrue(html.contains("UNSUPPORTED"));
        assertTrue(html.contains("unavailable &lt;reason&gt;"));
    }
    @TempDir
    Path tempDir;

    @Test
    void exportContainsMetadataEventsArtifactsFailuresAndRawJson() {
        UiTestLensSession session = sampleSession();

        String html = new TraceHtmlExporter().export(session);

        assertTrue(html.contains("<html"));
        assertTrue(html.contains("Checkout flow"));
        assertTrue(html.contains("STEP_PASSED"));
        assertTrue(html.contains("save.png"));
        assertTrue(html.contains("https://ci.example.com/video.mp4"));
        assertTrue(html.contains("Assertion failed"));
        assertTrue(html.contains("Event type summary"));
        assertTrue(html.contains("Failure summary"));
        assertTrue(html.contains("Raw JSON"));
        assertTrue(html.contains(">PASS<"));
        assertTrue(html.contains(">WARN<"));
    }

    @Test
    void canHideRawJsonAndArtifacts() {
        UiTestLensSession session = sampleSession();

        String html = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder()
                .includeJsonPayload(false)
                .includeArtifacts(false)
                .build());

        assertFalse(html.contains("Raw JSON"));
        assertFalse(html.contains("<h2>Artifacts</h2>"));
    }

    @Test
    void lightThemeCssVariablesArePresent() {
        String html = new TraceHtmlExporter().export(UiTestLensSession.start("Light"), TraceHtmlExportOptions.builder()
                .theme(HtmlReportTheme.LIGHT)
                .build());

        assertTrue(html.contains("color-scheme:light"));
        assertTrue(html.contains("--page:#f4f5f7"));
        assertTrue(html.contains("--card:#ffffff"));
        assertTrue(html.contains("--text:#18202e"));
        assertTrue(html.contains("--link:#1a6bf5"));
        assertFalse(html.contains("color-scheme:dark"));
    }

    @Test
    void darkThemeCssVariablesArePresent() {
        String html = new TraceHtmlExporter().export(UiTestLensSession.start("Dark"), TraceHtmlExportOptions.builder()
                .theme(HtmlReportTheme.DARK)
                .build());

        assertTrue(html.contains("color-scheme:dark"));
        assertTrue(html.contains("--page:#0f141b"));
        assertTrue(html.contains("--card:#161c24"));
        assertTrue(html.contains("--logo-navy:#e6eaf0"), "navy logo parts switch to a light color");
        assertFalse(html.contains("color-scheme:light;"));
    }

    @Test
    void autoThemeContainsSystemColorSchemeMediaQuery() {
        String html = new TraceHtmlExporter().export(UiTestLensSession.start("Auto"), TraceHtmlExportOptions.builder()
                .theme(HtmlReportTheme.AUTO)
                .build());

        assertTrue(html.contains("@media (prefers-color-scheme: dark)"));
        assertTrue(html.contains("@media (prefers-color-scheme: dark){:root{"));
        assertTrue(html.contains("--page:#f4f5f7"));
        assertTrue(html.contains("--page:#0f141b"));
    }

    @Test
    void stackTraceVisibilityIsControlledByOptions() {
        UiTestLensSession session = UiTestLensSession.start("Checkout flow");
        TraceFailure failure = TraceFailure.from(new IllegalStateException("bad state"), true);
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_FAILED, TraceStatus.FAILED, "Click save")
                .failure(failure)
                .message("failed")
                .build());

        String hidden = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder()
                .includeStackTraces(false)
                .build());
        String shown = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder()
                .includeStackTraces(true)
                .build());

        assertFalse(hidden.contains("IllegalStateException: bad state"));
        assertTrue(shown.contains("IllegalStateException: bad state"));
    }

    @Test
    void escapesSessionData() {
        UiTestLensSession session = UiTestLensSession.start("<script>alert('x')</script>");

        String html = new TraceHtmlExporter().export(session);

        assertFalse(html.contains("<script>alert"));
        assertTrue(html.contains("&lt;script&gt;alert(&#39;x&#39;)&lt;/script&gt;"));
    }

    @Test
    void reportContainsCategorizedTimelineAndAttributesDetails() {
        UiTestLensSession session = UiTestLensSession.start("Checkout flow");
        session.addEvent(TraceEvent.builder(TraceEventType.LOCATOR_RESOLVE, TraceStatus.PASSED, "Resolve save")
                .message("resolved")
                .attribute("selector", "[data-testid='save']")
                .build());
        session.addEvent(TraceEvent.builder(TraceEventType.NETWORK_WAIT, TraceStatus.FAILED, "Wait order")
                .message("timeout")
                .build());

        String html = new TraceHtmlExporter().export(session);

        assertTrue(html.contains("Locators"));
        assertTrue(html.contains("Network"));
        assertTrue(html.contains("class=\"details-toggle\""));
        assertTrue(html.contains("class=\"event-details-row\""));
        assertTrue(html.contains("<td colspan=\"10\"><div class=\"event-details-panel\">"));
        assertTrue(html.contains("<summary>Attributes for Resolve save</summary>"));
        assertTrue(html.contains("selector"));
    }

    @Test
    void reportUsesFluidLayoutReadableFailurePaletteAndOfflineScrollBehavior() {
        UiTestLensSession session = sampleSession();

        String html = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder()
                .theme(HtmlReportTheme.LIGHT)
                .build());

        assertTrue(html.contains(".tl-main{max-width:1240px"), "content is capped at 1240px");
        assertTrue(html.contains(".tl-tech-body>section"));
        assertTrue(html.contains(".failure-box{min-width:0"));
        assertTrue(html.contains("color:var(--code-text)"));
        assertTrue(html.contains(".failure-box .details summary"));
        assertTrue(html.contains("className = 'timeline-scroll-proxy'"));
        assertTrue(html.contains("ResizeObserver"));
        assertFalse(html.contains("fetch("));
    }

    @Test
    void suiteTimelineIdsAndFailureLinksAreUniquePerSession() {
        UiTestLensSession first = UiTestLensSession.start("First");
        UiTestLensSession second = UiTestLensSession.start("Second");
        TraceEvent sharedFirst = TraceEvent.builder(TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED, "Shared")
                .id("same-event")
                .failure(TraceFailure.from(new AssertionError("first"), true))
                .attribute("selector", "#first")
                .build();
        TraceEvent sharedSecond = sharedFirst.toBuilder()
                .failure(TraceFailure.from(new AssertionError("second"), true))
                .attribute("selector", "#second")
                .build();
        first.addEvent(sharedFirst);
        second.addEvent(sharedSecond);

        String html = new TraceHtmlExporter().exportSuite(List.of(first, second));

        String firstAnchor = "session-" + first.id() + "-event-same-event";
        String secondAnchor = "session-" + second.id() + "-event-same-event";
        assertTrue(html.contains("id=\"" + firstAnchor + "\""));
        assertTrue(html.contains("href=\"#" + firstAnchor + "\""));
        assertTrue(html.contains("id=\"" + secondAnchor + "\""));
        assertTrue(html.contains("href=\"#" + secondAnchor + "\""));
    }

    @Test
    void optionsCanHideEventAndFailureSummaries() {
        UiTestLensSession session = sampleSession();

        String html = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder()
                .includeEventTypeSummary(false)
                .includeFailureSummary(false)
                .build());

        assertFalse(html.contains("Event type summary"));
        assertFalse(html.contains("Failure summary"));
    }

    @Test
    void artifactPreviewShowsBadgesForScreenshotVideoAndNetworkLog() {
        UiTestLensSession session = UiTestLensSession.start("Checkout flow");
        session.attachScreenshot("Save form", Path.of("target/screenshots/save.png"));
        session.attachArtifact(TraceArtifact.url("Video", io.github.testlens.core.trace.TraceArtifactType.VIDEO, "https://ci.example.com/video.mp4"));
        session.attachArtifact(TraceArtifact.networkLog("Network", Path.of("target", "network.json")));

        String html = new TraceHtmlExporter().export(session);

        assertTrue(html.contains("artifact-screenshot"));
        assertTrue(html.contains("artifact-video"));
        assertTrue(html.contains("artifact-network_log"));
        assertTrue(html.contains("network.json"));
    }

    @Test
    void compactTimelineHidesAttributeDetailsAndShortensMessage() {
        UiTestLensSession session = UiTestLensSession.start("Checkout flow");
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_STARTED, TraceStatus.STARTED, "Long action")
                .message("x".repeat(300))
                .attribute("selector", "save")
                .build());

        String html = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder()
                .compactTimeline(true)
                .build());

        assertFalse(html.contains("<summary>Attributes</summary>"));
        assertTrue(html.contains("x".repeat(160) + "..."));
    }

    @Test
    void exportToWritesHtmlFile() throws Exception {
        UiTestLensSession session = sampleSession();
        Path output = tempDir.resolve("trace.html");
        Files.writeString(output, "old report");

        Path written = new TraceHtmlExporter().exportTo(session, output);

        assertEquals(output, written);
        String html = Files.readString(output);
        assertTrue(html.contains("Checkout flow"));
        assertFalse(html.contains("old report"));
    }

    @Test
    void sessionConvenienceExportsHtml() {
        UiTestLensSession session = sampleSession();

        assertTrue(session.exportHtml().contains("Checkout flow"));
    }

    @Test
    void exportToCanUseDefaultReportPath() {
        UiTestLensSession session = UiTestLensSession.start("Default report");
        session.finishPassed();

        Path written = new TraceHtmlExporter().exportToDefault(session);

        assertEquals(TraceHtmlExporter.DEFAULT_OUTPUT_PATH, written);
        assertTrue(Files.exists(written));
    }

    @Test
    void artifactLinksAreRelativeAndExistingImagesGetThumbnails() throws Exception {
        Path screenshot = tempDir.resolve("screens").resolve("save.png");
        Files.createDirectories(screenshot.getParent());
        Files.write(screenshot, new byte[] {1, 2, 3});
        UiTestLensSession session = UiTestLensSession.start("Artifacts");
        session.attachScreenshot("Save", screenshot);
        Path output = tempDir.resolve("reports").resolve("index.html");

        new TraceHtmlExporter().exportTo(session, output);

        String html = Files.readString(output);
        // A file outside the report directory is copied into the package: a link that climbs out of the directory
        // breaks as soon as the report is moved.
        assertFalse(html.contains("../screens/save.png"));
        java.util.regex.Matcher link = java.util.regex.Pattern
                .compile("<img class=\"artifact-thumb\" src=\"(assets/screenshots/screenshot-[0-9a-f-]+\\.png)\"").matcher(html);
        assertTrue(link.find(), "the artifacts table shows a thumbnail of the packaged copy");
        assertTrue(html.contains("href=\"" + link.group(1) + "\""));
        assertArrayEquals(new byte[] {1, 2, 3}, Files.readAllBytes(output.getParent().resolve(link.group(1))));
    }

    @Test
    void missingArtifactPathIsRenderedAsWarning() {
        UiTestLensSession session = UiTestLensSession.start("Artifacts");
        session.attachScreenshot("Missing", tempDir.resolve("missing.png"));

        String html = new TraceHtmlExporter().export(session);

        assertTrue(html.contains("data-artifact-status=\"MISSING\">Missing</span>"));
        assertTrue(html.contains("The file was not found when the report was generated"));
        assertTrue(html.contains("missing.png"));
        assertFalse(html.contains("href=\"missing.png\""), "a missing file is never linked");
        assertFalse(html.contains(tempDir.toString()), "the machine path is not written");
    }

    @Test
    void suiteReportContainsMultipleSessionsAndSummaryCounts() {
        UiTestLensSession passed = UiTestLensSession.start("Checkout passed");
        passed.finishPassed();
        UiTestLensSession failed = UiTestLensSession.start("Checkout failed");
        failed.addEvent(TraceEvent.failed(TraceEventType.ACTION_FAILED, "Save", new RuntimeException("boom"), Duration.ofMillis(5)));
        failed.finishFailed(new RuntimeException("final failure"));

        String html = new TraceHtmlExporter().exportSuite(List.of(passed, failed));

        assertTrue(html.contains("Checkout passed"));
        assertTrue(html.contains("Checkout failed"));
        assertTrue(html.contains("Suite summary"));
        assertTrue(html.contains("Total tests"));
        assertTrue(html.contains("Passed"));
        assertTrue(html.contains("Failed"));
        assertTrue(html.contains("Suite failures"));
    }

    @Test
    void suiteReportContainsAnchorsToSessionDetails() {
        UiTestLensSession session = UiTestLensSession.start("Anchored test");
        session.finishPassed();

        String html = new TraceHtmlExporter().exportSuite(List.of(session));

        String anchor = "session-" + session.id();
        assertTrue(html.contains("href=\"#" + anchor + "\""));
        assertTrue(html.contains("id=\"" + anchor + "\""));
    }

    @Test
    void suiteReportEscapesUserControlledText() {
        UiTestLensSession session = UiTestLensSession.start("<script>alert('suite')</script>");
        session.finishPassed();

        String html = new TraceHtmlExporter().exportSuite(List.of(session));

        assertFalse(html.contains("<script>alert"));
        assertTrue(html.contains("&lt;script&gt;alert(&#39;suite&#39;)&lt;/script&gt;"));
    }

    @Test
    void suiteReportMarksOneOrManyUnfinishedSessionsWithoutTreatingThemAsPassed() {
        UiTestLensSession first = UiTestLensSession.start("unfinished <one>");
        UiTestLensSession second = UiTestLensSession.start("unfinished two");

        String singular = new TraceHtmlExporter().exportSuite(List.of(first));
        String plural = new TraceHtmlExporter().exportSuite(List.of(first, second));

        assertTrue(singular.contains("Overall status"));
        assertTrue(singular.contains(">STARTED<"));
        assertTrue(singular.contains("<span>Started / incomplete</span><strong>1</strong>"));
        assertTrue(singular.contains("This suite contains 1 session that has not been finalized."));
        assertTrue(singular.contains("The report is incomplete and must not be treated as passed."));
        assertTrue(singular.contains("unfinished &lt;one&gt;"));
        assertFalse(singular.contains("unfinished <one>"));
        assertTrue(plural.contains("<span>Started / incomplete</span><strong>2</strong>"));
        assertTrue(plural.contains("This suite contains 2 sessions that have not been finalized."));
        assertEquals(TraceStatus.STARTED, first.metadata().status());
        assertEquals(TraceStatus.STARTED, second.metadata().status());
    }

    @Test
    void warningPrecedesIncompleteStatusButIncompleteBannerRemainsVisible() {
        UiTestLensSession session = UiTestLensSession.start("unfinished warning");
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_STARTED, TraceStatus.WARNING, "warning").build());

        String html = new TraceHtmlExporter().exportSuite(List.of(session));

        assertTrue(html.contains(">WARN<"));
        assertTrue(html.contains("<span>Started / incomplete</span><strong>1</strong>"));
        assertTrue(html.contains("The report is incomplete and must not be treated as passed."));
    }

    @Test
    void suiteReportArtifactLinksAreRelative() throws Exception {
        Path screenshot = tempDir.resolve("screens").resolve("suite.png");
        Files.createDirectories(screenshot.getParent());
        Files.write(screenshot, new byte[] {1, 2, 3});
        UiTestLensSession session = UiTestLensSession.start("Suite artifacts");
        session.attachScreenshot("Suite screenshot", screenshot);
        Path output = tempDir.resolve("reports").resolve("index.html");

        new TraceHtmlExporter().exportSuiteTo(List.of(session), output);

        String html = Files.readString(output);
        assertFalse(html.contains("../screens/suite.png"));
        java.util.regex.Matcher link = java.util.regex.Pattern
                .compile("href=\"(assets/screenshots/screenshot-[0-9a-f-]+\\.png)\"").matcher(html);
        assertTrue(link.find(), "the suite report links the packaged copy");
        assertTrue(Files.isRegularFile(output.getParent().resolve(link.group(1))));
    }

    @Test
    void emptySuiteReportDoesNotFail() {
        String html = new TraceHtmlExporter().exportSuite(List.of());

        assertTrue(html.contains("No Test Lens sessions recorded."));
        assertTrue(html.contains("No session details available."));
    }

    @Test
    void flakinessSectionIsNeutralWithoutRetries() {
        String html = new TraceHtmlExporter().export(UiTestLensSession.start("stable"));
        assertTrue(html.contains("<h2>Flakiness</h2>"));
        assertTrue(html.contains("No recovery retries were recorded."));
    }

    @Test
    void flakinessSectionShowsWarningAndEscapesGroups() {
        UiTestLensSession session = UiTestLensSession.start("warning", RetryOutcomePolicy.WARN, 0);
        session.addEvent(TraceEvent.builder(TraceEventType.RETRY, TraceStatus.WARNING, "retry")
                .duration(Duration.ofMillis(3))
                .attribute("retry.action", "click<script>")
                .attribute("retry.locator", "save")
                .attribute("retry.exceptionType", "Stale")
                .build());
        session.finishPassed();
        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("flaky-warning"));
        assertTrue(html.contains("Warning: this session is a flaky candidate."));
        assertTrue(html.contains("click&lt;script&gt;"));
        assertFalse(html.contains("click<script>"));
    }

    @Test
    void flakinessSectionShowsPolicyFailure() {
        UiTestLensSession session = UiTestLensSession.start("failed", RetryOutcomePolicy.FAIL_ON_ANY_RETRY, 0);
        session.addEvent(TraceEvent.builder(TraceEventType.RETRY, TraceStatus.WARNING, "retry").build());
        assertThrows(io.github.testlens.core.trace.RetryPolicyViolationException.class, session::finishPassed);
        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("flaky-failure"));
        assertTrue(html.contains("Retry policy failed this otherwise successful session."));
    }

    private UiTestLensSession sampleSession() {
        UiTestLensSession session = UiTestLensSession.start("Checkout flow");
        session.addEvent(TraceEvent.passed(TraceEventType.STEP_PASSED, "Save form", Duration.ofMillis(42))
                .toBuilder()
                .message("Step passed")
                .attribute("attempt", "1")
                .build());
        session.addEvent(TraceEvent.failed(
                TraceEventType.ASSERTION_FAILED,
                "Toast",
                new AssertionError("Assertion failed"),
                Duration.ofMillis(15)
        ));
        session.attachScreenshot("Save form", Path.of("target/screenshots/save.png"));
        session.attachArtifact(TraceArtifact.url("Video", io.github.testlens.core.trace.TraceArtifactType.VIDEO, "https://ci.example.com/video.mp4"));
        session.finishFailed(new RuntimeException("final failure"));
        return session;
    }
}

