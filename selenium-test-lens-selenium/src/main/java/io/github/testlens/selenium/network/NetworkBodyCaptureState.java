package io.github.testlens.selenium.network;

/**
 * Whether request and response bodies can be captured, read before an action that cannot be repeated. Body capture
 * uses WebDriver BiDi data collectors only; when they are not available there is no other source and this state says
 * so.
 *
 * @since 0.8.0
 */
public final class NetworkBodyCaptureState {
    private final NetworkBodyCaptureAvailability requestBodies;
    private final NetworkBodyCaptureAvailability responseBodies;
    private final String reason;

    NetworkBodyCaptureState(NetworkBodyCaptureAvailability requestBodies,
                            NetworkBodyCaptureAvailability responseBodies, String reason) {
        this.requestBodies = requestBodies;
        this.responseBodies = responseBodies;
        this.reason = reason == null ? "" : reason;
    }

    public NetworkBodyCaptureAvailability requestBodies() { return requestBodies; }

    public NetworkBodyCaptureAvailability responseBodies() { return responseBodies; }

    /** Why a direction is not available, redacted; empty when both are. */
    public String reason() { return reason; }

    /** The state of one direction. */
    public NetworkBodyCaptureAvailability of(NetworkBodyDirection direction) {
        return direction == NetworkBodyDirection.REQUEST ? requestBodies : responseBodies;
    }

    /**
     * Fails when response bodies cannot be captured.
     *
     * @throws NetworkDiagnosticsException with the reason
     */
    public NetworkBodyCaptureState requireResponseBodies() {
        return require(NetworkBodyDirection.RESPONSE);
    }

    /**
     * Fails when request bodies cannot be captured.
     *
     * @throws NetworkDiagnosticsException with the reason
     */
    public NetworkBodyCaptureState requireRequestBodies() {
        return require(NetworkBodyDirection.REQUEST);
    }

    private NetworkBodyCaptureState require(NetworkBodyDirection direction) {
        NetworkBodyCaptureAvailability state = of(direction);
        if (state != NetworkBodyCaptureAvailability.AVAILABLE) {
            throw new NetworkDiagnosticsException((direction == NetworkBodyDirection.REQUEST ? "Request" : "Response")
                    + " body capture is not available: " + state + (reason.isEmpty() ? "" : " (" + reason + ")"));
        }
        return this;
    }

    @Override
    public String toString() {
        return "NetworkBodyCaptureState[request=" + requestBodies + ", response=" + responseBodies
                + (reason.isEmpty() ? "" : ", " + reason) + "]";
    }
}
