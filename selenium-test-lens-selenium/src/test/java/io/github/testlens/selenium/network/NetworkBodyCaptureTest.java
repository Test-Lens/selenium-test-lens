package io.github.testlens.selenium.network;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.redaction.PayloadRedactionRules;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.TraceJsonExporter;
import io.github.testlens.core.trace.TraceLogSink;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.TraceHtmlExporter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.WebDriver;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Body capture and response observation against a capture source that plays the browser: it delivers the events of
 * WebDriver BiDi and answers reads the way a data collector does. Nothing here is a real browser.
 */
class NetworkBodyCaptureTest {
    private static final Duration WAIT = Duration.ofSeconds(5);
    private static final String API = "https://shop.example/api/orders";
    private static final String JSON = "application/json";
    private final ExecutorService actions = Executors.newCachedThreadPool();
    private final List<UiTestLensLogEntry> entries = new CopyOnWriteArrayList<>();
    private final UiTestLensSession session = UiTestLensSession.start("body capture");
    private Browser browser;
    private NetworkDiagnostics diagnostics;

    @AfterEach
    void stop() {
        if (diagnostics != null) diagnostics.stop();
        actions.shutdownNow();
    }

    // 1, 2: the HTTP status and the business result are separate facts
    @Test
    void status200WithBusinessSuccessAndWithBusinessError() {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.exchange("r1", "POST", API, 200, JSON,
                    "{\"result\":\"OK\",\"validationErrors\":[],\"operationReference\":\"example-reference\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(200).assertSuccessful();
            response.json().assertValue("result", "OK").assertEmpty("validationErrors")
                    .assertValue("operationReference", "example-reference").assertAbsent("missing");
            assertEquals(NetworkBodyStatus.AVAILABLE, response.body().status());
            assertEquals(NetworkBodyStatus.DISABLED, response.requestBody().status());
        }
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.exchange("r2", "POST", API, 200, JSON,
                    "{\"result\":\"REJECTED\",\"validationErrors\":[{\"code\":\"LIMIT\",\"field\":\"amount\"}]}");
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(200);
            NetworkAssertionError business = assertThrows(NetworkAssertionError.class,
                    () -> response.json().assertValue("result", "OK"));
            assertTrue(business.getMessage().contains("expected \"OK\" but was \"REJECTED\""), business.getMessage());
            assertThrows(NetworkAssertionError.class, () -> response.json().assertEmpty("validationErrors"));
            response.json().assertSize("validationErrors", 1).assertValue("validationErrors[0].code", "LIMIT");
        }
        assertTrue(entries.stream().anyMatch(entry -> entry.eventType() == UiTestLensEventType.NETWORK_ASSERTION_FAILED));
    }

    // 3, 4: an HTTP error is a response, and its content can be asserted
    @Test
    void status400WithJsonAndStatus500() {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.exchange("r1", "POST", API, 400, JSON, "{\"error\":\"VALIDATION\",\"fields\":[\"amount\"]}");
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(400).assertStatusBetween(400, 499);
            assertFalse(response.isSuccessful());
            response.json().assertValue("error", "VALIDATION").assertValue("fields", List.of("amount"));
            assertThrows(NetworkAssertionError.class, response::assertSuccessful);
        }
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r2", "GET", API, 500, "text/plain", "Internal Server Error");
            NetworkObservationOutcome outcome = observation.outcome(WAIT);
            assertEquals(NetworkObservationStatus.RESPONSE, outcome.status());
            NetworkObservedResponse response = outcome.requireResponse();
            response.assertStatus(500);
            assertEquals("Internal Server Error", response.body().text());
            response.body().assertContains("Server Error");
            NetworkAssertionError notJson = assertThrows(NetworkAssertionError.class, response::json);
            assertTrue(notJson.getMessage().contains("is not valid JSON"), notJson.getMessage());
            assertFalse(notJson.getMessage().contains("Internal Server Error"));
        }
    }

    // 5, 6, 7: no content, text, invalid JSON
    @Test
    void emptyTextAndInvalidJsonAreDifferentStates() {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("DELETE", "/api/orders"))) {
            browser.exchange("r1", "DELETE", API, 204, "", null);
            NetworkObservedResponse response = observation.await(WAIT);
            assertTrue(response.body().isEmpty());
            assertEquals("", response.body().text());
            response.body().assertEmpty();
            assertTrue(assertThrows(NetworkAssertionError.class, response::json).getMessage().contains("is empty"));
            assertThrows(NetworkAssertionError.class, () -> response.body().assertAvailable());
        }
        assertEquals(0, browser.reads.size(), "A response without content is not read");
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            // Declared as JSON with a length, yet the collector returns nothing: empty is known only after the read.
            browser.exchange("r2", "GET", API, 200, JSON, "");
            assertTrue(observation.await(WAIT).body().isEmpty());
        }
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r3", "GET", API, 200, JSON, "{\"result\":\"OK\"");
            NetworkObservedResponse response = observation.await(WAIT);
            assertTrue(response.body().isAvailable());
            assertThrows(NetworkAssertionError.class, response::json);
        }
        assertEquals(NetworkBodyStatus.WITHHELD, captured("r3").status(), "Invalid JSON is not published");
        assertEquals("", captured("r3").text());
        assertFalse(exports().contains("{\\\"result\\\":\\\"OK\\\""));
    }

    // 8, 9, 16, 18: sensitive and nested content is asserted in full and published redacted
    @Test
    void assertionsSeeTheContentAndArtifactsSeeOnlyItsRedactedForm() {
        start(NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true)
                .redaction(PayloadRedactionRules.builder().maskJsonPath("$.order.lines[*].note").build()).build());
        String requestBody = "{\"customerEmail\":\"jan.kowalski@example.com\",\"password\":\"canary-password-1\"}";
        String responseBody = "{\"result\":\"OK\",\"customer\":{\"email\":\"jan.kowalski@example.com\",\"pesel\":\"90010112345\","
                + "\"cards\":[{\"cardNumber\":\"4111 1111 1111 1111\"}]},\"session\":{\"token\":\"canary-token-2\"},"
                + "\"order\":{\"lines\":[{\"sku\":\"S-1\",\"note\":\"canary-note-3\"}]}}";
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.exchange("r1", "POST", API + "?access_token=canary-query-4&page=2", 200, JSON, responseBody, JSON, requestBody);
            NetworkObservedResponse response = observation.await(WAIT);
            // The assertion works on the content the browser provided.
            response.json().assertValue("customer.email", "jan.kowalski@example.com")
                    .assertValue("customer.cards[0].cardNumber", "4111 1111 1111 1111")
                    .assertValue("order.lines[0].sku", "S-1");
            assertEquals(requestBody, response.requestBody().text());
            // A failed assertion on a protected field names the field and no value, expected or actual.
            NetworkAssertionError protectedField = assertThrows(NetworkAssertionError.class,
                    () -> response.json().assertValue("customer.pesel", "11111111111"));
            assertFalse(protectedField.getMessage().contains("90010112345") || protectedField.getMessage().contains("11111111111"),
                    protectedField.getMessage());
            NetworkAssertionError masked = assertThrows(NetworkAssertionError.class,
                    () -> response.json().assertValue("order.lines[0].note", "something else"));
            assertFalse(masked.getMessage().contains("canary-note-3") || masked.getMessage().contains("something else"),
                    masked.getMessage());
            assertFalse(response.toString().contains("canary") || response.body().toString().contains("kowalski"));
        }
        NetworkCapturedBody published = captured("r1");
        assertEquals(NetworkBodyStatus.REDACTED, published.status());
        assertTrue(published.text().contains("\"result\":\"OK\"") && published.text().contains("\"sku\":\"S-1\""), published.text());
        String exports = exports();
        for (String secret : List.of("jan.kowalski", "canary-password-1", "90010112345", "4111 1111", "canary-token-2",
                "canary-note-3", "canary-query-4")) {
            assertFalse(exports.contains(secret), secret + " reached an artifact");
        }
        assertTrue(exports.contains("S-1"), "The redacted body is in the artifacts");
    }

    // 17: content that must not be exported is still available to the assertion
    @Test
    void assertionOnContentThatIsNotExported() {
        start(NetworkBodyCaptureOptions.builder().captureResponseBodies(true).exportBodies(false).build());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r1", "GET", API, 200, JSON, "{\"result\":\"OK\",\"reference\":\"only-for-the-test\"}");
            observation.await(WAIT).json().assertValue("reference", "only-for-the-test");
        }
        assertEquals(NetworkBodyStatus.WITHHELD, captured("r1").status());
        assertFalse(exports().contains("only-for-the-test"));
    }

    // 18: when the content cannot be prepared safely, only the status and the reason are published
    @Test
    void redactionFailureWithholdsTheBody() {
        UiTestLensLogger logger = UiTestLensLogger.builder().redactionPolicy(RedactionPolicy.disabled())
                .sink(entries::add).sink(new TraceLogSink(session)).build();
        start(responses(), OverlayLogger.from(logger));
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r1", "GET", API, 200, JSON, "{\"reference\":\"unredactable-content\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            response.json().assertValue("reference", "unredactable-content");
            NetworkAssertionError failure = assertThrows(NetworkAssertionError.class,
                    () -> response.json().assertValue("reference", "other"));
            assertFalse(failure.getMessage().contains("unredactable-content") || failure.getMessage().contains("other"),
                    failure.getMessage());
        }
        assertEquals(NetworkBodyStatus.WITHHELD, captured("r1").status());
        assertTrue(captured("r1").reason().contains("redaction is disabled"), captured("r1").reason());
        assertFalse(exports().contains("unredactable-content"));
    }

    // 10: a body over the limit is not read, and one that turns out larger than announced is dropped
    @Test
    void bodiesOverTheLimit() {
        start(NetworkBodyCaptureOptions.builder().captureResponseBodies(true).maxBodyBytes(32).maxExportedBodyChars(8).build());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/big"))) {
            browser.exchange("r1", "GET", "https://shop.example/big", 200, JSON, "{\"a\":\"" + "x".repeat(100) + "\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            assertEquals(NetworkBodyStatus.TOO_LARGE, response.body().status());
            assertThrows(NetworkAssertionError.class, response::json);
        }
        assertEquals(0, browser.reads.size());
        assertEquals(List.of("RESPONSE:r1"), browser.releases, "A body that is not read is released in the browser");
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/grown"))) {
            browser.announceSize = 10L;
            browser.exchange("r2", "GET", "https://shop.example/grown", 200, JSON, "{\"a\":\"" + "y".repeat(100) + "\"}");
            assertEquals(NetworkBodyStatus.TOO_LARGE, observation.await(WAIT).body().status());
        }
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/small"))) {
            browser.announceSize = null;
            browser.exchange("r3", "GET", "https://shop.example/small", 200, JSON, "{\"result\":\"OK\"}");
            observation.await(WAIT).json().assertValue("result", "OK");
        }
        assertTrue(captured("r3").truncated());
        assertEquals("{\"result", captured("r3").text());
    }

    // Empty is what a read returned, not what a size field said
    @Test
    void anAnnouncedSizeOfZeroIsNotTakenForAnEmptyBody() {
        start(NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true).build());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.announceSize = 0L;
            browser.announceRequestSize = false;
            // A request without Content-Type and without a declared length, as fetch sends a typed array.
            browser.exchange("r1", "POST", API, 200, JSON, "{\"result\":\"OK\"}", "", "raw-request-bytes");
            NetworkObservedResponse response = observation.await(WAIT);
            assertEquals(NetworkBodyStatus.AVAILABLE, response.body().status());
            response.json().assertValue("result", "OK");
            assertThrows(NetworkAssertionError.class, () -> response.body().assertEmpty());
            // Nothing says that this request has no body, so it is not empty. Without a content type it is not text.
            assertEquals(NetworkBodyStatus.UNSUPPORTED_FORMAT, response.requestBody().status());
            assertThrows(NetworkAssertionError.class, () -> response.requestBody().assertEmpty());
            assertThrows(NetworkAssertionError.class, () -> response.requestBody().text());
        }
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r2", "GET", API, 200, JSON, "");
            NetworkObservedResponse response = observation.await(WAIT);
            assertTrue(response.body().isEmpty(), "An empty read is what makes a body empty");
            assertTrue(response.requestBody().isEmpty(), "A GET without a length has no body");
        }
        assertEquals(List.of("RESPONSE:r1", "RESPONSE:r2"), browser.reads);
    }

    // Event reordering: a response that is delivered before its request event keeps its body
    @Test
    void aResponseThatOvertakesItsRequestEventIsBoundBeforeItsBodyIsPlanned() {
        start(NetworkBodyCaptureOptions.builder().captureResponseBodies(true).observedRequestsOnly(true).build());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.respond("r1", "POST", API, 200, JSON, "{\"result\":\"OK\"}");
            browser.request("r1", "POST", API);
            observation.await(WAIT).json().assertValue("result", "OK");
            assertEquals(1, observation.awaitAll(1, WAIT).size());
        }
        assertEquals(List.of("RESPONSE:r1"), browser.reads);
        assertTrue(browser.releases.isEmpty(), "The body of an observed exchange is not released as unwanted");
    }

    // An exchange that ended before the observation is not bound by a request event that arrives late
    @Test
    void aLateRequestEventOfAFinishedExchangeIsNotANewRequest() {
        start(responses());
        browser.respond("old", "POST", API, 200, JSON, "{\"result\":\"OLD\"}");
        browser.settle();
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.request("old", "POST", API);
            browser.exchange("new", "POST", API, 200, JSON, "{\"result\":\"NEW\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            assertEquals("new", response.requestId());
            response.json().assertValue("result", "NEW");
        }
    }

    // A request that was in flight before the observation is never bound, also after the event limit was reached
    @Test
    void anOldRequestIsNotBoundOnceEventsAreDropped() {
        browser = new Browser();
        browser.capture = responses();
        diagnostics = new NetworkDiagnostics(driver(), logger(), browser).start(NetworkDiagnosticsOptions.builder()
                .captureMode(NetworkCaptureMode.BIDI).maxCapturedEvents(4).bodyCapture(browser.capture).build());
        for (int i = 0; i < 4; i++) browser.request("filler" + i, "GET", "https://shop.example/filler");
        // Sent before the observation; its request event is over the limit and is not retained.
        browser.request("old", "POST", API);
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.respond("old", "POST", API, 200, JSON, "{\"result\":\"OLD\"}");
            NetworkObservationOutcome early = observation.outcome(Duration.ofMillis(200));
            assertEquals(NetworkObservationStatus.TIMED_OUT, early.status(), early.message());
            browser.exchange("new", "POST", API, 200, JSON, "{\"result\":\"NEW\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            assertEquals("new", response.requestId());
            response.json().assertValue("result", "NEW");
        }
    }

    // A body that is being read when the test ends still reaches the report
    @Test
    void stopGivesReadsInFlightAMomentToArrive() {
        start(responses());
        browser.holdReads = true;
        browser.drainOnIdle = true;
        browser.exchange("r1", "POST", API, 500, JSON, "{\"error\":\"last-response-before-the-failure\"}");
        browser.awaitRead();
        assertTrue(diagnostics.capturedBodies().isEmpty());
        diagnostics.stop();
        assertEquals(1, browser.idleWaits);
        assertEquals(NetworkBodyStatus.AVAILABLE, diagnostics.capturedBodies().get(0).status());
        assertTrue(new TraceHtmlExporter().export(session).contains("last-response-before-the-failure"));
    }

    // Stopping the capture drops what assertions were given, and frees the observations
    @Test
    void stopDropsContentThatWasHandedOut() {
        start(responses());
        NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"));
        NetworkResponseObservation unread = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"));
        browser.exchange("r1", "GET", API, 200, JSON, "{\"result\":\"OK\"}");
        NetworkObservedResponse response = observation.await(WAIT);
        NetworkJsonBody json = response.json();
        assertEquals("OK", json.string("result"));
        browser.settle();
        for (int i = 0; i < 62; i++) diagnostics.observeResponse(null);

        diagnostics.stop();
        assertTrue(assertThrows(NetworkAssertionError.class, () -> response.body().text()).getMessage().contains("released"));
        assertTrue(assertThrows(NetworkAssertionError.class, () -> json.string("result")).getMessage().contains("released"),
                "A reference to the parsed document reads nothing after the stop");
        // The response itself is still a fact; its content is gone.
        NetworkObservationOutcome afterStop = unread.outcome(WAIT);
        assertEquals(NetworkObservationStatus.RESPONSE, afterStop.status());
        assertEquals(NetworkBodyStatus.UNAVAILABLE, afterStop.requireResponse().body().status());
        assertThrows(NetworkAssertionError.class, () -> afterStop.requireResponse().json());

        // Observations of the ended capture no longer count as open.
        diagnostics.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                .bodyCapture(responses()).build());
        for (int i = 0; i < 64; i++) diagnostics.observeResponse(null);
        assertThrows(IllegalStateException.class, () -> diagnostics.observeResponse(null));
    }

    @Test
    void aNumberThatWouldNotFitInMemoryIsNotJson() {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r1", "GET", API, 200, JSON, "{\"n\":1e999999999}");
            NetworkObservedResponse response = observation.await(WAIT);
            assertThrows(NetworkAssertionError.class, response::json);
        }
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r2", "GET", API, 200, JSON, "{\"n\":1.5e3,\"m\":-2E-2}");
            observation.await(WAIT).json().assertValue("n", 1500).assertValue("m", new java.math.BigDecimal("-0.02"));
        }
    }

    // 11, 19: parallel requests to one endpoint are kept apart, and no body is read twice
    @Test
    void parallelRequestsAreCorrelatedByRequestId() {
        start(responses());
        // A request that is already in flight does not belong to an observation created afterwards.
        browser.request("old", "GET", API + "?n=0");
        try (NetworkResponseObservation first = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"));
             NetworkResponseObservation second = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.request("a", "GET", API + "?n=1");
            browser.request("b", "GET", API + "?n=2");
            browser.request("c", "GET", API + "?n=3");
            // Answers arrive in another order than the requests.
            browser.respond("old", "GET", API + "?n=0", 200, JSON, "{\"n\":0}");
            browser.respond("c", "GET", API + "?n=3", 200, JSON, "{\"n\":3}");
            browser.respond("b", "GET", API + "?n=2", 200, JSON, "{\"n\":2}");
            browser.respond("a", "GET", API + "?n=1", 200, JSON, "{\"n\":1}");
            List<NetworkObservedResponse> responses = first.awaitAll(3, WAIT);
            assertEquals(List.of("a", "b", "c"), responses.stream().map(NetworkObservedResponse::requestId).toList());
            for (int i = 0; i < 3; i++) responses.get(i).json().assertValue("n", i + 1);
            assertSame(responses.get(0), first.await(WAIT));
            second.await(WAIT).json().assertValue("n", 1);
        }
        assertEquals(4, browser.reads.size(), "Two observations of one request share a single read: " + browser.reads);
        // An observation gets its content before the copy for artifacts is prepared.
        browser.settle();
        assertEquals(4, diagnostics.capturedBodies().size());
    }

    // 12: a redirected request is followed to its final response; the hop never shows the final body as its own
    @Test
    void redirectsAreFollowedToTheFinalResponse() {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/start"))) {
            browser.request("r1", "GET", "https://shop.example/start");
            browser.respondHop("r1", "GET", "https://shop.example/start", 302, 0);
            browser.requestHop("r1", "GET", "https://shop.example/final", 1);
            browser.respondAt("r1", "GET", "https://shop.example/final", 200, JSON, "{\"result\":\"OK\"}", 1);
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(200);
            assertEquals(1, response.redirectCount());
            assertTrue(response.url().endsWith("/final"));
            response.json().assertValue("result", "OK");
        }
        assertEquals(List.of("RESPONSE:r1"), browser.reads);
        NetworkEvent hop = diagnostics.events().stream().filter(event -> event.response() != null
                && event.response().status() == 302).findFirst().orElseThrow();
        assertEquals("UNAVAILABLE", hop.attributes().get("responseBodyCapture"));
        browser.settle();
        assertEquals(1, diagnostics.capturedBodies().size());
        assertEquals(1, diagnostics.capturedBodies().get(0).redirectCount());
    }

    // 13: a wait is bounded, repeats nothing, and says what it saw
    @Test
    void timeoutAndTransportError() {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.request("other", "GET", API);
            long startedAt = System.nanoTime();
            NetworkObservationOutcome outcome = observation.outcome(Duration.ofMillis(200));
            assertEquals(NetworkObservationStatus.TIMED_OUT, outcome.status());
            assertTrue(Duration.ofNanos(System.nanoTime() - startedAt).toMillis() < 3000);
            assertTrue(outcome.message().contains("matching requests seen: 0"), outcome.message());
            assertThrows(NetworkAssertionError.class, outcome::requireResponse);
            browser.request("r1", "POST", API);
            NetworkObservationOutcome pending = observation.outcome(Duration.ofMillis(100));
            assertTrue(pending.message().contains("still pending"), pending.message());
            browser.fail("r1", API, "net::ERR_CONNECTION_REFUSED");
            NetworkObservationOutcome failed = observation.outcome(WAIT);
            assertEquals(NetworkObservationStatus.TRANSPORT_ERROR, failed.status());
            assertTrue(failed.message().contains("ERR_CONNECTION_REFUSED"), failed.message());
            assertThrows(NetworkAssertionError.class, () -> observation.await(WAIT));
        }
        assertEquals(1, browser.requests("r1"), "Waiting never sends the request again");
        assertThrows(IllegalArgumentException.class, () -> diagnostics.observeResponse(null).await(null));
    }

    // 14: a lost connection ends the wait with its own state, and a body in flight is reported as unavailable
    @Test
    void connectionLoss() throws Exception {
        start(responses());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.holdReads = true;
            browser.exchange("r1", "GET", API, 200, JSON, "{\"result\":\"OK\"}");
            Future<NetworkObservationOutcome> waiting = actions.submit(() -> observation.outcome(WAIT));
            browser.awaitRead();
            browser.lose(new BiDiCaptureException(BiDiFailureCategory.TRANSPORT_ERROR, "connection closed",
                    Map.of("failureCategory", "TRANSPORT_ERROR"), null));
            NetworkObservationOutcome outcome = waiting.get(5, TimeUnit.SECONDS);
            assertEquals(NetworkObservationStatus.RESPONSE, outcome.status(), "The response itself did arrive");
            NetworkBody body = outcome.requireResponse().body();
            assertEquals(NetworkBodyStatus.UNAVAILABLE, body.status());
            assertTrue(body.reason().contains("capture ended"), body.reason());
            assertThrows(NetworkAssertionError.class, body::json);
            browser.releaseReads();
        }
        try (NetworkResponseObservation late = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            assertEquals(NetworkObservationStatus.CAPTURE_UNAVAILABLE, late.outcome(Duration.ofMillis(200)).status());
        }
        assertEquals(NetworkBodyCaptureAvailability.NOT_STARTED, diagnostics.bodyCapture().responseBodies());
    }

    // 15: without data collectors the capture says so, before the action and afterwards
    @Test
    void dataCollectorsUnavailable() {
        browser = new Browser();
        browser.collectorFailure = "unknown command: network.addDataCollector";
        start(responses(), logger(), browser);
        NetworkBodyCaptureState state = diagnostics.bodyCapture();
        assertEquals(NetworkBodyCaptureAvailability.UNSUPPORTED, state.responseBodies());
        assertEquals(NetworkBodyCaptureAvailability.DISABLED, state.requestBodies());
        assertTrue(assertThrows(NetworkDiagnosticsException.class, state::requireResponseBodies).getMessage()
                .contains("unknown command"));
        assertTrue(diagnostics.isStarted(), "Events are still captured");
        assertTrue(entries.stream().anyMatch(entry -> entry.message().contains("Body capture is unavailable")));
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r1", "GET", API, 200, JSON, "{\"result\":\"OK\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(200);
            assertEquals(NetworkBodyStatus.UNAVAILABLE, response.body().status());
            NetworkAssertionError missing = assertThrows(NetworkAssertionError.class, () -> response.json().assertValue("result", "OK"));
            assertTrue(missing.getMessage().contains("not available"), missing.getMessage());
        }
        assertEquals(0, browser.reads.size());
    }

    // Capture is off unless it is asked for, and then a missing body can never satisfy an assertion
    @Test
    void bodyCaptureIsOffByDefault() {
        browser = new Browser();
        diagnostics = new NetworkDiagnostics(driver(), logger(), browser).start(
                NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
        assertFalse(NetworkDiagnosticsOptions.defaults().bodyCapture().enabled());
        assertEquals(NetworkBodyCaptureAvailability.DISABLED, diagnostics.bodyCapture().responseBodies());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("r1", "GET", API, 200, JSON, "{\"result\":\"OK\"}");
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(200);
            assertEquals(NetworkBodyStatus.DISABLED, response.body().status());
            assertThrows(NetworkAssertionError.class, response::json);
            assertThrows(NetworkAssertionError.class, () -> response.body().assertEmpty());
        }
        assertEquals(0, browser.reads.size() + browser.releases.size());
        assertTrue(diagnostics.capturedBodies().isEmpty());
        assertFalse(diagnostics.events().stream().anyMatch(event -> event.attributes().containsKey("responseBodyCapture")));
    }

    // Selective capture: what a filter excludes is released in the browser and never transferred
    @Test
    void filtersDecideWhatIsRead() {
        start(NetworkBodyCaptureOptions.builder().captureResponseBodies(true).urlContains("/api/").methods("post").build());
        browser.exchange("page", "GET", "https://shop.example/index.html", 200, "text/html", "<html>secret-page</html>");
        browser.exchange("get", "GET", API, 200, JSON, "{\"a\":1}");
        browser.exchange("image", "POST", "https://shop.example/api/upload", 200, "image/png", "binary");
        browser.exchange("post", "POST", API, 200, JSON, "{\"a\":2}");
        browser.settle();
        assertEquals(List.of("RESPONSE:post"), browser.reads);
        assertEquals(List.of("RESPONSE:page", "RESPONSE:get", "RESPONSE:image"), browser.releases);
        assertEquals("FILTERED", status("page"));
        assertEquals("FILTERED", status("get"));
        assertEquals("UNSUPPORTED_FORMAT", status("image"));
        assertEquals(1, diagnostics.capturedBodies().size());
        assertFalse(exports().contains("secret-page"));
        // An observation states the intent to read one exchange, whatever the filter says.
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"))) {
            browser.exchange("observed", "GET", API, 200, JSON, "{\"a\":3}");
            observation.await(WAIT).json().assertValue("a", 3);
        }
    }

    @Test
    void observedRequestsOnlyReadsNothingElse() {
        start(NetworkBodyCaptureOptions.builder().captureResponseBodies(true).observedRequestsOnly(true).build());
        browser.exchange("background", "GET", API, 200, JSON, "{\"a\":1}");
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
            browser.exchange("r1", "POST", API, 200, JSON, "{\"a\":2}");
            observation.await(WAIT).json().assertValue("a", 2);
        }
        browser.settle();
        assertEquals(List.of("RESPONSE:r1"), browser.reads);
        assertEquals(List.of("RESPONSE:background"), browser.releases);
    }

    // 20: closing an observation, and stopping capture, give up what was held
    @Test
    void resourcesAreReleased() {
        start(responses());
        NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"));
        browser.exchange("r1", "GET", API, 200, JSON, "{\"result\":\"OK\"}");
        NetworkObservedResponse response = observation.await(WAIT);
        response.json().assertValue("result", "OK");
        observation.close();
        observation.close();
        NetworkAssertionError released = assertThrows(NetworkAssertionError.class, () -> response.body().text());
        assertTrue(released.getMessage().contains("released"), released.getMessage());
        assertEquals(NetworkObservationStatus.CLOSED, observation.outcome(WAIT).status());
        assertTrue(diagnostics.isStarted(), "Closing an observation does not stop the capture");
        assertEquals(0, browser.closes);

        NetworkResponseObservation open = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/api/orders"));
        browser.holdReads = true;
        browser.exchange("r2", "GET", API, 200, JSON, "{\"result\":\"OK\"}");
        browser.awaitRead();
        diagnostics.stop();
        assertEquals(1, browser.closes, "Stopping closes the source, which removes its collector");
        browser.releaseReads();
        NetworkObservationOutcome outcome = open.outcome(WAIT);
        assertEquals(NetworkBodyStatus.UNAVAILABLE, outcome.requireResponse().body().status());
        open.close();
        assertEquals(1, diagnostics.capturedBodies().size(), "A body that arrives after the stop is dropped");
        for (int i = 0; i < 70; i++) diagnostics.observeResponse(null).close();
        for (int i = 0; i < 64; i++) diagnostics.observeResponse(null);
        assertThrows(IllegalStateException.class, () -> diagnostics.observeResponse(null));
    }

    @Test
    void manualEventsCanBeObservedWithoutBodies() {
        diagnostics = new NetworkDiagnostics(driver(), logger()).start(NetworkDiagnosticsOptions.defaults());
        try (NetworkResponseObservation observation = diagnostics.observeResponse(NetworkRequestCriteria.of("GET", "/manual"))) {
            diagnostics.addManualEvent(NetworkEvent.request(new NetworkRequest("m1", "GET", "https://x.example/manual", "", Instant.now(), Map.of())));
            diagnostics.addManualEvent(NetworkEvent.response(NetworkResponse.of("m1", "https://x.example/manual", 201)));
            NetworkObservedResponse response = observation.await(WAIT);
            response.assertStatus(201);
            assertEquals(NetworkBodyStatus.DISABLED, response.body().status());
        }
        assertEquals(NetworkBodyCaptureAvailability.DISABLED, diagnostics.bodyCapture().responseBodies());
    }

    @Test
    void reportShowsEachBodyOnceWithItsState() {
        start(NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true).build(),
                OverlayLogger.from(UiTestLensLogger.builder().sink(entries::add).sink(new TraceLogSink(session)).build()),
                new Browser(), true);
        browser.exchange("r1", "POST", API + "?page=2&email=a%40example.com", 200, JSON,
                "{\"result\":\"OK\",\"marker\":\"unique-response-marker\"}", JSON, "{\"marker\":\"unique-request-marker\"}");
        browser.exchange("r2", "GET", "https://shop.example/logo.png", 200, "image/png", "png");
        browser.exchange("r3", "DELETE", API, 204, "", null);
        browser.settle();
        String html = new TraceHtmlExporter().export(session);
        if (System.getProperty("dumpReport") != null) try { java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("dumpReport")), html); } catch (java.io.IOException e) { throw new IllegalStateException(e); }
        assertEquals(1, count(html, "unique-response-marker"), "The response body is written once");
        assertEquals(1, count(html, "unique-request-marker"));
        assertTrue(html.contains("Response body") && html.contains("Request body") && html.contains("Request headers")
                && html.contains("Response headers") && html.contains("Query parameters") && html.contains("Capture status")
                && html.contains("Network timing"), "Every part of an exchange has its place");
        assertTrue(html.contains("names only, values not recorded"));
        assertFalse(html.contains("a%40example.com") || html.contains("a@example.com"));
        assertTrue(html.contains("skipped, unsupported format"));
        assertTrue(html.contains("response body: empty"));
        assertTrue(html.contains("&quot;result&quot;: &quot;OK&quot;"), "JSON is laid out for reading");
    }

    // ---- the browser -------------------------------------------------------------------------------------------

    private NetworkBodyCaptureOptions responses() {
        return NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build();
    }

    private OverlayLogger logger() {
        return OverlayLogger.from(UiTestLensLogger.builder().sink(entries::add).sink(new TraceLogSink(session)).build());
    }

    private void start(NetworkBodyCaptureOptions capture) {
        start(capture, logger());
    }

    private void start(NetworkBodyCaptureOptions capture, OverlayLogger logger) {
        start(capture, logger, new Browser());
    }

    private void start(NetworkBodyCaptureOptions capture, OverlayLogger logger, Browser source) {
        start(capture, logger, source, false);
    }

    private void start(NetworkBodyCaptureOptions capture, OverlayLogger logger, Browser source, boolean headers) {
        browser = source;
        browser.capture = capture;
        diagnostics = new NetworkDiagnostics(driver(), logger, browser).start(NetworkDiagnosticsOptions.builder()
                .captureMode(NetworkCaptureMode.BIDI).includeHeaders(headers).bodyCapture(capture).build());
    }

    private NetworkCapturedBody captured(String requestId) {
        browser.settle();
        return diagnostics.capturedBodies().stream().filter(body -> body.requestId().equals(requestId)
                && body.direction() == NetworkBodyDirection.RESPONSE).findFirst().orElseThrow();
    }

    private String status(String requestId) {
        return diagnostics.events().stream().filter(event -> event.response() != null
                && event.response().requestId().equals(requestId)).findFirst().orElseThrow()
                .attributes().get("responseBodyCapture");
    }

    /** Everything Test Lens writes: the network log, the trace, the report and the log entries. */
    private String exports() {
        browser.settle();
        StringBuilder all = new StringBuilder(diagnostics.exportJson());
        all.append(new TraceJsonExporter().export(session)).append(new TraceHtmlExporter().export(session));
        for (UiTestLensLogEntry entry : entries) all.append(entry.message()).append(entry.metadata());
        for (NetworkEvent event : diagnostics.events()) all.append(event.message()).append(event.url()).append(event.attributes());
        return all.toString();
    }

    private static int count(String text, String part) {
        int count = 0;
        for (int at = text.indexOf(part); at >= 0; at = text.indexOf(part, at + 1)) count++;
        return count;
    }

    private static WebDriver driver() {
        return (WebDriver) Proxy.newProxyInstance(NetworkBodyCaptureTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class}, (proxy, method, args) -> method.getName().equals("toString") ? "driver" : null);
    }

    /** Plays the events of a browser and the answers of one data collector. */
    private final class Browser implements NetworkCaptureSourceFactory, NetworkCaptureSource, NetworkBodyChannel {
        private NetworkCaptureSink sink;
        private NetworkBodyCaptureOptions capture = NetworkBodyCaptureOptions.disabled();
        private final Map<String, String> collected = new ConcurrentHashMap<>();
        private final List<String> reads = new CopyOnWriteArrayList<>();
        private final List<String> releases = new CopyOnWriteArrayList<>();
        private final List<String> sent = new CopyOnWriteArrayList<>();
        private final List<Runnable> held = new ArrayList<>();
        private final ExecutorService reader = Executors.newSingleThreadExecutor();
        private String collectorFailure = "";
        private volatile boolean holdReads;
        private Long announceSize;
        private boolean announceRequestSize = true;
        private boolean drainOnIdle;
        private int idleWaits;
        private int closes;

        @Override public NetworkCaptureSource open(WebDriver driver, NetworkDiagnosticsOptions options, NetworkCaptureSink sink) {
            this.sink = sink;
            return this;
        }

        @Override public NetworkBodyChannel bodies() { return this; }

        @Override public void close() {
            closes++;
            reader.shutdown();
        }

        @Override public String unavailableReason(NetworkBodyDirection direction) {
            if (!capture.captures(direction)) return "Body capture is not enabled for this direction";
            return collectorFailure.isEmpty() ? "" : "The browser did not accept a WebDriver BiDi data collector: " + collectorFailure;
        }

        @Override public void read(NetworkBodyDirection direction, String requestId, Consumer<BodyRead> callback) {
            reads.add(direction + ":" + requestId);
            Runnable task = () -> {
                String content = collected.remove(direction + ":" + requestId);
                callback.accept(content == null ? BodyRead.noData("The browser holds no collected data for this request")
                        : direction == NetworkBodyDirection.REQUEST ? BodyRead.bytes(content.getBytes(StandardCharsets.UTF_8))
                        : BodyRead.text(content));
            };
            synchronized (held) {
                if (holdReads) {
                    held.add(task);
                    held.notifyAll();
                    return;
                }
            }
            reader.execute(task);
        }

        /** As the real channel does, this waits for the answer that is being handled; held reads stay held. */
        @Override public void awaitIdle(Duration timeout) {
            idleWaits++;
            if (drainOnIdle) releaseReads();
            if (!reader.isShutdown()) settle();
        }

        @Override public void release(NetworkBodyDirection direction, String requestId) {
            releases.add(direction + ":" + requestId);
            collected.remove(direction + ":" + requestId);
        }

        void awaitRead() {
            synchronized (held) {
                long deadline = System.currentTimeMillis() + 5000;
                while (held.isEmpty() && System.currentTimeMillis() < deadline) {
                    try { held.wait(50); } catch (InterruptedException interrupted) { throw new IllegalStateException(interrupted); }
                }
                assertFalse(held.isEmpty(), "A read was expected");
            }
        }

        void releaseReads() {
            List<Runnable> tasks;
            synchronized (held) {
                holdReads = false;
                tasks = new ArrayList<>(held);
                held.clear();
            }
            tasks.forEach(Runnable::run);
        }

        /** Waits until the reader has delivered everything that was asked for. */
        void settle() {
            try {
                reader.submit(() -> { }).get(5, TimeUnit.SECONDS);
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }

        void lose(RuntimeException failure) { sink.failed(failure); }

        int requests(String requestId) { return (int) sent.stream().filter(requestId::equals).count(); }

        void exchange(String id, String method, String url, int status, String type, String body) {
            exchange(id, method, url, status, type, body, "", null);
        }

        void exchange(String id, String method, String url, int status, String type, String body, String requestType,
                      String requestBody) {
            requestHop(id, method, url, 0);
            respond(id, method, url, status, type, body, requestType, requestBody, 0);
        }

        void request(String id, String method, String url) { requestHop(id, method, url, 0); }

        void requestHop(String id, String method, String url, int hop) {
            sent.add(id);
            sink.recorded(NetworkEvent.request(new NetworkRequest(id, method, url, "", Instant.now(), Map.of()),
                    Instant.now(), Map.of("redirectCount", String.valueOf(hop), "browsingContext", "ctx-1")));
        }

        void respond(String id, String method, String url, int status, String type, String body) {
            respond(id, method, url, status, type, body, "", null, 0);
        }

        void respondAt(String id, String method, String url, int status, String type, String body, int hop) {
            respond(id, method, url, status, type, body, "", null, hop);
        }

        void respondHop(String id, String method, String url, int status, int hop) {
            Map<String, String> attributes = attributes(hop, null, "", null);
            attributes.put("redirectsOn", "true");
            fire(id, method, url, status, "", attributes);
        }

        private void respond(String id, String method, String url, int status, String type, String body,
                             String requestType, String requestBody, int hop) {
            if (body != null) collected.put("RESPONSE:" + id, body);
            if (requestBody != null) collected.put("REQUEST:" + id, requestBody);
            fire(id, method, url, status, type, attributes(hop, body, requestType, requestBody));
        }

        private Map<String, String> attributes(int hop, String body, String requestType, String requestBody) {
            Map<String, String> attributes = new LinkedHashMap<>();
            attributes.put("redirectCount", String.valueOf(hop));
            attributes.put("browsingContext", "ctx-1");
            attributes.put("timingWaitMs", "12.5");
            attributes.put("timingDownloadMs", "1.5");
            long size = announceSize != null ? announceSize : body == null ? 0
                    : body.isEmpty() ? 2 : body.getBytes(StandardCharsets.UTF_8).length;
            attributes.put("bodySize", String.valueOf(size));
            if (requestBody != null && announceRequestSize) {
                attributes.put("requestContentType", requestType);
                attributes.put("requestBodySize", String.valueOf(requestBody.getBytes(StandardCharsets.UTF_8).length));
            }
            return attributes;
        }

        private void fire(String id, String method, String url, int status, String type, Map<String, String> attributes) {
            Map<String, String> headers = Map.of("Authorization", "Bearer canary-header-5", "Accept", "application/json");
            NetworkRequest request = new NetworkRequest(id, method, url, "", Instant.now(), headers);
            sink.recorded(NetworkEvent.response(new NetworkResponse(id, url, status, "", type, Duration.ofMillis(14),
                    Instant.now(), Map.of("Content-Type", type, "Set-Cookie", "sid=canary-cookie-6")), request,
                    Instant.now(), attributes));
        }

        void fail(String id, String url, String message) {
            sink.recorded(NetworkEvent.failed(new NetworkFailure(id, url, message, "FETCH_ERROR", Instant.now()),
                    Instant.now(), Map.of("redirectCount", "0")));
        }
    }
}
