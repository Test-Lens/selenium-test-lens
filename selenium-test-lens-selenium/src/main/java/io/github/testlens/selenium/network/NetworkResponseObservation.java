package io.github.testlens.selenium.network;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Waits for the response to a request that starts after the observation was created. Create it before the action
 * that sends the request, perform the action once, then wait:
 *
 * <pre>{@code
 * try (NetworkResponseObservation observation = lens.network()
 *         .observeResponse(NetworkRequestCriteria.of("POST", "/api/orders"))) {
 *     lens.locator(submitButton).click();
 *     NetworkObservedResponse response = observation.await(Duration.ofSeconds(10));
 *     response.assertStatus(200);
 *     response.json().assertValue("result", "OK");
 * }
 * }</pre>
 *
 * <p>The observation follows a request by its WebDriver BiDi request id. Requests that were already seen when it was
 * created are not selected, a redirected request is followed to its final response, and several requests that match
 * are kept apart and returned in the order in which they started. Waiting never repeats the action and never sends a
 * request of its own. Closing the observation drops the content it holds for assertions; it does not stop network
 * capture and does not touch the WebDriver BiDi connection.
 *
 * @since 0.8.0
 */
public final class NetworkResponseObservation implements AutoCloseable {
    private final NetworkDiagnostics diagnostics;
    private final NetworkRequestCriteria criteria;
    final long generation;
    final long requestsAtRegistration;
    /** Guarded by the lock of the diagnostics. */
    final Map<String, ObservedExchange> exchanges = new LinkedHashMap<>();
    boolean closed;

    NetworkResponseObservation(NetworkDiagnostics diagnostics, NetworkRequestCriteria criteria, long generation,
                               long requestsAtRegistration) {
        this.diagnostics = diagnostics;
        this.criteria = criteria;
        this.generation = generation;
        this.requestsAtRegistration = requestsAtRegistration;
    }

    /** The request this observation selects. */
    public NetworkRequestCriteria criteria() {
        return criteria;
    }

    /**
     * Waits for the response to the first matching request.
     *
     * @throws NetworkAssertionError when the request failed without a response, when no response arrived within the
     *         timeout, or when network capture is not available
     */
    public NetworkObservedResponse await(Duration timeout) {
        return outcome(timeout).requireResponse();
    }

    /** Waits like {@link #await(Duration)} and returns how the wait ended instead of throwing. */
    public NetworkObservationOutcome outcome(Duration timeout) {
        return diagnostics.awaitObservation(this, 0, requireTimeout(timeout));
    }

    /**
     * Waits for the responses to the first {@code count} matching requests, in the order in which the requests
     * started.
     *
     * @throws NetworkAssertionError when fewer than {@code count} responses arrived within the timeout
     */
    public List<NetworkObservedResponse> awaitAll(int count, Duration timeout) {
        if (count < 1) throw new IllegalArgumentException("count must be positive");
        Duration total = requireTimeout(timeout);
        long deadline = System.nanoTime() + total.toNanos();
        List<NetworkObservedResponse> responses = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            Duration remaining = Duration.ofNanos(Math.max(0L, deadline - System.nanoTime()));
            NetworkObservationOutcome outcome = diagnostics.awaitObservation(this, index, remaining);
            if (outcome.response().isEmpty()) {
                throw new NetworkAssertionError("Expected " + count + " responses but received " + responses.size()
                        + ": " + outcome.message(), null);
            }
            responses.add(outcome.response().get());
        }
        return responses;
    }

    /** Ends the observation and drops the request and response content it holds for assertions. */
    @Override
    public void close() {
        diagnostics.closeObservation(this);
    }

    private static Duration requireTimeout(Duration timeout) {
        if (timeout == null || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must not be null or negative");
        }
        return timeout;
    }

    @Override
    public String toString() {
        return "NetworkResponseObservation[" + criteria.describe() + "]";
    }
}
