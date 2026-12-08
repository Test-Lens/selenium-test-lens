package io.github.testlens.selenium.health;

import java.time.Duration;
import java.util.Objects;

/**
 * Thrown when the Page Health Guard detects an unhealthy page and the effective policy is fail-fast. It replaces a
 * pointless element or assertion timeout; the original failure, if any, is preserved as the cause.
 *
 * <p>Lens never retries an operation that ended with this exception, and the guard itself never refreshes,
 * navigates, re-submits or restarts anything.
 *
 * @since 0.6.0
 */
public final class PageHealthException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final transient PageHealthDiagnosis diagnosis;
    private final String operation;
    private final String target;
    private final Duration elapsed;

    /**
     * Creates the exception. Only the Page Health Guard creates it, so the constructor is not part of the API.
     *
     * @param diagnosis unhealthy diagnosis
     * @param operation Lens operation that was ended, or empty
     * @param target locator or other target description, or empty
     * @param elapsed time spent in the operation before the detection, or {@code null} when unknown
     * @param cause original failure, or {@code null}
     */
    PageHealthException(PageHealthDiagnosis diagnosis, String operation, String target, Duration elapsed,
                               Throwable cause) {
        super(message(Objects.requireNonNull(diagnosis, "diagnosis must not be null"), operation, target, elapsed), cause);
        this.diagnosis = diagnosis;
        this.operation = operation == null ? "" : operation;
        this.target = target == null ? "" : target;
        this.elapsed = elapsed;
    }

    /** @return the diagnosis */
    public PageHealthDiagnosis diagnosis() { return diagnosis; }

    /** @return detected category */
    public PageHealthCategory category() { return diagnosis.category(); }

    /** @return the Lens operation that was ended, or empty */
    public String operation() { return operation; }

    /** @return locator or other target description, or empty */
    public String target() { return target; }

    /** @return time spent in the operation before detection, or {@code null} when unknown */
    public Duration elapsed() { return elapsed; }

    static String headline(PageHealthDiagnosis diagnosis) {
        StringBuilder text = new StringBuilder();
        if (diagnosis.httpStatus().isPresent()) {
            text.append("HTTP ").append(diagnosis.httpStatus().getAsInt());
        } else if (!diagnosis.browserErrorCode().isEmpty()) {
            text.append(diagnosis.browserErrorCode());
        } else if (!diagnosis.signature().isEmpty()) {
            text.append(diagnosis.signature());
        } else {
            text.append(diagnosis.state());
        }
        if (diagnosis.category() != null) text.append(" (").append(diagnosis.category()).append(')');
        return text.toString();
    }

    private static String message(PageHealthDiagnosis diagnosis, String operation, String target, Duration elapsed) {
        StringBuilder text = new StringBuilder("Unhealthy page detected: ").append(headline(diagnosis))
                .append('\n').append(diagnosis.describe());
        if (operation != null && !operation.isBlank()) text.append("\nOperation: ").append(operation);
        if (target != null && !target.isBlank()) text.append("\nLocator: ").append(target);
        if (elapsed != null) text.append("\nElapsed time: ").append(elapsed.toMillis()).append(" ms");
        return text.toString();
    }
}
