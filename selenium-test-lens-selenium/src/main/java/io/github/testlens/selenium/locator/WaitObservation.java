package io.github.testlens.selenium.locator;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bounded record of what one locator wait observed. It stores state changes, never individual polls, and only
 * facts the wait condition already obtained from the browser.
 */
final class WaitObservation {
    /** Maximum number of retained state changes; the earliest and the most recent halves are kept. */
    static final int MAX_TRANSITIONS = 24;
    private static final int HALF = MAX_TRANSITIONS / 2;

    private final String apiMethod;
    private final String expected;
    private final Duration timeout;
    private final long startedNanos;
    private final List<Transition> earliest = new ArrayList<>(HALF);
    private final Deque<Transition> latest = new ArrayDeque<>(HALF);
    private long omittedTransitions;
    private int polls;
    private UiElementState state = UiElementState.UNKNOWN;
    private boolean everMatched;
    private int matched = -1;
    private boolean matchedExact;
    private Boolean firstMatchVisible;
    private Boolean firstMatchEnabled;
    private boolean pendingChange;
    private int reportedChanges;

    record Transition(long elapsedMs, UiElementState state, int matched, boolean matchedExact) {}

    WaitObservation(String apiMethod, String expected, Duration timeout, long startedNanos) {
        this.apiMethod = apiMethod;
        this.expected = expected;
        this.timeout = timeout;
        this.startedNanos = startedNanos;
    }

    /**
     * A separate observation for the one check after the timeout, so the record of the wait itself stays as it is.
     * It knows whether the wait had matched an element, which distinguishes a detached element from a missing one.
     */
    WaitObservation afterTimeout() {
        WaitObservation sample = new WaitObservation(apiMethod, expected, timeout, startedNanos);
        sample.everMatched = everMatched;
        return sample;
    }

    /** Fields of a completed check after the timeout. */
    Map<String, String> postTimeoutMetadata(boolean satisfied) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("postTimeoutSample", "TAKEN");
        out.put("postTimeoutState", (satisfied ? UiElementState.CONDITION_SATISFIED : state).name());
        out.put("postTimeoutElapsedMs", Long.toString(elapsedMs()));
        if (matched >= 0) {
            out.put(matchedExact ? "postTimeoutMatchedElements" : "postTimeoutMatchedElementsAtLeast", Integer.toString(matched));
        }
        return out;
    }

    void poll() {
        polls++;
    }

    /** Records how many elements the lookup of this poll returned. {@code exact} is false for a first-match lookup. */
    void matched(int count, boolean exact) {
        matched = count;
        matchedExact = exact;
        if (count > 0) everMatched = true;
        firstMatchVisible = null;
        firstMatchEnabled = null;
    }

    void visible(boolean visible) {
        firstMatchVisible = visible;
    }

    void enabled(boolean enabled) {
        firstMatchEnabled = enabled;
    }

    /** Records a lookup miss. Returns true when this is a state change. */
    boolean missing() {
        matched = 0;
        matchedExact = true;
        firstMatchVisible = null;
        firstMatchEnabled = null;
        return observe(everMatched ? UiElementState.DETACHED : UiElementState.NOT_FOUND);
    }

    /** Records the state seen by this poll. Returns true when it differs from the previous poll. */
    boolean observe(UiElementState observed) {
        UiElementState next = observed == null ? UiElementState.UNKNOWN : observed;
        Transition previous = latest.isEmpty()
                ? (earliest.isEmpty() ? null : earliest.get(earliest.size() - 1)) : latest.peekLast();
        boolean changed = previous == null || previous.state() != next
                || matchedExact && previous.matchedExact() && previous.matched() != matched;
        state = next;
        if (!changed) return false;
        pendingChange = true;
        Transition transition = new Transition(elapsedMs(), next, matched, matchedExact);
        if (earliest.size() < HALF) {
            earliest.add(transition);
        } else {
            if (latest.size() == HALF) {
                latest.removeFirst();
                omittedTransitions++;
            }
            latest.addLast(transition);
        }
        return true;
    }

    /**
     * Returns whether a state change was recorded since the previous call and should be reported as its own event,
     * and clears the flag. A wait whose state keeps flapping reports at most {@link #MAX_TRANSITIONS} changes; the
     * terminal event still carries the bounded history and the number of omitted changes.
     */
    boolean consumeChange() {
        boolean changed = pendingChange;
        pendingChange = false;
        if (!changed) return false;
        if (reportedChanges >= MAX_TRANSITIONS) return false;
        reportedChanges++;
        return true;
    }

    UiElementState state() {
        return state;
    }

    int polls() {
        return polls;
    }

    Duration timeout() {
        return timeout;
    }

    long elapsedMs() {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    List<Transition> transitions() {
        List<Transition> all = new ArrayList<>(earliest);
        all.addAll(latest);
        return all;
    }

    Map<String, String> startMetadata() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("apiMethod", apiMethod);
        out.put("expected", expected);
        out.put("configuredTimeout", timeout.toString());
        out.put("timeoutMs", Long.toString(timeout.toMillis()));
        return out;
    }

    Map<String, String> stateMetadata() {
        Map<String, String> out = new LinkedHashMap<>();
        out.put("apiMethod", apiMethod);
        out.put("retryKind", "poll");
        out.put("waitState", state.name());
        out.put("waitElapsedMs", Long.toString(elapsedMs()));
        putCounts(out, "");
        return out;
    }

    Map<String, String> terminalMetadata(String outcome, long elapsedMs) {
        Map<String, String> out = startMetadata();
        out.put("waitOutcome", outcome);
        out.put("elapsedMs", Long.toString(elapsedMs));
        out.put("polls", Integer.toString(polls));
        out.put("lastState", state.name());
        putCounts(out, "");
        String history = history();
        if (!history.isEmpty()) out.put("stateHistory", history);
        if (omittedTransitions > 0) out.put("stateHistoryOmitted", Long.toString(omittedTransitions));
        return out;
    }

    /** Failure details carried by the thrown exception, keyed for {@code TraceFailure.details()}. */
    Map<String, String> failureDetails(String selector, String outcome, long elapsedMs) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put(UiLocatorException.API_METHOD, apiMethod);
        out.put(UiLocatorException.SELECTOR, selector);
        out.put(UiLocatorException.EXPECTED, expected);
        out.put(UiLocatorException.TIMEOUT_MS, Long.toString(timeout.toMillis()));
        out.put(UiLocatorException.ELAPSED_MS, Long.toString(elapsedMs));
        out.put(UiLocatorException.OUTCOME, outcome);
        out.put(UiLocatorException.LAST_STATE, state.name());
        putCounts(out, "operation.");
        String history = history();
        if (!history.isEmpty()) out.put(UiLocatorException.STATE_HISTORY, history);
        if (omittedTransitions > 0) out.put("operation.stateHistoryOmitted", Long.toString(omittedTransitions));
        return out;
    }

    private void putCounts(Map<String, String> out, String prefix) {
        if (matched >= 0) {
            out.put(prefix + (matchedExact ? "matchedElements" : "matchedElementsAtLeast"), Integer.toString(matched));
        }
        if (firstMatchVisible != null) out.put(prefix + "firstMatchVisible", firstMatchVisible.toString());
        if (firstMatchEnabled != null) out.put(prefix + "firstMatchEnabled", firstMatchEnabled.toString());
    }

    private String history() {
        StringBuilder out = new StringBuilder();
        boolean gapWritten = false;
        int index = 0;
        for (Transition transition : transitions()) {
            if (index == earliest.size() && omittedTransitions > 0 && !gapWritten) {
                out.append(";...");
                gapWritten = true;
            }
            if (out.length() > 0) out.append(';');
            out.append(transition.elapsedMs()).append('=').append(transition.state().name());
            if (transition.matchedExact() && transition.matched() >= 0
                    && (transition.state() == UiElementState.PRESENT)) {
                out.append('(').append(transition.matched()).append(')');
            }
            index++;
        }
        return out.toString();
    }
}
