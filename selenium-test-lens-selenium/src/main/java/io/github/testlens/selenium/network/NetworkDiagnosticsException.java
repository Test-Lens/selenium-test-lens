package io.github.testlens.selenium.network;

import io.github.testlens.core.trace.TraceFailureDetails;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

public final class NetworkDiagnosticsException extends RuntimeException implements TraceFailureDetails {
    private final transient NetworkCaptureState captureState;

    public NetworkDiagnosticsException(String message) {
        super(message);
        this.captureState = null;
    }

    public NetworkDiagnosticsException(String message, Throwable cause) {
        super(message, cause);
        this.captureState = null;
    }

    NetworkDiagnosticsException(String message, Throwable cause, NetworkCaptureState captureState) {
        super(message, cause);
        this.captureState = captureState;
    }

    /**
     * The capture state at the moment a required capture was found unavailable, or empty for an exception that was
     * not raised by the availability policy.
     *
     * @since 0.7.1
     */
    public Optional<NetworkCaptureState> captureState() {
        return Optional.ofNullable(captureState);
    }

    /**
     * The requested mode, active mode, status, availability policy and failure category of the capture, so a report
     * shows them as facts of the failure.
     *
     * @since 0.7.1
     */
    @Override
    public Map<String, String> traceFailureDetails() {
        if (captureState == null) return Map.of();
        Map<String, String> details = new LinkedHashMap<>();
        details.put("network.requestedMode", captureState.requestedMode().name());
        details.put("network.activeMode", captureState.activeMode().map(Enum::name).orElse("NONE"));
        details.put("network.captureStatus", captureState.status().name());
        details.put("network.availability", captureState.availability().name());
        if (!captureState.failureCategory().isEmpty()) details.put("network.failureCategory", captureState.failureCategory());
        if (!captureState.failureStage().isEmpty()) details.put("network.failureStage", captureState.failureStage());
        if (captureState.startAttempts() > 0) details.put("network.startAttempts", String.valueOf(captureState.startAttempts()));
        return details;
    }
}
