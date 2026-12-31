package io.github.testlens.core.trace.command;

import io.github.testlens.core.trace.PassedTraceRetention;

import java.util.Objects;

/**
 * Capture and retention of the WebDriver command history. It is independent of the observability mode and of the
 * retention of semantic trace events: {@code FAST} neither disables nor shortens it.
 *
 * @since 0.8.0
 */
public final class CommandHistoryOptions {
    private static final int DEFAULT_MAX_ENTRIES = 20_000;
    private static final long DEFAULT_MAX_BYTES = 16L * 1024L * 1024L;

    private final CommandCaptureMode captureMode;
    private final int maxEntries;
    private final long maxBytes;
    private final PassedTraceRetention passedSessionRetention;
    private final boolean callSites;

    private CommandHistoryOptions(Builder builder) {
        if (builder.maxEntries <= 0) throw new IllegalArgumentException("maxEntries must be greater than zero");
        if (builder.maxBytes <= 0) throw new IllegalArgumentException("maxBytes must be greater than zero");
        this.captureMode = Objects.requireNonNull(builder.captureMode, "captureMode must not be null");
        this.maxEntries = builder.maxEntries;
        this.maxBytes = builder.maxBytes;
        this.passedSessionRetention = Objects.requireNonNull(
                builder.passedSessionRetention, "passedSessionRetention must not be null");
        this.callSites = builder.callSites;
    }

    /** Session-wide capture with the full history kept for passed and failed sessions. */
    public static CommandHistoryOptions defaults() { return builder().build(); }

    public static Builder builder() { return new Builder(); }

    /** Returns where commands are observed. */
    public CommandCaptureMode captureMode() { return captureMode; }

    /** Returns the number of commands and events kept in memory and in the report; the oldest are dropped first. */
    public int maxEntries() { return maxEntries; }

    /** Returns the estimated memory limit of the kept entries. */
    public long maxBytes() { return maxBytes; }

    /** Returns what is kept when the session passes. Totals, phases and steps are kept in either case. */
    public PassedTraceRetention passedSessionRetention() { return passedSessionRetention; }

    /** Returns whether commands of the test are recorded with the API call and the test code they came from. */
    public boolean callSites() { return callSites; }

    /** Builder for immutable command-history options. @since 0.8.0 */
    public static final class Builder {
        private CommandCaptureMode captureMode = CommandCaptureMode.SESSION;
        private int maxEntries = DEFAULT_MAX_ENTRIES;
        private long maxBytes = DEFAULT_MAX_BYTES;
        private PassedTraceRetention passedSessionRetention = PassedTraceRetention.RETAIN_TRACE;
        private boolean callSites = true;

        private Builder() { }

        public Builder captureMode(CommandCaptureMode value) { captureMode = value; return this; }
        public Builder maxEntries(int value) { maxEntries = value; return this; }
        public Builder maxBytes(long value) { maxBytes = value; return this; }
        public Builder passedSessionRetention(PassedTraceRetention value) {
            passedSessionRetention = value;
            return this;
        }
        /**
         * Records class, method and line of the test code that sent a command, and groups the polls of a Selenium wait.
         * They are read from the call stack. Default: {@code true}.
         */
        public Builder callSites(boolean value) { callSites = value; return this; }
        public CommandHistoryOptions build() { return new CommandHistoryOptions(this); }
    }
}
