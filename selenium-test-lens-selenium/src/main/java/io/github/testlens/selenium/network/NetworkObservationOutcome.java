package io.github.testlens.selenium.network;

import java.time.Duration;
import java.util.Optional;

/**
 * The result of waiting for an observed response, for a test that decides for itself what a missing response means.
 *
 * @since 0.8.0
 */
public final class NetworkObservationOutcome {
    private final NetworkObservationStatus status;
    private final NetworkObservedResponse response;
    private final String message;
    private final Duration elapsed;

    NetworkObservationOutcome(NetworkObservationStatus status, NetworkObservedResponse response, String message,
                              Duration elapsed) {
        this.status = status;
        this.response = response;
        this.message = message == null ? "" : message;
        this.elapsed = elapsed == null ? Duration.ZERO : elapsed;
    }

    public NetworkObservationStatus status() { return status; }

    /** The response; present only for {@link NetworkObservationStatus#RESPONSE}. */
    public Optional<NetworkObservedResponse> response() { return Optional.ofNullable(response); }

    /** What happened, redacted. */
    public String message() { return message; }

    /** How long the wait took. */
    public Duration elapsed() { return elapsed; }

    /**
     * The response.
     *
     * @throws NetworkAssertionError when the wait did not end with a response
     */
    public NetworkObservedResponse requireResponse() {
        if (response == null) throw new NetworkAssertionError(message, null);
        return response;
    }

    @Override
    public String toString() {
        return "NetworkObservationOutcome[" + status + ", " + message + "]";
    }
}
