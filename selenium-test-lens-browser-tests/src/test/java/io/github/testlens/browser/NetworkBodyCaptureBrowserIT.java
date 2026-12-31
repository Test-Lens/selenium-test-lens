package io.github.testlens.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensFinalizationResult;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.redaction.PayloadRedactionRules;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.network.NetworkAssertionError;
import io.github.testlens.selenium.network.NetworkBodyCaptureAvailability;
import io.github.testlens.selenium.network.NetworkBodyCaptureOptions;
import io.github.testlens.selenium.network.NetworkBodyDirection;
import io.github.testlens.selenium.network.NetworkBodyStatus;
import io.github.testlens.selenium.network.NetworkCaptureMode;
import io.github.testlens.selenium.network.NetworkCapturedBody;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.network.NetworkDiagnosticsOptions;
import io.github.testlens.selenium.network.NetworkObservationOutcome;
import io.github.testlens.selenium.network.NetworkObservationStatus;
import io.github.testlens.selenium.network.NetworkObservedResponse;
import io.github.testlens.selenium.network.NetworkRequestCriteria;
import io.github.testlens.selenium.network.NetworkResponseObservation;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.bidi.BiDi;
import org.openqa.selenium.bidi.Command;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.json.Json;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.RemoteWebDriver;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Request and response bodies of a real browser, read through WebDriver BiDi data collectors only. The application
 * and its endpoints are synthetic and local; every value that looks personal or secret is made up for this test.
 */
class NetworkBodyCaptureBrowserIT {
    private static final Duration WAIT = Duration.ofSeconds(10);
    private static final String EMAIL = "anna.nowak@synthetic.example";
    private static final String PERSONAL_ID = "85010112349";
    private static final String CARD = "4111 1111 1111 1111";
    private static final String TOKEN = "tl-canary-session-token-7f3a";
    private static final String PASSWORD = "tl-canary-password-91bc";
    private static final String NOTE = "tl-canary-private-note-55de";
    private static final String QUERY_SECRET = "tl-canary-query-secret-08aa";
    private static final List<String> SECRETS = List.of("anna.nowak", PERSONAL_ID, CARD, "4111111111111111", TOKEN,
            PASSWORD, NOTE, QUERY_SECRET);
    private static final Map<String, AtomicInteger> HITS = new ConcurrentHashMap<>();
    private static HttpServer server;
    private static String baseUrl;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(System.getProperty("test.network.bind", "127.0.0.1"), 0), 0);
        server.createContext("/", NetworkBodyCaptureBrowserIT::serve);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        baseUrl = "http://" + System.getProperty("test.network.host", "127.0.0.1") + ":" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopServer() {
        if (server != null) server.stop(0);
    }

    @BeforeEach
    void resetHits() {
        HITS.clear();
    }

    @Test
    void businessResultsAreAssertedOnTheResponseWhateverTheHttpStatus() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        try {
            network.start(options(NetworkBodyCaptureOptions.builder().captureRequestBodies(true)
                    .captureResponseBodies(true).maxBodyBytes(64 * 1024).build()));
            // Known before the irreversible action: can a body be asserted in this browser at all?
            network.bodyCapture().requireResponseBodies().requireRequestBodies();
            assertEquals(NetworkBodyCaptureAvailability.AVAILABLE, network.bodyCapture().responseBodies());
            driver.get(baseUrl + "/app");

            // 1: HTTP 200 and a business success
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/accepted"))) {
                driver.findElement(By.id("accepted")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(200);
                response.json().assertValue("result", "OK").assertEmpty("validationErrors")
                        .assertValue("operationReference", "example-reference");
                assertEquals("application/json", response.mimeType());
                response.requestBody().json().assertValue("amount", 100).assertValue("currency", "PLN");
            }
            // 2: HTTP 200 and a business error
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/rejected"))) {
                driver.findElement(By.id("rejected")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(200).assertSuccessful();
                NetworkAssertionError business = assertThrows(NetworkAssertionError.class,
                        () -> response.json().assertValue("result", "OK"));
                assertTrue(business.getMessage().contains("REJECTED"), business.getMessage());
                response.json().assertNotEmpty("validationErrors").assertSize("validationErrors", 2)
                        .assertValue("validationErrors[1].code", "LIMIT_EXCEEDED");
            }
            // 3: HTTP 400 with JSON
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/invalid"))) {
                driver.findElement(By.id("invalid")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(400);
                response.json().assertValue("error", "VALIDATION").assertValue("fields[0]", "amount");
            }
            // 4: HTTP 500
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/orders/crash"))) {
                driver.findElement(By.id("crash")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(500).assertStatusBetween(500, 599);
                response.body().assertContains("synthetic failure");
                assertThrows(NetworkAssertionError.class, response::assertSuccessful);
            }
            // 5: no content
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("DELETE", "/api/orders/42"))) {
                driver.findElement(By.id("delete")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(204);
                assertEquals(NetworkBodyStatus.EMPTY, response.body().status(), response.body().reason());
                response.body().assertEmpty();
                assertThrows(NetworkAssertionError.class, response::json);
            }
            // 6: text
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/status.txt"))) {
                driver.findElement(By.id("text")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                assertEquals("service: up\nqueue: 0", response.body().text());
                assertThrows(NetworkAssertionError.class, response::json);
            }
            // 7: a body announced as JSON that is not JSON
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/broken"))) {
                driver.findElement(By.id("broken")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(200);
                assertTrue(response.body().isAvailable());
                NetworkAssertionError invalid = assertThrows(NetworkAssertionError.class, response::json);
                assertTrue(invalid.getMessage().contains("not valid JSON"), invalid.getMessage());
            }
            // 10: a body over the limit is not transferred, and never passes for an empty one
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/large"))) {
                driver.findElement(By.id("large")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(200);
                assertEquals(NetworkBodyStatus.TOO_LARGE, response.body().status(), response.body().reason());
                assertThrows(NetworkAssertionError.class, () -> response.body().assertEmpty());
                assertThrows(NetworkAssertionError.class, response::json);
            }
            // 12: a redirect is followed to its final response
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/moved"))) {
                driver.findElement(By.id("moved")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(200);
                assertTrue(response.url().contains("/api/destination"), response.url());
                assertTrue(response.redirectCount() >= 1);
                response.json().assertValue("result", "MOVED_OK");
            }
            // 13: a bounded wait; the click is not repeated, and the same observation still sees the late response
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/slow"))) {
                driver.findElement(By.id("slow")).click();
                NetworkObservationOutcome early = observation.outcome(Duration.ofMillis(300));
                assertEquals(NetworkObservationStatus.TIMED_OUT, early.status(), early.message());
                assertTrue(early.message().contains("still pending"), early.message());
                observation.await(WAIT).json().assertValue("result", "SLOW_OK");
            }
            // 13: a request that is never sent
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("GET", "/api/never"))) {
                NetworkObservationOutcome outcome = observation.outcome(Duration.ofMillis(300));
                assertEquals(NetworkObservationStatus.TIMED_OUT, outcome.status(), outcome.message());
                assertThrows(NetworkAssertionError.class, outcome::requireResponse);
            }
            // 19: every request went out once, and every body was read once
            for (String path : List.of("/api/orders/accepted", "/api/orders/rejected", "/api/orders/invalid",
                    "/api/orders/crash", "/api/orders/42", "/api/status.txt", "/api/broken", "/api/large", "/api/moved",
                    "/api/destination", "/api/slow")) {
                assertEquals(1, hits(path), path + " was requested once");
            }
            assertEquals(0, hits("/api/never"));
            Map<String, Integer> perBody = new LinkedHashMap<>();
            for (NetworkCapturedBody body : network.capturedBodies()) {
                perBody.merge(body.requestId() + "#" + body.redirectCount() + body.direction(), 1, Integer::sum);
            }
            assertTrue(perBody.values().stream().allMatch(count -> count == 1), perBody.toString());
            assertFalse(driver.getTitle().isBlank());
        } finally {
            network.stop();
            driver.quit();
        }
    }

    // 11: parallel requests to one endpoint, answered in another order than they were sent
    @Test
    void parallelRequestsToOneEndpointKeepTheirOwnBodies() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        try {
            network.start(options(NetworkBodyCaptureOptions.builder().captureRequestBodies(true)
                    .captureResponseBodies(true).observedRequestsOnly(true).build()));
            driver.get(baseUrl + "/app");
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/parallel"))) {
                driver.findElement(By.id("parallel")).click();
                List<NetworkObservedResponse> responses = observation.awaitAll(3, WAIT);
                assertEquals(3, responses.stream().map(NetworkObservedResponse::requestId).distinct().count());
                for (NetworkObservedResponse response : responses) {
                    Object sent = response.requestBody().json().value("item");
                    // Each response carries the item of its own request, not of a neighbour.
                    response.json().assertValue("item", sent).assertValue("result", "OK");
                }
            }
            assertEquals(3, hits("/api/parallel"));
            awaitPublished(network, bodies -> bodies.size() >= 6);
            assertEquals(6, network.capturedBodies().size(), "Only the observed exchanges were read");
        } finally {
            network.stop();
            driver.quit();
        }
    }

    // 8, 9, 16: sensitive, nested content is asserted in full; every artifact holds only its redacted form
    @Test
    void sensitiveBodiesReachNoArtifact() throws Exception {
        Path output = Path.of("target", "ui-test-lens", BrowserTestHarness.browserName(), "body-capture-sensitive");
        WebDriver driver = createBiDiDriver();
        try {
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(true).showHudPanel(true).build())
                    .failureBundleOptions(FailureBundleOptions.complete())
                    .outputRoot(output)
                    .build());
            lens.startSession("sensitive bodies");
            NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                    .captureMode(NetworkCaptureMode.BIDI).includeHeaders(true)
                    .bodyCapture(NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true)
                            .redaction(PayloadRedactionRules.builder().maskJsonPath("$.orders[*].note").build()).build())
                    .build());
            driver.get(baseUrl + "/app");
            String original;
            String observedRequest;
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/customers"))) {
                lens.step("Submit the customer form", () -> lens.locator(By.id("customer")).click());
                NetworkObservedResponse response = observation.await(WAIT);
                observedRequest = response.requestId();
                response.assertStatus(200);
                // The test asserts on the content the browser received.
                response.json().assertValue("result", "OK")
                        .assertValue("customer.email", EMAIL)
                        .assertValue("customer.documents[0].personalId", PERSONAL_ID)
                        .assertValue("customer.cards[0].cardNumber", CARD)
                        .assertValue("orders[1].sku", "SKU-2")
                        .assertSize("orders", 2);
                response.requestBody().json().assertValue("password", PASSWORD);
                // A failed assertion on protected data shows neither the actual nor the expected value.
                NetworkAssertionError failure = assertThrows(NetworkAssertionError.class,
                        () -> response.json().assertValue("customer.documents[0].personalId", "00000000000"));
                assertFalse(failure.getMessage().contains(PERSONAL_ID) || failure.getMessage().contains("00000000000"),
                        failure.getMessage());
                original = failure.getMessage();
            }
            // The browser's own traffic is captured too (Firefox loads "data:,"), so the body is found by its request.
            NetworkCapturedBody published = published(network, observedRequest);
            assertEquals(NetworkBodyStatus.REDACTED, published.status());
            assertTrue(published.text().contains("SKU-2"), "Harmless values stay readable");
            for (String secret : SECRETS) assertFalse(published.text().contains(secret), secret);
            for (String secret : SECRETS) assertFalse(network.exportJson().contains(secret), "network log: " + secret);

            TestLensFinalizationResult result = lens.finishFailed(new AssertionError(original));
            assertFalse(driver.getTitle().isBlank(), "Finalization leaves the driver alive");
            boolean bodyInReport = false;
            try (var files = Files.walk(result.outputDirectory())) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(path -> !path.toString().endsWith(".png") && !path.toString().endsWith(".zip")).toList()) {
                    String content = Files.readString(file);
                    for (String secret : SECRETS) assertFalse(content.contains(secret), file + " holds " + secret);
                    if (file.getFileName().toString().endsWith(".html")) {
                        bodyInReport |= content.contains("Response body") && content.contains("SKU-2")
                                && content.contains("Request body") && content.contains("values redacted");
                    }
                }
            }
            assertTrue(bodyInReport, "The report shows the redacted bodies with their state");
            try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
                for (var entry : zip.stream().filter(item -> !item.getName().endsWith(".png")).toList()) {
                    String content = new String(zip.getInputStream(entry).readAllBytes(), StandardCharsets.UTF_8);
                    for (String secret : SECRETS) assertFalse(content.contains(secret), entry.getName() + " holds " + secret);
                }
            }
        } finally {
            driver.quit();
        }
    }

    // 17, 18: content that is kept out of the artifacts, by choice or because it cannot be made safe
    @Test
    void assertionsWorkOnContentThatIsNeverExported() throws Exception {
        Path output = Path.of("target", "ui-test-lens", BrowserTestHarness.browserName(), "body-capture-withheld");
        WebDriver driver = createBiDiDriver();
        try {
            TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
                    .overlayConfig(OverlayConfig.builder().enabled(false).build())
                    .redactionPolicy(RedactionPolicy.disabled())
                    .outputRoot(output)
                    .build());
            lens.startSession("bodies that are not exported");
            NetworkDiagnostics network = lens.network().start(options(
                    NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()));
            driver.get(baseUrl + "/app");
            // 18: without a redaction policy the content cannot be prepared for publication
            String observedRequest;
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/accepted"))) {
                driver.findElement(By.id("accepted")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                observedRequest = response.requestId();
                response.json().assertValue("operationReference", "example-reference");
            }
            NetworkCapturedBody withheld = published(network, observedRequest);
            assertEquals(NetworkBodyStatus.WITHHELD, withheld.status());
            // No body of this session was published in any form.
            assertTrue(network.capturedBodies().stream().allMatch(body -> body.text().isEmpty()));
            assertEquals("", withheld.text());
            assertFalse(withheld.reason().isBlank());

            // 17: a restart with other options replaces the collector; export is switched off
            network.start(options(NetworkBodyCaptureOptions.builder().captureResponseBodies(true)
                    .exportBodies(false).build()));
            String rejectedRequest;
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/rejected"))) {
                driver.findElement(By.id("rejected")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                rejectedRequest = response.requestId();
                response.json().assertValue("validationErrors[0].code", "MISSING_CONSENT");
            }
            assertEquals(NetworkBodyStatus.WITHHELD, published(network, rejectedRequest).status());
            // Whatever else the browser loaded meanwhile (Firefox asks for a favicon), no text was published.
            assertTrue(network.capturedBodies().stream().allMatch(body -> body.text().isEmpty()),
                    () -> network.capturedBodies().stream().map(body -> body.direction() + " " + body.status())
                            .toList().toString());
            TestLensFinalizationResult result = lens.finishPassed();
            try (var files = Files.walk(result.outputDirectory())) {
                for (Path file : files.filter(Files::isRegularFile)
                        .filter(path -> !path.toString().endsWith(".png") && !path.toString().endsWith(".zip")).toList()) {
                    String content = Files.readString(file);
                    assertFalse(content.contains("example-reference") || content.contains("MISSING_CONSENT"),
                            file + " holds a body that was not to be exported");
                }
            }
        } finally {
            driver.quit();
        }
    }

    // 20: what was read or skipped is released in the browser, and foreign collectors are left alone
    @Test
    void collectedDataIsReleasedAndForeignCollectorsSurvive() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        BiDi bidi = ((HasBiDi) driver).getBiDi();
        try {
            network.start(options(NetworkBodyCaptureOptions.builder().captureResponseBodies(true)
                    .urlContains("/api/orders/").build()));
            driver.get(baseUrl + "/app");
            String read;
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/accepted"))) {
                driver.findElement(By.id("accepted")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.json().assertValue("result", "OK");
                read = response.requestId();
            }
            // Read with disown: the browser no longer holds the body Lens has read.
            assertNoCollectedData(bidi, read);
            // A response the filter excludes is released without being transferred.
            driver.findElement(By.id("text")).click();
            assertEquals(io.github.testlens.selenium.network.NetworkWaitStatus.MATCHED,
                    network.waitForResponse("/api/status.txt", 200).status());
            String filtered = network.events().stream().filter(event -> event.response() != null
                    && event.url().contains("/api/status.txt")).findFirst().orElseThrow().response().requestId();
            awaitNoCollectedData(bidi, filtered);

            // A collector of another component, added while Lens captures.
            Map<String, Object> foreign = bidi.send(new Command<>("network.addDataCollector",
                    Map.of("dataTypes", List.of("response"), "maxEncodedDataSize", 100_000), Json.MAP_TYPE));
            String foreignCollector = String.valueOf(foreign.get("collector"));
            String shared;
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/rejected"))) {
                driver.findElement(By.id("rejected")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.json().assertValue("result", "REJECTED");
                shared = response.requestId();
            }
            // Lens gave up its own share; the other component still has the data.
            assertTrue(String.valueOf(data(bidi, shared, foreignCollector)).contains("REJECTED"));
            network.stop();
            network.stop();
            // After the stop the foreign collector still collects, and a foreign listener still hears events.
            List<String> heard = new java.util.concurrent.CopyOnWriteArrayList<>();
            try (org.openqa.selenium.bidi.module.Network listener = new org.openqa.selenium.bidi.module.Network(driver)) {
                listener.onResponseCompleted(event -> {
                    if (event.getRequest().getUrl().contains("/api/orders/crash")) heard.add(event.getRequest().getRequestId());
                });
                driver.findElement(By.id("crash")).click();
                String afterStop = awaitForeignData(bidi, foreignCollector, heard);
                assertTrue(afterStop.contains("synthetic failure"), afterStop);
            }
            bidi.send(new Command<>("network.removeDataCollector", Map.of("collector", foreignCollector), Json.MAP_TYPE));
            assertFalse(driver.getTitle().isBlank(), "The shared BiDi connection is still open");
        } finally {
            network.stop();
            driver.quit();
        }
    }

    // 14: the BiDi connection is lost while a response is awaited
    @Test
    void lostConnectionIsReportedAsItsOwnState() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        try {
            network.start(options(NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()));
            driver.get(baseUrl + "/app");
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/accepted"))) {
                ((HasBiDi) driver).getBiDi().close();
                driver.findElement(By.id("accepted")).click();
                NetworkObservationOutcome outcome = observation.outcome(Duration.ofSeconds(2));
                assertEquals(NetworkObservationStatus.CAPTURE_UNAVAILABLE, outcome.status(), outcome.message());
                assertThrows(NetworkAssertionError.class, outcome::requireResponse);
            }
            assertEquals(1, hits("/api/orders/accepted"), "The business action ran once and was not repeated");
            assertEquals(NetworkBodyCaptureAvailability.NOT_STARTED, network.bodyCapture().responseBodies());
            assertFalse(driver.getTitle().isBlank(), "The driver itself keeps working");
        } finally {
            network.stop();
            driver.quit();
        }
    }

    // Off by default: no collector, no body, and an assertion on a body fails instead of passing on nothing
    @Test
    void bodyCaptureIsOffUnlessAskedFor() {
        WebDriver driver = createBiDiDriver();
        NetworkDiagnostics network = new NetworkDiagnostics(driver);
        try {
            network.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            assertEquals(NetworkBodyCaptureAvailability.DISABLED, network.bodyCapture().responseBodies());
            driver.get(baseUrl + "/app");
            String requestId;
            try (NetworkResponseObservation observation = network.observeResponse(
                    NetworkRequestCriteria.of("POST", "/api/orders/accepted"))) {
                driver.findElement(By.id("accepted")).click();
                NetworkObservedResponse response = observation.await(WAIT);
                response.assertStatus(200);
                assertEquals(NetworkBodyStatus.DISABLED, response.body().status());
                assertThrows(NetworkAssertionError.class, response::json);
                requestId = response.requestId();
            }
            assertTrue(network.capturedBodies().isEmpty());
            assertNoCollectedData(((HasBiDi) driver).getBiDi(), requestId);
        } finally {
            network.stop();
            driver.quit();
        }
    }

    private static NetworkDiagnosticsOptions options(NetworkBodyCaptureOptions capture) {
        return NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).bodyCapture(capture).build();
    }

    /**
     * The published response body of a request. An observation gets its content before the copy for artifacts is
     * prepared, so the copy can appear a moment after {@code await} returned.
     */
    private static NetworkCapturedBody published(NetworkDiagnostics network, String requestId) {
        Predicate<NetworkCapturedBody> wanted = body -> body.direction() == NetworkBodyDirection.RESPONSE
                && body.requestId().equals(requestId);
        awaitPublished(network, bodies -> bodies.stream().anyMatch(wanted));
        return network.capturedBodies().stream().filter(wanted).findFirst().orElseThrow();
    }

    private static void awaitPublished(NetworkDiagnostics network, Predicate<List<NetworkCapturedBody>> condition) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (!condition.test(network.capturedBodies()) && System.nanoTime() < deadline) sleep(20);
    }

    private static int hits(String path) {
        AtomicInteger count = HITS.get(path);
        return count == null ? 0 : count.get();
    }

    private static Map<String, Object> data(BiDi bidi, String requestId, String collector) {
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("dataType", "response");
        parameters.put("request", requestId);
        if (collector != null) parameters.put("collector", collector);
        return bidi.send(new Command<>("network.getData", parameters, Json.MAP_TYPE));
    }

    private static void assertNoCollectedData(BiDi bidi, String requestId) {
        RuntimeException refused = assertThrows(RuntimeException.class, () -> data(bidi, requestId, null));
        assertTrue(String.valueOf(refused.getMessage()).toLowerCase(java.util.Locale.ROOT).contains("no such network data"),
                String.valueOf(refused.getMessage()).lines().findFirst().orElse(""));
    }

    /** A release is sent in the background, so the browser is asked until it no longer has the data. */
    private static void awaitNoCollectedData(BiDi bidi, String requestId) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        while (true) {
            try {
                data(bidi, requestId, null);
            } catch (RuntimeException refused) {
                assertTrue(String.valueOf(refused.getMessage()).toLowerCase(java.util.Locale.ROOT)
                        .contains("no such network data"), String.valueOf(refused.getMessage()));
                return;
            }
            assertTrue(System.nanoTime() < deadline, "The browser still holds a body that was to be released");
            pause();
        }
    }

    private static String awaitForeignData(BiDi bidi, String collector, List<String> requestIds) {
        long deadline = System.nanoTime() + WAIT.toNanos();
        RuntimeException last = null;
        while (System.nanoTime() < deadline) {
            for (String id : requestIds) {
                try {
                    return String.valueOf(data(bidi, id, collector));
                } catch (RuntimeException notYet) {
                    last = notYet;
                }
            }
            pause();
        }
        throw new AssertionError("The foreign collector returned no data after Lens stopped", last);
    }

    private static void pause() {
        try {
            Thread.sleep(50);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static WebDriver createBiDiDriver() {
        String grid = System.getProperty("test.grid.url", "").trim();
        if (grid.isEmpty()) return BrowserTestHarness.createBiDiDriver();
        var options = BrowserTestHarness.browserName().equals("firefox")
                ? new FirefoxOptions().enableBiDi() : new ChromeOptions().enableBiDi();
        RemoteWebDriver remote;
        try {
            remote = new RemoteWebDriver(URI.create(grid).toURL(), options);
        } catch (java.net.MalformedURLException invalidUrl) {
            throw new IllegalArgumentException("Invalid test.grid.url", invalidUrl);
        }
        try {
            return new Augmenter().augment(remote);
        } catch (RuntimeException | Error failure) {
            remote.quit();
            throw failure;
        }
    }

    // ---- the synthetic application ----------------------------------------------------------------------------

    private static final String PAGE = """
            <!doctype html><html><head><meta charset="utf-8"><title>Synthetic orders</title>
            <link rel="icon" href="data:,"></head><body><h1>Synthetic orders</h1>
            <button id="accepted" onclick="send('POST','/api/orders/accepted',{amount:100,currency:'PLN'})">Accepted</button>
            <button id="rejected" onclick="send('POST','/api/orders/rejected',{amount:999999,currency:'PLN'})">Rejected</button>
            <button id="invalid" onclick="send('POST','/api/orders/invalid',{currency:'PLN'})">Invalid</button>
            <button id="crash" onclick="send('GET','/api/orders/crash')">Crash</button>
            <button id="delete" onclick="send('DELETE','/api/orders/42')">Delete</button>
            <button id="text" onclick="send('GET','/api/status.txt')">Text</button>
            <button id="broken" onclick="send('GET','/api/broken')">Broken</button>
            <button id="large" onclick="send('GET','/api/large')">Large</button>
            <button id="moved" onclick="send('GET','/api/moved')">Moved</button>
            <button id="slow" onclick="send('GET','/api/slow')">Slow</button>
            <button id="parallel" onclick="[1,2,3].forEach(item => send('POST','/api/parallel',{item}))">Parallel</button>
            <button id="customer" onclick="send('POST','/api/customers?' + customerQuery, customerForm)">Customer</button>
            <p id="last"></p>
            <script src="/app-data.js"></script>
            <script>
            function send(method, path, body) {
              const init = {method, headers: {}};
              if (body !== undefined) { init.headers['Content-Type'] = 'application/json'; init.body = JSON.stringify(body); }
              return fetch(path, init).then(response => response.text().then(text => {
                document.getElementById('last').textContent = method + ' ' + path.split('?')[0] + ' ' + response.status;
              })).catch(error => { document.getElementById('last').textContent = 'error'; });
            }
            </script></body></html>
            """;

    /** What the user would have typed into the form. It is kept out of the page source, as typed values are. */
    private static final String FORM_DATA = "window.customerQuery = 'access_token=" + QUERY_SECRET + "&page=1';\n"
            + "window.customerForm = {email:'" + EMAIL + "',password:'" + PASSWORD
            + "',consents:[{name:'marketing',granted:true}]};";

    private static void serve(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        HITS.computeIfAbsent(path, key -> new AtomicInteger()).incrementAndGet();
        String request = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        switch (path) {
            case "/app" -> respond(exchange, 200, "text/html; charset=utf-8", PAGE);
            case "/app-data.js" -> respond(exchange, 200, "text/javascript; charset=utf-8", FORM_DATA);
            case "/api/orders/accepted" -> respond(exchange, 200, "application/json",
                    "{\"result\":\"OK\",\"validationErrors\":[],\"operationReference\":\"example-reference\"}");
            case "/api/orders/rejected" -> respond(exchange, 200, "application/json",
                    "{\"result\":\"REJECTED\",\"validationErrors\":[{\"code\":\"MISSING_CONSENT\",\"field\":\"consent\"},"
                            + "{\"code\":\"LIMIT_EXCEEDED\",\"field\":\"amount\"}],\"operationReference\":null}");
            case "/api/orders/invalid" -> respond(exchange, 400, "application/json",
                    "{\"error\":\"VALIDATION\",\"fields\":[\"amount\"]}");
            case "/api/orders/crash" -> respond(exchange, 500, "text/plain; charset=utf-8", "synthetic failure of the order service");
            case "/api/orders/42" -> respond(exchange, 204, "", "");
            case "/api/status.txt" -> respond(exchange, 200, "text/plain; charset=utf-8", "service: up\nqueue: 0");
            case "/api/broken" -> respond(exchange, 200, "application/json", "{\"result\":\"OK\",");
            case "/api/large" -> respond(exchange, 200, "application/json",
                    "{\"result\":\"OK\",\"padding\":\"" + "x".repeat(200_000) + "\"}");
            case "/api/moved" -> {
                exchange.getResponseHeaders().set("Location", "/api/destination");
                exchange.sendResponseHeaders(302, -1);
                exchange.close();
            }
            case "/api/destination" -> respond(exchange, 200, "application/json", "{\"result\":\"MOVED_OK\"}");
            case "/api/slow" -> {
                sleep(1500);
                respond(exchange, 200, "application/json", "{\"result\":\"SLOW_OK\"}");
            }
            case "/api/parallel" -> {
                int item = Integer.parseInt(request.replaceAll("\\D", ""));
                // The first request is answered last.
                sleep((4 - item) * 250L);
                respond(exchange, 200, "application/json", "{\"result\":\"OK\",\"item\":" + item + "}");
            }
            case "/api/customers" -> respond(exchange, 200, "application/json",
                    "{\"result\":\"OK\",\"customer\":{\"email\":\"" + EMAIL + "\",\"documents\":[{\"type\":\"ID\",\"personalId\":\""
                            + PERSONAL_ID + "\"}],\"cards\":[{\"cardNumber\":\"" + CARD + "\",\"brand\":\"TEST\"}]},"
                            + "\"session\":{\"accessToken\":\"" + TOKEN + "\"},\"orders\":[{\"sku\":\"SKU-1\",\"note\":\""
                            + NOTE + "\"},{\"sku\":\"SKU-2\",\"note\":\"" + NOTE + "\"}]}");
            default -> respond(exchange, 404, "text/plain", "not found");
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        if (!contentType.isEmpty()) exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, status == 204 ? -1 : bytes.length);
        if (status != 204) exchange.getResponseBody().write(bytes);
        exchange.getResponseBody().close();
        exchange.close();
    }
}
