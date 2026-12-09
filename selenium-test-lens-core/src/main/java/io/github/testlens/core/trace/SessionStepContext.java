package io.github.testlens.core.trace;

import java.lang.ref.WeakReference;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.UUID;

/** Per-session synchronous diagnostic scopes; never executes a step or propagates across threads. */
final class SessionStepContext {
    private static final int MAX_DEPTH = 64;
    private final ThreadLocal<State> current = new ThreadLocal<>();

    Runnable enter() {
        State state = current.get();
        if (state == null) {
            state = new State();
            current.set(state);
        }
        State captured = state;
        Thread owner = Thread.currentThread();
        if (state.overflow > 0 || state.frames.size() >= MAX_DEPTH) {
            state.overflow++;
            return () -> {
                if (Thread.currentThread() != owner) return;
                if (current.get() == captured && captured.overflow > 0) captured.overflow--;
                removeIfEmpty(captured);
            };
        }
        Frame frame = new Frame(UUID.randomUUID().toString());
        state.frames.addLast(frame);
        return () -> {
            if (Thread.currentThread() != owner || current.get() != captured) return;
            if (captured.overflow != 0 || captured.frames.peekLast() != frame) {
                current.remove();
                return;
            }
            captured.frames.removeLast();
            removeIfEmpty(captured);
        };
    }

    void discard() { current.remove(); }

    void bindStart(TraceEvent retained) {
        State state = current.get();
        if (state == null || state.overflow != 0 || state.frames.isEmpty()) return;
        Frame frame = state.frames.peekLast();
        if (!frame.startObserved) {
            frame.startObserved = true;
            frame.start = retained == null ? null : new WeakReference<>(retained);
        } else frame.uncertain = true;
    }

    void bodyStarted() {
        State state = current.get();
        if (state != null && state.overflow == 0 && !state.frames.isEmpty()) state.frames.peekLast().startObserved = true;
    }

    StepEvidence capture(TraceEvent event) {
        if (event.type() != TraceEventType.ASSERTION_FAILED || event.status() != TraceStatus.FAILED) return null;
        State state = current.get();
        if (state == null || state.overflow != 0 || state.frames.isEmpty()) return null;
        var links = new ArrayList<StepEvidence.Link>(state.frames.size());
        for (Frame frame : state.frames) links.add(new StepEvidence.Link(frame.id, frame.uncertain ? null : frame.start));
        return new StepEvidence(links);
    }

    private void removeIfEmpty(State state) {
        if (current.get() == state && state.frames.isEmpty() && state.overflow == 0) current.remove();
    }

    private static final class State {
        private final Deque<Frame> frames = new ArrayDeque<>();
        private int overflow;
    }

    private static final class Frame {
        private final String id;
        private WeakReference<TraceEvent> start;
        private boolean startObserved;
        private boolean uncertain;
        private Frame(String id) { this.id = id; }
    }
}
