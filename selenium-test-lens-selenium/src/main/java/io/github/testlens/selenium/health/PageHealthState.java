package io.github.testlens.selenium.health;

/**
 * Health state of the inspected document, independent of the detection confidence.
 *
 * @since 0.6.0
 */
public enum PageHealthState {
    /** The probe completed and found no failure. This is not a guarantee that the application works. */
    HEALTHY,
    /** A failure was detected; see the category and confidence of the diagnosis. */
    UNHEALTHY,
    /** The page could not be inspected. Missing evidence is neither healthy nor unhealthy. */
    UNKNOWN
}
