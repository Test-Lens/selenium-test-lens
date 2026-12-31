package io.github.testlens.core.trace.command;

import io.github.testlens.core.trace.TraceStatus;

import java.time.Duration;
import java.time.Instant;

/**
 * A phase, step, stage or operation that was open while commands were sent. Totals count the commands whose innermost
 * scope this is; they stay correct when the entries themselves were dropped.
 *
 * @param id identity; for steps and operations the operation id of the trace events
 * @param parentId enclosing scope on the same thread, or an empty string
 * @param kind what the scope stands for
 * @param phase lifecycle phase for {@link CommandScopeKind#PHASE}, otherwise {@code null}
 * @param shared whether the fixture ran once for several tests
 * @param name redacted display name
 * @param threadId id of the thread that opened the scope
 * @param startedAt start on the wall clock
 * @param offset time since the start of the session; negative for a fixture that ran before the session
 * @param duration measured duration, or {@code null} while the scope is open or when its end was not reported
 * @param status outcome; {@link TraceStatus#STARTED} when no outcome was reported
 * @param commands commands sent directly in this scope
 * @param failedCommands how many of them failed
 * @param commandTime time spent waiting for them
 * @param polls how often a {@link CommandScopeKind#WAIT} checked its condition, or {@code 0} when that is not known
 * @since 0.8.0
 */
public record CommandScope(String id, String parentId, CommandScopeKind kind, TestPhase phase, boolean shared,
                           String name, long threadId, Instant startedAt, Duration offset, Duration duration,
                           TraceStatus status, long commands, long failedCommands, Duration commandTime,
                           long polls) {
}
