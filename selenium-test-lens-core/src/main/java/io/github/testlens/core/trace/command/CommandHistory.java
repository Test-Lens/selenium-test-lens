package io.github.testlens.core.trace.command;

import java.util.List;

/**
 * Immutable command history of one session: every retained command and browser event in chronological order, the
 * scopes they were sent in, the time they took, what the capture covered and what was lost.
 *
 * @param coverage what was observable
 * @param timing where the time went, including entries that were not retained
 * @param loss what is missing
 * @param scopes phases, steps, stages and operations in the order they started
 * @param entries commands and events in the order they started
 * @since 0.8.0
 */
public record CommandHistory(CommandCoverage coverage, CommandTiming timing, CommandLoss loss,
                             List<CommandScope> scopes, List<CommandEntry> entries) {
    public CommandHistory {
        scopes = List.copyOf(scopes);
        entries = List.copyOf(entries);
    }
}
