package io.github.testlens.selenium.locator;

import io.github.testlens.core.trace.TraceFailureDetails;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Thrown when a {@link UiLocator} operation fails. The original Selenium exception is always the cause.
 *
 * <p>Since 0.7.1 the exception also carries the diagnostics of the failed operation: the public API method that
 * was called, the selector, the expected condition, the applied timeout, the measured duration, the outcome and
 * the last element state the operation observed. Wrapping exceptions do not hide them, because trace failures
 * collect these details from the whole cause chain.
 */
public final class UiLocatorException extends RuntimeException implements TraceFailureDetails {
    /** Detail key: public {@link UiLocator} method the test called. @since 0.7.1 */
    public static final String API_METHOD = "operation.apiMethod";
    /** Detail key: selector strategy and value. @since 0.7.1 */
    public static final String SELECTOR = "operation.selector";
    /** Detail key: condition the operation waited for. @since 0.7.1 */
    public static final String EXPECTED = "operation.expected";
    /** Detail key: timeout applied to this call, in milliseconds. @since 0.7.1 */
    public static final String TIMEOUT_MS = "operation.timeoutMs";
    /** Detail key: measured duration of the operation, in milliseconds. @since 0.7.1 */
    public static final String ELAPSED_MS = "operation.elapsedMs";
    /** Detail key: outcome such as {@code TIMEOUT}, {@code NOT_FOUND}, {@code STALE} or {@code ERROR}. @since 0.7.1 */
    public static final String OUTCOME = "operation.outcome";
    /** Detail key: last {@link UiElementState} the operation observed. @since 0.7.1 */
    public static final String LAST_STATE = "operation.lastState";
    /** Detail key: bounded history of state changes as {@code elapsedMs=STATE} pairs. @since 0.7.1 */
    public static final String STATE_HISTORY = "operation.stateHistory";

    private final String action;
    private final String locatorDescription;
    private final String actionabilitySummary;
    private final Map<String, String> diagnostics;

    public UiLocatorException(String action, String locatorDescription, String message, Throwable cause, String actionabilitySummary) {
        this(action, locatorDescription, message, cause, actionabilitySummary, Map.of());
    }

    /**
     * Creates a locator failure with structured operation diagnostics.
     *
     * @param diagnostics secret-safe details keyed by the {@code operation.*} constants; {@code null} means none
     * @since 0.7.1
     */
    public UiLocatorException(String action, String locatorDescription, String message, Throwable cause,
                              String actionabilitySummary, Map<String, String> diagnostics) {
        super(message, cause);
        this.action = action == null ? "" : action;
        this.locatorDescription = locatorDescription == null ? "" : locatorDescription;
        this.actionabilitySummary = actionabilitySummary == null ? "" : actionabilitySummary;
        Map<String, String> copy = new LinkedHashMap<>();
        if (diagnostics != null) {
            diagnostics.forEach((key, value) -> {
                if (key != null && !key.isBlank() && value != null) copy.put(key, value);
            });
        }
        this.diagnostics = Collections.unmodifiableMap(copy);
    }

    public String action() {
        return action;
    }

    public String locatorDescription() {
        return locatorDescription;
    }

    public String actionabilitySummary() {
        return actionabilitySummary;
    }

    /**
     * Returns the diagnostics of the failed operation. The map is empty when the failure was created without them.
     *
     * @return an immutable map keyed by the {@code operation.*} constants of this class
     * @since 0.7.1
     */
    public Map<String, String> diagnostics() {
        return diagnostics;
    }

    /**
     * Returns the last element state the failed operation observed, or {@link UiElementState#UNKNOWN} when the
     * operation recorded none.
     *
     * @return the last observed state
     * @since 0.7.1
     */
    public UiElementState lastObservedState() {
        String value = diagnostics.get(LAST_STATE);
        if (value == null) return UiElementState.UNKNOWN;
        try {
            return UiElementState.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return UiElementState.UNKNOWN;
        }
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, String> traceFailureDetails() {
        return diagnostics;
    }
}
