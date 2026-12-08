package io.github.testlens.selenium.health;

/**
 * Reaction to a detected unhealthy page for one category or HTTP status.
 *
 * @since 0.6.0
 */
public enum PageHealthPolicy {
    /** Ends the current Lens operation with a {@link PageHealthException}. */
    FAIL_FAST,
    /** Records the diagnosis in the trace, HUD and reports and lets the operation continue unchanged. */
    REPORT_ONLY,
    /** Neither fails nor reports the diagnosis. */
    IGNORE
}
