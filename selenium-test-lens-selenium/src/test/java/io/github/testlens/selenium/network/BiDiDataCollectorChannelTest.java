package io.github.testlens.selenium.network;

import org.junit.jupiter.api.Test;
import org.openqa.selenium.bidi.BiDiException;
import org.openqa.selenium.bidi.network.BeforeRequestSent;
import org.openqa.selenium.bidi.network.FetchError;
import org.openqa.selenium.bidi.network.ResponseDetails;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The WebDriver BiDi commands of body capture, against scripted answers of a remote end. The answers are the ones
 * Chrome and Firefox were measured to give; this is a simulation of the protocol, not a browser.
 */
class BiDiDataCollectorChannelTest {
    private static final NetworkCaptureSink SINK = new NetworkCaptureSink() {
        @Override public void recorded(NetworkEvent event) { }
        @Override public void ignored() { }
    };

    @Test
    void noCommandIsSentWhenBodyCaptureIsOff() {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote,
                NetworkDiagnosticsOptions.defaults(), SINK);
        assertFalse(source.bodies().unavailableReason(NetworkBodyDirection.RESPONSE).isEmpty());
        source.close();
        assertEquals(List.of("close"), remote.commands, "Capture without bodies sends no command");
    }

    @Test
    void collectorIsAddedWithItsLimitsReadWithDisownAndRemovedOnce() throws Exception {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true)
                        .maxBodyBytes(4096).browsingContexts("ctx-1").build()), SINK);
        assertEquals(List.of("request", "response"), remote.sent("network.addDataCollector").get("dataTypes"));
        assertEquals(4096L, ((Number) remote.sent("network.addDataCollector").get("maxEncodedDataSize")).longValue());
        assertEquals(List.of("ctx-1"), remote.sent("network.addDataCollector").get("contexts"));
        assertFalse(remote.sent("network.addDataCollector").containsKey("urlPatterns"),
                "The protocol has no URL filter for a collector, so none is pretended");
        assertEquals("", source.bodies().unavailableReason(NetworkBodyDirection.RESPONSE));
        assertEquals("", source.bodies().unavailableReason(NetworkBodyDirection.REQUEST));

        remote.data = parameters -> Map.of("bytes", Map.of("type", "string", "value", "{\"result\":\"OK\"}"));
        BodyRead text = read(source, NetworkBodyDirection.RESPONSE, "r1");
        assertEquals(BodyRead.Kind.TEXT, text.kind());
        assertEquals("{\"result\":\"OK\"}", text.text());
        Map<String, Object> get = remote.sent("network.getData");
        assertEquals("response", get.get("dataType"));
        assertEquals("r1", get.get("request"));
        assertEquals("collector-1", get.get("collector"));
        assertEquals(true, get.get("disown"), "The browser frees the data as soon as it is read");

        remote.data = parameters -> Map.of("bytes", Map.of("type", "base64", "value", "eyJhIjoxfQ=="));
        BodyRead bytes = read(source, NetworkBodyDirection.REQUEST, "r1");
        assertEquals(BodyRead.Kind.BYTES, bytes.kind());
        assertEquals("{\"a\":1}", new String(bytes.bytes(), java.nio.charset.StandardCharsets.UTF_8));

        source.bodies().release(NetworkBodyDirection.RESPONSE, "r2");
        remote.await("network.disownData");
        assertEquals("r2", remote.sent("network.disownData").get("request"));

        source.close();
        source.close();
        assertEquals(1, remote.count("network.removeDataCollector"));
        assertEquals("collector-1", remote.sent("network.removeDataCollector").get("collector"));
        assertEquals(1, remote.closes, "The listeners are closed after the collector is removed");
        assertTrue(remote.commands.indexOf("network.removeDataCollector") < remote.commands.indexOf("close"));
        BodyRead late = read(source, NetworkBodyDirection.RESPONSE, "r3");
        assertEquals(BodyRead.Kind.FAILED, late.kind());
        assertEquals(2, remote.count("network.getData"), "Nothing is read after the stop");
    }

    @Test
    void answersOfTheBrowsersAreToldApart() throws Exception {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true).build()), SINK);
        // Firefox, and both browsers for a body over the collector's limit.
        remote.data = parameters -> { throw new BiDiException("no such network data: no data for request r1"); };
        assertEquals(BodyRead.Kind.NO_DATA, read(source, NetworkBodyDirection.RESPONSE, "r1").kind());
        // Chrome, for a request without a body.
        remote.data = parameters -> { throw new BiDiException("unknown error: No post data available for the request"); };
        assertEquals(BodyRead.Kind.NO_DATA, read(source, NetworkBodyDirection.REQUEST, "r1").kind());
        remote.data = parameters -> { throw new BiDiException("unknown error: target crashed\n at remote stack line"); };
        BodyRead failed = read(source, NetworkBodyDirection.RESPONSE, "r1");
        assertEquals(BodyRead.Kind.FAILED, failed.kind());
        assertTrue(failed.reason().contains("target crashed") && !failed.reason().contains("remote stack"), failed.reason());
        remote.data = parameters -> Map.of("bytes", Map.of("type", "base64", "value", "***"));
        assertEquals(BodyRead.Kind.FAILED, read(source, NetworkBodyDirection.RESPONSE, "r1").kind());
        remote.data = parameters -> Map.of();
        assertEquals(BodyRead.Kind.FAILED, read(source, NetworkBodyDirection.RESPONSE, "r1").kind());
        source.close();
    }

    @Test
    void aBrowserWithoutCollectorsKeepsItsEventsAndSaysWhy() throws Exception {
        Remote remote = new Remote();
        remote.collector = parameters -> { throw new BiDiException("unknown command: network.addDataCollector"); };
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()), SINK);
        assertTrue(source.bodies().unavailableReason(NetworkBodyDirection.RESPONSE)
                .contains("unknown command: network.addDataCollector"));
        assertEquals("Body capture is not enabled for this direction",
                source.bodies().unavailableReason(NetworkBodyDirection.REQUEST));
        assertEquals(BodyRead.Kind.FAILED, read(source, NetworkBodyDirection.RESPONSE, "r1").kind());
        source.bodies().release(NetworkBodyDirection.RESPONSE, "r1");
        source.close();
        assertEquals(List.of("network.addDataCollector", "close"), remote.commands,
                "No read, no release and no removal without a collector, and no other technology instead");
        assertEquals(1, remote.listeners, "The event listeners stay registered");
    }

    @Test
    void aBrowserThatCollectsOnlyResponsesIsUsedForResponses() {
        Remote remote = new Remote();
        remote.collector = parameters -> {
            if (((List<?>) parameters.get("dataTypes")).contains("request")) {
                throw new BiDiException("invalid argument: dataTypes");
            }
            return Map.of("collector", "responses-only");
        };
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true).build()), SINK);
        assertEquals("", source.bodies().unavailableReason(NetworkBodyDirection.RESPONSE));
        assertTrue(source.bodies().unavailableReason(NetworkBodyDirection.REQUEST).contains("invalid argument"));
        source.close();
        assertEquals("responses-only", remote.sent("network.removeDataCollector").get("collector"));
    }

    @Test
    void aSessionThatIsGoneDoesNotFailTheStop() {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()), SINK);
        remote.remove = parameters -> { throw new BiDiException("no such network collector: collector-1"); };
        source.close();
        assertEquals(1, remote.closes);
    }

    @Test
    void aReleaseTheBrowserRefusesBecauseTheBodyIsNotStoredYetIsRepeatedOnce() throws Exception {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureRequestBodies(true).captureResponseBodies(true).build()), SINK);
        // The answer Firefox was measured to give when the release reaches it before the body does.
        remote.disown = parameters -> {
            throw new BiDiException("no such network data: Network data for request id r1 and DataType response "
                    + "does not match collector collector-1");
        };
        source.bodies().release(NetworkBodyDirection.RESPONSE, "r1");
        remote.await("network.disownData", 2);
        Thread.sleep(700);
        assertEquals(2, remote.count("network.disownData"), "One second attempt, and no third");

        // A request body is complete when the request is sent, so its release has nothing to wait for.
        source.bodies().release(NetworkBodyDirection.REQUEST, "r2");
        remote.await("network.disownData", 3);
        Thread.sleep(700);
        assertEquals(3, remote.count("network.disownData"));

        // Another refusal is not a body that is still on its way.
        remote.disown = parameters -> { throw new BiDiException("invalid argument: collector"); };
        source.bodies().release(NetworkBodyDirection.RESPONSE, "r3");
        remote.await("network.disownData", 4);
        Thread.sleep(700);
        assertEquals(4, remote.count("network.disownData"));

        remote.disown = parameters -> { throw new BiDiException("no such network data"); };
        source.bodies().release(NetworkBodyDirection.RESPONSE, "r4");
        remote.await("network.disownData", 5);
        source.close();
        Thread.sleep(700);
        assertEquals(5, remote.count("network.disownData"), "Nothing is repeated after the stop");
    }

    @Test
    void aReadAnObservationWaitsForGoesBeforeTheOthersAndIdleIsKnown() throws Exception {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()), SINK);
        LinkedBlockingQueue<String> entered = new LinkedBlockingQueue<>();
        LinkedBlockingQueue<String> release = new LinkedBlockingQueue<>();
        List<String> order = new CopyOnWriteArrayList<>();
        remote.data = parameters -> {
            order.add(String.valueOf(parameters.get("request")));
            if (parameters.get("request").equals("first")) {
                entered.add("in");
                try {
                    release.poll(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return Map.of("bytes", Map.of("type", "string", "value", "x"));
        };
        LinkedBlockingQueue<BodyRead> results = new LinkedBlockingQueue<>();
        source.bodies().read(NetworkBodyDirection.RESPONSE, "first", false, results::add);
        assertEquals("in", entered.poll(5, TimeUnit.SECONDS));
        source.bodies().read(NetworkBodyDirection.RESPONSE, "background-1", false, results::add);
        source.bodies().read(NetworkBodyDirection.RESPONSE, "background-2", false, results::add);
        source.bodies().read(NetworkBodyDirection.RESPONSE, "observed", true, results::add);

        long startedAt = System.nanoTime();
        source.bodies().awaitIdle(java.time.Duration.ofMillis(200));
        long waited = (System.nanoTime() - startedAt) / 1_000_000;
        assertTrue(waited >= 150 && waited < 3000, "The wait for idle is bounded: " + waited + " ms");
        assertEquals(0, results.size());

        release.add("go");
        source.bodies().awaitIdle(java.time.Duration.ofSeconds(5));
        assertEquals(4, results.size(), "Idle means every read was answered");
        assertEquals(List.of("first", "observed", "background-1", "background-2"), order);
        source.close();
    }

    @Test
    void aFullQueueGivesWayToAReadAnObservationWaitsFor() throws Exception {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()), SINK);
        LinkedBlockingQueue<String> entered = new LinkedBlockingQueue<>();
        LinkedBlockingQueue<String> release = new LinkedBlockingQueue<>();
        remote.data = parameters -> {
            if (parameters.get("request").equals("first")) {
                entered.add("in");
                try {
                    release.poll(5, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            return Map.of("bytes", Map.of("type", "string", "value", "body-of-" + parameters.get("request")));
        };
        Map<String, BodyRead> answers = new java.util.concurrent.ConcurrentHashMap<>();
        source.bodies().read(NetworkBodyDirection.RESPONSE, "first", false, read -> answers.put("first", read));
        assertEquals("in", entered.poll(5, TimeUnit.SECONDS));
        for (int i = 0; i < 256; i++) {
            String id = "background-" + i;
            source.bodies().read(NetworkBodyDirection.RESPONSE, id, false, read -> answers.put(id, read));
        }
        assertTrue(answers.isEmpty(), "The queue holds 256 reads");
        source.bodies().read(NetworkBodyDirection.RESPONSE, "one-more", false, read -> answers.put("one-more", read));
        assertEquals(BodyRead.Kind.FAILED, answers.get("one-more").kind(), "Background work over the limit is refused");

        source.bodies().read(NetworkBodyDirection.RESPONSE, "observed", true, read -> answers.put("observed", read));
        assertEquals(BodyRead.Kind.FAILED, answers.get("background-255").kind(), "The last background read gave way");
        assertTrue(answers.get("background-255").reason().contains("busy"));

        release.add("go");
        source.bodies().awaitIdle(java.time.Duration.ofSeconds(10));
        assertEquals("body-of-observed", answers.get("observed").text());
        assertEquals("body-of-background-254", answers.get("background-254").text());
        assertEquals(259, answers.size(), "Every read was answered once");
        source.close();
    }

    @Test
    void pendingReadsEndWhenCaptureStops() throws Exception {
        Remote remote = new Remote();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.subscribe(remote, options(
                NetworkBodyCaptureOptions.builder().captureResponseBodies(true).build()), SINK);
        LinkedBlockingQueue<String> entered = new LinkedBlockingQueue<>();
        LinkedBlockingQueue<String> release = new LinkedBlockingQueue<>();
        remote.data = parameters -> {
            entered.add("in");
            try {
                release.poll(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                // The stop interrupts a read that is in flight.
            }
            return Map.of("bytes", Map.of("type", "string", "value", "late"));
        };
        LinkedBlockingQueue<BodyRead> results = new LinkedBlockingQueue<>();
        source.bodies().read(NetworkBodyDirection.RESPONSE, "r1", results::add);
        assertEquals("in", entered.poll(5, TimeUnit.SECONDS));
        source.bodies().read(NetworkBodyDirection.RESPONSE, "r2", results::add);
        source.bodies().read(NetworkBodyDirection.RESPONSE, "r3", results::add);
        long startedAt = System.nanoTime();
        source.close();
        assertTrue((System.nanoTime() - startedAt) / 1_000_000 < 3000, "The stop does not wait for a slow read");
        release.add("go");
        List<BodyRead> all = new ArrayList<>();
        for (int i = 0; i < 3; i++) all.add(results.poll(5, TimeUnit.SECONDS));
        assertEquals(2, all.stream().filter(read -> read.kind() == BodyRead.Kind.FAILED
                && read.reason().contains("stopped before the body was read")).count(), "Each queued read is answered");
        assertEquals(1, remote.count("network.getData"), "Queued reads are not sent after the stop");
    }

    private static NetworkDiagnosticsOptions options(NetworkBodyCaptureOptions capture) {
        return NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).bodyCapture(capture).build();
    }

    private static BodyRead read(NetworkCaptureSource source, NetworkBodyDirection direction,
                                                    String requestId) throws InterruptedException {
        LinkedBlockingQueue<BodyRead> result = new LinkedBlockingQueue<>();
        source.bodies().read(direction, requestId, result::add);
        BodyRead read = result.poll(5, TimeUnit.SECONDS);
        assertTrue(read != null, "The read was answered");
        return read;
    }

    private static final class Remote implements SeleniumBiDiNetworkCaptureSource.Module {
        private final List<String> commands = new CopyOnWriteArrayList<>();
        private final List<Map<String, Object>> parameters = new CopyOnWriteArrayList<>();
        private volatile Function<Map<String, Object>, Map<String, Object>> collector =
                parameters -> Map.of("collector", "collector-1");
        private volatile Function<Map<String, Object>, Map<String, Object>> data = parameters -> Map.of();
        private volatile Function<Map<String, Object>, Map<String, Object>> remove = parameters -> Map.of();
        private volatile Function<Map<String, Object>, Map<String, Object>> disown = parameters -> Map.of();
        private int listeners;
        private int closes;

        @Override public Map<String, Object> command(String method, Map<String, Object> sent) {
            commands.add(method);
            parameters.add(Map.copyOf(sent));
            return switch (method) {
                case "network.addDataCollector" -> collector.apply(sent);
                case "network.getData" -> data.apply(sent);
                case "network.removeDataCollector" -> remove.apply(sent);
                case "network.disownData" -> disown.apply(sent);
                default -> Map.of();
            };
        }

        Map<String, Object> sent(String method) {
            int index = commands.lastIndexOf(method);
            assertTrue(index >= 0, method + " was sent: " + commands);
            return parameters.get(index - (int) commands.subList(0, index).stream().filter("close"::equals).count());
        }

        int count(String method) { return (int) commands.stream().filter(method::equals).count(); }

        void await(String method) throws InterruptedException {
            await(method, 1);
        }

        void await(String method, int times) throws InterruptedException {
            long deadline = System.currentTimeMillis() + 5000;
            while (count(method) < times && System.currentTimeMillis() < deadline) Thread.sleep(10);
        }

        @Override public void onBeforeRequestSent(Consumer<BeforeRequestSent> consumer) { listeners++; }
        @Override public void onResponseCompleted(Consumer<ResponseDetails> consumer) { }
        @Override public void onFetchError(Consumer<FetchError> consumer) { }
        @Override public void close() {
            closes++;
            commands.add("close");
        }
    }
}
