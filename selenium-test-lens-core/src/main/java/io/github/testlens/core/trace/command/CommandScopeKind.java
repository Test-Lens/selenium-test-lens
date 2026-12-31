package io.github.testlens.core.trace.command;

/** What a scope in the command history stands for. @since 0.8.0 */
public enum CommandScopeKind {
    /** A lifecycle phase of the test: a fixture or the test body. */
    PHASE,
    /** A named test step. */
    STEP,
    /** A stage of a managed lifecycle, for example Managed Auth State. */
    STAGE,
    /** One semantic operation: a Lens action, assertion or wait, or an observed native action. */
    OPERATION,
    /**
     * A Selenium {@code FluentWait} or {@code WebDriverWait} of the test. It lasts from its first command to the last
     * answer. Selenium does not report whether the wait was satisfied, so its status is {@code INFO}.
     */
    WAIT
}
