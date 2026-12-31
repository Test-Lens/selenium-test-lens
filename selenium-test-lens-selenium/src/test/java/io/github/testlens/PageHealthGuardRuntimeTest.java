package io.github.testlens;

import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.health.PageHealthCategory;
import io.github.testlens.selenium.health.PageHealthConfidence;
import io.github.testlens.selenium.health.PageHealthDiagnosis;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthGuard;
import io.github.testlens.selenium.health.PageHealthMode;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.health.PageHealthPolicy;
import io.github.testlens.selenium.health.PageHealthScope;
import io.github.testlens.selenium.health.PageHealthSignature;
import io.github.testlens.selenium.health.PageHealthSource;
import io.github.testlens.selenium.health.PageHealthState;
import io.github.testlens.selenium.locator.UiLocatorException;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.JavascriptException;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;

import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PageHealthGuardRuntimeTest {
    private static final Duration LOOKUP_TIMEOUT = Duration.ofSeconds(5);

    @Test
    void successPathIssuesNoProbeAndTheSameCommandsAsDisabled() {
        PageHealthFakeBrowser enabled = new PageHealthFakeBrowser();
        PageHealthFakeBrowser disabled = new PageHealthFakeBrowser();
        enabled.elementPresent = true;
        disabled.elementPresent = true;

        for (int i = 0; i < 50; i++) lens(enabled, PageHealthOptions.defaults()).locator(PageHealthFakeBrowser.submit()).resolve();
        for (int i = 0; i < 50; i++) lens(disabled, PageHealthOptions.disabled()).locator(PageHealthFakeBrowser.submit()).resolve();

        assertEquals(0, enabled.probes.get());
        assertEquals(disabled.totalCommands(), enabled.totalCommands(), enabled.commands + " vs " + disabled.commands);
    }

    @Test
    void browserErrorPageEndsALookupLongBeforeItsTimeout() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_NAME_NOT_RESOLVED");
        browser.currentUrl = "https://user:secret@shop.invalid/checkout?token=abc123#frag";
        TestLens lens = lens(browser, PageHealthOptions.defaults());
        UiTestLensSession session = lens.startSession("dns failure");

        long started = System.nanoTime();
        PageHealthException failure = assertThrows(PageHealthException.class,
                () -> lens.locator(PageHealthFakeBrowser.submit(), "Submit button").click());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

        assertTrue(elapsedMs < 2000, "detected after " + elapsedMs + " ms instead of waiting " + LOOKUP_TIMEOUT);
        PageHealthDiagnosis diagnosis = failure.diagnosis();
        assertEquals(PageHealthCategory.DNS_ERROR, diagnosis.category());
        assertEquals(PageHealthConfidence.CONFIRMED, diagnosis.confidence());
        assertEquals("ERR_NAME_NOT_RESOLVED", diagnosis.browserErrorCode());
        assertEquals(1, browser.probes.get());
        assertTrue(failure.getMessage().contains("Category: DNS_ERROR"), failure.getMessage());
        assertTrue(failure.getMessage().contains("Locator: Submit button"), failure.getMessage());
        String everything = failure.getMessage() + session.exportJson() + session.exportHtml();
        assertFalse(everything.contains("abc123"), "query values must not leak");
        assertFalse(everything.contains("secret@"), "user information must not leak");
        assertTrue(diagnosis.url().startsWith("https://shop.invalid/checkout"), diagnosis.url());
        assertTrue(session.exportJson().contains("PAGE HEALTH FAILURE"), session.exportJson());
        assertTrue(session.exportHtml().contains("PAGE HEALTH FAILURE"));
        assertEquals(1, pageHealthEvents(session, "FAIL_FAST"));
    }

    @Test
    void reportOnlyKeepsTheOriginalTimeoutAndReportsOncePerDocument() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.builder().mode(PageHealthMode.REPORT_ONLY)
                .probeInterval(Duration.ofMillis(50)).build(), Duration.ofMillis(600));
        UiTestLensSession session = lens.startSession("report only");

        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(PageHealthFakeBrowser.submit()).click());

        assertInstanceOf(TimeoutException.class, rootTimeout(failure), "the 0.5.2 timeout semantics are unchanged");
        assertTrue(browser.probes.get() >= 2, "probes: " + browser.probes.get());
        assertEquals(1, pageHealthEvents(session, "REPORT_ONLY"), "one warning per document");
    }

    @Test
    void disabledModeRunsNoProbeAndRecordsNoPageHealthEvent() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.disabled(), Duration.ofMillis(200));
        UiTestLensSession session = lens.startSession("disabled");

        assertThrows(UiLocatorException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).click());

        assertEquals(0, browser.probes.get());
        assertFalse(session.exportJson().contains("pageHealth"));
    }

    @Test
    void clientErrorsAreReportedOnlyUntilAStatusPolicyRequestsFailFast() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.status(404, "Not Found");

        assertThrows(UiLocatorException.class,
                () -> lens(browser, PageHealthOptions.defaults(), Duration.ofMillis(300)).locator(PageHealthFakeBrowser.submit()).click());
        PageHealthException failure = assertThrows(PageHealthException.class,
                () -> lens(browser, PageHealthOptions.builder().httpStatusPolicy(404, PageHealthPolicy.FAIL_FAST).build())
                        .locator(PageHealthFakeBrowser.submit()).click());

        assertEquals(404, failure.diagnosis().httpStatus().getAsInt());
        assertEquals(PageHealthSource.MAIN_DOCUMENT_HTTP_STATUS, failure.diagnosis().source());
    }

    @Test
    void scopesRestoreConfigurationAfterExceptionsNestingAndOutOfOrderClose() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.status(503, "Service Unavailable");
        TestLens lens = lens(browser, PageHealthOptions.builder().probeInterval(Duration.ofMillis(50)).build(),
                Duration.ofMillis(300));

        assertThrows(UiLocatorException.class, () -> {
            try (PageHealthScope ignored = lens.pageHealth().expectHttpStatus(503)) {
                lens.locator(PageHealthFakeBrowser.submit()).click();
            }
        }, "an expected 503 does not end the lookup early");
        assertThrows(PageHealthException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).click(),
                "the expectation is gone after the scope closed through an exception");

        PageHealthScope outer = lens.pageHealth().withMode(PageHealthMode.REPORT_ONLY);
        PageHealthScope inner = lens.pageHealth().withPolicy(PageHealthCategory.SERVICE_UNAVAILABLE, PageHealthPolicy.IGNORE);
        outer.close();
        assertEquals(PageHealthMode.FAIL_FAST, lens.pageHealth().options().mode());
        assertEquals(PageHealthPolicy.IGNORE, lens.pageHealth().options()
                .policyFor(PageHealthCategory.SERVICE_UNAVAILABLE, 503));
        inner.close();
        inner.close();
        assertEquals(PageHealthPolicy.FAIL_FAST, lens.pageHealth().options()
                .policyFor(PageHealthCategory.SERVICE_UNAVAILABLE, 503));
    }

    @Test
    void expectationIsNotProofAndAssertionsCheckTheRealState() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        TestLens lens = lens(browser, PageHealthOptions.defaults());

        assertThrows(AssertionError.class, () -> lens.pageHealth().assertUnhealthy(PageHealthCategory.HTTP_CLIENT_ERROR));
        assertThrows(AssertionError.class, () -> lens.pageHealth().assertHttpStatus(404));
        assertEquals(200, lens.pageHealth().assertHttpStatus(200).httpStatus().getAsInt());
        assertTrue(lens.pageHealth().isHealthy());

        browser.page = PageHealthFakeBrowser.status(404, "Not Found");
        assertEquals(PageHealthCategory.HTTP_CLIENT_ERROR,
                lens.pageHealth().assertUnhealthy(PageHealthCategory.HTTP_CLIENT_ERROR).category());
        assertThrows(PageHealthException.class, () -> lens.pageHealth().assertHealthy());
        assertEquals(PageHealthCategory.HTTP_CLIENT_ERROR, lens.pageHealth().check().category(),
                "check() follows the report-only policy for 404");
    }

    @Test
    void unknownIsNeitherHealthyNorAFailure() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.probeFailure = new JavascriptException("javascript disabled");
        TestLens lens = lens(browser, PageHealthOptions.defaults(), Duration.ofMillis(200));

        assertEquals(PageHealthState.UNKNOWN, lens.pageHealth().inspect().state());
        assertFalse(lens.pageHealth().isHealthy());
        assertThrows(AssertionError.class, () -> lens.pageHealth().assertHealthy());
        UiLocatorException failure = assertThrows(UiLocatorException.class,
                () -> lens.locator(PageHealthFakeBrowser.submit()).click());
        assertInstanceOf(TimeoutException.class, rootTimeout(failure), "a failing probe never replaces the timeout");
    }

    @Test
    void lostSessionKeepsTheOriginalExceptionAndCarriesTheClassification() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.lookupFailure = new NoSuchSessionException("invalid session id");
        TestLens lens = lens(browser, PageHealthOptions.defaults());
        UiTestLensSession session = lens.startSession("session lost");

        try (PageHealthScope ignored = lens.pageHealth().expectHttpStatus(500, 503)) {
            UiLocatorException failure = assertThrows(UiLocatorException.class,
                    () -> lens.locator(PageHealthFakeBrowser.submit()).click());
            NoSuchSessionException original = (NoSuchSessionException) findCause(failure, NoSuchSessionException.class);
            assertTrue(Arrays.stream(original.getSuppressed()).anyMatch(PageHealthException.class::isInstance));
        }
        assertTrue(session.exportJson().contains("\"metadata.pageHealthCategory\":\"SESSION_LOST\""),
                "an expected HTTP status never hides a lost session");
    }

    @Test
    void suspectedEvidenceNeedsAnExplicitConfidenceThresholdToFailFast() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.page("https://shop.example/", "502 Bad Gateway", -1, "502 Bad Gateway\nnginx",
                false, "", "t9");

        assertThrows(UiLocatorException.class,
                () -> lens(browser, PageHealthOptions.defaults(), Duration.ofMillis(200)).locator(PageHealthFakeBrowser.submit()).click());
        PageHealthException failure = assertThrows(PageHealthException.class,
                () -> lens(browser, PageHealthOptions.builder().failFastConfidence(PageHealthConfidence.SUSPECTED).build())
                        .locator(PageHealthFakeBrowser.submit()).click());
        assertTrue(failure.diagnosis().httpStatus().isEmpty());
    }

    @Test
    void ignoredUrlsAndCustomSignaturesAreApplied() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.status(500, "Internal Server Error");
        browser.page.put("href", "https://shop.example/error-tests/500");
        assertThrows(UiLocatorException.class, () -> lens(browser,
                PageHealthOptions.builder().ignoreUrl("/error-tests/").build(), Duration.ofMillis(200))
                .locator(PageHealthFakeBrowser.submit()).click());

        browser.page = PageHealthFakeBrowser.healthyPage();
        browser.page.put("matched", List.of("maintenance"));
        PageHealthException failure = assertThrows(PageHealthException.class, () -> lens(browser,
                PageHealthOptions.builder().signature(PageHealthSignature.builder("maintenance")
                        .visibleSelector("#maintenance").build()).build())
                .locator(PageHealthFakeBrowser.submit()).click());
        assertEquals(PageHealthCategory.CUSTOM_ERROR, failure.category());
        assertEquals(PageHealthSource.DOM_SIGNATURE, failure.diagnosis().source());
    }

    @Test
    void throttlingAndPerOperationBudgetBoundProbes() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        TestLens lens = lens(browser, PageHealthOptions.builder().probeInterval(Duration.ofMillis(50))
                .maxProbesPerOperation(3).build(), Duration.ofMillis(800));

        assertThrows(UiLocatorException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).click());

        assertTrue(browser.count("findElement") > 10, "polls: " + browser.count("findElement"));
        assertEquals(3, browser.probes.get(), "probes are capped per operation");
    }

    @Test
    void dynamicElementCostsAtMostOneProbePerInterval() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.elementAfterLookups = 4;
        TestLens lens = lens(browser, PageHealthOptions.defaults());

        lens.locator(PageHealthFakeBrowser.submit()).resolve();

        assertEquals(1, browser.probes.get());
    }

    @Test
    void canceledLookupRunsNoProbe() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.defaults(), Duration.ofMillis(100));

        Thread.currentThread().interrupt();
        try {
            assertThrows(RuntimeException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).resolve());
            assertEquals(0, browser.probes.get());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void recoveredPageIsNotPoisonedByAnEarlierUnhealthyDocument() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.builder().probeInterval(Duration.ofMillis(50)).build());
        assertThrows(PageHealthException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).click());

        browser.page = PageHealthFakeBrowser.healthyPage();
        browser.elementPresent = true;
        lens.locator(PageHealthFakeBrowser.submit()).resolve();
        assertTrue(lens.pageHealth().inspect().isHealthy());
    }

    @Test
    void spaErrorWithoutUrlChangeIsDetectedOnTheNextMiss() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        AtomicReference<Map<String, Object>> state = new AtomicReference<>(PageHealthFakeBrowser.healthyPage());
        browser.pageSupplier = state::get;
        TestLens lens = lens(browser, PageHealthOptions.builder().probeInterval(Duration.ofMillis(50))
                .signature(PageHealthSignature.builder("app-crash").visibleSelector("#fatal-error")
                        .category(PageHealthCategory.APPLICATION_ERROR).build())
                .policy(PageHealthCategory.APPLICATION_ERROR, PageHealthPolicy.FAIL_FAST).build());

        Map<String, Object> crashed = PageHealthFakeBrowser.healthyPage();
        crashed.put("matched", List.of("app-crash"));
        new Thread(() -> {
            try {
                Thread.sleep(150);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            state.set(crashed);
        }).start();

        PageHealthException failure = assertThrows(PageHealthException.class,
                () -> lens.locator(PageHealthFakeBrowser.submit()).click());
        assertEquals(PageHealthCategory.APPLICATION_ERROR, failure.category());
    }

    @Test
    void sessionsAreIsolated() {
        PageHealthFakeBrowser first = new PageHealthFakeBrowser();
        PageHealthFakeBrowser second = new PageHealthFakeBrowser();
        first.page = PageHealthFakeBrowser.status(503, "Service Unavailable");
        second.page = PageHealthFakeBrowser.status(503, "Service Unavailable");
        TestLens firstLens = lens(first, PageHealthOptions.defaults(), Duration.ofMillis(200));
        TestLens secondLens = lens(second, PageHealthOptions.defaults());

        try (PageHealthScope ignored = firstLens.pageHealth().expect(PageHealthCategory.SERVICE_UNAVAILABLE)) {
            assertThrows(UiLocatorException.class, () -> firstLens.locator(PageHealthFakeBrowser.submit()).click());
            assertThrows(PageHealthException.class, () -> secondLens.locator(PageHealthFakeBrowser.submit()).click());
        }
        assertTrue(secondLens.pageHealth().lastDiagnosis().orElseThrow().isUnhealthy());
        first.page = PageHealthFakeBrowser.healthyPage();
        assertTrue(firstLens.pageHealth().inspect().isHealthy());
    }

    @Test
    void assertionsEndWithOneFailedResultAndNoPassedEvent() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.status(502, "Bad Gateway");
        TestLens lens = lens(browser, PageHealthOptions.defaults());
        UiTestLensSession session = lens.startSession("assertion");

        assertThrows(PageHealthException.class, () -> lens.locator(PageHealthFakeBrowser.submit())
                .expect(UiAssertionOptions.builder().timeout(LOOKUP_TIMEOUT).pollInterval(Duration.ofMillis(20)).build())
                .toBeVisible());
        assertThrows(PageHealthException.class, () -> lens.expectPage(UiAssertionOptions.builder()
                .timeout(LOOKUP_TIMEOUT).pollInterval(Duration.ofMillis(20)).build()).toHaveTitle("Checkout"));

        String json = session.exportJson();
        assertEquals(0, countOccurrences(json, "ASSERTION_PASSED"), json);
        assertTrue(json.contains("Assertion ended by Page Health Guard"), json);
    }

    @Test
    void finishedLensStopsProbing() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.defaults(), Duration.ofMillis(100));
        lens.startSession("finish");
        lens.finishPassed();

        assertThrows(UiLocatorException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).resolve());
        assertEquals(0, browser.probes.get());
    }

    @Test
    void unhealthyLookupKeepsTheLookupMissAsCause() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.defaults());

        PageHealthException failure = assertThrows(PageHealthException.class,
                () -> lens.locator(PageHealthFakeBrowser.submit()).resolve());

        assertInstanceOf(NoSuchElementException.class, failure.getCause(), "the original lookup failure is the cause");
    }

    @Test
    void finalTimeoutIsTheCauseWhenTheFinalCheckDetectsTheFailure() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.defaults());
        // Page waits have no lookup miss; only the final check runs, as for a page readiness wait timing out.
        PageHealthGuard.Checkpoint checkpoint = PageHealthGuard.of(lens.pageHealth())
                .checkpoint("pageWait.waitForDocumentReady", "page", 0L);
        TimeoutException timeout = new TimeoutException("document did not become ready");

        RuntimeException failure = checkpoint.beforeFailure(timeout);

        PageHealthException unhealthy = assertInstanceOf(PageHealthException.class, failure);
        assertSame(timeout, unhealthy.getCause(), "the original timeout is the cause");
    }

    @Test
    void conditionThatDidNotHoldIsStillCheckedOnceBeforeItFails() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.defaults());
        PageHealthGuard.Checkpoint checkpoint = PageHealthGuard.of(lens.pageHealth())
                .checkpoint("expect.toHaveText", "Submit button", 0L);

        RuntimeException failure = checkpoint.beforeFailure(null);

        PageHealthException unhealthy = assertInstanceOf(PageHealthException.class, failure);
        assertNull(unhealthy.getCause(), "a condition miss has no original exception to keep");
        assertEquals(1, browser.probes.get());
    }

    @Test
    void unhealthyPageIsNeverRetriedByLocatorRecovery() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = lens(browser, PageHealthOptions.defaults(), LOOKUP_TIMEOUT, 3);
        UiTestLensSession session = lens.startSession("no retry");

        assertThrows(PageHealthException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).click());

        assertEquals(1, browser.probes.get());
        assertEquals(0, session.events().stream()
                .filter(event -> "recovery".equals(event.attributes().get("metadata.retryKind")))
                .count(), "no recovery retry after a page health failure");
    }

    @Test
    void canceledOperationFailureIsNotClassified() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.lookupFailure = new NoSuchSessionException("invalid session id");
        TestLens lens = lens(browser, PageHealthOptions.defaults());
        UiTestLensSession session = lens.startSession("canceled");

        Thread.currentThread().interrupt();
        try {
            RuntimeException failure = assertThrows(RuntimeException.class,
                    () -> lens.locator(PageHealthFakeBrowser.submit()).resolve());
            NoSuchSessionException original = (NoSuchSessionException) findCause(failure, NoSuchSessionException.class);
            assertEquals(0, original.getSuppressed().length, "cancellation keeps its own semantics");
        } finally {
            Thread.interrupted();
        }
        assertEquals(0, browser.probes.get());
        assertEquals(0, pageHealthEvents(session, "CLASSIFIED"));
    }

    @Test
    void lostSessionIsNotProbedAgainBeforeTheFailureIsReported() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.lookupFailure = new NoSuchSessionException("invalid session id");
        TestLens lens = lens(browser, PageHealthOptions.defaults());

        assertThrows(UiLocatorException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).click());

        assertEquals(0, browser.probes.get(), "a lost session cannot be probed; its exception already explains it");
    }

    @Test
    void aWaitEndedByAnUnhealthyPageIsNotSampledAfterwards() {
        PageHealthFakeBrowser browser = new PageHealthFakeBrowser();
        browser.page = PageHealthFakeBrowser.chromeError("ERR_CONNECTION_REFUSED");
        TestLens lens = TestLens.attach(browser.driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false)
                .locatorOptions(UiLocatorOptions.builder().timeout(Duration.ofMillis(300)).pollInterval(Duration.ofMillis(20))
                        .postTimeoutSampleDelay(Duration.ofSeconds(20)).build())
                .build());
        UiTestLensSession session = lens.startSession("unhealthy wait");
        long started = System.nanoTime();
        assertThrows(PageHealthException.class, () -> lens.locator(PageHealthFakeBrowser.submit()).waitUntilVisible());

        assertTrue(System.nanoTime() - started < Duration.ofSeconds(10).toNanos(), "the delay was not waited");
        var failed = session.events().stream().map(event -> event.attributes())
                .filter(attributes -> "PAGE_UNHEALTHY".equals(attributes.get("metadata.waitOutcome"))).toList();
        assertEquals(1, failed.size());
        assertTrue(failed.get(0).keySet().stream().noneMatch(key -> key.contains("postTimeout")), failed.toString());
    }

    private static TestLens lens(PageHealthFakeBrowser browser, PageHealthOptions pageHealth) {
        return lens(browser, pageHealth, LOOKUP_TIMEOUT);
    }

    private static TestLens lens(PageHealthFakeBrowser browser, PageHealthOptions pageHealth, Duration timeout) {
        return lens(browser, pageHealth, timeout, 1);
    }

    private static TestLens lens(PageHealthFakeBrowser browser, PageHealthOptions pageHealth, Duration timeout,
                                 int maxRetries) {
        WebDriver driver = browser.driver;
        return TestLens.attach(driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false)
                .locatorOptions(UiLocatorOptions.builder().timeout(timeout).pollInterval(Duration.ofMillis(20))
                        .maxRetries(maxRetries).build())
                .pageHealth(pageHealth)
                .build());
    }

    private static Throwable rootTimeout(Throwable failure) {
        return findCause(failure, TimeoutException.class);
    }

    private static Throwable findCause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (type.isInstance(current)) return current;
        }
        assertNull(failure, "no " + type.getSimpleName() + " in cause chain");
        return null;
    }

    private static long pageHealthEvents(UiTestLensSession session, String decision) {
        return session.events().stream()
                .filter(event -> decision.equals(event.attributes().get("metadata.pageHealthDecision")))
                .count();
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) count++;
        return count;
    }

    @SuppressWarnings("unused")
    private static void same(Object expected, Object actual) {
        assertSame(expected, actual);
    }
}
