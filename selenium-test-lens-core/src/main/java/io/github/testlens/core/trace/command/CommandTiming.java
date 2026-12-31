package io.github.testlens.core.trace.command;

import java.time.Duration;

/**
 * Where the time of a session went. Durations are monotonic. Command times are sums, so commands that overlapped on
 * several threads can add up to more than {@code total}.
 *
 * @param total from the start of the session until it was finished, or until now while it is open
 * @param setup fixtures before the test body
 * @param test the test body; zero when no runner reported phases
 * @param teardown fixtures after the test body
 * @param commandTime all commands
 * @param testCommandTime commands of the test itself
 * @param lensOperationTime commands of Lens operations the test asked for
 * @param lensDiagnosticTime commands Lens sent for presentation, page health and evidence
 * @param commands number of commands
 * @param testCommands number of commands of the test itself
 * @param lensOperationCommands number of commands of Lens operations
 * @param lensDiagnosticCommands number of diagnostic Lens commands
 * @param failedCommands number of commands answered with an error
 * @param events number of browser events
 * @since 0.8.0
 */
public record CommandTiming(Duration total, Duration setup, Duration test, Duration teardown, Duration commandTime,
                            Duration testCommandTime, Duration lensOperationTime, Duration lensDiagnosticTime,
                            long commands, long testCommands, long lensOperationCommands,
                            long lensDiagnosticCommands, long failedCommands, long events) {
}
