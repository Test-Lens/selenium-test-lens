package io.github.testlens.core.trace.command;

/** Where WebDriver commands are observed while a Test Lens session is active. @since 0.8.0 */
public enum CommandCaptureMode {
    /**
     * Every command the attached driver sends is recorded once, at the command executor of the driver, no matter
     * which reference or API issued it. Requires a Selenium {@code RemoteWebDriver}; for any other driver the
     * capture is limited to the observing facade and the report states the reason.
     */
    SESSION,
    /** Only calls made through {@code observeDriver()} and {@code observe(element)} are recorded. */
    FACADE,
    /** No command history is recorded. Semantic Lens events are unaffected. */
    OFF
}
