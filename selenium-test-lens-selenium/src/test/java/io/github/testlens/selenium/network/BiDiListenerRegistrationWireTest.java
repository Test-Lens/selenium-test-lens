package io.github.testlens.selenium.network;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensLogger;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static io.github.testlens.selenium.network.InMemoryBiDiEndpoint.requestEvent;
import static io.github.testlens.selenium.network.InMemoryBiDiEndpoint.responseEvent;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Listener registration against Selenium's own {@code BiDi} and {@code Connection}, with the WebSocket replaced by an
 * in-memory endpoint. Reproduces the reported failure: the connection exists, a {@code session.subscribe} command
 * gets no answer and Selenium raises a {@code TimeoutException} from {@code BiDi.addListener}.
 */
class BiDiListenerRegistrationWireTest {

    @Test
    void subscribeThatGetsNoAnswerIsATransportFailureThatNamesTheListenerAndLeavesNothingRegistered() {
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint().unanswered("network.responseStarted");
        RecordingSink sink = new RecordingSink();

        BiDiCaptureException failure = assertThrows(BiDiCaptureException.class, () ->
                SeleniumBiDiNetworkCaptureSource.open(endpoint.driver(), NetworkDiagnosticsOptions.defaults(), sink));

        assertEquals(BiDiFailureCategory.TRANSPORT_ERROR, failure.category(),
                "a command without an answer is not a protocol error");
        assertEquals("BiDi connection was created but network listener registration failed", failure.getMessage());
        assertTrue(causedBy(failure, org.openqa.selenium.TimeoutException.class), "cause: " + failure.getCause());
        assertTrue(calledFrom(failure, "org.openqa.selenium.bidi.BiDi", "addListener"),
                "the failure comes out of Selenium's BiDi.addListener, as in the report");
        assertEquals("REGISTER_LISTENERS", failure.diagnostics().get("initializationStage"));
        assertEquals("network.responseStarted", failure.diagnostics().get("failedListener"));
        assertEquals("1", failure.diagnostics().get("registeredListeners"));
        assertEquals("4", failure.diagnostics().get("listenerCount"));
        assertEquals("false", failure.diagnostics().get("driverAugmented"));

        assertEquals(List.of("network.beforeRequestSent"), endpoint.subscribed(), "one subscription reached the browser");
        assertEquals(0, endpoint.closes(), "the connection belongs to the driver and stays open");
        for (int index = 0; index < 10; index++) {
            endpoint.deliver("network.beforeRequestSent", requestEvent("late-" + index, "/after-failure"));
        }
        endpoint.settle();
        assertTrue(sink.events.isEmpty(), "the listener of the failed start was removed: its events reach no handler");
    }

    @Test
    void rejectedSubscriptionIsAProtocolFailureAndIsNotRetried() {
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint().rejected("network.fetchError");
        NetworkDiagnostics diagnostics = new NetworkDiagnostics(endpoint.driver(),
                OverlayLogger.from(UiTestLensLogger.builder().build()));

        diagnostics.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                .maxStartAttempts(3).build());

        NetworkCaptureState state = diagnostics.captureState();
        assertEquals(NetworkDiagnosticsStatus.FAILED, state.status());
        assertEquals("PROTOCOL_ERROR", state.failureCategory());
        assertEquals("network.fetchError", state.diagnostics().get("failedListener"));
        assertEquals("3", state.diagnostics().get("registeredListeners"));
        assertEquals(1, state.startAttempts(), "the browser answered; asking again would get the same answer");
        assertEquals(3, endpoint.subscribed().size(), "no subscription was repeated");
    }

    @Test
    void theFixtureSeesACloseOfTheDriversConnection() {
        // Guards the "connection is left open" assertions of this class against a counter that cannot count.
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint();
        assertEquals(0, endpoint.closes());

        ((org.openqa.selenium.bidi.HasBiDi) endpoint.driver()).getBiDi().close();

        assertTrue(endpoint.closes() >= 1, "closing Selenium's BiDi reaches the socket of the endpoint");
    }

    @Test
    void recoveryAddsNoCommandsToAStartThatSucceeds() {
        InMemoryBiDiEndpoint plain = new InMemoryBiDiEndpoint();
        NetworkDiagnostics plainCapture = new NetworkDiagnostics(plain.driver(),
                OverlayLogger.from(UiTestLensLogger.builder().build()));
        plainCapture.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
        plainCapture.stop();

        InMemoryBiDiEndpoint recovering = new InMemoryBiDiEndpoint();
        NetworkDiagnostics recoveringCapture = new NetworkDiagnostics(recovering.driver(),
                OverlayLogger.from(UiTestLensLogger.builder().build()));
        recoveringCapture.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                .availability(NetworkCaptureAvailability.REQUIRED)
                .maxStartAttempts(NetworkDiagnosticsOptions.MAX_START_ATTEMPTS).build());
        assertEquals(1, recoveringCapture.captureState().startAttempts());
        recoveringCapture.stop();

        assertEquals(4, plain.commands().stream().filter(command -> command.startsWith("session.subscribe")).count(),
                "one subscription per listener: " + plain.commands());
        assertEquals(plain.commands(), recovering.commands(),
                "the policy and the allowed attempts send nothing to the browser while the start succeeds");
    }

    @Test
    void timedOutRegistrationRecoversOnTheNextAttemptAndCapturesRealEvents() {
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint().unansweredOnce("network.responseCompleted");
        NetworkDiagnostics diagnostics = new NetworkDiagnostics(endpoint.driver(),
                OverlayLogger.from(UiTestLensLogger.builder().build()));

        diagnostics.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                .availability(NetworkCaptureAvailability.REQUIRED).maxStartAttempts(2).build());

        NetworkCaptureState state = diagnostics.captureState();
        assertTrue(state.available(), state.describe());
        assertEquals(NetworkCaptureMode.BIDI, state.activeMode().orElseThrow());
        assertEquals(2, state.startAttempts());

        endpoint.deliver("network.beforeRequestSent", requestEvent("r1", "https://app.example/api/orders"));
        endpoint.deliver("network.responseCompleted", responseEvent("r1", "https://app.example/api/orders", 201));
        NetworkWaitResult matched = diagnostics.waitForResponse(NetworkWaitCondition.builder()
                .urlContains("/api/orders").status(201).timeout(Duration.ofSeconds(5)).build());

        assertEquals(NetworkWaitStatus.MATCHED, matched.status(), () -> matched.message() + " :: "
                + diagnostics.captureState().failure().map(cause -> cause + " <- " + cause.getCause()).orElse(""));
        endpoint.settle();
        assertEquals(1, diagnostics.summary().totalRequests(),
                "the listeners of the first attempt were removed: the request is recorded once");
        assertEquals(1, diagnostics.summary().totalResponses());
        diagnostics.stop();
        assertFalse(diagnostics.isStarted());
        assertEquals(0, endpoint.closes());
    }

    @Test
    void captureWhoseSessionWentAwayIsReportedAsLostAndNeverAnswersAWaitFromOldData() {
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint();
        NetworkDiagnostics diagnostics = new NetworkDiagnostics(endpoint.driver(),
                OverlayLogger.from(UiTestLensLogger.builder().build()));
        diagnostics.start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                .availability(NetworkCaptureAvailability.REQUIRED).maxStartAttempts(3).build());
        endpoint.loseSession();

        NetworkWaitResult wait = diagnostics.waitForResponse(NetworkWaitCondition.builder()
                .urlContains("/api/orders").status(200).timeout(Duration.ofMillis(200)).build());

        assertEquals(NetworkWaitStatus.FAILED, wait.status(), "a wait on a lost capture fails instead of timing out");
        NetworkCaptureState lost = diagnostics.captureState();
        assertFalse(lost.available());
        assertEquals(NetworkDiagnosticsStatus.FAILED, lost.status());
        assertEquals(1, lost.startAttempts(), "a capture lost while running is not restarted by Lens");
        assertEquals(4, endpoint.subscribed().size(), "no listener was registered a second time");
        assertThrows(NetworkAssertionError.class, diagnostics::assertNoFailedRequests);

        diagnostics.stop();

        assertEquals(NetworkDiagnosticsStatus.STOPPED, diagnostics.captureState().status());
        assertFalse(diagnostics.captureState().failureCategory().isEmpty(),
                "the reason of the loss stays readable after stop: " + diagnostics.captureState().describe());
    }

    @Test
    void closingACaptureRemovesItsListenersFromTheDriversConnectionAndLeavesTheConnectionOpen() {
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint();
        RecordingSink sink = new RecordingSink();
        NetworkCaptureSource source = SeleniumBiDiNetworkCaptureSource.open(endpoint.driver(),
                NetworkDiagnosticsOptions.defaults(), sink);
        endpoint.deliver("network.beforeRequestSent", requestEvent("r1", "https://app.example/api/one"));
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (sink.events.isEmpty() && System.nanoTime() < deadline) Thread.onSpinWait();
        assertEquals(1, sink.events.size(), "the open capture receives the event");

        source.close();

        for (int index = 0; index < 10; index++) {
            endpoint.deliver("network.beforeRequestSent", requestEvent("after-" + index, "https://app.example/api/two"));
        }
        endpoint.settle();
        assertEquals(1, sink.events.size(), "nothing arrives after close");
        assertEquals(0, endpoint.closes(), "the driver's connection is not closed by Lens");
    }

    private static boolean causedBy(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable current = failure.getCause(); current != null; current = current.getCause()) {
            if (type.isInstance(current)) return true;
        }
        return false;
    }

    private static boolean calledFrom(Throwable failure, String className, String method) {
        for (Throwable current = failure.getCause(); current != null; current = current.getCause()) {
            for (StackTraceElement frame : current.getStackTrace()) {
                if (frame.getClassName().equals(className) && frame.getMethodName().equals(method)) return true;
            }
        }
        return false;
    }

    private static final class RecordingSink implements NetworkCaptureSink {
        private final List<NetworkEvent> events = new CopyOnWriteArrayList<>();
        @Override public void recorded(NetworkEvent event) { events.add(event); }
        @Override public void ignored() {}
    }
}
