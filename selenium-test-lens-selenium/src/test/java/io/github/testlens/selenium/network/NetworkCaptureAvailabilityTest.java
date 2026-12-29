package io.github.testlens.selenium.network;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.redaction.RedactionPolicy;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.WebDriver;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Availability policy, bounded start recovery and release of a capture that failed. */
class NetworkCaptureAvailabilityTest {

    @Test
    void defaultsAreTheBehaviorOf070OneAttemptAndNoExceptionFromStart() {
        NetworkDiagnosticsOptions defaults = NetworkDiagnosticsOptions.defaults();
        assertEquals(NetworkCaptureAvailability.OPTIONAL, defaults.availability());
        assertEquals(1, defaults.maxStartAttempts());
        assertEquals(NetworkCaptureAvailability.OPTIONAL,
                NetworkDiagnosticsOptions.builder().availability(null).build().availability());
        assertThrows(IllegalArgumentException.class, () -> NetworkDiagnosticsOptions.builder().maxStartAttempts(0));
        assertThrows(IllegalArgumentException.class, () -> NetworkDiagnosticsOptions.builder()
                .maxStartAttempts(NetworkDiagnosticsOptions.MAX_START_ATTEMPTS + 1));

        ScriptedFactory factory = new ScriptedFactory(transport("no answer"));
        NetworkDiagnostics diagnostics = assertDoesNotThrow(() -> diagnostics(factory, new ArrayList<>())
                .start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build()));

        assertEquals(1, factory.opens.get(), "a transient failure is not retried unless the caller allows it");
        assertEquals(NetworkDiagnosticsStatus.FAILED, diagnostics.summary().status());
        assertFalse(diagnostics.isStarted());
    }

    @Test
    void optionalFailureIsReportedWithRequestedModeActiveModeStatusAndCauseAndNothingElseIsStarted() {
        List<UiTestLensLogEntry> entries = new ArrayList<>();
        ScriptedFactory factory = new ScriptedFactory(transport("no answer to session.subscribe"));
        NetworkDiagnostics diagnostics = diagnostics(factory, entries).start(options(NetworkCaptureMode.BIDI,
                NetworkCaptureAvailability.OPTIONAL, 1));

        NetworkCaptureState state = diagnostics.captureState();
        assertEquals(NetworkCaptureMode.BIDI, state.requestedMode());
        assertTrue(state.activeMode().isEmpty(), "no other capture source is selected");
        assertFalse(state.available());
        assertEquals(NetworkDiagnosticsStatus.FAILED, state.status());
        assertEquals(NetworkCaptureAvailability.OPTIONAL, state.availability());
        assertEquals("TRANSPORT_ERROR", state.failureCategory());
        assertEquals("REGISTER_LISTENERS", state.failureStage());
        assertEquals(1, state.startAttempts());
        assertEquals("network.responseStarted", state.diagnostics().get("failedListener"));
        Throwable cause = state.failure().orElseThrow();
        assertTrue(cause.toString().contains("BiDiCaptureException"), cause.toString());
        assertTrue(cause.getCause().toString().contains("TimeoutException"), "the real cause is kept: " + cause.getCause());
        assertTrue(state.describe().startsWith(
                "requested=BIDI, active=NONE, status=FAILED, availability=OPTIONAL, category=TRANSPORT_ERROR"),
                state.describe());

        UiTestLensLogEntry reported = entries.stream()
                .filter(entry -> entry.eventType() == UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED).findFirst().orElseThrow();
        assertEquals(UiTestLensStatus.WARN, reported.status(), "an optional capture that is missing is a warning");
        assertEquals(UiTestLensLogLevel.WARN, reported.level());
        assertEquals("BIDI", reported.metadata().get("requestedMode"));
        assertEquals("", reported.metadata().get("activeMode"));
        assertEquals("FAILED", reported.metadata().get("captureStatus"));
        assertEquals("OPTIONAL", reported.metadata().get("availability"));
        assertEquals("TRANSPORT_ERROR", reported.metadata().get("failureCategory"));
        assertEquals("REGISTER_LISTENERS", reported.metadata().get("initializationStage"));
        assertEquals("1", reported.metadata().get("captureStartAttempts"));
    }

    @Test
    void networkChecksNeverPassWithoutDataUnderEitherPolicy() {
        for (NetworkCaptureAvailability availability : NetworkCaptureAvailability.values()) {
            ScriptedFactory factory = new ScriptedFactory(transport("no answer"));
            NetworkDiagnostics diagnostics = diagnostics(factory, new ArrayList<>());
            try {
                diagnostics.start(options(NetworkCaptureMode.BIDI, availability, 1));
            } catch (NetworkDiagnosticsException expectedForRequired) {
                assertEquals(NetworkCaptureAvailability.REQUIRED, availability);
            }

            assertThrows(NetworkAssertionError.class, diagnostics::assertNoFailedRequests, availability.name());
            NetworkWaitResult wait = diagnostics.waitForResponse(NetworkWaitCondition.builder()
                    .urlContains("/api").status(200).timeout(Duration.ofMillis(50)).build());
            assertEquals(NetworkWaitStatus.FAILED, wait.status(), availability.name());
            assertEquals(NetworkWaitFailureReason.CAPTURE_START_FAILED, wait.failureReason());
            assertThrows(NetworkAssertionError.class, () -> diagnostics.expectResponse()
                    .urlContains("/api").status(200).waitNow(), availability.name());
            assertTrue(diagnostics.findMatchingEvent(NetworkWaitCondition.builder().urlContains("/api").build()).isEmpty());
        }
    }

    @Test
    void requiredCaptureThatCannotStartIsAnErrorWithTheSameFacts() {
        String secret = "tenant-token-5f1c";
        List<UiTestLensLogEntry> entries = new ArrayList<>();
        ScriptedFactory factory = new ScriptedFactory(transport("no answer for wss://hub.example/session?key=" + secret));
        NetworkDiagnostics diagnostics = new NetworkDiagnostics(driver(), OverlayLogger.from(UiTestLensLogger.builder()
                .redactionPolicy(RedactionPolicy.builder().secret(secret).build()).sink(entries::add).build()), factory);

        NetworkDiagnosticsException failure = assertThrows(NetworkDiagnosticsException.class,
                () -> diagnostics.start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.REQUIRED, 1)));

        assertTrue(failure.getMessage().startsWith("Required network capture is unavailable: requested=BIDI, "
                + "active=NONE, status=FAILED, availability=REQUIRED, category=TRANSPORT_ERROR, "
                + "stage=REGISTER_LISTENERS, attempts=1"), failure.getMessage());
        NetworkCaptureState state = failure.captureState().orElseThrow();
        assertEquals(NetworkDiagnosticsStatus.FAILED, state.status());
        assertNotSame(factory.failures.get(0), failure.getCause(), "the cause crosses the boundary as a redacted copy");
        assertTrue(failure.getCause().toString().contains("BiDiCaptureException"));
        for (String text : List.of(failure.getMessage(), String.valueOf(failure.getCause()),
                String.valueOf(failure.getCause().getCause()), state.describe(), state.message())) {
            assertFalse(text.contains(secret), text);
        }
        UiTestLensLogEntry reported = entries.stream()
                .filter(entry -> entry.eventType() == UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED).findFirst().orElseThrow();
        assertEquals(UiTestLensStatus.FAILED, reported.status());
        assertEquals(UiTestLensLogLevel.ERROR, reported.level());
        assertEquals("REQUIRED", reported.metadata().get("availability"));
        assertFalse(diagnostics.isStarted());
        assertTrue(diagnostics.activeCaptureMode().isEmpty());
    }

    @Test
    void requiredAppliesToEveryBrowserCaptureThatIsUnavailableAndToNoOtherMode() {
        ScriptedFactory unsupported = new ScriptedFactory(new NetworkCaptureUnsupportedException("BiDi unavailable"));
        NetworkDiagnosticsException rejected = assertThrows(NetworkDiagnosticsException.class,
                () -> diagnostics(unsupported, new ArrayList<>())
                        .start(options(NetworkCaptureMode.AUTO, NetworkCaptureAvailability.REQUIRED, 3)));
        assertEquals(NetworkDiagnosticsStatus.UNSUPPORTED, rejected.captureState().orElseThrow().status());
        assertEquals("UNSUPPORTED", rejected.captureState().orElseThrow().failureCategory());
        assertEquals(1, unsupported.opens.get(), "an unsupported session is not retried");

        NetworkDiagnosticsException notImplemented = assertThrows(NetworkDiagnosticsException.class,
                () -> diagnostics(new ScriptedFactory(), new ArrayList<>())
                        .start(options(NetworkCaptureMode.PERFORMANCE_LOGS, NetworkCaptureAvailability.REQUIRED, 1)));
        assertEquals(NetworkDiagnosticsStatus.UNSUPPORTED, notImplemented.captureState().orElseThrow().status());
        assertEquals("UNSUPPORTED", notImplemented.captureState().orElseThrow().failureCategory(),
                "a mode that is not implemented names its category like every other unavailable capture");
        assertEquals("UNSUPPORTED", notImplemented.traceFailureDetails().get("network.failureCategory"));
        assertTrue(notImplemented.getMessage().contains("PERFORMANCE_LOGS is not implemented"), notImplemented.getMessage());

        for (NetworkCaptureMode mode : List.of(NetworkCaptureMode.OFF, NetworkCaptureMode.MANUAL, NetworkCaptureMode.BIDI)) {
            ScriptedFactory healthy = new ScriptedFactory();
            NetworkDiagnostics diagnostics = assertDoesNotThrow(() -> diagnostics(healthy, new ArrayList<>())
                    .start(options(mode, NetworkCaptureAvailability.REQUIRED, 1)), mode.name());
            assertEquals(mode != NetworkCaptureMode.OFF, diagnostics.captureState().available(), mode.name());
        }
    }

    @Test
    void transientStartFailureIsRetriedOnceAllowedAndTheSecondCaptureIsTheOnlyOneThatRecords() {
        List<UiTestLensLogEntry> entries = new ArrayList<>();
        ScriptedFactory factory = new ScriptedFactory(transport("no answer"));
        NetworkDiagnostics diagnostics = diagnostics(factory, entries)
                .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.REQUIRED, 2));

        assertEquals(2, factory.opens.get());
        assertTrue(diagnostics.isStarted());
        NetworkCaptureState state = diagnostics.captureState();
        assertEquals(NetworkDiagnosticsStatus.STARTED, state.status());
        assertEquals(NetworkCaptureMode.BIDI, state.activeMode().orElseThrow());
        assertEquals(2, state.startAttempts());
        assertTrue(state.failure().isEmpty());
        assertEquals("", state.failureCategory());
        List<UiTestLensLogEntry> started = entries.stream()
                .filter(entry -> entry.eventType() == UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED).toList();
        assertEquals(2, started.size(), "the failed attempt and the start are both reported");
        assertEquals(UiTestLensStatus.WARN, started.get(0).status());
        assertEquals("Network capture start attempt 1 of 2 failed (TRANSPORT_ERROR); retrying", started.get(0).message());
        assertEquals(UiTestLensStatus.STARTED, started.get(1).status());
        assertEquals("2", started.get(1).metadata().get("captureStartAttempts"));

        factory.sources.get(0).sink.recorded(response("r1", "/api/items", 200));
        assertEquals(NetworkWaitStatus.MATCHED, diagnostics.waitForResponse("/api/items", 200).status());
        assertDoesNotThrow(diagnostics::assertNoFailedRequests);
        diagnostics.stop();
        assertEquals(1, factory.sources.get(0).closes.get());
    }

    @Test
    void recoveryIsBoundedAndSkipsFailuresAnotherAttemptCannotChange() {
        ScriptedFactory persistent = new ScriptedFactory(transport("a"), transport("b"), transport("c"), transport("d"));
        NetworkDiagnostics diagnostics = diagnostics(persistent, new ArrayList<>())
                .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.OPTIONAL, 3));
        assertEquals(3, persistent.opens.get(), "never more than the configured attempts");
        assertEquals(NetworkDiagnosticsStatus.FAILED, diagnostics.summary().status());
        assertEquals(3, diagnostics.captureState().startAttempts());

        for (RuntimeException permanent : List.of(
                new BiDiCaptureException(BiDiFailureCategory.PROTOCOL_ERROR, "subscription rejected", Map.of(), null),
                new BiDiCaptureException(BiDiFailureCategory.BINARY_INCOMPATIBILITY, "incompatible Selenium", Map.of(), null),
                new BiDiCaptureException(BiDiFailureCategory.SESSION_CLOSED, "session closed", Map.of(), null),
                new BiDiCaptureException(BiDiFailureCategory.INITIALIZATION_FAILED, "session has no BiDi endpoint",
                        Map.of("webSocketUrlCapability", "false"), null),
                new IllegalStateException("unknown failure"))) {
            ScriptedFactory factory = new ScriptedFactory(permanent);
            NetworkDiagnostics failed = diagnostics(factory, new ArrayList<>())
                    .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.OPTIONAL, 3));
            assertEquals(1, factory.opens.get(), permanent.toString());
            assertEquals(NetworkDiagnosticsStatus.FAILED, failed.summary().status());
        }
    }

    @Test
    void costOfRecoveryIsItsBackoffAndOnlyOnTheFailurePath() {
        long[] elapsedMillis = new long[4];
        for (int attempts = 1; attempts <= 3; attempts++) {
            ScriptedFactory failing = new ScriptedFactory(transport("a"), transport("b"), transport("c"));
            long started = System.nanoTime();
            diagnostics(failing, new ArrayList<>())
                    .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.OPTIONAL, attempts));
            elapsedMillis[attempts] = (System.nanoTime() - started) / 1_000_000;
            assertEquals(attempts, failing.opens.get());
            System.out.println("RECOVERY_COST failure-path attempts=" + attempts + " elapsedMs=" + elapsedMillis[attempts]);
        }
        // 250 ms before the second attempt and 500 ms before the third; nothing before the first.
        assertTrue(elapsedMillis[1] < 200, "one attempt waits for nothing: " + elapsedMillis[1] + " ms");
        assertTrue(elapsedMillis[2] >= 250 && elapsedMillis[2] < 2_000, "two attempts: " + elapsedMillis[2] + " ms");
        assertTrue(elapsedMillis[3] >= 750 && elapsedMillis[3] < 3_000, "three attempts: " + elapsedMillis[3] + " ms");

        ScriptedFactory healthy = new ScriptedFactory();
        long started = System.nanoTime();
        diagnostics(healthy, new ArrayList<>())
                .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.REQUIRED, 3));
        long successMillis = (System.nanoTime() - started) / 1_000_000;
        System.out.println("RECOVERY_COST success-path attempts-allowed=3 elapsedMs=" + successMillis);
        assertEquals(1, healthy.opens.get(), "a start that succeeds opens the capture once");
        assertTrue(successMillis < 200, "no backoff on the success path: " + successMillis + " ms");
    }

    @Test
    void initializationFailureOfASessionThatAdvertisesBiDiIsWorthAnotherAttempt() {
        ScriptedFactory factory = new ScriptedFactory(new BiDiCaptureException(BiDiFailureCategory.INITIALIZATION_FAILED,
                "Unable to initialize the WebDriver BiDi connection", Map.of("webSocketUrlCapability", "true"), null));
        NetworkDiagnostics diagnostics = diagnostics(factory, new ArrayList<>())
                .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.OPTIONAL, 2));
        assertEquals(2, factory.opens.get());
        assertTrue(diagnostics.isStarted());
    }

    @Test
    void stopDuringRecoveryCancelsTheRemainingAttemptsAndIsNotReportedAsAMissingRequiredCapture() throws Exception {
        ScriptedFactory factory = new ScriptedFactory(transport("a"), transport("b"), transport("c"));
        NetworkDiagnostics diagnostics = diagnostics(factory, new ArrayList<>());
        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<?> starting = executor.submit(() -> diagnostics.start(
                    options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.REQUIRED, 3)));
            assertTrue(factory.firstOpenFinished.await(2, TimeUnit.SECONDS));
            diagnostics.stop();

            assertDoesNotThrow(() -> starting.get(5, TimeUnit.SECONDS), "a cancelled start is not a failed requirement");
            assertEquals(1, factory.opens.get(), "no attempt is made after the caller stopped the capture");
            assertEquals(NetworkDiagnosticsStatus.STOPPED, diagnostics.summary().status());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void captureLostInTheMomentAfterItStartedIsALossNotAFailedStart() {
        List<UiTestLensLogEntry> entries = new CopyOnWriteArrayList<>();
        ScriptedFactory factory = new ScriptedFactory();
        // The capture fails while the start is still reporting its success: the narrowest moment a callback can hit.
        NetworkDiagnostics diagnostics = new NetworkDiagnostics(driver(), OverlayLogger.from(UiTestLensLogger.builder()
                .sink(entry -> {
                    entries.add(entry);
                    if (entry.eventType() != UiTestLensEventType.NETWORK_DIAGNOSTICS_STARTED
                            || entry.status() != UiTestLensStatus.STARTED) return;
                    Thread callback = new Thread(() -> factory.sources.get(0).sink.failed(new BiDiCaptureException(
                            BiDiFailureCategory.PROTOCOL_ERROR, "WebDriver BiDi event processing failed",
                            Map.of("initializationStage", "PROCESS_EVENT"), new IllegalStateException("bad event"))));
                    callback.start();
                    try {
                        callback.join(5_000);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                    }
                }).build()), factory);

        assertDoesNotThrow(() -> diagnostics.start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.REQUIRED, 3)),
                "the start succeeded; whether start() throws must not depend on when a later failure arrives");

        NetworkCaptureState state = diagnostics.captureState();
        assertEquals(NetworkDiagnosticsStatus.FAILED, state.status());
        assertFalse(state.available());
        assertEquals("PROTOCOL_ERROR", state.failureCategory());
        assertEquals(1, factory.opens.get(), "a lost capture is not a failed start and is not retried");
        UiTestLensLogEntry startedEntry = entries.stream()
                .filter(entry -> entry.status() == UiTestLensStatus.STARTED).findFirst().orElseThrow();
        assertEquals("STARTED", startedEntry.metadata().get("captureStatus"),
                "the event of the successful start is not relabelled by the loss that followed");
        assertEquals("BIDI", startedEntry.metadata().get("activeMode"));
        assertTrue(entries.stream().anyMatch(entry -> entry.status() == UiTestLensStatus.FAILED
                && entry.level() == UiTestLensLogLevel.ERROR && "FAILED".equals(entry.metadata().get("captureStatus"))
                && "EVENT".equals(entry.metadata().get("lossDetectedBy"))),
                "the loss is its own event, an error under REQUIRED, and says what noticed it");
        assertThrows(NetworkAssertionError.class, diagnostics::assertNoFailedRequests);
        assertEquals(0, factory.sources.get(0).closes.get());

        diagnostics.stop();

        assertEquals(1, factory.sources.get(0).closes.get(), "the capture is released by stop");
        assertTrue(diagnostics.captureState().message().startsWith("Network diagnostics stopped after the capture was lost"),
                diagnostics.captureState().describe());
    }

    @Test
    void captureLostWhileRunningIsReportedAndItsConnectionIsReleasedByStop() {
        List<UiTestLensLogEntry> entries = new ArrayList<>();
        ScriptedFactory factory = new ScriptedFactory();
        NetworkDiagnostics diagnostics = diagnostics(factory, entries)
                .start(options(NetworkCaptureMode.BIDI, NetworkCaptureAvailability.OPTIONAL, 2));
        ScriptedSource source = factory.sources.get(0);
        source.sink.recorded(response("r1", "/before", 200));

        source.sink.failed(new BiDiCaptureException(BiDiFailureCategory.TRANSPORT_ERROR,
                "WebDriver BiDi event processing failed", Map.of("initializationStage", "PROCESS_EVENT"),
                new IllegalStateException("socket closed")));

        NetworkCaptureState lost = diagnostics.captureState();
        assertFalse(lost.available());
        assertEquals(NetworkDiagnosticsStatus.FAILED, lost.status());
        assertEquals("TRANSPORT_ERROR", lost.failureCategory());
        assertEquals("PROCESS_EVENT", lost.failureStage());
        assertEquals(1, factory.opens.get(), "a capture that was lost is not reopened behind the test's back");
        assertThrows(NetworkAssertionError.class, diagnostics::assertNoFailedRequests,
                "the snapshot has a gap, so it cannot prove there were no failed requests");
        assertEquals(0, source.closes.get());

        diagnostics.stop();

        assertEquals(1, source.closes.get(), "the listeners and the connection of the failed capture are released");
        NetworkCaptureState stopped = diagnostics.captureState();
        assertEquals(NetworkDiagnosticsStatus.STOPPED, stopped.status());
        assertEquals("TRANSPORT_ERROR", stopped.failureCategory(), "the cause stays readable after stop");
        assertTrue(stopped.failure().isPresent());
        assertThrows(NetworkAssertionError.class, diagnostics::assertNoFailedRequests);
        diagnostics.stop();
        assertEquals(1, source.closes.get());
    }

    private static NetworkDiagnosticsOptions options(NetworkCaptureMode mode, NetworkCaptureAvailability availability,
                                                     int attempts) {
        return NetworkDiagnosticsOptions.builder().captureMode(mode).availability(availability)
                .maxStartAttempts(attempts).build();
    }

    private static NetworkDiagnostics diagnostics(NetworkCaptureSourceFactory factory, List<UiTestLensLogEntry> entries) {
        return new NetworkDiagnostics(driver(),
                OverlayLogger.from(UiTestLensLogger.builder().sink(entries::add).build()), factory);
    }

    /** The failure the consumer reported: a subscribe command that got no answer after the connection was created. */
    private static BiDiCaptureException transport(String detail) {
        return new BiDiCaptureException(BiDiFailureCategory.TRANSPORT_ERROR,
                "BiDi connection was created but network listener registration failed",
                Map.of("initializationStage", "REGISTER_LISTENERS", "failedListener", "network.responseStarted",
                        "registeredListeners", "1", "listenerCount", "4"),
                new org.openqa.selenium.TimeoutException(detail));
    }

    private static NetworkEvent response(String id, String url, int status) {
        return NetworkEvent.response(NetworkResponse.of(id, url, status), Instant.now(), Map.of("redirectCount", "0"));
    }

    private static WebDriver driver() {
        return (WebDriver) Proxy.newProxyInstance(NetworkCaptureAvailabilityTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class}, (proxy, method, args) ->
                        method.getName().equals("toString") ? "network-driver" : null);
    }

    /** Fails the scripted number of opens, then succeeds. */
    private static final class ScriptedFactory implements NetworkCaptureSourceFactory {
        private final List<RuntimeException> failures;
        private final AtomicInteger opens = new AtomicInteger();
        private final List<ScriptedSource> sources = new CopyOnWriteArrayList<>();
        private final CountDownLatch firstOpenFinished = new CountDownLatch(1);

        private ScriptedFactory(RuntimeException... failures) {
            this.failures = List.of(failures);
        }

        @Override
        public NetworkCaptureSource open(WebDriver driver, NetworkDiagnosticsOptions options, NetworkCaptureSink sink) {
            int call = opens.incrementAndGet();
            try {
                if (call <= failures.size()) throw failures.get(call - 1);
                ScriptedSource source = new ScriptedSource(sink);
                sources.add(source);
                return source;
            } finally {
                firstOpenFinished.countDown();
            }
        }
    }

    private static final class ScriptedSource implements NetworkCaptureSource {
        private final NetworkCaptureSink sink;
        private final AtomicInteger closes = new AtomicInteger();

        private ScriptedSource(NetworkCaptureSink sink) {
            this.sink = sink;
        }

        @Override
        public void close() {
            closes.incrementAndGet();
        }
    }
}
