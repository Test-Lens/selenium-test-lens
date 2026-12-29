package io.github.testlens.selenium.auth;

/**
 * Stage of the managed auth-state lifecycle. A failure reports the stage in which it happened, so a failed login
 * is distinguishable from a failed restore, validation, recovery or save.
 *
 * <p>The {@link #LOGIN}, {@link #RELOGIN}, {@link #SESSION_VALIDATION} and {@link #LOGIN_VALIDATION} stages run
 * application callbacks. Lens observes what those callbacks do through Lens locators, Lens steps and
 * {@code lens.observeDriver()}; Selenium commands sent directly to the raw driver are outside that boundary and
 * are represented only by the exception they throw.
 *
 * @since 0.7.1
 */
public enum ManagedAuthStateStage {
    /** Registering the request or resolving a registered key. */
    REGISTRATION,
    /** Acquiring the JVM and filesystem lock of the state file. */
    LOCK,
    /** Reading the saved state and restoring it into the browser. */
    RESTORE,
    /** Application validation of a restored session. */
    SESSION_VALIDATION,
    /** Clearing managed browser state before logging in again. */
    RECOVERY,
    /** First login, executed by the application login callback. */
    LOGIN,
    /** Login repeated after a restored session was rejected, expired or unreadable. */
    RELOGIN,
    /** Application validation directly after a login. */
    LOGIN_VALIDATION,
    /** Capturing the authenticated browser state. */
    CAPTURE,
    /** Saving the captured state. */
    PERSIST,
    /** Removing a saved state. */
    INVALIDATE
}
