package io.github.testlens.core.trace.command;

/** How a command ended. @since 0.8.0 */
public enum CommandOutcome {
    /** The remote end answered without an error. */
    SUCCEEDED,
    /** The remote end answered with an error, or the command could not be delivered. */
    FAILED,
    /** No answer had arrived when the history was read or closed. */
    UNFINISHED
}
