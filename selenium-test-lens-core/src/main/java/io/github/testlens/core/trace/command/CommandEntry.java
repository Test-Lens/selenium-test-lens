package io.github.testlens.core.trace.command;

import java.time.Duration;
import java.time.Instant;

/**
 * One recorded WebDriver command or browser event. All text is already redacted.
 *
 * @param sequence position in the session, starting at 1; a gap means entries were lost
 * @param origin on whose behalf the command was sent
 * @param name protocol or API name
 * @param category what the command does
 * @param target element or context, or an empty string
 * @param detail safe parameters, or an empty string
 * @param via the component that sent the command, for example {@code hud} or {@code PageFactory}, or an empty string
 * @param api public API call that sent the command, for example {@code WebElement.click}, or an empty string
 * @param caller calling methods of the test code, the nearest first, or an empty string
 * @param scopeId innermost scope that was open on the same thread, or an empty string when none was
 * @param threadId id of the thread that issued the command
 * @param threadName name of that thread
 * @param startedAt when the command was handed to the driver
 * @param offset time since the start of the session
 * @param duration time until the answer arrived, or {@code null} for an unfinished command or an event
 * @param outcome how the command ended
 * @param error protocol error code or exception type, or an empty string
 * @param resultType kind of the returned value, never the value
 * @since 0.8.0
 */
public record CommandEntry(long sequence, CommandOrigin origin, String name, CommandCategory category, String target,
                           String detail, String via, String api, String caller, String scopeId, long threadId, String threadName,
                           Instant startedAt, Duration offset, Duration duration, CommandOutcome outcome,
                           String error, String resultType) {
    /** Whether this entry is a browser event and not a command. */
    public boolean event() {
        return origin == CommandOrigin.BROWSER;
    }

    /** Whether the command failed. */
    public boolean failed() {
        return outcome == CommandOutcome.FAILED;
    }
}
