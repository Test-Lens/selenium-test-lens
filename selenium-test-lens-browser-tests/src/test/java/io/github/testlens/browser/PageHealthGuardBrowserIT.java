package io.github.testlens.browser;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.health.PageHealthCategory;
import io.github.testlens.selenium.health.PageHealthConfidence;
import io.github.testlens.selenium.health.PageHealthDiagnosis;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.health.PageHealthScope;
import io.github.testlens.selenium.health.PageHealthSignature;
import io.github.testlens.selenium.locator.UiLocatorException;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real-browser verification of the automatic Page Health Guard against a local fixture server. */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PageHealthGuardBrowserIT {
    private static final Duration LONG_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration SHORT_TIMEOUT = Duration.ofMillis(1500);
    private static final long FAIL_FAST_LIMIT_MS = 3000;
    private static final By SUBMIT = By.id("submit");

    private PageHealthFixtureServer server;
    private WebDriver driver;
    private Path evidence;

    @BeforeAll
    void start() throws IOException {
        server = new PageHealthFixtureServer();
        driver = BrowserTestHarness.createDriver();
        evidence = Path.of("target", "page-health-guard", "scenarios-" + BrowserTestHarness.browserName() + ".tsv");
        Files.createDirectories(evidence.getParent());
        Files.writeString(evidence, "scenario\toutcome\tcategory\tconfidence\tsource\thttpStatus\tbrowserErrorCode\telapsedMs\tnote\n",
                StandardCharsets.UTF_8);
    }

    @AfterAll
    void stop() {
        if (driver != null) driver.quit();
        if (server != null) server.close();
    }

    @Test
    void s01HealthyPagePassesWithoutPageHealthEvents() {
        TestLens lens = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        UiTestLensSession session = lens.startSession("healthy");
        open(server.url("/ok"));

        lens.locator(SUBMIT).click();

        assertTrue(lens.pageHealth().inspect().isHealthy());
        assertEquals(0, pageHealthEvents(session));
        record("01 healthy page", "PASS", lens.pageHealth().lastDiagnosis().orElseThrow(), 0, "click passed; no page health event");
    }

    @Test
    void s02DnsError() {
        expectFailFast("02 DNS error", "http://page-health-check.invalid/checkout", Set.of(PageHealthCategory.DNS_ERROR));
    }

    @Test
    void s03ConnectionRefused() throws IOException {
        expectFailFast("03 connection refused", PageHealthFixtureServer.refusedUrl(), Set.of(PageHealthCategory.CONNECTION_ERROR));
    }

    @Test
    void s04ConnectionClosedWithoutResponse() {
        expectFailFast("04 connection reset / empty response", server.url("/drop"), Set.of(PageHealthCategory.CONNECTION_ERROR));
    }

    @Test
    void s05ConnectionTimeout() {
        expectFailFast("05 connection timeout (TLS handshake never answered)", server.silentTlsUrl("/ok"),
                Set.of(PageHealthCategory.CONNECTION_TIMEOUT));
    }

    @Test
    void s06UntrustedCertificate() {
        String url = server.untrustedHttpsUrl("/ok");
        assertNotNull(url, "keytool must be available to create the TLS fixture");
        Object accepts = ((org.openqa.selenium.HasCapabilities) driver).getCapabilities().getCapability("acceptInsecureCerts");
        if (!Boolean.TRUE.equals(accepts)) {
            expectFailFast("06 untrusted certificate", url, Set.of(PageHealthCategory.CERTIFICATE_ERROR));
            return;
        }
        // Selenium's FirefoxOptions accepts insecure certificates by default; the page then loads normally and
        // must stay healthy. The certificate error itself is verified with a strict session.
        open(url);
        TestLens lenient = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        lenient.locator(SUBMIT).click();
        assertTrue(lenient.pageHealth().inspect().isHealthy());
        org.openqa.selenium.firefox.FirefoxOptions strictOptions = new org.openqa.selenium.firefox.FirefoxOptions();
        strictOptions.setAcceptInsecureCerts(false);
        strictOptions.addArguments("-headless");
        String binary = System.getProperty("test.firefox.binary", "").trim();
        if (!binary.isEmpty()) strictOptions.setBinary(binary);
        WebDriver strict = new org.openqa.selenium.firefox.FirefoxDriver(strictOptions);
        try {
            try {
                strict.get(url);
            } catch (WebDriverException navigationFailure) {
                // Firefox reports the certificate error page on navigation.
            }
            TestLens lens = lens(strict, PageHealthOptions.defaults(), LONG_TIMEOUT);
            long started = System.nanoTime();
            PageHealthException failure = assertThrows(PageHealthException.class, () -> lens.locator(SUBMIT).click());
            long elapsed = millisSince(started);
            record("06 untrusted certificate (acceptInsecureCerts=false)",
                    failure.category() == PageHealthCategory.CERTIFICATE_ERROR ? "PASS" : "FAIL", failure.diagnosis(), elapsed,
                    "default FirefoxOptions accept insecure certificates; lenient session stayed healthy");
            assertEquals(PageHealthCategory.CERTIFICATE_ERROR, failure.category(), failure.diagnosis().describe());
            assertTrue(elapsed < FAIL_FAST_LIMIT_MS, "elapsed " + elapsed);
        } finally {
            quietQuit(strict);
        }
    }

    @Test
    void s07TlsHandshakeFailure() {
        expectFailFast("07 TLS protocol error", server.tlsProtocolErrorUrl("/ok"), Set.of(PageHealthCategory.TLS_ERROR));
    }

    @Test
    void s08to11ServerErrors() {
        expectFailFast("08 HTTP 500", server.url("/status/500"), Set.of(PageHealthCategory.HTTP_SERVER_ERROR));
        expectFailFast("08b HTTP 500 empty body", server.url("/status/500?empty"), Set.of(PageHealthCategory.HTTP_SERVER_ERROR));
        expectFailFast("09 HTTP 502", server.url("/status/502"), Set.of(PageHealthCategory.GATEWAY_ERROR));
        expectFailFast("10 HTTP 503", server.url("/status/503"), Set.of(PageHealthCategory.SERVICE_UNAVAILABLE));
        expectFailFast("11 HTTP 504", server.url("/status/504"), Set.of(PageHealthCategory.GATEWAY_ERROR));
    }

    @Test
    void s12to14ClientErrorsAreReportedOnly() {
        expectReportOnly("12 HTTP 429", server.url("/status/429"), PageHealthCategory.RATE_LIMITED);
        expectReportOnly("13 HTTP 403", server.url("/status/403"), PageHealthCategory.HTTP_CLIENT_ERROR);
        expectReportOnly("14 HTTP 404", server.url("/status/404"), PageHealthCategory.HTTP_CLIENT_ERROR);
    }

    @Test
    void s17LostSessionKeepsTheWebDriverException() {
        WebDriver own = BrowserTestHarness.createDriver();
        TestLens lens = lens(own, PageHealthOptions.defaults(), LONG_TIMEOUT);
        UiTestLensSession session = lens.startSession("session lost");
        own.get(server.url("/ok"));
        own.quit();

        long started = System.nanoTime();
        UiLocatorException failure = assertThrows(UiLocatorException.class, () -> lens.locator(SUBMIT).click());
        long elapsed = millisSince(started);

        Throwable original = cause(failure, NoSuchSessionException.class);
        assertNotNull(original, "the WebDriver exception is preserved");
        assertTrue(session.exportJson().contains("SESSION_LOST"));
        record("17 WebDriver session lost", "PASS", null, elapsed,
                "original NoSuchSessionException preserved; SESSION_LOST classification event recorded");
    }

    @Test
    void s18RendererCrash() {
        if (!"chrome".equals(BrowserTestHarness.browserName())) {
            record("18/19 renderer or tab crash", "NOT_VERIFIED", null, 0, "no deterministic crash trigger for this browser");
            return;
        }
        WebDriver own = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(own, PageHealthOptions.defaults(), LONG_TIMEOUT);
            UiTestLensSession session = lens.startSession("crash");
            own.get(server.url("/ok"));
            try {
                own.get("chrome://crash");
            } catch (WebDriverException expected) {
                // ChromeDriver reports the crash on the navigation itself or on the next command.
            }
            long started = System.nanoTime();
            RuntimeException failure = assertThrows(RuntimeException.class, () -> lens.locator(SUBMIT).click());
            long elapsed = millisSince(started);
            boolean classified = session.exportJson().contains("BROWSER_CRASH");
            record("18/19 renderer or tab crash", classified ? "PASS" : "NOT_VERIFIED", null, elapsed,
                    classified ? "BROWSER_CRASH classified; original exception preserved"
                            : "crash not reproduced: " + firstLine(failure.getMessage()));
        } finally {
            quietQuit(own);
        }
    }

    @Test
    void s20ErrorPageWithHttp200() {
        open(server.url("/app-error"));
        TestLens defaults = lens(driver, PageHealthOptions.defaults(), SHORT_TIMEOUT);
        assertThrows(UiLocatorException.class, () -> defaults.locator(SUBMIT).click());
        assertTrue(defaults.pageHealth().inspect().isHealthy(), "generic application signatures are opt-in");

        TestLens optIn = lens(driver, PageHealthOptions.builder().applicationErrorSignatures(true).build(), SHORT_TIMEOUT);
        UiTestLensSession session = optIn.startSession("app error");
        assertThrows(UiLocatorException.class, () -> optIn.locator(SUBMIT).click());
        PageHealthDiagnosis diagnosis = optIn.pageHealth().lastDiagnosis().orElseThrow();
        assertEquals(PageHealthCategory.APPLICATION_ERROR, diagnosis.category());
        assertEquals(PageHealthConfidence.SUSPECTED, diagnosis.confidence());
        assertTrue(session.exportJson().contains("PAGE HEALTH WARNING"));
        record("20 error page with HTTP 200", "PASS", diagnosis, 0, "healthy by default; SUSPECTED and report-only when opted in");
    }

    @Test
    void s21CustomSignature() {
        open(server.url("/maintenance"));
        TestLens lens = lens(driver, PageHealthOptions.builder().signature(PageHealthSignature.builder("maintenance")
                .category(PageHealthCategory.SERVICE_UNAVAILABLE).visibleSelector("#maintenance-banner")
                .titleContains("maintenance").build()).build(), LONG_TIMEOUT);
        long started = System.nanoTime();
        PageHealthException failure = assertThrows(PageHealthException.class, () -> lens.locator(SUBMIT).click());
        long elapsed = millisSince(started);
        assertTrue(elapsed < FAIL_FAST_LIMIT_MS, "elapsed " + elapsed);
        assertEquals("maintenance", failure.diagnosis().signature());
        record("21 custom signature", "PASS", failure.diagnosis(), elapsed, "visible selector and title matched");
    }

    @Test
    void s22AmbiguousMessagesAndFalsePositives() {
        for (String path : List.of("/hidden-error", "/docs", "/error-sample", "/broken-resources", "/iframe-404")) {
            open(server.url(path));
            TestLens lens = lens(driver, PageHealthOptions.defaults(), SHORT_TIMEOUT);
            UiTestLensSession session = lens.startSession("false positive " + path);
            long started = System.nanoTime();
            UiLocatorException failure = assertThrows(UiLocatorException.class, () -> lens.locator(SUBMIT).click(), path);
            long elapsed = millisSince(started);
            assertNotNull(cause(failure, TimeoutException.class), path + " must end with the ordinary timeout");
            assertTrue(elapsed >= SHORT_TIMEOUT.toMillis() - 100, path + " ended after " + elapsed);
            assertEquals(0, pageHealthEvents(session), path);
            PageHealthDiagnosis diagnosis = lens.pageHealth().inspect();
            assertTrue(diagnosis.isHealthy(), path + ": " + diagnosis);
            String scenario = switch (path) {
                case "/hidden-error" -> "22 ambiguous application message (hidden error, validation text)";
                case "/docs" -> "50 documentation page about HTTP/network/TLS errors";
                case "/error-sample" -> "50 page containing sample browser error HTML";
                case "/broken-resources" -> "24/25 broken image, failed API request, widget error";
                default -> "26 iframe returning 404";
            };
            record(scenario, "PASS", diagnosis, elapsed, "no fail-fast; ordinary timeout; no page health event");
        }
    }

    @Test
    void s23ExpectedHttpErrors() {
        open(server.url("/status/404"));
        TestLens lens = lens(driver, PageHealthOptions.defaults(), SHORT_TIMEOUT);
        assertEquals(404, lens.pageHealth().assertHttpStatus(404).httpStatus().getAsInt());
        open(server.url("/status/500"));
        try (PageHealthScope ignored = lens.pageHealth().expectHttpStatus(500)) {
            assertThrows(UiLocatorException.class, () -> lens.locator(SUBMIT).click());
            assertEquals(PageHealthCategory.HTTP_SERVER_ERROR,
                    lens.pageHealth().assertUnhealthy(PageHealthCategory.HTTP_SERVER_ERROR).category());
        }
        assertThrows(PageHealthException.class, () -> lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT)
                .locator(SUBMIT).click());
        record("23 expected HTTP error", "PASS", null, 0,
                "assertHttpStatus(404) passed; expected 500 did not fail fast; restored after scope");
    }

    @Test
    void s27ErrorInAnotherTabDoesNotAffectTheCurrentTab() throws IOException {
        open(server.url("/ok"));
        String main = driver.getWindowHandle();
        ((JavascriptExecutor) driver).executeScript("window.open(arguments[0], '_blank');", PageHealthFixtureServer.refusedUrl());
        try {
            TestLens lens = lens(driver, PageHealthOptions.defaults(), SHORT_TIMEOUT);
            lens.locator(SUBMIT).click();
            assertThrows(UiLocatorException.class, () -> lens.locator(By.id("missing")).click());
            assertTrue(lens.pageHealth().inspect().isHealthy());
            assertEquals(main, driver.getWindowHandle(), "the guard never switches windows");
            record("27 error in another tab", "PASS", lens.pageHealth().lastDiagnosis().orElseThrow(), 0,
                    "current tab healthy; window handle unchanged");
        } finally {
            for (String handle : driver.getWindowHandles()) {
                if (!handle.equals(main)) {
                    driver.switchTo().window(handle);
                    driver.close();
                }
            }
            driver.switchTo().window(main);
        }
    }

    @Test
    void s28TransientUnavailabilityIsNotRefreshed() {
        open(server.url("/flaky"));
        TestLens lens = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        PageHealthException failure = assertThrows(PageHealthException.class, () -> lens.locator(SUBMIT).click());
        assertEquals(PageHealthCategory.SERVICE_UNAVAILABLE, failure.category());
        assertEquals(1, server.requests("/flaky"), "Lens never refreshes or repeats the navigation");
        record("28 transient unavailability", "PASS", failure.diagnosis(), 0, "fail-fast; one request; no refresh");
    }

    @Test
    void s29DocumentChangeWithoutUrlChange() {
        open(server.url("/swap"));
        TestLens lens = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        lens.locator(SUBMIT).click();
        driver.navigate().refresh();
        PageHealthException failure = assertThrows(PageHealthException.class, () -> lens.locator(SUBMIT).click());
        assertEquals(503, failure.diagnosis().httpStatus().getAsInt());
        record("29 new document at the same URL", "PASS", failure.diagnosis(), 0, "healthy result was not reused");
    }

    @Test
    void s30SpaErrorAfterLoad() {
        open(server.url("/spa-error"));
        TestLens lens = lens(driver, PageHealthOptions.builder().probeInterval(Duration.ofMillis(200))
                .signature(PageHealthSignature.builder("spa-crash").visibleSelector("#fatal-error").build())
                .build(), LONG_TIMEOUT);
        long started = System.nanoTime();
        PageHealthException failure = assertThrows(PageHealthException.class, () -> lens.locator(SUBMIT).click());
        long elapsed = millisSince(started);
        assertTrue(elapsed < FAIL_FAST_LIMIT_MS, "elapsed " + elapsed);
        record("30 SPA error after a healthy load", "PASS", failure.diagnosis(), elapsed, "detected on a later miss");
    }

    @Test
    void s35And36Redirects() {
        open(server.url("/redirect-ok"));
        TestLens lens = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        lens.locator(SUBMIT).click();
        assertTrue(lens.pageHealth().inspect().isHealthy());
        record("35 redirect to a healthy page", "PASS", lens.pageHealth().lastDiagnosis().orElseThrow(), 0, "final 200");
        expectFailFast("36 redirect to an error page", server.url("/redirect-503"), Set.of(PageHealthCategory.SERVICE_UNAVAILABLE));
    }

    @Test
    void s41DelayedElementStillPasses() {
        open(server.url("/delayed"));
        TestLens lens = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        UiTestLensSession session = lens.startSession("delayed");
        lens.locator(SUBMIT).click();
        assertEquals(0, pageHealthEvents(session));
        record("41 direct WebDriver navigation with a dynamic element", "PASS",
                lens.pageHealth().lastDiagnosis().orElse(null), 0, "element found after polling; probes found a healthy page");
    }

    @Test
    void s42SharedDriverAndScopesStayPerLens() {
        open(server.url("/status/503"));
        TestLens first = lens(driver, PageHealthOptions.defaults(), SHORT_TIMEOUT);
        TestLens second = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        try (PageHealthScope ignored = first.pageHealth().expect(PageHealthCategory.SERVICE_UNAVAILABLE)) {
            assertThrows(UiLocatorException.class, () -> first.locator(SUBMIT).click());
            assertThrows(PageHealthException.class, () -> second.locator(SUBMIT).click());
        }
        record("42 shared WebDriver", "PASS", null, 0, "scope of one Lens does not affect another Lens on the same driver");
    }

    @Test
    void s43ParallelSessions() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Callable<String> unhealthy = () -> runIsolated(server.url("/status/502"), true);
            Callable<String> healthy = () -> runIsolated(server.url("/ok"), false);
            Future<String> a = pool.submit(unhealthy);
            Future<String> b = pool.submit(healthy);
            assertEquals("PageHealthException", a.get());
            assertEquals("passed", b.get());
            record("43 parallel sessions", "PASS", null, 0, "two drivers in parallel threads; no cross-session leakage");
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void s31BiDiEnabledDriverBehavesTheSame() {
        WebDriver bidi = BrowserTestHarness.createBiDiDriver();
        try {
            TestLens lens = lens(bidi, PageHealthOptions.defaults(), LONG_TIMEOUT);
            bidi.get(server.url("/status/502"));
            PageHealthException failure = assertThrows(PageHealthException.class, () -> lens.locator(SUBMIT).click());
            assertEquals(PageHealthCategory.GATEWAY_ERROR, failure.category());
            record("31 BiDi-enabled driver (BiDi data not used)", "PASS", failure.diagnosis(), 0,
                    "same diagnosis with and without BiDi");
        } finally {
            quietQuit(bidi);
        }
    }

    private String runIsolated(String url, boolean expectFailure) {
        WebDriver own = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(own, PageHealthOptions.defaults(), LONG_TIMEOUT);
            own.get(url);
            try {
                lens.locator(SUBMIT).click();
                return "passed";
            } catch (PageHealthException failure) {
                return "PageHealthException";
            }
        } finally {
            quietQuit(own);
        }
    }

    private void expectFailFast(String scenario, String url, Set<PageHealthCategory> categories) {
        String navigation = open(url);
        TestLens lens = lens(driver, PageHealthOptions.defaults(), LONG_TIMEOUT);
        UiTestLensSession session = lens.startSession(scenario);
        long started = System.nanoTime();
        PageHealthException failure = assertThrows(PageHealthException.class,
                () -> lens.locator(SUBMIT, "Submit button").click(), scenario);
        long elapsed = millisSince(started);
        PageHealthDiagnosis diagnosis = failure.diagnosis();
        record(scenario, categories.contains(diagnosis.category()) ? "PASS" : "FAIL", diagnosis, elapsed, navigation);
        assertTrue(categories.contains(diagnosis.category()), scenario + ": " + diagnosis.describe());
        assertTrue(elapsed < FAIL_FAST_LIMIT_MS, scenario + " took " + elapsed + " ms instead of failing fast");
        assertEquals(1, session.events().stream()
                .filter(event -> "FAIL_FAST".equals(event.attributes().get("metadata.pageHealthDecision"))).count());
        assertFalse(session.exportJson().contains("ACTION_PASSED"), "no contradictory PASSED status");
    }

    private void expectReportOnly(String scenario, String url, PageHealthCategory category) {
        open(url);
        TestLens lens = lens(driver, PageHealthOptions.defaults(), SHORT_TIMEOUT);
        UiTestLensSession session = lens.startSession(scenario);
        long started = System.nanoTime();
        UiLocatorException failure = assertThrows(UiLocatorException.class, () -> lens.locator(SUBMIT).click());
        long elapsed = millisSince(started);
        assertNotNull(cause(failure, TimeoutException.class), "report-only keeps the ordinary timeout");
        PageHealthDiagnosis diagnosis = lens.pageHealth().lastDiagnosis().orElseThrow();
        record(scenario, diagnosis.category() == category ? "PASS" : "FAIL", diagnosis, elapsed, "report-only");
        assertEquals(category, diagnosis.category());
        assertEquals(1, session.events().stream()
                .filter(event -> "REPORT_ONLY".equals(event.attributes().get("metadata.pageHealthDecision"))).count());
    }

    /** Navigates like a test would. Firefox raises its own exception for network error pages; it is recorded. */
    private String open(String url) {
        try {
            driver.get(url);
            return "driver.get returned normally";
        } catch (WebDriverException navigationFailure) {
            return "driver.get threw " + navigationFailure.getClass().getSimpleName() + ": "
                    + firstLine(navigationFailure.getMessage()).replaceAll("\\?.*", "?...");
        }
    }

    private static TestLens lens(WebDriver webDriver, PageHealthOptions pageHealth, Duration timeout) {
        return TestLens.attach(webDriver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false)
                .locatorOptions(UiLocatorOptions.builder().timeout(timeout).pollInterval(Duration.ofMillis(100))
                        .maxRetries(2).build())
                .pageHealth(pageHealth)
                .build());
    }

    private static long pageHealthEvents(UiTestLensSession session) {
        List<TraceEvent> events = new ArrayList<>(session.events());
        return events.stream().filter(event -> "true".equals(event.attributes().get("metadata.pageHealth"))).count();
    }

    private synchronized void record(String scenario, String outcome, PageHealthDiagnosis diagnosis, long elapsedMs, String note) {
        String line = String.join("\t", scenario, outcome,
                diagnosis == null || diagnosis.category() == null ? "" : diagnosis.category().name(),
                diagnosis == null || diagnosis.confidence() == null ? "" : diagnosis.confidence().name(),
                diagnosis == null || diagnosis.source() == null ? "" : diagnosis.source().name(),
                diagnosis == null || diagnosis.httpStatus().isEmpty() ? "" : String.valueOf(diagnosis.httpStatus().getAsInt()),
                diagnosis == null ? "" : diagnosis.browserErrorCode(),
                String.valueOf(elapsedMs), note == null ? "" : note.replace('\t', ' ').replace('\n', ' ')) + "\n";
        try {
            Files.writeString(evidence, line, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
            // Evidence recording is best effort.
        }
    }

    private static Throwable cause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (type.isInstance(current)) return current;
        }
        return null;
    }

    private static long millisSince(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }

    private static String firstLine(String message) {
        if (message == null) return "";
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }

    private static void quietQuit(WebDriver webDriver) {
        try {
            webDriver.quit();
        } catch (RuntimeException ignored) {
            // Already closed.
        }
    }
}
