package io.github.testlens.core.trace.command;

/** On whose behalf a command was sent. @since 0.8.0 */
public enum CommandOrigin {
    /** The test: native Selenium, Page Objects, {@code WebDriverWait}, {@code Actions} and other libraries. */
    TEST,
    /** A Lens operation the test asked for, for example a locator action, an assertion or a state restore. */
    LENS_OPERATION,
    /** Lens itself: live presentation, page health probes and failure evidence. */
    LENS_DIAGNOSTIC,
    /** The browser: an event, not a command. */
    BROWSER
}
