package io.github.testlens.selenium.auth;

import io.github.testlens.core.trace.TraceFailureDetails;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Managed auth-state failure with a stable reason and a deliberately secret-safe message.
 * The original callback or WebDriver failure is retained as the cause for programmatic diagnosis;
 * Test Lens applies its central redaction policy before diagnostic fan-out.
 *
 * <p>Since 0.7.1 the failure also names the lifecycle {@linkplain #stage() stage} in which it happened, and
 * reports keep the cause chain, so this exception no longer hides the operation that actually failed.
 *
 * @since 0.3.0
 */
public final class ManagedAuthStateException extends RuntimeException implements TraceFailureDetails {
    /** Detail key of the lifecycle stage in trace failures. @since 0.7.1 */
    public static final String STAGE = "auth.stage";
    /** Detail key of the failure reason in trace failures. @since 0.7.1 */
    public static final String REASON = "auth.reason";

    private final ManagedAuthStateFailureReason reason;
    private volatile ManagedAuthStateStage stage;

    ManagedAuthStateException(ManagedAuthStateFailureReason reason, String message) {
        this(reason, message, null);
    }

    ManagedAuthStateException(ManagedAuthStateFailureReason reason, String message, Throwable cause) {
        super(message == null ? "Managed auth state failed" : message, cause);
        this.reason = reason == null ? ManagedAuthStateFailureReason.RESTORE_FAILED : reason;
    }

    /**
     * Returns the stable machine-readable failure reason.
     *
     * @return the failure reason
     * @since 0.3.0
     */
    public ManagedAuthStateFailureReason reason() { return reason; }

    /**
     * Returns the lifecycle stage in which the failure happened.
     *
     * @return the stage, or {@code null} when the failure was raised outside a tracked stage
     * @since 0.7.1
     */
    public ManagedAuthStateStage stage() { return stage; }

    /** Records the stage once; the innermost stage that observed the failure wins. */
    ManagedAuthStateException inStage(ManagedAuthStateStage observed) {
        if (stage == null && observed != null) stage = observed;
        return this;
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, String> traceFailureDetails() {
        Map<String, String> details = new LinkedHashMap<>();
        details.put(REASON, reason.name());
        ManagedAuthStateStage current = stage;
        if (current != null) details.put(STAGE, current.name());
        return details;
    }
}
