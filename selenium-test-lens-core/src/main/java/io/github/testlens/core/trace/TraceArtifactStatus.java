package io.github.testlens.core.trace;

/**
 * Publication state of one piece of evidence referenced by a trace session.
 *
 * <p>Reports link an artifact only when its status is {@link #CAPTURED} and the file was verified in the report
 * package. Every other status is shown with its reason instead of a link.
 *
 * @since 0.7.1
 */
public enum TraceArtifactStatus {
    /** The artifact was produced and written. */
    CAPTURED,
    /** The browser or driver did not produce the artifact. */
    CAPTURE_FAILED,
    /** Required redaction could not be applied, so the artifact was not published. */
    REDACTION_FAILED,
    /** The artifact was produced but could not be written or copied. */
    WRITE_FAILED,
    /** The artifact was recorded but its file was not found when the report was generated. */
    MISSING,
    /** Capture was disabled by configuration; nothing was attempted. */
    SKIPPED_BY_CONFIGURATION;

    /**
     * Returns whether a report may link to the artifact.
     *
     * @return {@code true} only for {@link #CAPTURED}
     * @since 0.7.1
     */
    public boolean published() {
        return this == CAPTURED;
    }
}
