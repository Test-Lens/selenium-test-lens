package io.github.testlens.selenium.health;

/**
 * How strongly the collected evidence supports a diagnosis.
 *
 * @since 0.6.0
 */
public enum PageHealthConfidence {
    /** Evidence that identifies the failure directly, such as a browser error page with an error code. */
    CONFIRMED,
    /** Strong evidence without a definitive marker, such as a browser error page with an unrecognized code. */
    HIGH,
    /** Heuristic evidence, such as text or title patterns. Never enough for automatic fail-fast by default. */
    SUSPECTED;

    /**
     * Returns whether this confidence is at least as strong as {@code minimum}.
     *
     * @param minimum required confidence
     * @return {@code true} when this confidence satisfies {@code minimum}
     */
    public boolean isAtLeast(PageHealthConfidence minimum) {
        return minimum == null || ordinal() <= minimum.ordinal();
    }
}
