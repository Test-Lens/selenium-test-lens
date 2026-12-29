package io.github.testlens.selenium.network;

import java.util.Map;
import java.util.Optional;

/**
 * Snapshot of what network capture was asked to do and what it is doing, including the cause when the requested
 * capture is not available. Values are redacted with the policy of the owning diagnostics instance.
 *
 * @since 0.7.1
 */
public final class NetworkCaptureState {
    private final NetworkCaptureMode requestedMode;
    private final NetworkCaptureMode activeMode;
    private final NetworkDiagnosticsStatus status;
    private final NetworkCaptureAvailability availability;
    private final String message;
    private final String failureCategory;
    private final String failureStage;
    private final int startAttempts;
    private final Throwable failure;
    private final Map<String, String> diagnostics;

    NetworkCaptureState(NetworkCaptureMode requestedMode, NetworkCaptureMode activeMode,
                        NetworkDiagnosticsStatus status, NetworkCaptureAvailability availability, String message,
                        String failureCategory, String failureStage, int startAttempts, Throwable failure,
                        Map<String, String> diagnostics) {
        this.requestedMode = requestedMode;
        this.activeMode = activeMode;
        this.status = status;
        this.availability = availability;
        this.message = message == null ? "" : message;
        this.failureCategory = failureCategory == null ? "" : failureCategory;
        this.failureStage = failureStage == null ? "" : failureStage;
        this.startAttempts = Math.max(0, startAttempts);
        this.failure = failure;
        this.diagnostics = diagnostics == null ? Map.of() : Map.copyOf(diagnostics);
    }

    /** The capture mode the caller asked for. */
    public NetworkCaptureMode requestedMode() { return requestedMode; }

    /** The capture mode that is collecting events now, or empty when none is. */
    public Optional<NetworkCaptureMode> activeMode() { return Optional.ofNullable(activeMode); }

    /** The lifecycle status of the capture. */
    public NetworkDiagnosticsStatus status() { return status; }

    /** The availability policy the capture was started with. */
    public NetworkCaptureAvailability availability() { return availability; }

    /** {@code true} while a capture is active and collecting events. */
    public boolean available() { return activeMode != null; }

    /** The status message of the capture. */
    public String message() { return message; }

    /**
     * The category of the failure, for example {@code TRANSPORT_ERROR}, {@code REMOTE_ENDPOINT_UNAVAILABLE} or
     * {@code UNSUPPORTED}; an empty string when the capture did not fail.
     */
    public String failureCategory() { return failureCategory; }

    /** The initialization stage in which the capture failed, or an empty string when it is not known. */
    public String failureStage() { return failureStage; }

    /** How many times the last start tried to open the capture; {@code 0} when no browser capture was attempted. */
    public int startAttempts() { return startAttempts; }

    /** The cause of an unavailable capture as a redacted diagnostic copy, or empty when the capture did not fail. */
    public Optional<Throwable> failure() { return Optional.ofNullable(failure); }

    /** Structured facts recorded while the capture started, such as the driver type and the failed listener. */
    public Map<String, String> diagnostics() { return diagnostics; }

    /** One line with the requested mode, the active mode, the status and the cause. */
    public String describe() {
        StringBuilder text = new StringBuilder("requested=").append(requestedMode)
                .append(", active=").append(activeMode == null ? "NONE" : activeMode.name())
                .append(", status=").append(status)
                .append(", availability=").append(availability);
        if (!failureCategory.isEmpty()) text.append(", category=").append(failureCategory);
        if (!failureStage.isEmpty()) text.append(", stage=").append(failureStage);
        if (startAttempts > 0) text.append(", attempts=").append(startAttempts);
        if (!message.isEmpty()) text.append(": ").append(message);
        return text.toString();
    }

    @Override
    public String toString() { return describe(); }
}
