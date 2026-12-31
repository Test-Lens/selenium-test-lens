package io.github.testlens.selenium.network;

/**
 * How waiting for an observed response ended.
 *
 * @since 0.8.0
 */
public enum NetworkObservationStatus {
    /** The server answered. The HTTP status can still be an error; that is for the test to assert. */
    RESPONSE,
    /** The request failed before a response arrived, for example because the connection was refused. */
    TRANSPORT_ERROR,
    /** No matching request produced a response within the timeout. */
    TIMED_OUT,
    /** Network capture is not running, was lost, or was stopped, so no response can be observed. */
    CAPTURE_UNAVAILABLE,
    /** The observation was closed. */
    CLOSED
}
