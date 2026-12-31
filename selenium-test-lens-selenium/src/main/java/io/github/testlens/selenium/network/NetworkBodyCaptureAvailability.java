package io.github.testlens.selenium.network;

/**
 * Whether bodies of one direction can be captured right now.
 *
 * @since 0.8.0
 */
public enum NetworkBodyCaptureAvailability {
    /** A WebDriver BiDi data collector is installed for this direction. */
    AVAILABLE,
    /** The direction is not enabled in {@link NetworkBodyCaptureOptions}. */
    DISABLED,
    /** Network capture is not running in BiDi mode. */
    NOT_STARTED,
    /** The browser, the remote end or the Selenium version did not accept a data collector. */
    UNSUPPORTED
}
