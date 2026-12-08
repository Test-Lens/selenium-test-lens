package io.github.testlens.selenium.health;

/**
 * Global operating mode of the automatic Page Health Guard.
 *
 * @since 0.6.0
 */
public enum PageHealthMode {
    /** Detects unhealthy pages and ends the current Lens operation when the effective policy is fail-fast. */
    FAIL_FAST,
    /** Detects and reports unhealthy pages but never changes the outcome of a Lens operation. */
    REPORT_ONLY,
    /** Runs no automatic page health probes and records no page health events. */
    DISABLED
}
