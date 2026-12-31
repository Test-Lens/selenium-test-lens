package io.github.testlens.core.trace.command;

/**
 * What the command history of a session covers.
 *
 * @param requested the configured capture mode
 * @param effective the mode that was in effect
 * @param reason why the effective mode is narrower than the requested one, or which commands a session-wide capture
 *               cannot see, or an empty string
 * @since 0.8.0
 */
public record CommandCoverage(CommandCaptureMode requested, CommandCaptureMode effective, String reason) {
    public CommandCoverage {
        requested = requested == null ? CommandCaptureMode.OFF : requested;
        effective = effective == null ? CommandCaptureMode.OFF : effective;
        reason = reason == null ? "" : reason;
    }

    /** Whether every command of the driver session was observable while the Lens session was active. */
    public boolean complete() {
        return effective == CommandCaptureMode.SESSION && reason.isEmpty();
    }
}
