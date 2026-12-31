package io.github.testlens.selenium.locator;

/**
 * Element state observed by a locator operation while it was polling.
 *
 * <p>A state is recorded only from information the operation itself obtained; Lens issues no additional
 * WebDriver command to measure it. {@link #UNKNOWN} therefore means "not measured", never "negative". The one
 * exception is the check after a timeout that {@link UiLocatorOptions#postTimeoutSampleDelay()} enables; its result
 * is recorded separately.
 *
 * @since 0.7.1
 */
public enum UiElementState {
    /** The locator matched no element and had not matched one earlier in the same operation. */
    NOT_FOUND,
    /** The locator matched an element; visibility was not part of the operation. */
    PRESENT,
    /** The inspected element was displayed. */
    VISIBLE,
    /** The inspected element was present but not displayed. */
    NOT_VISIBLE,
    /** The inspected element was displayed but disabled. */
    DISABLED,
    /** The locator matched earlier in the same operation and no longer matches. */
    DETACHED,
    /** The browser reported a stale element reference for the inspected element. */
    STALE,
    /** The expected condition was satisfied. */
    CONDITION_SATISFIED,
    /** The operation produced no observation. */
    UNKNOWN
}
