package io.github.testlens.selenium.network;

/**
 * Says what a test needs from network capture when the requested capture cannot be provided.
 *
 * <p>The policy is independent of {@code ObservabilityMode} and of the capture mode. It never selects another capture
 * source: a capture that could not start stays unavailable, and network waits and assertions fail instead of passing
 * without data under either value.
 *
 * @since 0.7.1
 */
public enum NetworkCaptureAvailability {
    /**
     * The test cannot run without network capture. {@link NetworkDiagnostics#start(NetworkDiagnosticsOptions)} throws
     * {@link NetworkDiagnosticsException} when the requested capture is unsupported or fails to start.
     */
    REQUIRED,
    /**
     * Network capture is diagnostic context. A capture that is unsupported or fails is reported with its requested
     * mode, active mode, status and cause, and the test continues. This is the default and the behavior of 0.7.0.
     */
    OPTIONAL
}
