package io.github.testlens.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensFinalizationResult;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.network.NetworkCaptureAvailability;
import io.github.testlens.selenium.network.NetworkCaptureMode;
import io.github.testlens.selenium.network.NetworkCaptureState;
import io.github.testlens.selenium.network.NetworkDiagnosticsException;
import io.github.testlens.selenium.network.NetworkAssertionError;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.network.NetworkDiagnosticsOptions;
import io.github.testlens.selenium.network.NetworkEvent;
import io.github.testlens.selenium.network.NetworkEventType;
import io.github.testlens.selenium.network.NetworkHudFilter;
import io.github.testlens.selenium.network.NetworkRequest;
import io.github.testlens.selenium.network.NetworkWaitCondition;
import io.github.testlens.selenium.network.NetworkWaitResult;
import io.github.testlens.selenium.network.NetworkWaitStatus;
import io.github.testlens.selenium.network.NetworkWaitFailureReason;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.PageLoadStrategy;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.bidi.module.Network;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class NetworkBiDiBrowserIT {
    private static HttpServer server;
    private static String baseUrl;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(
                System.getProperty("test.network.bind", "127.0.0.1"), 0), 0);
        server.createContext("/", NetworkBiDiBrowserIT::serve);
        server.start();
        baseUrl = "http://" + System.getProperty("test.network.host", "127.0.0.1")
                + ":" + server.getAddress().getPort();
        System.out.println("Dedicated network integration tests: WebDriver BiDi enabled for " + browserName());
    }

    @AfterAll
    static void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void closedBiDiConnectionCannotReusePreviouslySuccessfulTraffic() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        try {
            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            assertTrue(network.isStarted());
            driver.get(baseUrl + "/network-page");
            fetch(driver, "/api/success", false);
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/api/success", 201).status());

            ((HasBiDi) driver).getBiDi().close();
            assertThrows(NetworkAssertionError.class, network::assertNoFailedRequests);
            NetworkWaitResult result = network.waitForResponse("/api/success", 201);
            assertEquals(NetworkWaitStatus.FAILED, result.status());
            assertEquals(NetworkWaitFailureReason.CAPTURE_START_FAILED, result.failureReason());
            assertFalse(driver.getTitle().isBlank());
        } finally {
            network.stop();
            driver.quit();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.grid.url", matches = ".+")
    void rawRemoteDriverCapturesBeforeConsumerAugmentationAndSurvivesRestart() throws Exception {
        WebDriver driver = createRemoteBiDiDriver(false);
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        try {
            // Deliberately start Lens before calling Augmenter or HasBiDi on the consumer side.
            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            assertTrue(network.isStarted());
            driver.get(baseUrl + "/network-page");
            fetch(driver, "/api/success", false);
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/api/success", 201).status());
            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            assertTrue(network.isStarted());
            fetch(driver, "/api/restart", false);
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/api/restart", 200).status());
            network.stop();
            assertFalse(driver.getTitle().isBlank());
        } finally {
            network.stop();
            driver.quit();
        }
    }

    @Test
    void stoppingAndRestartingCapturePreservesForeignBiDiListeners() throws Exception {
        WebDriver driver = createBiDiDriver();
        Network foreign = null;
        NetworkDiagnostics diagnostics = null;
        try {
            assertInstanceOf(HasBiDi.class, driver);
            foreign = new Network(driver);
            LinkedBlockingQueue<String> observed = new LinkedBlockingQueue<>();
            foreign.onResponseCompleted(event -> {
                String url = event.getRequest().getUrl();
                if (url.contains("/api/restart") || url.contains("/api/after-stop")) observed.add(url);
            });
            diagnostics = new NetworkDiagnostics(driver).start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI).build());
            assertTrue(diagnostics.isStarted());
            driver.get(baseUrl + "/network-page");

            diagnostics.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            assertTrue(diagnostics.isStarted());
            fetch(driver, "/api/restart", false);
            assertEquals(baseUrl + "/api/restart", observed.poll(5, TimeUnit.SECONDS));
            assertEquals(NetworkWaitStatus.MATCHED, diagnostics.waitForResponse("/api/restart", 200).status());

            diagnostics.stop();
            fetch(driver, "/api/after-stop", false);
            assertEquals(baseUrl + "/api/after-stop", observed.poll(5, TimeUnit.SECONDS));
            assertFalse(driver.getTitle().isBlank());
        } finally {
            if (diagnostics != null) diagnostics.stop();
            try {
                if (foreign != null) foreign.close();
            } finally {
                driver.quit();
            }
        }
    }

    /**
     * Opt-in diagnosis of redirect correlation, not a CI test: {@code -Dstress.redirects=N} follows N redirect chains
     * and compares, for every chain, what the browser really received (the {@code fetch} of the page saw 200), what
     * the browser reported over BiDi to an independent raw listener, and what Lens recorded.
     * {@code -Dstress.load=T} keeps T threads of this JVM busy meanwhile. An anomaly is classified by where the final
     * response got lost: {@code BROWSER} when the raw listener never saw a completed 200 for the final hop, and
     * {@code LENS} when the raw listener saw it and Lens did not record it. The raw listener does not subscribe to
     * responseStarted, for the reason given in the main test.
     */
    @Test
    void redirectChainsUnderStressAreClassifiedByWhereTheFinalResponseWasLost() throws Exception {
        int chains = Integer.getInteger("stress.redirects", 0);
        org.junit.jupiter.api.Assumptions.assumeTrue(chains > 0, "opt-in diagnosis");
        int loadThreads = Integer.getInteger("stress.load", 0);
        java.util.concurrent.atomic.AtomicBoolean busy = new java.util.concurrent.atomic.AtomicBoolean(true);
        for (int index = 0; index < loadThreads; index++) {
            Thread spinner = new Thread(() -> {
                long sink = 0;
                while (busy.get()) sink += System.nanoTime() % 7;
                if (sink == Long.MIN_VALUE) System.out.print("");
            }, "stress-load-" + index);
            spinner.setDaemon(true);
            spinner.start();
        }
        WebDriver driver = createBiDiDriver();
        Network raw = null;
        NetworkDiagnostics network = null;
        java.util.List<String> rawEvents = new java.util.concurrent.CopyOnWriteArrayList<>();
        int browserAnomalies = 0;
        int lensAnomalies = 0;
        int outOfOrder = 0;
        java.util.List<String> details = new java.util.ArrayList<>();
        try {
            raw = new Network(driver);
            raw.onBeforeRequestSent(event -> rawEvents.add("request|" + event.getRequest().getRequestId() + "|"
                    + event.getRedirectCount() + "|" + safePath(event.getRequest().getUrl()) + "||"));
            raw.onResponseCompleted(event -> rawEvents.add(rawResponse("completed", event)));
            network = new NetworkDiagnostics(driver).start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI).maxCapturedEvents(Math.max(10_000, chains * 20)).build());
            driver.get(baseUrl + "/network-page");
            for (int chain = 0; chain < chains; chain++) {
                int rawBefore = rawEvents.size();
                int lensBefore = network.events().size();
                Object answer = fetch(driver, "/redirect", false);
                assertEquals(200, ((Number) ((java.util.Map<?, ?>) answer).get("status")).intValue(),
                        "the page itself received the final response");
                long deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos();
                boolean lensFinal = false;
                boolean rawFinal = false;
                while (System.nanoTime() < deadline && !(lensFinal && rawFinal)) {
                    lensFinal = network.events().stream().skip(lensBefore).anyMatch(event -> event.response() != null
                            && event.response().status() == 200 && safePath(event.url()).equals("/api/final"));
                    rawFinal = rawEvents.stream().skip(rawBefore).anyMatch(row -> row.startsWith("completed|")
                            && row.endsWith("|/api/final|200"));
                    if (!(lensFinal && rawFinal)) Thread.sleep(10);
                }
                java.util.List<String> chainRaw = java.util.List.copyOf(rawEvents.subList(rawBefore, rawEvents.size()));
                java.util.List<Integer> requestHops = chainRaw.stream().filter(row -> row.startsWith("request|"))
                        .map(row -> Integer.parseInt(row.split("\\|")[2])).toList();
                if (!requestHops.equals(requestHops.stream().sorted().toList())) outOfOrder++;
                if (lensFinal && rawFinal) continue;
                if (!rawFinal) browserAnomalies++;
                else lensAnomalies++;
                if (details.size() < 5) {
                    java.util.List<NetworkEvent> lensEvents = network.events();
                    details.add("chain " + chain + " lost in " + (!rawFinal ? "BROWSER" : "LENS") + System.lineSeparator()
                            + "  raw BiDi events (type|requestId|redirectCount|request path|response path|status):"
                            + System.lineSeparator() + "    " + String.join(System.lineSeparator() + "    ", chainRaw)
                            + System.lineSeparator() + "  Lens events:" + System.lineSeparator()
                            + redirectDiagnostic(lensEvents.subList(Math.min(lensBefore, lensEvents.size()), lensEvents.size())));
                }
            }
        } finally {
            busy.set(false);
            if (network != null) network.stop();
            try {
                if (raw != null) raw.close();
            } finally {
                driver.quit();
            }
        }
        System.out.println("REDIRECT_STRESS browser=" + browserName() + " chains=" + chains + " loadThreads=" + loadThreads
                + " processors=" + Runtime.getRuntime().availableProcessors() + " lostInBrowser=" + browserAnomalies
                + " lostInLens=" + lensAnomalies + " chainsWithOutOfOrderRequestEvents=" + outOfOrder);
        details.forEach(detail -> System.out.println("REDIRECT_STRESS_DETAIL " + detail));
        assertEquals(0, lensAnomalies, "Lens lost a final response that the browser reported:\n" + String.join("\n", details));
        assertEquals(0, browserAnomalies, "The browser did not report the final response over BiDi:\n" + String.join("\n", details));
    }

    private static String rawResponse(String type, org.openqa.selenium.bidi.network.ResponseDetails event) {
        return type + "|" + event.getRequest().getRequestId() + "|" + event.getRedirectCount() + "|"
                + safePath(event.getRequest().getUrl()) + "|" + safePath(event.getResponseData().getUrl()) + "|"
                + event.getResponseData().getStatus();
    }

    /**
     * A test that quits its driver before Lens stops the capture: the capture is released without an exception and
     * within Selenium's command timeout, and its state says that the capture was found lost instead of pretending it
     * was stopped while healthy.
     */
    @Test
    void captureStoppedAfterTheDriverQuitIsReleasedWithoutAnExceptionAndReportedAsLost() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network;
        try {
            network = new NetworkDiagnostics(driver).start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI).availability(NetworkCaptureAvailability.REQUIRED).build());
            driver.get(baseUrl + "/network-page");
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/network-page", 200).status());
        } finally {
            driver.quit();
        }

        long before = System.nanoTime();
        NetworkDiagnostics stopped = org.junit.jupiter.api.Assertions.assertDoesNotThrow(network::stop);
        long elapsedMillis = (System.nanoTime() - before) / 1_000_000;

        NetworkCaptureState state = stopped.captureState();
        System.out.println("STOP_AFTER_QUIT browser=" + browserName() + " elapsedMs=" + elapsedMillis + " " + state.describe());
        assertFalse(network.isStarted());
        assertEquals(io.github.testlens.selenium.network.NetworkDiagnosticsStatus.STOPPED, state.status());
        assertTrue(state.activeMode().isEmpty());
        assertFalse(state.failureCategory().isEmpty(), "the session was gone when the capture was checked: " + state.describe());
        assertTrue(state.message().startsWith("Network diagnostics stopped after the capture was lost"), state.describe());
        assertTrue(elapsedMillis < 40_000, "stop is bounded by Selenium's BiDi command timeout: " + elapsedMillis + " ms");
        assertTrue(network.summary().totalResponses() >= 1, "what was captured before the driver quit is kept");
    }

    @Test
    void bidiCapturesRealTrafficWaitsRedirectsLimitsLifecycleAndFailureBundle() throws Exception {
        WebDriver driver = createBiDiDriver();
        ExecutorService executor = Executors.newSingleThreadExecutor();
        // What the browser itself reported for the redirect chain, through a listener that is independent of Lens.
        // It is used only in the failure message, to tell a browser defect from a Lens defect. It listens only to
        // responseCompleted: Selenium 4.39.0 cannot decode a responseStarted event whose bodySize is null, which is
        // what Chrome sends for a response that has not finished, and a listener that fails to decode would disturb
        // the delivery of that event to other listeners.
        List<String> rawRedirectEvents = new java.util.concurrent.CopyOnWriteArrayList<>();
        Network rawProbe = null;
        try {
            rawProbe = new Network(driver);
            rawProbe.onResponseCompleted(event -> { if (redirectHop(event)) rawRedirectEvents.add(rawResponse("completed", event)); });
            Path output = Path.of("target", "ui-test-lens", browserName(), "bidi-network");
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(false).build())
                    .screenshotOnFailure(false)
                    .outputRoot(output)
                    .build());
            lens.startSession("bidi-network-real-browser");
            NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI)
                    .includeHeaders(true)
                    .ignoreUrlPattern(".*/ignored(?:\\?.*)?")
                    .build());
            assertTrue(network.isStarted());
            assertEquals(NetworkCaptureMode.BIDI, network.activeCaptureMode().orElseThrow());

            driver.get(baseUrl + "/network-page");
            Future<NetworkWaitResult> wait = executor.submit(() -> network.waitForResponse(
                    NetworkWaitCondition.builder().urlContains("/api/success").status(201)
                            .timeout(Duration.ofSeconds(5)).pollInterval(Duration.ofSeconds(2)).build()));
            fetch(driver, "/api/success", true);
            NetworkWaitResult matched = wait.get();
            assertEquals(NetworkWaitStatus.MATCHED, matched.status());
            assertEquals(201, matched.matchedResponse().status());
            assertEquals(matched.matchedRequest().id(), matched.matchedResponse().requestId());

            fetch(driver, "/api/failure", false);
            long redirectStarted = System.nanoTime();
            fetch(driver, "/redirect", false);
            fetch(driver, "/ignored", false);
            fetch(driver, "/api/fetch-error", false);

            awaitSummary(driver, network, 1, 1);
            NetworkEvent sensitive = network.events().stream()
                    .filter(event -> event.request() != null && event.request().url().contains("/api/success"))
                    .findFirst().orElseThrow();
            assertEquals("***", header(sensitive, "x-api-key"));
            assertFalse(network.events().stream().anyMatch(event -> event.url().contains("/ignored")));
            assertTrue(network.summary().ignoredEvents() >= 1);
            assertTrue(network.summary().failedResponses() >= 1);
            assertTrue(network.summary().failedRequests() >= 1);

            RedirectCorrelation redirect = awaitRedirectCorrelation(network, rawRedirectEvents);
            long redirectElapsedMs = Duration.ofNanos(System.nanoTime() - redirectStarted).toMillis();
            System.out.println("BiDi redirect diagnostic (sanitized, elapsed=" + redirectElapsedMs + "ms):\n"
                    + redirectDiagnostic(network.events()));
            assertTrue(Integer.parseInt(redirect.redirectCount()) >= 2);
            assertEquals("/api/final", safePath(redirect.response().url()));
            assertEquals(redirect.response().response().requestId(), redirect.request().id());

            String json = network.exportJson();
            assertTrue(json.contains("\"requestedCaptureMode\":\"BIDI\""));
            assertTrue(json.contains("\"activeCaptureMode\":\"BIDI\""));
            assertTrue(json.contains("redirectCount"));

            int beforeRestart = countResponses(network.events(), "/api/restart");
            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            fetch(driver, "/api/restart", false);
            network.waitForResponse("/api/restart", 200);
            assertEquals(beforeRestart + 1, countResponses(network.events(), "/api/restart"));

            int beforeStop = network.summary().totalResponses();
            network.stop();
            fetch(driver, "/api/after-stop", false);
            assertEquals(beforeStop, network.summary().totalResponses());
            assertFalse(driver.getTitle().isBlank(), "Network stop must not close the driver");

            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            fetch(driver, "/api/bundle", false);
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/api/bundle", 200).status());
            TestLensFinalizationResult result = lens.finishFailed(new AssertionError("expected BiDi bundle failure"));
            assertEquals(TraceStatus.FAILED, result.session().metadata().status());
            assertFalse(network.isStarted(), "Lens finalization must stop active capture");
            String summary = Files.readString(result.outputDirectory()
                    .resolve("failure-bundle/network-summary.json"));
            assertTrue(summary.contains("\"requestedCaptureMode\""));
            assertTrue(summary.contains("\"activeCaptureMode\""));
            assertTrue(summary.contains("\"BIDI\""));
            assertTrue(result.failureBundleArchive().isPresent());
            assertFalse(driver.getTitle().isBlank(), "Lens finalization must leave the driver alive");
        } finally {
            executor.shutdownNow();
            try {
                if (rawProbe != null) rawProbe.close();
            } catch (RuntimeException ignored) {
                // The probe is diagnostic only.
            } finally {
                driver.quit();
            }
        }
    }

    @Test
    void requiredCaptureStartsOnARealBiDiSessionAndReportsItsState() {
        WebDriver driver = createBiDiDriver();
        try {
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(false).build())
                    .screenshotOnFailure(false)
                    .outputRoot(Path.of("target", "ui-test-lens", browserName(), "capture-required")).build());
            lens.startSession("required-capture-available");
            NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI)
                    .availability(NetworkCaptureAvailability.REQUIRED)
                    .maxStartAttempts(NetworkDiagnosticsOptions.MAX_START_ATTEMPTS)
                    .build());

            NetworkCaptureState state = network.captureState();
            assertTrue(state.available(), state.describe());
            assertEquals(NetworkCaptureMode.BIDI, state.activeMode().orElseThrow());
            assertEquals(NetworkCaptureAvailability.REQUIRED, state.availability());
            assertEquals(1, state.startAttempts(), "a healthy session starts at the first attempt");
            driver.get(baseUrl + "/network-page");
            fetch(driver, "/api/success", false);
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/api/success", 201).status());
            lens.finishPassed();
            assertEquals("STOPPED", network.captureState().status().name());
        } finally {
            driver.quit();
        }
    }

    @Test
    void missingCaptureIsAnErrorOnlyWhenRequiredAndNeverStopsTheBrowserWorkWhenOptional() throws Exception {
        // A session started without the BiDi capability: the requested capture cannot exist for it.
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            Path output = Path.of("target", "ui-test-lens", browserName(), "capture-availability");
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(false).build())
                    .screenshotOnFailure(false).outputRoot(output).build());
            lens.startSession("optional-capture-unavailable");

            NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI).maxStartAttempts(3).build());
            NetworkCaptureState optional = network.captureState();
            assertFalse(optional.available());
            assertEquals(NetworkCaptureMode.BIDI, optional.requestedMode());
            assertTrue(optional.activeMode().isEmpty(), "no other capture source is selected");
            assertEquals(NetworkCaptureAvailability.OPTIONAL, optional.availability());
            assertEquals(1, optional.startAttempts(), "a session without BiDi is not retried");

            lens.step("Open the page and call the API", () -> {
                driver.get(baseUrl + "/network-page");
                Object answer = fetch(driver, "/api/success", false);
                assertEquals(201, ((Number) ((java.util.Map<?, ?>) answer).get("status")).intValue(),
                        "the application request itself works without the capture");
            });
            assertThrows(NetworkAssertionError.class, network::assertNoFailedRequests);
            assertEquals(NetworkWaitStatus.FAILED, network.waitForResponse(NetworkWaitCondition.builder()
                    .urlContains("/api/success").status(201).timeout(Duration.ofMillis(300)).build()).status());

            NetworkDiagnosticsException required = assertThrows(NetworkDiagnosticsException.class, () ->
                    lens.network().start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                            .availability(NetworkCaptureAvailability.REQUIRED).build()));
            NetworkCaptureState state = required.captureState().orElseThrow();
            assertEquals(NetworkCaptureMode.BIDI, state.requestedMode());
            assertTrue(state.activeMode().isEmpty());
            assertEquals(optional.status(), state.status());
            assertTrue(required.getMessage().startsWith("Required network capture is unavailable: requested=BIDI, active=NONE"),
                    required.getMessage());
            lens.step("The browser session is still usable", () ->
                    assertTrue(driver.getCurrentUrl().endsWith("/network-page")));

            TestLensFinalizationResult result = lens.finishPassed();
            assertEquals(TraceStatus.PASSED, result.session().metadata().status());
            String report = Files.readString(result.htmlReport());
            assertTrue(report.contains("Network capture unavailable"));
            assertTrue(report.contains("<dt>Requested mode</dt><dd>BIDI</dd>"));
        } finally {
            driver.quit();
        }
    }

    @Test
    void autoSelectsRealBiDiWithoutFallback() {
        WebDriver driver = createBiDiDriver();
        try {
            NetworkDiagnostics network = new NetworkDiagnostics(driver).start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.AUTO).build());
            assertTrue(network.isStarted());
            assertEquals(NetworkCaptureMode.AUTO, network.captureMode());
            assertEquals(NetworkCaptureMode.BIDI, network.activeCaptureMode().orElseThrow());
            network.stop();
            assertFalse(driver.getWindowHandle().isBlank());
        } finally {
            driver.quit();
        }
    }

    @Test
    void noFailedRequestsRequiresAValidCaptureSnapshotAndSurvivesStop() {
        WebDriver driver = createBiDiDriver();
        try {
            driver.get(baseUrl + "/network-page");
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(false).build()).build());
            var session = lens.startSession("valid-network-assertion-snapshot");
            NetworkDiagnostics network = lens.network();

            assertThrows(NetworkAssertionError.class, network::assertNoFailedRequests);
            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.OFF).build());
            assertThrows(NetworkAssertionError.class, network::assertNoFailedRequests);
            assertEquals(0, session.events().stream().filter(event ->
                    "NETWORK_ASSERTION_PASSED".equals(event.attributes().get("logEventType"))).count());

            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            fetch(driver, "/api/success", false);
            assertEquals(NetworkWaitStatus.MATCHED,
                    network.waitForResponse("/api/success", 201).status());
            assertEquals(io.github.testlens.selenium.network.NetworkDiagnosticsStatus.ASSERTION_PASSED,
                    network.assertNoFailedRequests().status());

            network.stop();
            assertEquals(io.github.testlens.selenium.network.NetworkDiagnosticsStatus.ASSERTION_PASSED,
                    network.assertNoFailedRequests().status());
            assertFalse(driver.getTitle().isBlank(), "network assertions must leave the driver alive");
            assertEquals(2, session.events().stream().filter(event ->
                    "NETWORK_ASSERTION_FAILED".equals(event.attributes().get("logEventType"))).count());
            assertEquals(2, session.events().stream().filter(event ->
                    "NETWORK_ASSERTION_PASSED".equals(event.attributes().get("logEventType"))).count());
            lens.finishPassed();
        } finally {
            driver.quit();
        }
    }

    @Test
    void hudFilterChangesOnlyPresentationAndKeepsCompleteBiDiEvidence() throws Exception {
        WebDriver driver = createBiDiDriver();
        try {
            Path output = Path.of("target", "ui-test-lens", browserName(), "network-hud-filter");
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(true).showHudPanel(true).build())
                    .outputRoot(output).build());
            lens.startSession("network-hud-filter");
            NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI)
                    .hudFilter(NetworkHudFilter.builder()
                            .includeUrlPattern("/api/.*")
                            .excludeUrlPattern("/api/hud-excluded-failure$")
                            .build())
                    .build());

            driver.get(baseUrl + "/network-page");
            fetch(driver, "/api/hud-visible", false);
            fetch(driver, "/assets/hud-hidden", false);
            fetch(driver, "/assets/hud-failed", false);
            fetch(driver, "/api/hud-excluded-failure", false);

            new WebDriverWait(driver, Duration.ofSeconds(5)).until(ignored -> {
                long captured = network.events().stream().filter(event -> event.response() != null)
                        .filter(event -> List.of("/api/hud-visible", "/assets/hud-hidden",
                                "/assets/hud-failed", "/api/hud-excluded-failure").stream()
                                .anyMatch(path -> event.url().contains(path))).count();
                if (captured < 4) return false;
                String text = hudText(driver);
                return text.contains("/api/hud-visible") && text.contains("/assets/hud-failed");
            });
            String hud = hudText(driver);
            assertTrue(hud.contains("/api/hud-visible"));
            assertTrue(hud.contains("/assets/hud-failed"));
            assertFalse(hud.contains("/assets/hud-hidden"));
            assertFalse(hud.contains("/api/hud-excluded-failure"));

            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/api/hud-visible", 200).status());
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse("/assets/hud-hidden", 200).status());
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse(
                    NetworkWaitCondition.builder().urlContains("/assets/hud-failed").status(503)
                            .includeFailedResponses(true).build()).status());
            assertEquals(NetworkWaitStatus.MATCHED, network.waitForResponse(
                    NetworkWaitCondition.builder().urlContains("/api/hud-excluded-failure").status(503)
                            .includeFailedResponses(true).build()).status());

            for (String path : List.of("/api/hud-visible", "/assets/hud-hidden",
                    "/assets/hud-failed", "/api/hud-excluded-failure")) {
                assertTrue(network.events().stream().anyMatch(event -> event.response() != null
                        && event.url().contains(path)), path + " must remain captured");
            }
            assertTrue(network.summary().totalResponses() >= 4);
            String networkJson = network.exportJson();
            assertTrue(networkJson.contains("/api/hud-visible"));
            assertTrue(networkJson.contains("/assets/hud-hidden"));

            TestLensFinalizationResult result = lens.finishPassed();
            String trace = Files.readString(result.jsonReport());
            String report = Files.readString(result.htmlReport());
            assertTrue(trace.contains("/api/hud-visible"));
            assertTrue(trace.contains("/assets/hud-hidden"));
            assertTrue(report.contains("/api/hud-visible"));
            assertTrue(report.contains("/assets/hud-hidden"));
        } finally {
            driver.quit();
        }
    }

    @Test
    void centralRedactionProtectsHudTraceNetworkAndFailureBundle() throws Exception {
        WebDriver driver = createBiDiDriver();
        String apostropheCanary = "o'TL_JSON_APOSTROPHE_CANARY";
        String escapedQuoteCanary = "before\\\"TL_JSON_ESCAPED_QUOTE_CANARY";
        String transportCanary = "browser-redaction-transport-canary";
        String networkCanary = "TL_NETWORK_SUMMARY_CANARY";
        try {
            // Complete browser-controlled navigation (including implicit resource requests) before capture.
            driver.get(baseUrl + "/redaction-page?access_token=" + transportCanary);
            Path output = Path.of("target", "ui-test-lens", browserName(), "central-redaction");
            RedactionPolicy policy = RedactionPolicy.builder()
                    .sensitiveKey("tenant-session")
                    .secret(transportCanary)
                    .build();
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(true).showHudPanel(true).build())
                    .cleanupHudOnFinish(false)
                    .redactionPolicy(policy)
                    .failureBundleOptions(FailureBundleOptions.complete())
                    .outputRoot(output)
                    .build());
            var session = lens.startSession("redaction");
            NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI)
                    .includeHeaders(true)
                    .maskSensitiveHeaders(false)
                    .build());

            lens.step("structured JSON redaction", () -> session.addEvent(
                    io.github.testlens.core.trace.TraceEvent.info("metadata",
                            "{\"password\":\"" + apostropheCanary + "\"}")));
            lens.apiCallWithModal("API", "POST",
                    baseUrl + "/api/redaction?token=" + transportCanary,
                    "{\"client_secret\":\"" + apostropheCanary + "\"}", 1_000,
                    () -> "{\"access_token\":\"" + escapedQuoteCanary + "\"}", value -> value);

            fetchWithSecret(driver, "/api/redaction?tenant-session=" + transportCanary, transportCanary);
            NetworkWaitResult matched = network.waitForResponse(NetworkWaitCondition.builder()
                    .urlContains("/api/redaction").status(200)
                    .timeout(Duration.ofSeconds(5)).build());
            assertEquals(NetworkWaitStatus.MATCHED, matched.status());
            assertNoStructuredJsonCanary(matched.matchedResponse().url(), "matched response");

            fetch(driver, "/api/failure?token=" + networkCanary + "&safe=visible#network-fragment", false);
            NetworkWaitResult failedResponse = network.waitForResponse(NetworkWaitCondition.builder()
                    .urlContains("/api/failure").status(503).includeFailedResponses(true)
                    .timeout(Duration.ofSeconds(5)).build());
            assertEquals(NetworkWaitStatus.MATCHED, failedResponse.status());
            NetworkEvent matchedFailure = failedResponse.matchedEvent();
            String matchedDiagnostic = safeFailureDiagnostic(matchedFailure, network);
            assertEquals(NetworkEventType.RESPONSE, matchedFailure.type(), matchedDiagnostic);
            assertNotNull(matchedFailure.response(), matchedDiagnostic);
            assertEquals(503, matchedFailure.response().status(), matchedDiagnostic);
            assertEquals("/api/failure", safePath(matchedFailure.url()), matchedDiagnostic);
            assertSafeNetworkFailure(matchedFailure.url(), networkCanary, matchedDiagnostic);

            var summary = network.summary();
            NetworkEvent firstFailure = summary.firstFailure().orElseThrow();
            String firstDiagnostic = safeFailureDiagnostic(firstFailure, network);
            assertEquals(NetworkEventType.RESPONSE, firstFailure.type(), firstDiagnostic);
            assertNotNull(firstFailure.response(), firstDiagnostic);
            assertEquals(503, firstFailure.response().status(), firstDiagnostic);
            assertEquals("/api/failure", safePath(firstFailure.url()), firstDiagnostic);
            assertEquals(matchedFailure.id(), firstFailure.id(), firstDiagnostic);
            assertSafeNetworkFailure(firstFailure.url(), networkCanary, firstDiagnostic);

            NetworkAssertionError networkError = assertThrows(NetworkAssertionError.class,
                    network::assertNoFailedRequests);
            assertSafeNetworkFailure(summary.failureSummary(), networkCanary, firstDiagnostic);
            assertSafeNetworkFailure(networkError.getMessage(), networkCanary, firstDiagnostic);
            assertSafeNetworkFailure(networkError.toString(), networkCanary, firstDiagnostic);

            String browserUi = overlayText(driver);
            assertNoStructuredJsonCanary(browserUi, "browser UI");
            assertFalse(browserUi.contains(networkCanary), "browser UI (network summary canary)");
            assertTrue(browserUi.contains("[REDACTED]"));
            assertTrue(session.events().stream().noneMatch(event ->
                    containsStructuredJsonCanary(event.name()) || containsStructuredJsonCanary(event.message())
                            || event.attributes().values().stream().anyMatch(NetworkBiDiBrowserIT::containsStructuredJsonCanary)));

            AssertionError original = new AssertionError(
                    "{\"access_token\":\"" + escapedQuoteCanary + "\"}");
            TestLensFinalizationResult result = lens.finishFailed(original);
            assertEquals(TraceStatus.FAILED, result.session().metadata().status());
            assertTrue(original.getMessage().contains("TL_JSON_ESCAPED_QUOTE_CANARY"));
            assertFalse(driver.getTitle().isBlank(), "Lens finalization must leave the driver alive");

            boolean replacementFound = false;
            try (var files = Files.walk(result.outputDirectory())) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(path -> !path.toString().endsWith(".png") && !path.toString().endsWith(".zip"))
                        .toList()) {
                    String content = Files.readString(file);
                    assertNoStructuredJsonCanary(content, file.toString());
                    assertFalse(content.contains(networkCanary), file + " (network summary canary)");
                    replacementFound |= content.contains("[REDACTED]");
                }
            }
            try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
                for (var entry : zip.stream().filter(item -> !item.getName().endsWith(".png")).toList()) {
                    String content = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
                    assertNoStructuredJsonCanary(content, entry.getName());
                    assertFalse(content.contains(networkCanary), entry.getName() + " (network summary canary)");
                    replacementFound |= content.contains("[REDACTED]");
                }
            }
            assertTrue(replacementFound);
        } finally {
            driver.quit();
        }
    }

    private static boolean containsStructuredJsonCanary(String value) {
        return value != null && (value.contains("TL_JSON_APOSTROPHE_CANARY")
                || value.contains("TL_JSON_ESCAPED_QUOTE_CANARY"));
    }

    private static void assertNoStructuredJsonCanary(String value, String source) {
        assertFalse(value.contains("TL_JSON_APOSTROPHE_CANARY"), source + " (apostrophe canary)");
        assertFalse(value.contains("TL_JSON_ESCAPED_QUOTE_CANARY"), source + " (escaped-quote canary)");
        assertFalse(value.contains("o'TL_JSON"), source + " (apostrophe prefix)");
    }

    private static void assertSafeNetworkFailure(String value, String canary, String diagnostic) {
        assertFalse(value.contains(canary), diagnostic + "; token canary leaked");
        assertFalse(value.contains("network-fragment"), diagnostic + "; fragment leaked");
        assertFalse(value.contains("user:pass@"), diagnostic + "; userinfo leaked");
        assertTrue(value.contains("[REDACTED]"), diagnostic + "; replacement missing");
    }

    private static String safeFailureDiagnostic(NetworkEvent event, NetworkDiagnostics network) {
        var summary = network.summary();
        int status = event != null && event.response() != null ? event.response().status() : -1;
        return "type=" + (event == null ? "NONE" : event.type())
                + ", status=" + status
                + ", path=" + (event == null ? "" : safePath(event.url()))
                + ", requests=" + summary.totalRequests()
                + ", responses=" + summary.totalResponses()
                + ", failedResponses=" + summary.failedResponses()
                + ", failedRequests=" + summary.failedRequests();
    }

    private static String safePath(String url) {
        try {
            String path = URI.create(url).getPath();
            return path == null || path.isBlank() ? "/" : path;
        } catch (RuntimeException failure) {
            return "url[length=" + (url == null ? 0 : url.length()) + "]";
        }
    }

    private static void awaitSummary(WebDriver driver, NetworkDiagnostics network,
                                     int failedResponses, int failedRequests) {
        NetworkWaitResult failedStatus = network.waitForResponse(NetworkWaitCondition.builder()
                .urlContains("/api/failure").status(503).includeFailedResponses(true)
                .timeout(Duration.ofSeconds(5)).build());
        assertEquals(NetworkWaitStatus.MATCHED, failedStatus.status(),
                () -> failedStatus.message() + "; cause=" + failedStatus.exception()
                        + "; nested=" + (failedStatus.exception() == null ? null : failedStatus.exception().getCause())
                        + "; origin=" + (failedStatus.exception() == null || failedStatus.exception().getCause() == null
                        || failedStatus.exception().getCause().getStackTrace().length == 0 ? ""
                        : failedStatus.exception().getCause().getStackTrace()[0]));
        new WebDriverWait(driver, Duration.ofSeconds(5)).until(ignored -> {
            var snapshot = network.summary();
            return snapshot.failedResponses() >= failedResponses
                    && snapshot.failedRequests() >= failedRequests;
        });
    }

    private static boolean redirectHop(org.openqa.selenium.bidi.network.ResponseDetails event) {
        String path = safePath(event.getRequest().getUrl());
        return path.contains("redirect") || path.equals("/api/final");
    }

    /** Says where the final response of the redirect chain got lost, from the events of the independent listener. */
    private static String redirectClassification(List<String> rawEvents) {
        boolean browserReportedFinal = rawEvents.stream()
                .anyMatch(row -> row.startsWith("completed|") && row.endsWith("|/api/final|200"));
        return System.lineSeparator() + "raw BiDi events of an independent listener "
                + "(type|requestId|redirectCount|request path|response path|status):" + System.lineSeparator()
                + String.join(System.lineSeparator(), rawEvents) + System.lineSeparator()
                + (browserReportedFinal
                ? "CLASSIFICATION: LENS - the browser reported a completed 200 for the final hop and Lens did not match it"
                : "CLASSIFICATION: BROWSER - the browser reported no completed 200 for the final hop over BiDi; "
                + "Lens recorded what it was sent") + System.lineSeparator();
    }

    private static RedirectCorrelation awaitRedirectCorrelation(NetworkDiagnostics network, List<String> rawEvents) {
        NetworkWaitResult result = network.waitForResponse(NetworkWaitCondition.builder()
                .urlContains("/api/final")
                .method("GET")
                .status(200)
                .timeout(Duration.ofSeconds(5))
                .build());
        assertEquals(NetworkWaitStatus.MATCHED, result.status(),
                () -> "Final redirect response was not correlated through its BiDi RequestData:\n"
                        + redirectDiagnostic(network.events()) + redirectClassification(rawEvents)
                        + result.message() + "; cause=" + result.exception()
                        + "; nested=" + (result.exception() == null ? null : result.exception().getCause())
                        + "; origin=" + (result.exception() == null || result.exception().getCause() == null
                        || result.exception().getCause().getStackTrace().length == 0 ? ""
                        : result.exception().getCause().getStackTrace()[0]));
        NetworkEvent finalResponse = result.matchedEvent();
        NetworkRequest correlatedRequest = result.matchedRequest();
        assertNotNull(finalResponse);
        assertNotNull(correlatedRequest, () -> "Final response had no correlated request:\n"
                + redirectDiagnostic(network.events()));
        String redirectCount = finalResponse.attributes().get("redirectCount");
        assertNotNull(redirectCount, () -> "Final response had no redirectCount:\n"
                + redirectDiagnostic(network.events()));
        assertDoesNotThrow(() -> Integer.parseInt(redirectCount));
        return new RedirectCorrelation(finalResponse, correlatedRequest, redirectCount);
    }

    private static String redirectDiagnostic(List<NetworkEvent> events) {
        long origin = events.stream().map(NetworkEvent::timestamp)
                .filter(timestamp -> !Instant.EPOCH.equals(timestamp))
                .mapToLong(Instant::toEpochMilli).min().orElse(0L);
        StringBuilder diagnostic = new StringBuilder();
        for (int sequence = 0; sequence < events.size(); sequence++) {
            NetworkEvent event = events.get(sequence);
            String path = safePath(event.url());
            if (!path.contains("redirect") && !path.equals("/api/final")) continue;
            String requestId = event.request() != null ? event.request().id()
                    : event.response() != null ? event.response().requestId()
                    : event.failure() != null ? event.failure().requestId() : "";
            String status = event.response() == null ? "" : String.valueOf(event.response().status());
            long timestamp = Instant.EPOCH.equals(event.timestamp()) ? 0L : event.timestamp().toEpochMilli();
            diagnostic.append(sequence)
                    .append(" type=").append(event.type())
                    .append(" requestId=").append(requestId)
                    .append(" navigationId=").append(event.attributes().getOrDefault("navigationId", ""))
                    .append(" path=").append(path)
                    .append(" status=").append(status)
                    .append(" redirectCount=").append(event.attributes().getOrDefault("redirectCount", ""))
                    .append(" relativeMs=").append(origin == 0L || timestamp == 0L ? "unavailable" : timestamp - origin)
                    .append(System.lineSeparator());
        }
        return diagnostic.isEmpty() ? "<no redirect events>" : diagnostic.toString();
    }

    private static Object fetch(WebDriver driver, String path, boolean sensitiveHeader) {
        return ((JavascriptExecutor) driver).executeAsyncScript("""
                const url = arguments[0], sensitive = arguments[1], done = arguments[arguments.length - 1];
                const headers = sensitive ? {'X-Api-Key':'browser-secret'} : {};
                fetch(url, {headers}).then(async response => {
                  try { await response.text(); } catch (ignored) {}
                  done({status: response.status});
                }).catch(error => done({error: String(error)}));
                """, baseUrl + path, sensitiveHeader);
    }

    private static Object fetchWithSecret(WebDriver driver, String path, String secret) {
        return ((JavascriptExecutor) driver).executeAsyncScript("""
                const url = arguments[0], secret = arguments[1], done = arguments[arguments.length - 1];
                fetch(url, {headers: {'Authorization':'Bearer ' + secret}})
                  .then(async response => { await response.text(); done({status: response.status}); })
                  .catch(error => done({error: String(error)}));
                """, baseUrl + path, secret);
    }

    private static String header(NetworkEvent event, String name) {
        return event.request().headers().entrySet().stream()
                .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                .map(java.util.Map.Entry::getValue).findFirst().orElse(null);
    }

    private record RedirectCorrelation(NetworkEvent response, NetworkRequest request, String redirectCount) {}

    private static int countResponses(List<NetworkEvent> events, String urlPart) {
        return (int) events.stream().filter(event -> event.response() != null)
                .filter(event -> event.response().url().contains(urlPart)).count();
    }

    private static String hudText(WebDriver driver) {
        Object value = ((JavascriptExecutor) driver).executeScript("""
                const host = document.getElementById('selenium-overlay-host');
                const hud = host && host.shadowRoot && host.shadowRoot.querySelector('#selenium-hud-panel');
                return hud ? hud.textContent : '';
                """);
        return value == null ? "" : String.valueOf(value);
    }

    private static String overlayText(WebDriver driver) {
        Object value = ((JavascriptExecutor) driver).executeScript("""
                const host = document.getElementById('selenium-overlay-host');
                return host && host.shadowRoot ? host.shadowRoot.textContent : '';
                """);
        return value == null ? "" : String.valueOf(value);
    }

    private static WebDriver createBiDiDriver() {
        String grid = System.getProperty("test.grid.url", "").trim();
        if (!grid.isEmpty()) {
            return createRemoteBiDiDriver(true);
        }
        return BrowserTestHarness.createBiDiDriver();
    }

    private static WebDriver createRemoteBiDiDriver(boolean augment) {
        String grid = System.getProperty("test.grid.url", "").trim();
        var options = browserName().equals("firefox")
                ? new FirefoxOptions().enableBiDi() : new ChromeOptions().enableBiDi();
        RemoteWebDriver remote;
        try {
            remote = new RemoteWebDriver(URI.create(grid).toURL(), options);
        } catch (java.net.MalformedURLException invalidUrl) {
            throw new IllegalArgumentException("Invalid test.grid.url", invalidUrl);
        }
        try {
            return augment ? new Augmenter().augment(remote) : remote;
        } catch (RuntimeException | Error failure) {
            remote.quit();
            throw failure;
        }
    }

    private static String browserName() {
        return BrowserTestHarness.browserName();
    }

    private static void serve(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        switch (path) {
            case "/network-page" -> response(exchange, 200,
                    "text/html; charset=utf-8", "<!doctype html><title>BiDi network</title><p>ready</p>");
            case "/redaction-page" -> {
                response(exchange, 200, "text/html; charset=utf-8",
                        "<!doctype html><title>Redaction</title><link rel=\"icon\" href=\"data:,\">"
                                + "<script type=\"application/json\">"
                                + "{\"password\":\"o'TL_JSON_APOSTROPHE_CANARY\"}"
                                + "</script><p>ready</p>");
            }
            case "/api/success" -> response(exchange, 201, "application/json", "{\"ok\":true}");
            case "/api/failure", "/assets/hud-failed", "/api/hud-excluded-failure" ->
                    response(exchange, 503, "application/json", "{\"ok\":false}");
            case "/api/hud-visible", "/assets/hud-hidden" ->
                    response(exchange, 200, "application/json", "{\"ok\":true}");
            case "/redirect" -> {
                exchange.getResponseHeaders().set("Location", "/redirect-middle");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            }
            case "/redirect-middle" -> {
                exchange.getResponseHeaders().set("Location", "/api/final");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            }
            case "/api/final", "/api/restart", "/api/after-stop", "/api/bundle", "/api/redaction" ->
                    response(exchange, 200, "application/json", "{\"ok\":true}");
            case "/ignored" -> response(exchange, 204, "text/plain", "");
            case "/favicon.ico" -> response(exchange, 204, "image/x-icon", "");
            case "/api/fetch-error" -> {
                byte[] partial = "partial".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain");
                exchange.sendResponseHeaders(200, partial.length + 100L);
                exchange.getResponseBody().write(partial);
                exchange.getResponseBody().close();
                exchange.close();
            }
            default -> response(exchange, 404, "text/plain", "not found");
        }
    }

    private static void response(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
        if (status != 204) exchange.getResponseBody().write(bytes);
        exchange.getResponseBody().close();
        exchange.close();
    }
}
