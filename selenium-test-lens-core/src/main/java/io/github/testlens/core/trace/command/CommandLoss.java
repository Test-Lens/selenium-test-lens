package io.github.testlens.core.trace.command;

import java.util.ArrayList;
import java.util.List;

/**
 * Entries that were observed but are not part of the history. Totals of a history include them.
 *
 * @param evictedByCount dropped, oldest first, because {@link CommandHistoryOptions#maxEntries()} was reached
 * @param evictedByBytes dropped, oldest first, because {@link CommandHistoryOptions#maxBytes()} was reached
 * @param discardedByPolicy discarded when a passed session was closed with summary-only retention
 * @param afterClose arrived after the session had been finished
 * @param scopesNotRecorded scopes that exceeded the scope limit or could not be recorded; their commands are kept
 *                          without a scope
 * @param recorderFailures entries lost to an internal error of the recorder
 * @since 0.8.0
 */
public record CommandLoss(long evictedByCount, long evictedByBytes, long discardedByPolicy, long afterClose,
                          long scopesNotRecorded, long recorderFailures) {
    /** Entries missing from the history. */
    public long lostEntries() {
        return evictedByCount + evictedByBytes + discardedByPolicy + afterClose + recorderFailures;
    }

    /** Whether nothing was lost. */
    public boolean none() {
        return lostEntries() == 0 && scopesNotRecorded == 0;
    }

    /** Stable identifiers of the kinds of loss that occurred. */
    public List<String> issues() {
        List<String> issues = new ArrayList<>();
        if (evictedByCount > 0) issues.add("COUNT_EVICTION");
        if (evictedByBytes > 0) issues.add("BYTE_EVICTION");
        if (discardedByPolicy > 0) issues.add("PASSED_SESSION_SUMMARY_ONLY");
        if (afterClose > 0) issues.add("AFTER_SESSION_CLOSE");
        if (scopesNotRecorded > 0) issues.add("SCOPE_LIMIT");
        if (recorderFailures > 0) issues.add("RECORDER_FAILURE");
        return List.copyOf(issues);
    }
}
