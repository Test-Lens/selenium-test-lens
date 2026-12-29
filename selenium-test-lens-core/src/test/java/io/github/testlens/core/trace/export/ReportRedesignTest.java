package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Behaviour of the 0.7.0 report layout: waterfall model, failure explanation, options and portability. */
class ReportRedesignTest {

    @Test
    void eventsSharingAnOperationIdBecomeOneRowWithRealDuration() {
        UiTestLensSession session = UiTestLensSession.start("Grouping");
        Instant start = session.metadata().startedAt();
        step(session, start, "step-1", TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Checkout", 0, null);
        session.addEvent(action("op-1", TraceEventType.ACTION_STARTED, TraceStatus.STARTED, start.plusMillis(100), null));
        session.addEvent(TraceEvent.builder(TraceEventType.LOCATOR_RESOLVE, TraceStatus.PASSED, "Resolve")
                .timestamp(start.plusMillis(150)).attribute("metadata.operationId", "op-1").build());
        session.addEvent(action("op-1", TraceEventType.ACTION_PASSED, TraceStatus.PASSED, start.plusMillis(600), Duration.ofMillis(500)));
        step(session, start, "step-1", TraceEventType.STEP_PASSED, TraceStatus.PASSED, "Checkout", 2_000, Duration.ofMillis(2_000));
        session.finishPassed();

        StepTimelineModel model = StepTimelineModel.of(session);
        List<StepTimelineModel.Row> steps = model.rows.stream().filter(row -> row.kind == StepTimelineModel.Kind.STEP).toList();
        List<StepTimelineModel.Row> actions = model.rows.stream().filter(row -> row.kind == StepTimelineModel.Kind.ACTION).toList();
        assertEquals(1, steps.size(), "STEP_STARTED and STEP_PASSED share one row");
        assertEquals(1, actions.size(), "ACTION_STARTED, LOCATOR_RESOLVE and ACTION_PASSED share one row");
        StepTimelineModel.Row action = actions.get(0);
        assertEquals(steps.get(0), action.parent);
        assertEquals(Duration.ofMillis(500), action.duration);
        assertEquals("Click :: Save :: #save", action.name());

        String html = new TraceHtmlExporter().export(session);
        int flowStart = html.indexOf("<section class=\"tl-panel tl-steps-panel tl-flow\" data-flow");
        assertTrue(flowStart >= 0, "the test flow is the main section");
        String flow = html.substring(flowStart, html.indexOf("</section>", flowStart));
        assertTrue(flow.contains(">2.0 s<"), "a step that takes time never shows 0 ms");
        assertFalse(flow.contains(">0 ms<"));
        assertEquals(1, count(flow, "data-kind=\"step\""), "one node per step");
        assertEquals(1, count(flow, "data-kind=\"action\""), "one node per operation, nested in its step");
        assertTrue(flow.indexOf("data-kind=\"step\"") < flow.indexOf("data-kind=\"action\""));
        assertTrue(flow.contains("<span class=\"tl-counter\">1 operation</span>"), "the step line counts its operations");
        double width = model.widthPercent(steps.get(0));
        double expected = 2_000d * 100d / model.total.toMillis();
        assertEquals(expected, width, 0.01, "bar width matches the measured duration on the session axis");
        Matcher bar = Pattern.compile("tl-bar passed is-step\" style=\"left:([0-9.]+)%;width:([0-9.]+)%").matcher(html);
        assertTrue(bar.find(), html);
        assertEquals(expected, Double.parseDouble(bar.group(2)), 0.01);
    }

    @Test
    void unmeasuredOperationShowsDashInsteadOfZero() {
        UiTestLensSession session = UiTestLensSession.start("Unmeasured");
        Instant start = session.metadata().startedAt();
        session.addEvent(action("op-9", TraceEventType.ACTION_STARTED, TraceStatus.STARTED, start.plusMillis(10), null));
        // A projected log entry without a measurement marker: the duration is unknown, not zero.
        session.addEvent(action("op-9", TraceEventType.ACTION_PASSED, TraceStatus.PASSED, start.plusMillis(20), null).toBuilder()
                .attribute(TraceReportSupport.DURATION_MEASURED_ATTRIBUTE, "false").build());
        session.finishPassed();

        StepTimelineModel.Row row = StepTimelineModel.of(session).rows.get(0);
        assertNull(row.duration);
        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("<span class=\"tl-sr\">not measured</span>"));
        assertTrue(html.contains("tl-bar passed unmeasured"));
    }

    @Test
    void whyItFailedNamesTheFailedOperationAndOnlyCorrelatesTheFailedRequest() {
        UiTestLensSession session = failedCheckout();
        StepTimelineModel model = StepTimelineModel.of(session);
        FailureExplanation explanation = FailureExplanation.of(session, model, 500);

        assertNotNull(explanation.failedRow);
        assertEquals(StepTimelineModel.Kind.ASSERTION, explanation.failedRow.kind);
        assertEquals("Checkout", explanation.failedStep.name());
        assertEquals("POST /api/orders → 500", explanation.failedRequest.networkName());
        assertTrue(explanation.sentencePlain.startsWith("Order confirmation never became visible within 5.0 s."),
                explanation.sentencePlain);
        assertFalse(explanation.sentencePlain.contains("POST /api/orders"),
                "the headline describes the failed operation; a request seen in the same step is context, not the headline");
        assertEquals(FailureExplanation.NetworkRelation.TIME_CORRELATION, explanation.relation);
        assertFalse(explanation.sentencePlain.toLowerCase(java.util.Locale.ROOT).contains("because"),
                "a time-correlated request is never presented as the cause");

        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("Why it failed"));
        assertTrue(html.contains("First failed request"));
        assertTrue(html.contains("Time correlation only, not a confirmed cause."));
        assertTrue(html.indexOf("<dt>Failed assertion</dt>") < html.indexOf("<dt>First failed request</dt>"),
                "the failed operation is described before any network observation");
        assertTrue(html.contains("Copy failure summary"));
        assertTrue(html.contains("<pre id=\"tl-copy-text\" hidden>"));
        assertFalse(html.contains("Final Failure Summary"), "no competing failure panel");
    }

    @Test
    void everyOptionHasAVisibleEffect() {
        UiTestLensSession session = failedCheckout();
        TraceHtmlExporter exporter = new TraceHtmlExporter();
        String defaults = exporter.export(session, TraceHtmlExportOptions.defaults());

        assertTrue(exporter.export(session, TraceHtmlExportOptions.builder().title("Nightly").build()).contains("<title>Nightly</title>"));
        assertTrue(defaults.contains("Raw JSON"));
        assertFalse(exporter.export(session, TraceHtmlExportOptions.builder().includeJsonPayload(false).build()).contains("Raw JSON"));
        assertTrue(defaults.contains("<details class=\"tl-diag\" data-diag=\"attributes\">"));
        assertFalse(exporter.export(session, TraceHtmlExportOptions.builder().includeAttributes(false).build()).contains("<details class=\"tl-diag\" data-diag=\"attributes\">"));
        assertFalse(exporter.export(session, TraceHtmlExportOptions.builder().compactTimeline(true).build()).contains("<details class=\"tl-diag\" data-diag=\"attributes\">"));
        assertTrue(defaults.contains("<h2>Failure summary</h2>") == TraceHtmlExportOptions.defaults().includeFailureSummary());
        assertFalse(exporter.export(session, TraceHtmlExportOptions.builder().includeFailureSummary(false).build()).contains("<h2>Failure summary</h2>"));
        assertTrue(exporter.export(session, TraceHtmlExportOptions.builder().includeEventTypeSummary(true).build()).contains("Event type summary"));
        assertFalse(exporter.export(session, TraceHtmlExportOptions.builder().includeEventTypeSummary(false).build()).contains("Event type summary"));
        String shortMessages = exporter.export(session, TraceHtmlExportOptions.builder().maxMessageLength(12).includeJsonPayload(false).build());
        String code = shortMessages.substring(shortMessages.indexOf("<pre class=\"tl-code\">"));
        code = code.substring(0, code.indexOf("</pre>"));
        assertFalse(code.contains("Order confirmation was not visible within 5000 ms"), code);
        assertTrue(exporter.export(session).contains("Order confirmation was not visible within 5000 ms"));
        String withoutArtifacts = exporter.export(session, TraceHtmlExportOptions.builder().includeArtifacts(false).build());
        assertFalse(withoutArtifacts.contains("Screenshot at failure"));
        assertTrue(defaults.contains("Screenshot at failure"));
    }

    @Test
    void layoutAndLegacyOptionsKeepTheirEffect(@TempDir Path directory) throws Exception {
        UiTestLensSession session = UiTestLensSession.start("Options");
        Instant start = session.metadata().startedAt();
        step(session, start, "s", TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Open shop", 0, null);
        session.addEvent(action("op-1", TraceEventType.ACTION_STARTED, TraceStatus.STARTED, start.plusMillis(10), null));
        session.addEvent(action("op-1", TraceEventType.ACTION_PASSED, TraceStatus.PASSED, start.plusMillis(60), Duration.ofMillis(50)));
        Path image = Files.write(directory.resolve("shot.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        session.attachArtifact(TraceArtifact.screenshot("shot", image));
        step(session, start, "s", TraceEventType.STEP_PASSED, TraceStatus.PASSED, "Open shop", 100, Duration.ofMillis(100));
        session.finishPassed();
        TraceHtmlExporter exporter = new TraceHtmlExporter();
        Path base = directory.resolve("report.html");

        String preview = Files.readString(exporter.exportTo(session, base, TraceHtmlExportOptions.builder().includeArtifactPreview(true).build()));
        String links = Files.readString(exporter.exportTo(session, base, TraceHtmlExportOptions.builder().includeArtifactPreview(false).build()));
        assertTrue(preview.contains("<img src=\"shot.png\""), "preview shows images");
        assertFalse(links.contains("<img src=\"shot.png\""), "no inline images without preview");
        assertTrue(links.contains("<ul class=\"tl-gallery-links\">"), "screenshots are listed as links instead");
        assertFalse(links.contains("src=\"shot.png\""), "the screenshot is not rendered anywhere without preview");

        String collapsedStep = "data-kind=\"step\" data-failed=\"false\" data-retried=\"false\" data-search=\"open shop\"><details>";
        String openStep = "data-kind=\"step\" data-failed=\"false\" data-retried=\"false\" data-search=\"open shop\"><details open>";
        assertTrue(exporter.export(session, TraceHtmlExportOptions.builder().collapsePassedEvents(true).build())
                .contains(collapsedStep), "passed steps start collapsed");
        assertTrue(exporter.export(session, TraceHtmlExportOptions.builder().collapsePassedEvents(false).build())
                .contains(openStep), "passed steps of a passed test stay open when not collapsed");

        assertTrue(exporter.export(session, TraceHtmlExportOptions.builder().includeDurationSummary(true).build())
                .contains("Total event duration"));
        assertFalse(exporter.export(session, TraceHtmlExportOptions.builder().includeDurationSummary(false).build())
                .contains("Total event duration"));

        String grouped = exporter.export(session, TraceHtmlExportOptions.builder().groupTimelineByCategory(true).build());
        String flat = exporter.export(session, TraceHtmlExportOptions.builder().groupTimelineByCategory(false).build());
        assertTrue(grouped.contains("<h3>Actions</h3>") || grouped.contains("<h3>Steps</h3>"), "timeline grouped by category");
        assertFalse(flat.contains("<h3>Actions</h3>"));

        UiTestLensSession failed = UiTestLensSession.start("Stack");
        failed.finishFailed(new IllegalStateException("stacked"));
        TraceEvent finished = failed.events().stream().filter(event -> event.type() == TraceEventType.SESSION_FINISHED).findFirst().orElseThrow();
        boolean stackStored = finished.failure() != null && finished.failure().stackTrace() != null && !finished.failure().stackTrace().isBlank();
        String withStacks = exporter.export(failed, TraceHtmlExportOptions.builder().includeStackTraces(true).build());
        String withoutStacks = exporter.export(failed, TraceHtmlExportOptions.builder().includeStackTraces(false).build());
        assertFalse(withoutStacks.contains("<summary>Full stack trace</summary>"));
        assertEquals(stackStored, withStacks.contains("<summary>Full stack trace</summary>"),
                "the stack disclosure follows the option and only appears when a stack was stored");
    }

    @Test
    void passedReportShowsGalleryAndRowThumbnailsOnlyWhenScreenshotsExist(@TempDir Path directory) throws Exception {
        UiTestLensSession withShots = UiTestLensSession.start("With screenshots");
        Instant start = withShots.metadata().startedAt();
        Path image = Files.write(directory.resolve("product-list.png"), new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        step(withShots, start, "s", TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Open shop", 0, null);
        withShots.attachArtifact(TraceArtifact.screenshot("product-list", image));
        step(withShots, start, "s", TraceEventType.STEP_PASSED, TraceStatus.PASSED, "Open shop", 5_000, Duration.ofMillis(5_000));
        withShots.finishPassed();
        assertTrue(Files.exists(image));
        Path report = new TraceHtmlExporter().exportTo(withShots, directory.resolve("report.html"));
        String html = Files.readString(report);
        assertTrue(html.contains("id=\"tl-gallery-title\">Screenshots</h2>"), "gallery for a passed test with screenshots");
        assertTrue(html.contains("<img src=\"product-list.png\""));
        int stepNode = html.indexOf("data-kind=\"step\"");
        int stepShots = html.indexOf("<details class=\"tl-diag\" data-diag=\"artifacts\"><summary>Screenshots <span class=\"tl-diag-count\">1</span>", stepNode);
        assertTrue(stepNode >= 0 && stepShots > stepNode, "the step carries its screenshot in a Screenshots accordion");
        assertTrue(html.indexOf("<img src=\"product-list.png\"", stepShots) > stepShots, "with a thumbnail");

        UiTestLensSession plain = UiTestLensSession.start("Without screenshots");
        plain.finishPassed();
        String plainHtml = new TraceHtmlExporter().export(plain);
        assertFalse(plainHtml.contains("tl-gallery-title"));
        assertFalse(plainHtml.contains("data-diag=\"artifacts\""));
        assertFalse(plainHtml.contains("<img src="), "no screenshot is rendered when none was recorded");
        assertTrue(plainHtml.contains("Passed</span>"));
    }

    @Test
    void themesRenderTheirTokens() {
        UiTestLensSession session = failedCheckout();
        for (HtmlReportTheme theme : HtmlReportTheme.values()) {
            String html = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder().theme(theme).build());
            assertTrue(html.contains("<meta name=\"color-scheme\""), theme.name());
            assertEquals(theme != HtmlReportTheme.DARK, html.contains("--page:#f4f5f7"), theme.name());
            assertEquals(theme != HtmlReportTheme.LIGHT, html.contains("--page:#0f141b"), theme.name());
            assertEquals(theme == HtmlReportTheme.AUTO, html.contains("@media (prefers-color-scheme: dark){:root{"), theme.name());
        }
    }

    @Test
    void reportsAreSelfContainedAndBranded() {
        UiTestLensSession session = failedCheckout();
        UiTestLensSession other = UiTestLensSession.start("Passed");
        other.finishPassed();
        TraceHtmlExporter exporter = new TraceHtmlExporter();
        for (String html : List.of(exporter.export(session), exporter.exportSuite(List.of(session, other)))) {
            assertTrue(html.contains(ReportBranding.FAVICON_LINK), "inline SVG favicon");
            assertTrue(html.contains("class=\"tl-logo"), "inline SVG logo");
            assertFalse(Pattern.compile("<link[^>]+href=\"(https?:)?//").matcher(html).find(), "no external stylesheet or icon");
            assertFalse(Pattern.compile("<script[^>]+src=").matcher(html).find(), "no external script");
            assertFalse(Pattern.compile("@import|url\\(\\s*['\"]?https?:").matcher(html).find(), "no remote CSS resources");
            assertFalse(html.contains("fetch("));
            assertFalse(Pattern.compile("(?i)(logo|favicon)[^\"']*\\.png").matcher(html).find(), "no raster logo references");
        }
    }

    @Test
    void suiteReportSeparatesFailedFlakyAndPassedTests() {
        UiTestLensSession failed = failedCheckout();
        UiTestLensSession flaky = UiTestLensSession.start("CheckoutTest.fillsContactDetails");
        flaky.addEvent(TraceEvent.builder(TraceEventType.RETRY, TraceStatus.WARNING, "Retry fill")
                .duration(Duration.ofMillis(300)).attribute("retry.action", "fill")
                .attribute("retry.exceptionType", "ElementNotInteractableException").build());
        flaky.finishPassed();
        UiTestLensSession passed = UiTestLensSession.start("CatalogTest.browsesProducts");
        passed.finishPassed();

        String html = new TraceHtmlExporter().exportSuite(List.of(passed, flaky, failed),
                TraceHtmlExportOptions.builder().title("checkout-tests").build());
        assertTrue(html.contains("1 failed"));
        assertTrue(html.contains("1 flaky"));
        assertTrue(html.contains("1 passed"));
        assertTrue(html.contains("Failed tests"));
        assertTrue(html.contains("Flaky tests"));
        assertTrue(html.contains("Slowest tests"));
        assertTrue(html.indexOf(">CheckoutTest.placesOrder<") < html.indexOf(">CheckoutTest.fillsContactDetails<"),
                "failed tests are listed before flaky ones");
        assertTrue(html.contains("Order confirmation never became visible"));
        assertTrue(html.contains("id=\"session-" + failed.id() + "\""), "legacy anchors stay");
    }

    @Test
    void everyNewlyRenderedFieldIsEscaped() {
        String evil = "<img src=x onerror=alert(1)>\"'";
        UiTestLensSession session = UiTestLensSession.start("Test " + evil,
                io.github.testlens.core.trace.RetryOutcomePolicy.REPORT_ONLY, 0,
                io.github.testlens.core.redaction.RedactionPolicy.disabled());
        Instant start = session.metadata().startedAt();
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.INFO, "Effective observability configuration")
                .attribute("runtime.browserName", "chrome" + evil).attribute("runtime.browserVersion", "1" + evil)
                .attribute("runtime.testRunner", "JUnit 5" + evil).build());
        step(session, start, "s" + evil, TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Step " + evil, 0, null);
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_STARTED, TraceStatus.STARTED, "a")
                .timestamp(start.plusMillis(5)).attribute("metadata.operationId", "o" + evil)
                .attribute("action", "locator.click" + evil).attribute("target.label", "Label " + evil)
                .attribute("metadata.locator", "By.cssSelector: " + evil).build());
        session.addEvent(TraceEvent.builder(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, "network")
                .timestamp(start.plusMillis(20)).attribute("uiEventType", "NETWORK_RESPONSE_RECORDED")
                .attribute("metadata.requestId", "r" + evil).attribute("metadata.method", "POST" + evil)
                .attribute("metadata.url", "/api/" + evil).attribute("metadata.status", "500").build());
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.WARNING, "pageHealth")
                .timestamp(start.plusMillis(25)).message("PAGE HEALTH FAILURE: " + evil)
                .attribute("metadata.pageHealth", "true").attribute("metadata.pageHealthUrl", "http://x/" + evil)
                .attribute("metadata.pageHealthCategory", "C" + evil).build());
        session.addEvent(TraceEvent.builder(TraceEventType.ACTION_FAILED, TraceStatus.FAILED, "a")
                .timestamp(start.plusMillis(30)).duration(Duration.ofMillis(25)).attribute("metadata.operationId", "o" + evil)
                .attribute("action", "locator.click" + evil).attribute("target.label", "Label " + evil)
                .failure(TraceFailure.from(new IllegalStateException("Failure " + evil + "\nsecond " + evil), true)).build());
        session.attachUrl("Link " + evil, io.github.testlens.core.trace.TraceArtifactType.CUSTOM_URL, "https://example.test/?" + evil);
        session.addEvent(TraceEvent.builder(TraceEventType.FAILURE_BUNDLE, TraceStatus.INFO, "Failure bundle: x")
                .attribute("component", "context" + evil).attribute("componentStatus", "CAPTURED")
                .attribute("path", "a/" + evil).attribute("archive", "b" + evil + ".zip").build());
        session.finishFailed(new IllegalStateException("Final " + evil));

        TraceHtmlExportOptions full = TraceHtmlExportOptions.builder().includeStackTraces(true).includeEventTypeSummary(true).build();
        for (String html : List.of(new TraceHtmlExporter().export(session, full),
                new TraceHtmlExporter().exportSuite(List.of(session), full))) {
            assertFalse(html.contains("<img src=x"), "raw markup from trace data");
            assertFalse(html.contains("onerror=alert(1)>\""), "attribute break-out");
            assertTrue(html.contains("&lt;img src=x onerror=alert(1)&gt;"));
        }
    }

    @Test
    void everyRedirectHopKeepsItsOwnWaterfallRow() {
        UiTestLensSession session = UiTestLensSession.start("Redirects");
        Instant start = session.metadata().startedAt();
        String[][] hops = {{"0", "/case/redirect", ""}, {"0", "/case/redirect", "302"}, {"1", "/case/final", ""}, {"1", "/case/final", "200"}};
        int offset = 0;
        for (String[] hop : hops) {
            TraceEvent.Builder builder = TraceEvent.builder(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, "GET " + hop[1])
                    .timestamp(start.plusMillis(10 + offset++)).attribute("metadata.requestId", "10024.5")
                    .attribute("metadata.redirectCount", hop[0]).attribute("metadata.method", "GET")
                    .attribute("metadata.url", hop[1])
                    .attribute("uiEventType", hop[2].isEmpty() ? "NETWORK_REQUEST_RECORDED" : "NETWORK_RESPONSE_RECORDED");
            if (!hop[2].isEmpty()) builder.attribute("metadata.status", hop[2]);
            session.addEvent(builder.build());
        }
        session.finishPassed();
        String html = new TraceHtmlExporter().export(session);
        assertEquals(1, count(html, "<code>GET /case/redirect</code> <span class=\"tl-status passed\">302</span>"),
                "the redirect hop is stored once, as its own entry");
        assertEquals(1, count(html, "<code>GET /case/final</code> <span class=\"tl-status passed\">200</span>"),
                "the final hop is stored once, as its own entry");
        assertEquals(2, count(html, "<tr id=\"tl-tel-"), "the session telemetry view indexes both hops");
        assertTrue(html.contains("Background / Unassigned events"), "requests outside every step are not attributed to one");
    }

    private static int count(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) count++;
        return count;
    }

    private static UiTestLensSession failedCheckout() {
        UiTestLensSession session = UiTestLensSession.start("CheckoutTest.placesOrder");
        Instant start = session.metadata().startedAt();
        step(session, start, "step-c", TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Checkout", 0, null);
        session.addEvent(action("op-click", TraceEventType.ACTION_STARTED, TraceStatus.STARTED, start.plusMillis(100), null));
        session.addEvent(action("op-click", TraceEventType.ACTION_PASSED, TraceStatus.PASSED, start.plusMillis(400), Duration.ofMillis(300)));
        session.addEvent(TraceEvent.builder(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, "network")
                .timestamp(start.plusMillis(700)).attribute("uiEventType", "NETWORK_RESPONSE_RECORDED")
                .attribute("metadata.requestId", "r1").attribute("metadata.method", "POST")
                .attribute("metadata.url", "/api/orders").attribute("metadata.status", "500")
                .attribute("metadata.durationMs", "300").build());
        session.addEvent(TraceEvent.builder(TraceEventType.ASSERTION_STARTED, TraceStatus.STARTED, "Expect confirmation")
                .timestamp(start.plusMillis(450)).attribute("metadata.operationId", "op-expect")
                .attribute("action", "assertion.toBeVisible").attribute("target.label", "Order confirmation")
                .attribute("metadata.assertion", "toBeVisible").build());
        session.addEvent(TraceEvent.builder(TraceEventType.ASSERTION_FAILED, TraceStatus.FAILED, "Expect confirmation")
                .timestamp(start.plusMillis(5_450)).duration(Duration.ofMillis(5_000))
                .attribute("metadata.operationId", "op-expect").attribute("uiEventType", "ASSERTION_TIMED_OUT")
                .attribute("action", "assertion.toBeVisible").attribute("target.label", "Order confirmation")
                .attribute("metadata.assertion", "toBeVisible").attribute("metadata.configuredTimeout", "PT5S")
                .failure(TraceFailure.from(new AssertionError("Order confirmation was not visible within 5000 ms"), false))
                .build());
        step(session, start, "step-c", TraceEventType.STEP_FAILED, TraceStatus.FAILED, "Checkout", 5_500, Duration.ofMillis(5_500));
        session.finishFailed(new AssertionError("Order confirmation was not visible within 5000 ms"));
        return session;
    }

    private static void step(UiTestLensSession session, Instant start, String id, TraceEventType type, TraceStatus status,
                             String name, long atMillis, Duration duration) {
        TraceEvent.Builder builder = TraceEvent.builder(type, status, name).timestamp(start.plusMillis(atMillis))
                .attribute("metadata.operationId", id);
        if (duration != null) builder.duration(duration);
        session.addEvent(builder.build());
    }

    private static TraceEvent action(String id, TraceEventType type, TraceStatus status, Instant at, Duration duration) {
        TraceEvent.Builder builder = TraceEvent.builder(type, status, "Click save").timestamp(at)
                .attribute("metadata.operationId", id).attribute("action", "locator.click")
                .attribute("target.label", "Save").attribute("metadata.locator", "By.id: save");
        if (duration != null) builder.duration(duration);
        return builder.build();
    }
}
