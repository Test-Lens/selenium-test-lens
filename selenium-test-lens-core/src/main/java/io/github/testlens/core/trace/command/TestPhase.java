package io.github.testlens.core.trace.command;

/** Lifecycle phases of a test execution. @since 0.8.0 */
public enum TestPhase {
    /** A fixture that ran before the test body. */
    SETUP,
    /** The test body. */
    TEST,
    /** A fixture that ran after the test body. */
    TEARDOWN
}
