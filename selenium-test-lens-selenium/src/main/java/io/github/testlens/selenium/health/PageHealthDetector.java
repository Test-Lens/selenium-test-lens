package io.github.testlens.selenium.health;

import java.util.Optional;

/**
 * Extension point for application-specific page health detection.
 *
 * <p>A detector inspects a {@link PageHealthSnapshot} and returns a diagnosis when it recognizes a failure. It runs
 * only after the guard has decided to probe, never on the success path, and it cannot issue WebDriver commands.
 * A detector that throws is skipped; its failure never replaces the original problem.
 *
 * @since 0.6.0
 */
@FunctionalInterface
public interface PageHealthDetector {
    /**
     * Inspects a snapshot.
     *
     * @param snapshot facts read from the current browsing context
     * @return an unhealthy diagnosis, or empty when this detector does not recognize a failure
     */
    Optional<PageHealthDiagnosis> detect(PageHealthSnapshot snapshot);

    /**
     * Returns the name used in reports and by {@link PageHealthOptions.Builder#disableDetector(String)}.
     *
     * @return detector name
     */
    default String name() {
        return getClass().getSimpleName().isEmpty() ? "custom-detector" : getClass().getSimpleName();
    }
}
