package io.github.testlens.core.trace.export;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceFailureDetails;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The test execution is the narrative of the report; observability data is attached to it as context. */
class StepCentricReportTest {
    @Test
    void failedWaitAnswersWhatWhereExpectedObservedAndWhyBeforeAnyNetworkData() {
        Trace trace = new Trace("LoginTest.loginAfterSmsPassReset");
        trace.stepStart("step-1", "Login / form-ready", 0);
        trace.request("r-css", "GET", "/css", 200, "", "stylesheet", 300, true);
        trace.failedWait("op-1", 100, 15_112, new IllegalStateException(
                "Timed out waiting for element visible", new java.util.concurrent.TimeoutException("15000 ms elapsed")));
        trace.stepEnd("step-1", "Login / form-ready", 15_200, TraceStatus.FAILED);
        UiTestLensSession session = trace.failed(new IllegalStateException("Managed auth state login failed"));
        StepTimelineModel model = StepTimelineModel.of(session);
        FailureExplanation explanation = FailureExplanation.of(session, model, 500);

        assertNotNull(explanation.failedRow);
        assertFalse(explanation.sentencePlain.contains("/css"), "the headline is about the operation, not a request");
        List<String> terms = explanation.facts.stream().map(FailureExplanation.Fact::term).toList();
        // What the test tried, on which element, what it expected, what was observed, why it failed, then the network.
        assertEquals(List.of("Failed wait", "Failed step", "Action", "Locator", "Expected", "Timeout", "Elapsed", "Outcome",
                "Last observed state", "Cause chain", "First failed request"), terms);
        Map<String, String> facts = new LinkedHashMap<>();
        explanation.facts.forEach(fact -> facts.put(fact.term(), fact.plainValue()));
        assertEquals("waitUntilVisible", facts.get("Action"));
        assertEquals("By.cssSelector: input[type='email']", facts.get("Locator"));
        assertEquals("element visible", facts.get("Expected"));
        assertEquals("15000 ms", facts.get("Timeout"));
        assertEquals("15012 ms", facts.get("Elapsed"));
        assertEquals("TIMEOUT", facts.get("Outcome"));
        assertTrue(facts.get("Last observed state").contains("Element present, not visible"), facts.get("Last observed state"));
        assertEquals("Element present, not visible · matched elements: 1 · first match visible: no", facts.get("Last observed state"));
        assertTrue(facts.get("Cause chain").contains("TimeoutException"), facts.get("Cause chain"));
        assertTrue(facts.get("First failed request").contains("time correlation only"), facts.get("First failed request"));

        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("Time correlation only, not a confirmed cause."));
        assertFalse(html.contains("During the same step"));
        assertEquals(List.of(), ReportLinkChecker.problems(html, java.nio.file.Path.of(".").toAbsolutePath()));
    }

    @Test
    void failureOfALaterOperationNeverLendsItsDiagnosticsToTheFirstFailedOne() {
        Trace trace = new Trace("Caught failure");
        trace.failedAction("op-1", "click", "By.id: cookie-banner", 0, 40);
        trace.selector = "By.id: order";
        trace.failedWait("op-2", 100, 15_112, new IllegalStateException("timeout"));
        Map<String, String> facts = facts(trace.failed(new OperationFailure("waitUntilVisible", "By.id: order", "15012")));

        assertEquals("click", facts.get("Action"));
        assertEquals("By.id: cookie-banner", facts.get("Locator"));
        assertEquals("40 ms", facts.get("Elapsed"), "the duration of the click itself");
        for (String foreign : List.of("Expected", "Timeout", "Outcome", "Last observed state")) {
            assertFalse(facts.containsKey(foreign), foreign + " belongs to the other operation: " + facts);
        }

        // The same call repeated: the final failure describes the second one.
        Trace repeated = new Trace("Same call twice");
        repeated.failedAction("op-1", "click", "By.id: order", 0, 40);
        repeated.failedAction("op-2", "click", "By.id: order", 100, 900);
        assertFalse(facts(repeated.failed(new OperationFailure("click", "By.id: order", "800"))).containsKey("Last observed state"));
    }

    @Test
    void finalFailureCompletesTheOperationItDescribes() {
        Trace trace = new Trace("Wrapped action");
        trace.failedAction("op-1", "click", "By.id: order", 0, 40);
        Map<String, String> facts = facts(trace.failed(new OperationFailure("click", "By.id: order", "39")));

        assertEquals("element visible", facts.get("Expected"));
        assertEquals("15000 ms", facts.get("Timeout"));
        assertEquals("Element not found · matched elements: 0", facts.get("Last observed state"));
    }

    private static Map<String, String> facts(UiTestLensSession session) {
        Map<String, String> facts = new LinkedHashMap<>();
        FailureExplanation.of(session, StepTimelineModel.of(session), 500).facts
                .forEach(fact -> facts.put(fact.term(), fact.plainValue()));
        return facts;
    }

    @Test
    void retriesInsideALifecycleStageCountForTheStageAndItsStep() {
        Trace trace = new Trace("Stage retries");
        trace.stepStart("step-1", "Sign in", 0);
        trace.stage("stage-1", "LOGIN", 10, TraceStatus.STARTED, null);
        trace.session.addEvent(TraceEvent.builder(TraceEventType.ACTION_STARTED, TraceStatus.STARTED, "Click")
                .timestamp(trace.start.plusMillis(20)).attribute("metadata.operationId", "op-1")
                .attribute("action", "locator.click").build());
        trace.session.addEvent(TraceEvent.builder(TraceEventType.RETRY, TraceStatus.INFO, "retry")
                .timestamp(trace.start.plusMillis(30)).duration(Duration.ofMillis(5)).attribute("uiEventType", "LOCATOR_RETRY")
                .attribute("metadata.operationId", "op-1").attribute("metadata.retryKind", "recovery").build());
        trace.session.addEvent(TraceEvent.builder(TraceEventType.ACTION_PASSED, TraceStatus.PASSED, "Click")
                .timestamp(trace.start.plusMillis(60)).duration(Duration.ofMillis(40)).attribute("metadata.operationId", "op-1")
                .attribute("action", "locator.click").build());
        trace.stage("stage-1", "LOGIN", 80, TraceStatus.PASSED, null);
        trace.stepEnd("step-1", "Sign in", 90, TraceStatus.PASSED);
        StepTimelineModel.Row step = StepTimelineModel.of(trace.passed()).roots.get(0);

        assertEquals(StepTimelineModel.Kind.STAGE, step.children.get(0).kind);
        assertEquals(1, step.children.get(0).retries());
        assertEquals(1, step.retries());
        assertEquals(Duration.ofMillis(5), step.retryTimeLost());
    }

    @Test
    void waitStateHistoryIsShownAsChangesWithOffsets() {
        Trace trace = new Trace("History");
        trace.stepStart("step-1", "Login", 0);
        trace.failedWait("op-1", 100, 15_112, new IllegalStateException("timeout"));
        trace.stepEnd("step-1", "Login", 15_200, TraceStatus.FAILED);
        String html = new TraceHtmlExporter().export(trace.failed(new IllegalStateException("timeout")));

        int history = html.indexOf("<h4>State history</h4>");
        assertTrue(history > 0);
        String list = html.substring(history, html.indexOf("</ol>", history));
        assertEquals(5, count(list, "<li"), "the start, three state changes and the terminal outcome");
        assertTrue(list.indexOf("00.000 s</span>Waiting for element visible") < list.indexOf("00.420 s</span>Element present, not visible"));
        assertTrue(list.indexOf("00.420 s</span>Element present, not visible") < list.indexOf("02.180 s</span>Element detached"));
        assertTrue(list.contains("03.010 s</span>Element present, not visible"));
        assertTrue(list.contains("15.012 s</span>Timeout"));
        assertTrue(html.contains("Only state changes are recorded, not every poll."));
    }

    @Test
    void failedPathIsOpenPassedStepsAreOneLineAndOrderIsExecutionOrder() {
        Trace trace = new Trace("Order");
        trace.stepStart("s1", "Open shop", 0);
        trace.passedAction("a1", 10, 60);
        trace.stepStart("s1a", "Accept cookies", 100);
        trace.passedAction("a2", 110, 140);
        trace.stepEnd("s1a", "Accept cookies", 150, TraceStatus.PASSED);
        trace.stepEnd("s1", "Open shop", 200, TraceStatus.PASSED);
        trace.stepStart("s2", "Checkout", 300);
        trace.failedWait("w1", 310, 1_310, new IllegalStateException("timeout"));
        trace.stepEnd("s2", "Checkout", 1_400, TraceStatus.FAILED);
        String html = new TraceHtmlExporter().export(trace.failed(new IllegalStateException("timeout")));

        Matcher nodes = Pattern.compile("data-kind=\"(step|action|wait)\" data-failed=\"(true|false)\" data-retried=\"false\" "
                + "data-search=\"([^\"]*)\"><details( open)?>").matcher(html);
        StringBuilder order = new StringBuilder();
        while (nodes.find()) {
            order.append(nodes.group(1)).append(':').append(nodes.group(3).split(" ")[0]).append(nodes.group(4) == null ? "" : "+open").append(' ');
        }
        assertEquals("step:open action:click step:accept action:click step:checkout+open wait:waituntilvisible+open",
                order.toString().trim(), "steps and operations in execution order; only the failed path is open");
        assertTrue(html.indexOf("data-search=\"accept cookies") > html.indexOf("data-search=\"open shop"));
        // The nested step is rendered inside its parent.
        int parent = html.indexOf("data-search=\"open shop");
        int child = html.indexOf("data-search=\"accept cookies");
        int sibling = html.indexOf("data-search=\"checkout");
        assertTrue(parent < child && child < sibling);
        assertTrue(html.contains("<span class=\"tl-counter\">2 operations</span>"), "the parent step counts nested operations");
        assertTrue(html.contains("data-flow-action=\"expand\">Expand all</button>"));
        assertTrue(html.contains("data-flow-action=\"collapse\">Collapse all</button>"));
        assertTrue(html.contains("data-flow-toggle=\"failures\""));
        assertTrue(html.contains("data-flow-toggle=\"diagnostics\""));
        assertTrue(html.contains("data-flow-toggle=\"network\""));
        assertTrue(html.contains("data-flow-search"));
        Matcher search = Pattern.compile("data-kind=\"wait\" data-failed=\"true\" data-retried=\"false\" data-search=\"([^\"]*)\"").matcher(html);
        assertTrue(search.find());
        String indexed = search.group(1).replace("&#39;", "'");
        assertTrue(indexed.contains("waituntilvisible"), "search covers the operation: " + indexed);
        assertTrue(indexed.contains("by.cssselector: input[type='email']"), "and the selector: " + indexed);
        assertTrue(html.contains("data-search=\"checkout\""), "and the step name");
    }

    @Test
    void operationsOutsideStepsAreGroupedAsTechnicalContextNotInventedSteps() {
        Trace trace = new Trace("Loose");
        trace.passedAction("setup", 5, 20);
        trace.stepStart("s1", "Login", 100);
        trace.passedAction("a1", 110, 150);
        trace.stepEnd("s1", "Login", 200, TraceStatus.PASSED);
        trace.passedAction("teardown", 300, 320);
        String html = new TraceHtmlExporter().export(trace.passed());

        assertEquals(2, count(html, "<span class=\"tl-node-name\">Unassigned actions</span>"));
        assertTrue(html.contains("Before the first step &middot; outside every step"));
        assertTrue(html.contains("After the last step &middot; outside every step"));
        assertEquals(1, count(html, "data-kind=\"step\""), "no step is invented for the loose operations");

        Trace flat = new Trace("No steps");
        flat.passedAction("a1", 5, 20);
        String flatHtml = new TraceHtmlExporter().export(flat.passed());
        assertFalse(flatHtml.contains("Unassigned actions"), "a test without steps is a plain list of operations");
        assertEquals(1, count(flatHtml, "data-kind=\"action\""));
    }

    @Test
    void requestIsStoredOnceUnderTheStepThatStartedItAndReferencedElsewhere() {
        Trace trace = new Trace("Network");
        trace.stepStart("s1", "Search", 0);
        trace.passedAction("a1", 10, 400);
        trace.request("r1", "GET", "/api/search", 200, "200", "fetch", 250, false);
        // Starts in the first step and finishes in the second one.
        trace.requestSpanning("r2", "POST", "/api/slow", 300, 1_300, "500", "xhr");
        trace.stepEnd("s1", "Search", 500, TraceStatus.PASSED);
        trace.stepStart("s2", "Results", 1_000);
        trace.passedAction("a2", 1_100, 1_400);
        trace.stepEnd("s2", "Results", 1_500, TraceStatus.PASSED);
        trace.request("r3", "GET", "/beacon", 2_000, "204", "ping", 10, false);
        UiTestLensSession session = trace.passed();
        StepTimelineModel model = StepTimelineModel.of(session);

        StepTimelineModel.Row search = step(model, "Search");
        StepTimelineModel.Row results = step(model, "Results");
        assertEquals(2, search.network.size(), "both requests started while Search was open");
        assertEquals(0, results.network.size());
        assertEquals(1, results.networkRefs.size(), "the request that finished in Results is referenced there");
        assertEquals(1, model.unassignedNetwork.size());
        assertEquals("No step was open when the request started", model.unassignedNetwork.get(0).unassignedReason);

        String html = new TraceHtmlExporter().export(session);
        for (StepTimelineModel.Row request : model.networkRows) {
            assertEquals(1, count(html, "id=\"tl-net-" + request.ordinal + "\""), "one canonical place per request");
            assertEquals(1, count(html, "id=\"tl-tel-" + request.ordinal + "\""), "one telemetry row per request");
            assertTrue(html.contains("href=\"#tl-net-" + request.ordinal + "\""), "telemetry links to the step");
            assertTrue(html.contains("href=\"#tl-tel-" + request.ordinal + "\""), "the step links to telemetry");
        }
        assertTrue(html.contains("Network / BiDi <span class=\"tl-diag-count\">2 requests, 1 failed</span>"));
        assertTrue(html.contains("Started in another step and finished here:"));
        assertTrue(html.contains("Background / Unassigned events <span class=\"tl-diag-count\">1 request</span>"));
        assertTrue(html.contains("Session telemetry <span class=\"tl-diag-count\">3 requests, 1 failed</span>"));
        assertTrue(html.contains("<span class=\"tl-counter has-failed\" data-diag=\"network\">Network 2 &middot; 1 failed</span>"));
        assertEquals(List.of(), ReportLinkChecker.problems(html, java.nio.file.Path.of(".").toAbsolutePath()));
    }

    @Test
    void requestsAreAssignedByWhenTheBrowserObservedThemNotByWhenTheyWereProcessed() {
        Trace trace = new Trace("Backlog");
        // The browser runs on another machine whose clock is one hour ahead of the test's clock.
        long clockDifference = 3_600_000L;
        trace.stepStart("s1", "Search", 0);
        trace.observedResponse("r0", "/api/first", 100, 105, clockDifference);
        trace.stepEnd("s1", "Search", 500, TraceStatus.PASSED);
        trace.stepStart("s2", "Results", 600);
        // Observed by the browser during Search, but processed 600 ms later because of a backlog of events.
        trace.observedResponse("r1", "/api/late", 300, 900, clockDifference);
        trace.observedResponse("r2", "/api/results", 950, 1_000, clockDifference);
        trace.stepEnd("s2", "Results", 1_500, TraceStatus.PASSED);
        StepTimelineModel model = StepTimelineModel.of(trace.passed());

        assertEquals(List.of("GET /api/first → 200", "GET /api/late → 200"),
                step(model, "Search").network.stream().map(StepTimelineModel.Row::networkName).toList(),
                "the delayed event belongs to the step that was open when the request happened");
        assertEquals(List.of("GET /api/results → 200"),
                step(model, "Results").network.stream().map(StepTimelineModel.Row::networkName).toList());
        assertTrue(model.unassignedNetwork.isEmpty(), "a different browser clock does not push requests out of every step");
        StepTimelineModel.Row late = step(model, "Search").network.get(1);
        long offset = late.offset.toMillis();
        assertTrue(offset >= 270 && offset <= 300, "the request is placed at its own time on the session axis: " + offset + " ms");
    }

    @Test
    void sessionsThatOnlyShareANameAreNotPresentedAsAPassedTest() {
        // No runner identity was recorded, so nothing says the second session retried the first one.
        Trace chrome = new Trace("CheckoutTest.pays");
        chrome.stepStart("s1", "Pay", 0);
        chrome.failedWait("w1", 10, 500, new IllegalStateException("timeout"));
        chrome.stepEnd("s1", "Pay", 600, TraceStatus.FAILED);
        chrome.failed(new IllegalStateException("timeout"));
        Trace firefox = new Trace("CheckoutTest.pays");
        firefox.stepStart("s1", "Pay", 0);
        firefox.passedAction("a1", 10, 60);
        firefox.stepEnd("s1", "Pay", 100, TraceStatus.PASSED);
        firefox.passed();

        String html = new TraceHtmlExporter().exportSuite(List.of(chrome.session, firefox.session));

        int test = html.indexOf("data-kind=\"test\"");
        assertTrue(test > 0);
        String node = html.substring(html.lastIndexOf("<li", test), html.indexOf("</summary>", test));
        assertTrue(node.contains("tl-node is-test failed"), "one failed execution fails the group: " + node);
        assertTrue(node.contains("<span class=\"tl-status failed\">Failed</span>"), node);
        assertTrue(node.contains("2 executions &middot; 1 failed"), node);
    }

    @Test
    void requestSeenWhileStepsOfTwoThreadsAreOpenIsNotAttributedToEitherStep() {
        Trace trace = new Trace("Parallel in one session");
        trace.thread = "11";
        trace.stepStart("s1", "Thread A step", 0);
        trace.thread = "12";
        trace.stepStart("s2", "Thread B step", 50);
        trace.thread = "";
        trace.request("r1", "GET", "/shared", 200, "500", "fetch", 100, false);
        trace.thread = "11";
        trace.failedWait("w1", 100, 1_000, new IllegalStateException("timeout"));
        trace.stepEnd("s1", "Thread A step", 1_100, TraceStatus.FAILED);
        trace.thread = "12";
        trace.passedAction("a2", 120, 300);
        trace.stepEnd("s2", "Thread B step", 1_200, TraceStatus.PASSED);
        UiTestLensSession session = trace.failed(new IllegalStateException("timeout"));
        StepTimelineModel model = StepTimelineModel.of(session);

        assertEquals(1, model.unassignedNetwork.size());
        assertEquals("Steps of more than one thread were open when the request started",
                model.unassignedNetwork.get(0).unassignedReason);
        assertNull(model.unassignedNetwork.get(0).owner);
        assertTrue(step(model, "Thread A step").network.isEmpty());
        assertTrue(step(model, "Thread B step").network.isEmpty());
        // The operation of thread B is nested in the step of thread B even though thread A's step is still open.
        StepTimelineModel.Row threadB = step(model, "Thread B step");
        assertEquals(1, threadB.children.size());
        assertEquals(StepTimelineModel.Kind.ACTION, threadB.children.get(0).kind);
        FailureExplanation explanation = FailureExplanation.of(session, model, 500);
        assertEquals(FailureExplanation.NetworkRelation.TIME_CORRELATION, explanation.relation,
                "a request nobody owns is never upgraded to potentially related");
    }

    @Test
    void failedRequestOverlappingTheFailedOperationIsOnlyPotentiallyRelated() {
        Trace trace = new Trace("Relation");
        trace.stepStart("s1", "Checkout", 0);
        trace.request("r-early", "GET", "/css", 20, "", "stylesheet", 30, true);
        trace.requestSpanning("r-api", "POST", "/api/orders", 400, 700, "500", "xhr");
        trace.failedWait("w1", 300, 5_300, new IllegalStateException("timeout"));
        trace.stepEnd("s1", "Checkout", 5_400, TraceStatus.FAILED);
        UiTestLensSession session = trace.failed(new IllegalStateException("timeout"));
        FailureExplanation explanation = FailureExplanation.of(session, StepTimelineModel.of(session), 500);

        assertEquals("POST /api/orders → 500", explanation.failedRequest.networkName(),
                "the request that overlapped the failed operation is preferred over an earlier unrelated failure");
        assertEquals(FailureExplanation.NetworkRelation.POTENTIALLY_RELATED, explanation.relation);
        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("<dt>Related network observation</dt>"));
        assertTrue(html.contains("Potentially related: it overlapped the failed operation. Not a confirmed cause."));
        assertFalse(html.toLowerCase(java.util.Locale.ROOT).contains("confirmed cause: "), "no request is declared the cause");
    }

    @Test
    void withoutNetworkDataSeleniumDiagnosticsAreCompleteAndNoNetworkSectionIsInvented() {
        Trace trace = new Trace("No BiDi");
        trace.stepStart("s1", "Login", 0);
        trace.failedWait("w1", 100, 15_112, new IllegalStateException("timeout"));
        trace.stepEnd("s1", "Login", 15_200, TraceStatus.FAILED);
        String html = new TraceHtmlExporter().export(trace.failed(new IllegalStateException("timeout")));

        assertTrue(html.contains("<dt>Locator</dt><dd><code>By.cssSelector: input[type=&#39;email&#39;]</code></dd>")
                || html.contains("<dt>Locator</dt><dd><code>By.cssSelector: input[type='email']</code></dd>"), "locator is shown");
        assertTrue(html.contains("<dt>Outcome</dt><dd>TIMEOUT</dd>"));
        assertFalse(html.contains("data-diag=\"network\"><summary>"), "no empty network accordion");
        assertFalse(html.contains("id=\"tl-telemetry\""), "no telemetry view without telemetry");
        assertFalse(html.contains("First failed request"));
        assertFalse(html.contains("Browser console"), "no section for data that was not recorded");
        assertTrue(html.contains("Network events <span class=\"tl-count\">0</span>"));
    }

    @Test
    void managedAuthStateFailureKeepsStageOperationAndRealCause() {
        Trace trace = new Trace("LoginTest.loginAfterSmsPassReset");
        trace.stage("stage-1", "LOGIN", 0, TraceStatus.STARTED, null);
        trace.stepStart("step-1", "Logowanie: form-ready", 20);
        trace.failedWait("op-1", 100, 15_112, new IllegalStateException("timeout"));
        trace.stepEnd("step-1", "Logowanie: form-ready", 15_200, TraceStatus.FAILED);
        RuntimeException source = new IllegalStateException("Element <input[type='email']> was not visible after 15000 ms",
                new java.util.concurrent.TimeoutException("Expected condition failed"));
        AuthFailure wrapped = new AuthFailure("Managed auth state login failed", source);
        trace.stage("stage-1", "LOGIN", 15_300, TraceStatus.FAILED, wrapped);
        UiTestLensSession session = trace.failed(wrapped);
        StepTimelineModel model = StepTimelineModel.of(session);

        StepTimelineModel.Row stage = model.roots.get(0);
        assertEquals(StepTimelineModel.Kind.STAGE, stage.kind);
        assertEquals("Managed Auth State :: Login", stage.name());
        assertEquals(1, stage.children.size(), "the user's step is nested in the lifecycle stage");
        assertEquals("Logowanie: form-ready", stage.children.get(0).name());

        FailureExplanation explanation = FailureExplanation.of(session, model, 500);
        assertEquals(StepTimelineModel.Kind.WAIT, explanation.failedRow.kind, "the wrapper does not hide the failed operation");
        Map<String, String> facts = new LinkedHashMap<>();
        explanation.facts.forEach(fact -> facts.put(fact.term(), fact.plainValue()));
        assertEquals("Managed Auth State · LOGIN (LOGIN_FAILED)", facts.get("Lifecycle stage"));
        assertEquals("By.cssSelector: input[type='email']", facts.get("Locator"));

        TraceFailure terminal = session.events().stream().filter(event -> event.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow().failure();
        assertEquals(List.of(IllegalStateException.class.getName(), java.util.concurrent.TimeoutException.class.getName()),
                terminal.causes().stream().map(TraceFailure.Cause::exceptionType).toList());
        assertEquals("Expected condition failed", terminal.rootCause().orElseThrow().message());

        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("<span class=\"tl-kind\">Stage</span>"));
        assertTrue(html.contains("Managed Auth State :: Login"));
        assertTrue(html.contains("<dt>Lifecycle stage</dt>"));
        assertTrue(html.contains("TimeoutException"), "the root cause type is visible");
        assertTrue(html.contains("Expected condition failed"));
    }

    @Test
    void failedRequestOfTheEnclosingStageIsATimeCorrelationAndNeverTheCause() {
        Trace trace = new Trace("LoginTest.loginAfterSmsPassReset");
        trace.stage("stage-1", "LOGIN", 0, TraceStatus.STARTED, null);
        // The login page and its stylesheet load while the stage is open, before the user's step starts.
        trace.request("css", "GET", "/css", 12, "", "stylesheet", 4, true);
        trace.stepStart("step-1", "Logowanie: form-ready", 20);
        trace.failedWait("op-1", 100, 15_112, new IllegalStateException("timeout"));
        trace.stepEnd("step-1", "Logowanie: form-ready", 15_200, TraceStatus.FAILED);
        AuthFailure wrapped = new AuthFailure("Managed auth state login failed", new IllegalStateException("not visible"));
        trace.stage("stage-1", "LOGIN", 15_300, TraceStatus.FAILED, wrapped);
        UiTestLensSession session = trace.failed(wrapped);
        StepTimelineModel model = StepTimelineModel.of(session);

        StepTimelineModel.Row stage = model.roots.get(0);
        assertEquals(List.of("GET /css → failed"), stage.network.stream().map(StepTimelineModel.Row::networkName).toList(),
                "the request belongs to the stage that was open, not to the step that started later");
        assertTrue(step(model, "Logowanie: form-ready").network.isEmpty());

        FailureExplanation explanation = FailureExplanation.of(session, model, 500);
        assertEquals(FailureExplanation.NetworkRelation.TIME_CORRELATION, explanation.relation);
        assertFalse(explanation.sentencePlain.contains("/css"), "the headline explains the operation: " + explanation.sentencePlain);
        List<String> terms = explanation.facts.stream().map(FailureExplanation.Fact::term).toList();
        assertTrue(terms.indexOf("Action") < terms.indexOf("First failed request"), "the operation comes before the request: " + terms);
        String request = explanation.facts.stream().filter(fact -> fact.term().equals("First failed request"))
                .findFirst().orElseThrow().plainValue();
        assertTrue(request.contains("GET /css") && request.contains("time correlation only"), request);
    }

    @Test
    void failureOutsideTheLensBoundaryIsLabelledInsteadOfGuessed() {
        Trace trace = new Trace("Raw WebDriver");
        trace.stage("stage-1", "LOGIN", 0, TraceStatus.STARTED, null);
        trace.request("r1", "GET", "/css", 100, "", "stylesheet", 20, true);
        RuntimeException source = new IllegalStateException("Expected condition failed: waiting for visibility of element",
                new java.util.concurrent.TimeoutException("tried for 15 seconds"));
        AuthFailure wrapped = new AuthFailure("Managed auth state login failed", source);
        trace.stage("stage-1", "LOGIN", 15_000, TraceStatus.FAILED, wrapped);
        UiTestLensSession session = trace.failed(wrapped);
        FailureExplanation explanation = FailureExplanation.of(session, StepTimelineModel.of(session), 500);

        assertNull(explanation.failedRow, "no Lens operation failed");
        List<String> terms = explanation.facts.stream().map(FailureExplanation.Fact::term).toList();
        assertTrue(terms.contains("Lifecycle stage"), terms.toString());
        assertTrue(terms.contains("Cause chain"), terms.toString());
        assertTrue(terms.contains("Observability"), terms.toString());
        assertFalse(terms.contains("Locator"), "no locator is invented for a command Lens did not observe");
        assertFalse(terms.contains("Last observed state"));
        assertTrue(terms.indexOf("Cause chain") < terms.indexOf("First failed request"),
                "the real exception comes before the network observation");
        String html = new TraceHtmlExporter().export(session);
        assertTrue(html.contains("ran outside the Lens observability boundary"));
        assertTrue(html.contains("Expected condition failed: waiting for visibility of element"));
        assertTrue(html.contains("No Test Lens operation was recorded inside this stage."));
    }

    @Test
    void secretsInExceptionMessagesCausesAndSelectorsAreRedactedEverywhere() {
        String secret = "hunter2-secret";
        UiTestLensSession session = UiTestLensSession.start("Redaction", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.builder().secret(secret).build());
        Trace trace = new Trace(session);
        trace.stepStart("s1", "Login", 0);
        trace.selector = "By.cssSelector: input[data-user='" + secret + "']";
        trace.failedWait("w1", 100, 1_100, new IllegalStateException("typed " + secret,
                new IllegalArgumentException("cause carries " + secret)));
        trace.stepEnd("s1", "Login", 1_200, TraceStatus.FAILED);
        session.finishFailed(new IllegalStateException("final " + secret, new RuntimeException("root " + secret)));

        String html = new TraceHtmlExporter().export(session);
        String json = session.exportJson();
        assertFalse(html.contains(secret), "no secret in the report");
        assertFalse(json.contains(secret), "no secret in the trace");
        assertTrue(html.contains("[REDACTED]"));
        assertTrue(json.contains("\"causes\""), "the cause chain is exported");
    }

    @Test
    void thousandsOfNetworkEventsStayBoundedAndAreNotDuplicated() {
        Trace trace = new Trace("Many requests");
        trace.stepStart("s1", "Load dashboard", 0);
        int requests = 4_000;
        for (int index = 0; index < requests; index++) {
            trace.request("r" + index, "GET", "/api/items/" + index, 10 + index, index % 500 == 0 ? "500" : "200", "fetch", 5, false);
        }
        trace.passedAction("a1", 5, 4_100);
        trace.stepEnd("s1", "Load dashboard", 5_000, TraceStatus.PASSED);
        UiTestLensSession session = trace.passed();

        long started = System.nanoTime();
        String html = new TraceHtmlExporter().export(session, TraceHtmlExportOptions.builder().includeJsonPayload(false).build());
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000L;

        assertEquals(requests, count(html, "\" id=\"tl-net-"), "each request is stored once in the flow");
        assertTrue(count(html, "class=\"tl-net is-ref ") <= 30, "an operation points to its requests instead of repeating them");
        assertTrue(html.contains(" more in the Network section of <a href=\"#tl-"));
        assertEquals(requests, count(html, "<tr id=\"tl-tel-"), "and indexed once in telemetry");
        assertTrue(html.contains("Network / BiDi <span class=\"tl-diag-count\">" + requests + " requests, 8 failed</span>"));
        assertTrue(html.contains("<details class=\"tl-diag\" data-diag=\"network\"><summary>"), "telemetry starts collapsed");
        assertFalse(html.contains("<details class=\"tl-diag\" data-diag=\"network\" open"));
        assertTrue(elapsedMillis < 20_000, "rendering " + requests + " requests took " + elapsedMillis + " ms");
        assertTrue(html.length() < 4_000_000, "report size " + html.length());
        assertTrue(html.contains(requests + " network events are listed with the step that issued them"),
                "the technical timeline does not repeat them");
    }

    @Test
    void traceRecordedByAnEarlierVersionStillRenders() {
        // 0.7.0 events: no thread stamp, the internal wait action name, one event per poll, no operation metadata.
        UiTestLensSession session = UiTestLensSession.start("Old trace");
        Instant start = session.metadata().startedAt();
        session.addEvent(TraceEvent.builder(TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Login").timestamp(start)
                .attribute("metadata.operationId", "step-1").build());
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.STARTED, "Wait").timestamp(start.plusMillis(10))
                .attribute("uiEventType", "WAIT").attribute("action", "locator.wait")
                .attribute("metadata.operationId", "op-1").attribute("metadata.locator", "By.id: email").build());
        for (int poll = 0; poll < 5; poll++) {
            session.addEvent(TraceEvent.builder(TraceEventType.RETRY, TraceStatus.INFO, "poll").timestamp(start.plusMillis(20 + poll))
                    .attribute("uiEventType", "LOCATOR_RETRY").attribute("metadata.operationId", "op-1")
                    .attribute("metadata.retryKind", "poll").build());
        }
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.FAILED, "Wait").timestamp(start.plusMillis(3_010))
                .duration(Duration.ofMillis(3_000)).attribute("uiEventType", "WAIT").attribute("action", "locator.wait")
                .attribute("metadata.operationId", "op-1").attribute("metadata.locator", "By.id: email")
                .failure(new TraceFailure("Timed out", "io.github.testlens.selenium.locator.UiLocatorException", "", Map.of()))
                .build());
        session.addEvent(TraceEvent.builder(TraceEventType.STEP_FAILED, TraceStatus.FAILED, "Login").timestamp(start.plusMillis(3_020))
                .duration(Duration.ofMillis(3_020)).attribute("metadata.operationId", "step-1").build());
        session.finishFailed(new IllegalStateException("Timed out"));

        String html = new TraceHtmlExporter().export(session);
        String suite = new TraceHtmlExporter().exportSuite(List.of(session));
        assertTrue(html.contains("data-kind=\"wait\" data-failed=\"true\""));
        assertTrue(html.contains("<dt>Elapsed</dt><dd>3000 ms</dd>"), "the measured duration stands in for missing metadata");
        assertFalse(html.contains("<h4>Last observed state</h4>"), "no observation is invented for an old trace");
        assertFalse(html.contains("<h4>State history</h4>"));
        assertTrue(suite.contains("Test executions"));
        TraceFailure legacy = new TraceFailure("m", "T", "", Map.of());
        assertTrue(legacy.causes().isEmpty(), "the 0.7.0 constructor still works and has no causes");
    }

    @Test
    void suiteGroupsAttemptsUnderTheirTestAndOpensOnlyTheFailedAttempt() {
        Trace first = new Trace("LoginTest.login");
        first.session.describeAttempt("LoginTest#login", 1);
        first.stepStart("s1", "Login", 0);
        first.failedWait("w1", 10, 1_010, new IllegalStateException("timeout"));
        first.stepEnd("s1", "Login", 1_100, TraceStatus.FAILED);
        first.failed(new IllegalStateException("timeout"));
        Trace second = new Trace("LoginTest.login");
        second.session.describeAttempt("LoginTest#login", 2);
        second.stepStart("s1", "Login", 0);
        second.passedAction("a1", 10, 60);
        second.stepEnd("s1", "Login", 100, TraceStatus.PASSED);
        second.passed();
        Trace other = new Trace("CartTest.add");
        other.session.describeAttempt("CartTest#add", 1);
        other.stepStart("s1", "Add to cart", 0);
        other.passedAction("a1", 10, 60);
        other.stepEnd("s1", "Add to cart", 100, TraceStatus.PASSED);
        other.passed();

        String html = new TraceHtmlExporter().exportSuite(List.of(other.session, second.session, first.session));

        assertTrue(new TraceHtmlExporter().export(second.session).contains("<li class=\"tl-meta-attempt\">Attempt 2</li>"),
                "the report of a single execution says which attempt it is");
        assertFalse(new TraceHtmlExporter().export(new Trace("Unlabelled").passed()).contains("tl-meta-attempt\""),
                "no attempt is shown when the runner did not report one");
        assertEquals(2, count(html, "data-kind=\"test\""), "one node per test, not per execution");
        assertEquals(3, count(html, "data-kind=\"attempt\""));
        int login = html.indexOf("<span class=\"tl-kind\">Test</span><span class=\"tl-node-name\">LoginTest#login</span>");
        assertTrue(login > 0, "the test is named by its id");
        String loginNode = html.substring(login, html.indexOf("<span class=\"tl-kind\">Test</span>", login + 10) > 0
                ? html.indexOf("<span class=\"tl-kind\">Test</span>", login + 10) : html.length());
        assertTrue(loginNode.contains("2 attempts &middot; 1 failed"), "the test summarises its attempts");
        int attemptOne = loginNode.indexOf("<span class=\"tl-node-name\">Attempt 1</span>");
        int attemptTwo = loginNode.indexOf("<span class=\"tl-node-name\">Attempt 2</span>");
        assertTrue(attemptOne > 0 && attemptTwo > attemptOne, "attempts are in execution order");
        Matcher attempts = Pattern.compile("data-kind=\"attempt\" data-failed=\"(true|false)\" data-search=\"([^\"]*)\"><details( open)?>").matcher(html);
        StringBuilder states = new StringBuilder();
        while (attempts.find()) states.append(attempts.group(2).split(" ")[0]).append(attempts.group(2).contains("attempt 1") ? "1" : "")
                .append(attempts.group(2).contains("attempt 2") ? "2" : "").append('=').append(attempts.group(1))
                .append(attempts.group(3) == null ? "" : "+open").append(' ');
        assertTrue(states.toString().contains("attempt1=true+open"), states.toString());
        assertTrue(states.toString().contains("attempt2=false "), states.toString());
        assertTrue(loginNode.contains("tl-attempt-why"), "the failed attempt states why it failed without a click");
        assertEquals(List.of(), ReportLinkChecker.problems(html, java.nio.file.Path.of(".").toAbsolutePath()),
                "ids stay unique and every in-page link has a target when several sessions share one page");
    }

    @Test
    void parallelSessionsKeepTheirOwnStepsRequestsAndFailure() {
        Trace left = new Trace("ParallelTest.left");
        Trace right = new Trace("ParallelTest.right");
        left.session.describeAttempt("ParallelTest#left", 1);
        right.session.describeAttempt("ParallelTest#right", 1);
        // Both tests run at the same time on different threads, each with its own session.
        left.thread = "21";
        right.thread = "22";
        left.stepStart("s1", "Left step", 0);
        right.stepStart("s1", "Right step", 0);
        left.request("r1", "GET", "/left/data", 200, "500", "fetch", 100, false);
        right.request("r1", "GET", "/right/data", 200, "200", "fetch", 100, false);
        left.failedWait("w1", 50, 1_050, new IllegalStateException("left timeout"));
        right.passedAction("a1", 50, 150);
        left.stepEnd("s1", "Left step", 1_100, TraceStatus.FAILED);
        right.stepEnd("s1", "Right step", 300, TraceStatus.PASSED);
        left.failed(new IllegalStateException("left timeout"));
        right.passed();

        StepTimelineModel leftModel = StepTimelineModel.of(left.session);
        StepTimelineModel rightModel = StepTimelineModel.of(right.session);
        assertEquals(List.of("GET /left/data → 500"), step(leftModel, "Left step").network.stream().map(StepTimelineModel.Row::networkName).toList());
        assertEquals(List.of("GET /right/data → 200"), step(rightModel, "Right step").network.stream().map(StepTimelineModel.Row::networkName).toList());

        String html = new TraceHtmlExporter().exportSuite(List.of(left.session, right.session));
        int leftAttempt = html.indexOf("id=\"" + SuiteReportRenderer.executionAnchor(left.session) + "\"");
        int rightAttempt = html.indexOf("id=\"" + SuiteReportRenderer.executionAnchor(right.session) + "\"");
        assertTrue(leftAttempt > 0 && rightAttempt > 0);
        String leftFlow = html.substring(Math.min(leftAttempt, rightAttempt), Math.max(leftAttempt, rightAttempt));
        boolean leftFirst = leftAttempt < rightAttempt;
        assertEquals(leftFirst, leftFlow.contains("/left/data"), "a request appears only in the attempt of its own session");
        assertEquals(!leftFirst, leftFlow.contains("/right/data"));
        assertEquals(leftFirst, leftFlow.contains("left timeout"), "the failure is shown only for the test that failed");
        assertEquals(List.of(), ReportLinkChecker.problems(html, java.nio.file.Path.of(".").toAbsolutePath()));
    }

    private static StepTimelineModel.Row step(StepTimelineModel model, String name) {
        return model.rows.stream().filter(row -> row.kind == StepTimelineModel.Kind.STEP && row.name().equals(name))
                .findFirst().orElseThrow();
    }

    private static int count(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) count++;
        return count;
    }

    /** An exception that carries lifecycle details the way ManagedAuthStateException does. */
    private static final class AuthFailure extends RuntimeException implements TraceFailureDetails {
        AuthFailure(String message, Throwable cause) {
            super(message, cause);
        }

        @Override
        public Map<String, String> traceFailureDetails() {
            return Map.of("auth.stage", "LOGIN", "auth.reason", "LOGIN_FAILED");
        }
    }

    /** The exception a failed locator operation throws: it names the call and what was observed. */
    private static final class OperationFailure extends RuntimeException implements TraceFailureDetails {
        private final Map<String, String> details;

        OperationFailure(String apiMethod, String selector, String elapsedMs) {
            super(apiMethod + " failed");
            details = Map.of("operation.apiMethod", apiMethod, "operation.selector", selector, "operation.elapsedMs", elapsedMs,
                    "operation.expected", "element visible", "operation.timeoutMs", "15000", "operation.outcome", "TIMEOUT",
                    "operation.lastState", "NOT_FOUND", "operation.matchedElements", "0");
        }

        @Override
        public Map<String, String> traceFailureDetails() {
            return details;
        }
    }

    /** Builds a trace the way the runtime records it: started and terminal events that share an operation id. */
    private static final class Trace {
        final UiTestLensSession session;
        final Instant start;
        String thread = "";
        String selector = "By.cssSelector: input[type='email']";

        Trace(String name) {
            this(UiTestLensSession.start(name));
        }

        Trace(UiTestLensSession session) {
            this.session = session;
            this.start = session.metadata().startedAt();
        }

        private TraceEvent.Builder event(TraceEventType type, TraceStatus status, String name, long atMillis) {
            TraceEvent.Builder builder = TraceEvent.builder(type, status, name).timestamp(start.plusMillis(atMillis));
            if (!thread.isEmpty()) builder.attribute(TraceEvent.CONTEXT_THREAD, thread);
            return builder;
        }

        private final Map<String, Long> opened = new LinkedHashMap<>();

        void stepStart(String id, String name, long at) {
            opened.put(id, at);
            session.addEvent(event(TraceEventType.STEP_STARTED, TraceStatus.STARTED, name, at)
                    .attribute("metadata.operationId", id).build());
        }

        void stepEnd(String id, String name, long at, TraceStatus status) {
            session.addEvent(event(status == TraceStatus.FAILED ? TraceEventType.STEP_FAILED : TraceEventType.STEP_PASSED, status, name, at)
                    .duration(Duration.ofMillis(at - opened.getOrDefault(id, at)))
                    .attribute("metadata.operationId", id).build());
        }

        void passedAction(String id, long from, long to) {
            session.addEvent(event(TraceEventType.ACTION_STARTED, TraceStatus.STARTED, "Click", from)
                    .attribute("metadata.operationId", id).attribute("action", "locator.click")
                    .attribute("metadata.apiMethod", "click").attribute("target.label", "Save")
                    .attribute("metadata.locator", "By.id: save").build());
            session.addEvent(event(TraceEventType.ACTION_PASSED, TraceStatus.PASSED, "Click", to)
                    .duration(Duration.ofMillis(to - from)).attribute("metadata.operationId", id)
                    .attribute("action", "locator.click").attribute("metadata.apiMethod", "click")
                    .attribute("target.label", "Save").attribute("metadata.locator", "By.id: save").build());
        }

        /** A failed action: its event carries the raw exception, without operation details. */
        void failedAction(String id, String apiMethod, String locator, long from, long to) {
            session.addEvent(event(TraceEventType.ACTION_STARTED, TraceStatus.STARTED, apiMethod, from)
                    .attribute("metadata.operationId", id).attribute("action", "locator." + apiMethod)
                    .attribute("metadata.apiMethod", apiMethod).attribute("metadata.locator", locator).build());
            session.addEvent(event(TraceEventType.ACTION_FAILED, TraceStatus.FAILED, apiMethod, to)
                    .duration(Duration.ofMillis(to - from)).attribute("metadata.operationId", id)
                    .attribute("action", "locator." + apiMethod).attribute("metadata.apiMethod", apiMethod)
                    .attribute("metadata.locator", locator)
                    .failure(TraceFailure.from(new IllegalStateException("raw"), false)).build());
        }

        void failedWait(String id, long from, long to, Throwable failure) {
            session.addEvent(event(TraceEventType.CUSTOM, TraceStatus.STARTED, "Wait", from)
                    .attribute("uiEventType", "WAIT").attribute("metadata.operationId", id)
                    .attribute("action", "locator.waitUntilVisible").attribute("metadata.apiMethod", "waitUntilVisible")
                    .attribute("target.label", "Email").attribute("metadata.locator", selector)
                    .attribute("metadata.expected", "element visible").attribute("metadata.timeoutMs", "15000").build());
            session.addEvent(event(TraceEventType.CUSTOM, TraceStatus.FAILED, "Wait", to)
                    .duration(Duration.ofMillis(to - from)).attribute("uiEventType", "WAIT")
                    .attribute("metadata.operationId", id).attribute("action", "locator.waitUntilVisible")
                    .attribute("metadata.apiMethod", "waitUntilVisible").attribute("target.label", "Email")
                    .attribute("metadata.locator", selector).attribute("metadata.expected", "element visible")
                    .attribute("metadata.timeoutMs", "15000").attribute("metadata.elapsedMs", "15012")
                    .attribute("metadata.waitOutcome", "TIMEOUT").attribute("metadata.polls", "151")
                    .attribute("metadata.lastState", "NOT_VISIBLE").attribute("metadata.matchedElements", "1")
                    .attribute("metadata.firstMatchVisible", "false")
                    .attribute("metadata.stateHistory", "420=NOT_VISIBLE;2180=DETACHED;3010=NOT_VISIBLE")
                    .failure(TraceFailure.from(failure, false)).build());
        }

        /** A request recorded through its response, which carries the measured duration. */
        void request(String id, String method, String url, long respondedAt, String status, String resourceType,
                     long durationMillis, boolean failed) {
            TraceEvent.Builder builder = event(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, method + " " + url, respondedAt)
                    .attribute("uiEventType", failed ? "NETWORK_FAILURE_RECORDED" : "NETWORK_RESPONSE_RECORDED")
                    .attribute("metadata.requestId", id).attribute("metadata.method", method).attribute("metadata.url", url)
                    .attribute("metadata.resourceType", resourceType).attribute("metadata.durationMs", Long.toString(durationMillis));
            if (!status.isEmpty()) builder.attribute("metadata.status", status);
            session.addEvent(builder.build());
        }

        /** A request recorded through its request event and, later, its response. */
        void requestSpanning(String id, String method, String url, long sentAt, long respondedAt, String status, String resourceType) {
            session.addEvent(event(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, method + " " + url, sentAt)
                    .attribute("uiEventType", "NETWORK_REQUEST_RECORDED").attribute("metadata.requestId", id)
                    .attribute("metadata.method", method).attribute("metadata.url", url)
                    .attribute("metadata.resourceType", resourceType).build());
            session.addEvent(event(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, method + " " + url, respondedAt)
                    .attribute("uiEventType", "NETWORK_RESPONSE_RECORDED").attribute("metadata.requestId", id)
                    .attribute("metadata.method", method).attribute("metadata.url", url)
                    .attribute("metadata.resourceType", resourceType).attribute("metadata.status", status)
                    .attribute("metadata.durationMs", Long.toString(respondedAt - sentAt)).build());
        }

        /** A response whose browser timestamp differs from the moment the event was recorded in the trace. */
        void observedResponse(String id, String url, long observedAt, long recordedAt, long browserClockAhead) {
            session.addEvent(event(TraceEventType.NETWORK_EVENT, TraceStatus.INFO, "GET " + url, recordedAt)
                    .attribute("uiEventType", "NETWORK_RESPONSE_RECORDED").attribute("metadata.requestId", id)
                    .attribute("metadata.method", "GET").attribute("metadata.url", url).attribute("metadata.status", "200")
                    .attribute("metadata.resourceType", "fetch").attribute("metadata.durationMs", "20")
                    .attribute("metadata.observedAtEpochMs", Long.toString(start.toEpochMilli() + observedAt + browserClockAhead))
                    .build());
        }

        void stage(String id, String stage, long at, TraceStatus status, Throwable failure) {
            if (status == TraceStatus.STARTED) opened.put(id, at);
            String type = status == TraceStatus.STARTED ? "AUTH_STATE_STAGE_STARTED"
                    : status == TraceStatus.FAILED ? "AUTH_STATE_STAGE_FAILED" : "AUTH_STATE_STAGE_PASSED";
            TraceEvent.Builder builder = event(TraceEventType.CUSTOM, status, "Managed auth state stage", at)
                    .attribute("uiEventType", type).attribute("action", "auth.state.stage")
                    .attribute("metadata.stage", stage).attribute("metadata.operationId", "auth-stage:" + id);
            if (status != TraceStatus.STARTED) builder.duration(Duration.ofMillis(at - opened.getOrDefault(id, at)));
            if (failure != null) builder.failure(TraceFailure.from(failure, false));
            session.addEvent(builder.build());
        }

        UiTestLensSession failed(Throwable failure) {
            session.finishFailed(failure);
            return session;
        }

        UiTestLensSession passed() {
            session.finishPassed();
            return session;
        }
    }
}
