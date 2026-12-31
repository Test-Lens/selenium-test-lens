package io.github.testlens.core.trace.command;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.trace.TraceStatus;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records the WebDriver commands of one session. This is the only place that counts and stores commands: a producer
 * reports each command once, and semantic Lens events refer to it through the scope that was open when it was sent.
 *
 * <p>Commands are attributed to the innermost scope that is open <em>on the same thread</em>. A command sent while no
 * scope was open, or from a thread that opened none, stays unattributed; it is never assigned by time.
 *
 * <p>All methods are thread-safe and none of them throws to the caller that sends a command.
 *
 * @since 0.8.0
 */
public final class CommandTimeline {
    private static final int MAX_SCOPES = 10_000;
    private static final int MAX_TEXT = 512;
    private static final int ENTRY_OVERHEAD = 160;
    private static final int REDACTION_CACHE = 256;
    private static final int THREAD_NAMES = 256;

    private final Instant startedAt;
    private final long startedNanos;
    private final RedactionPolicy redaction;
    private final CommandHistoryOptions options;
    private final ThreadLocal<Deque<Scope>> openScopes = new ThreadLocal<>();

    // Guarded by this.
    private final Deque<Pending> entries = new ArrayDeque<>();
    private final Map<String, Scope> scopes = new LinkedHashMap<>();
    private final Map<String, String> redacted = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > REDACTION_CACHE;
        }
    };
    private final Map<String, String> codes = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
            return size() > REDACTION_CACHE;
        }
    };
    private CommandCoverage coverage;
    private long sequence;
    private long phaseSequence;
    private long waitSequence;
    private long bytes;
    private long evictedByCount;
    private long evictedByBytes;
    private long discardedByPolicy;
    private long afterClose;
    private long scopesNotRecorded;
    private long recorderFailures;
    private final long[] countByOrigin = new long[CommandOrigin.values().length];
    private final long[] nanosByOrigin = new long[CommandOrigin.values().length];
    private long failedCommands;
    private boolean closed;
    private long closedNanos;
    private Runnable onClose;
    /** Smallest delay between an event at the browser and its arrival here; includes a difference of the clocks. */
    private long eventDelayNanos = Long.MAX_VALUE;
    /** A wait whose condition called Lens. The next poll of the same wait continues it. */
    private final ThreadLocal<Scope> interruptedWait = new ThreadLocal<>();
    /** Names of threads as seen outside a command, because Selenium renames a thread while it sends one. */
    private final Map<Long, String> threadNames = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, String> eldest) {
            return size() > THREAD_NAMES;
        }
    };

    public CommandTimeline(Instant startedAt, RedactionPolicy redaction, CommandHistoryOptions options) {
        this.startedNanos = System.nanoTime();
        this.startedAt = startedAt == null ? Instant.now() : startedAt;
        this.redaction = redaction == null ? RedactionPolicy.defaults() : redaction;
        this.options = options == null ? CommandHistoryOptions.defaults() : options;
        this.coverage = new CommandCoverage(this.options.captureMode(), CommandCaptureMode.OFF,
                this.options.captureMode() == CommandCaptureMode.OFF ? "" : "No driver was attached to the session");
        threadName(Thread.currentThread());
    }

    public CommandHistoryOptions options() { return options; }

    /** States what the installed producer can observe. A reason with {@code SESSION} names commands it cannot see. */
    public synchronized void coverage(CommandCaptureMode effective, String reason) {
        coverage = new CommandCoverage(options.captureMode(), effective, text(reason));
    }

    public synchronized CommandCoverage coverage() { return coverage; }

    /** Registers what a producer has to undo when the session ends, however it ends. Runs at once when it has ended. */
    public void onClose(Runnable action) {
        synchronized (this) {
            if (!closed) {
                onClose = action;
                return;
            }
        }
        action.run();
    }

    /** Whether {@link #begin} would use the call site of a command sent now; reading the call stack has a cost. */
    public boolean wantsCallSite() {
        if (!options.callSites() || CommandContext.current() != null) return false;
        Scope scope = top();
        return scope == null || !scope.lensOperation;
    }

    /** Reports a command that is about to be sent from an unknown place. */
    public Pending begin(CommandDescription command) {
        return begin(command, CommandCallSite.UNKNOWN);
    }

    /**
     * Reports a command that is about to be sent. The measured time starts when this method returns.
     *
     * @param site where the test sent it; ignored for a command of Lens
     * @return a handle for {@link #finish}, or {@code null} when nothing is recorded
     */
    public Pending begin(CommandDescription command, CommandCallSite site) {
        try {
            if (command == null) return null;
            CommandContext.Mark mark = CommandContext.current();
            Scope top = top();
            Scope scope = top != null && top.kind == CommandScopeKind.WAIT ? top.parent : top;
            CommandOrigin origin = mark != null ? mark.origin
                    : scope != null && scope.lensOperation ? CommandOrigin.LENS_OPERATION : CommandOrigin.TEST;
            CommandCallSite from = site == null || origin != CommandOrigin.TEST ? CommandCallSite.UNKNOWN : site;
            if (origin == CommandOrigin.TEST) scope = waitScope(top, scope, command, from);
            Pending pending = new Pending(origin, mark == null ? from.via() : mark.via, scope, Thread.currentThread(),
                    threadName(Thread.currentThread()));
            synchronized (this) {
                if (closed) {
                    afterClose++;
                    return null;
                }
                describe(pending, command);
                pending.api = code(from.api());
                pending.caller = code(from.caller());
                if (scope != null && scope.kind == CommandScopeKind.WAIT) scope.polled(from.path(), pending.target);
                append(pending);
                countByOrigin[origin.ordinal()]++;
                if (scope != null) scope.commands++;
            }
            pending.startedNanos = System.nanoTime();
            return pending;
        } catch (RuntimeException | LinkageError failure) {
            recorderFailed();
            return null;
        }
    }

    /**
     * Reports the answer to a command.
     *
     * @param pending handle returned by {@link #begin}; {@code null} is ignored
     * @param finishedNanos {@link System#nanoTime()} taken when the answer arrived
     * @param outcome how the command ended
     * @param error protocol error code or exception type, never a message
     * @param resultType kind of the returned value, never the value
     */
    public void finish(Pending pending, long finishedNanos, CommandOutcome outcome, String error, String resultType) {
        if (pending == null) return;
        synchronized (this) {
            if (closed || pending.outcome != CommandOutcome.UNFINISHED) return;
            pending.finishedNanos = finishedNanos;
            pending.outcome = outcome == null ? CommandOutcome.SUCCEEDED : outcome;
            pending.error = textOrNote(error);
            pending.resultType = textOrNote(resultType);
            long nanos = Math.max(0L, finishedNanos - pending.startedNanos);
            nanosByOrigin[pending.origin.ordinal()] += nanos;
            boolean failed = pending.outcome == CommandOutcome.FAILED;
            if (failed) failedCommands++;
            if (pending.scope != null) {
                pending.scope.commandNanos += nanos;
                if (pending.scope.kind == CommandScopeKind.WAIT) pending.scope.finishedNanos = finishedNanos;
                if (failed) pending.scope.failedCommands++;
            }
        }
    }

    /**
     * The scope for a command of the test: the running Selenium wait, or the scope around it. Consecutive commands from
     * the same place of the same waiting code are one wait; every other command of the thread ends it.
     */
    private Scope waitScope(Scope top, Scope around, CommandDescription command, CommandCallSite site) {
        boolean waiting = top != null && top.kind == CommandScopeKind.WAIT;
        if (waiting && top.waitId == site.waitId()) return top;
        if (waiting) endWait(top);
        Scope interrupted = interruptedWait.get();
        if (interrupted != null && interrupted.parent == around) {
            interruptedWait.remove();
            if (interrupted.waitId == site.waitId()) {
                synchronized (this) { interrupted.finished = false; }
                Deque<Scope> stack = openScopes.get();
                if (stack == null) {
                    stack = new ArrayDeque<>();
                    openScopes.set(stack);
                }
                stack.push(interrupted);
                return interrupted;
            }
        }
        if (site.waitId() == 0L) return around;
        Deque<Scope> stack = openScopes.get();
        Scope scope;
        synchronized (this) {
            if (closed) return around;
            String target = text(command.target());
            scope = new Scope("wait:" + (++waitSequence), CommandScopeKind.WAIT, null,
                    target.isEmpty() ? "FluentWait.until" : "FluentWait.until :: " + target, around,
                    Thread.currentThread().getId(), false);
            scope.waitId = site.waitId();
            scope.status = TraceStatus.INFO;
            if (scopes.size() < MAX_SCOPES) scopes.put(scope.id, scope); else { scope.recorded = false; scopesNotRecorded++; }
        }
        if (stack == null) {
            stack = new ArrayDeque<>();
            openScopes.set(stack);
        }
        stack.push(scope);
        return scope;
    }

    /** Called on the thread of the wait, which is its innermost scope. */
    private void endWait(Scope scope) {
        synchronized (this) { scope.finished = true; }
        top();
    }

    /** Whether the condition of a Selenium wait is running, and not code after the wait. */
    private static boolean insideWait() {
        return StackWalker.getInstance().walk(frames -> frames.anyMatch(frame -> frame.getMethodName().equals("until")
                && frame.getClassName().equals("org.openqa.selenium.support.ui.FluentWait")));
    }

    /** The entry exists already, so a text that cannot be redacted is replaced and the entry is not lost. */
    private String textOrNote(String value) {
        try {
            return text(value);
        } catch (RuntimeException | LinkageError unavailable) {
            return "not recorded";
        }
    }

    /** Adds the target of a command that is only known from its answer, for example the element that was found. */
    public synchronized void describeTarget(Pending pending, String target) {
        if (pending != null && !closed) pending.target = text(target);
    }

    /**
     * Reports an event the browser delivered. It is never attributed to a scope: no test thread caused it directly.
     *
     * @param observedAt time the browser reported for the event, or {@code null} when it reported none. The difference
     *                   between the clocks is estimated from the event that arrived with the smallest delay.
     */
    public void event(String name, String target, String detail, Instant observedAt, boolean failed) {
        try {
            Pending pending = new Pending(CommandOrigin.BROWSER, "", null, Thread.currentThread(), "");
            if (observedAt != null) {
                pending.observed = true;
                pending.finishedNanos = startedNanos + Duration.between(startedAt, observedAt).toNanos();
            }
            pending.outcome = failed ? CommandOutcome.FAILED : CommandOutcome.SUCCEEDED;
            synchronized (this) {
                if (closed) {
                    afterClose++;
                    return;
                }
                describe(pending, new CommandDescription(name, CommandCategory.EVENT, target, detail));
                if (pending.observed) {
                    eventDelayNanos = Math.min(eventDelayNanos, pending.startedNanos - pending.finishedNanos);
                }
                append(pending);
                countByOrigin[CommandOrigin.BROWSER.ordinal()]++;
            }
        } catch (RuntimeException | LinkageError failure) {
            recorderFailed();
        }
    }

    /** Opens a step, stage or operation on the current thread. */
    public void openScope(String id, CommandScopeKind kind, String name, boolean lensOperation) {
        open(id, kind, null, name, lensOperation);
    }

    /** Opens a lifecycle phase on the current thread and returns its id for {@link #closeScope}. */
    public String openPhase(TestPhase phase, String name) {
        String id;
        synchronized (this) { id = "phase:" + (++phaseSequence); }
        open(id, CommandScopeKind.PHASE, phase == null ? TestPhase.TEST : phase, name, false);
        return id;
    }

    /** Adds a phase that was measured elsewhere, for example a fixture that ran before the session started. */
    public synchronized void addPhase(TestPhase phase, String name, Instant start, Instant end, TraceStatus status,
                                      boolean shared) {
        if (closed || start == null || end == null || scopes.size() >= MAX_SCOPES) return;
        Scope scope = new Scope("phase:" + (++phaseSequence), CommandScopeKind.PHASE,
                phase == null ? TestPhase.SETUP : phase, text(name), null, Thread.currentThread().getId(), false);
        scope.startedNanos = startedNanos + Duration.between(startedAt, start).toNanos();
        scope.finishedNanos = scope.startedNanos + Math.max(0L, Duration.between(start, end).toNanos());
        scope.finished = true;
        scope.shared = shared;
        scope.status = status == null ? TraceStatus.INFO : status;
        scopes.put(scope.id, scope);
    }

    private void open(String id, CommandScopeKind kind, TestPhase phase, String name, boolean lensOperation) {
        if (id == null || id.isBlank()) return;
        try {
            Scope parent = top();
            if (parent != null && parent.kind == CommandScopeKind.WAIT) {
                endWait(parent);
                if (insideWait()) interruptedWait.set(parent);
                parent = top();
            }
            Deque<Scope> stack = openScopes.get();
            Scope scope;
            synchronized (this) {
                if (closed || scopes.containsKey(id)) return;
                threadName(Thread.currentThread());
                scope = new Scope(id, kind, phase, text(name), parent,
                        Thread.currentThread().getId(), lensOperation);
                // Kept on the stack in either case, so the commands inside are not attributed to the parent.
                if (scopes.size() < MAX_SCOPES) scopes.put(id, scope); else { scope.recorded = false; scopesNotRecorded++; }
            }
            if (stack == null) {
                stack = new ArrayDeque<>();
                openScopes.set(stack);
            }
            stack.push(scope);
            scope.startedNanos = System.nanoTime();
        } catch (RuntimeException | LinkageError failure) {
            scopeFailed();
        }
    }

    /**
     * Closes a scope. Scopes opened inside it on the same thread that never reported an end are closed with it, so
     * they cannot collect later commands.
     */
    public void closeScope(String id, TraceStatus status) {
        closeScope(id, status, Duration.ZERO);
    }

    /**
     * Closes a scope whose work ended before its end is reported, for example because Lens collected diagnostics in
     * between.
     *
     * @param ago how long ago the work ended; a negative value counts as zero
     */
    public void closeScope(String id, TraceStatus status, Duration ago) {
        if (id == null || id.isBlank()) return;
        try {
            long now = System.nanoTime() - (ago == null || ago.isNegative() ? 0L : ago.toNanos());
            Deque<Scope> stack = openScopes.get();
            boolean mine = false;
            if (stack != null) for (Scope scope : stack) if (scope.id.equals(id)) { mine = true; break; }
            synchronized (this) {
                if (mine) {
                    while (true) {
                        Scope scope = stack.pop();
                        boolean requested = scope.id.equals(id);
                        if (!closed && !scope.finished) end(scope, now, requested ? status : TraceStatus.STARTED);
                        if (requested) break;
                    }
                } else {
                    Scope scope = scopes.get(id);
                    if (!closed && scope != null && !scope.finished) end(scope, now, status);
                }
            }
            if (stack != null && stack.isEmpty()) openScopes.remove();
        } catch (RuntimeException | LinkageError failure) {
            scopeFailed();
        }
    }

    private static void end(Scope scope, long now, TraceStatus status) {
        if (scope.kind == CommandScopeKind.WAIT) {
            // It ended with the last answer it received.
            scope.finished = true;
            return;
        }
        scope.finishedNanos = Math.max(scope.startedNanos, now);
        scope.finished = true;
        scope.status = status == null ? TraceStatus.STARTED : status;
    }

    /** Stops recording and applies the retention for passed sessions. Later calls have no effect. */
    public void close(TraceStatus terminalStatus) {
        Runnable action;
        synchronized (this) {
            if (closed) return;
            closed = true;
            closedNanos = System.nanoTime();
            if (terminalStatus == TraceStatus.PASSED
                    && options.passedSessionRetention() == PassedTraceRetention.SUMMARY_ONLY) {
                discardedByPolicy += entries.size();
                entries.clear();
                bytes = 0;
            }
            redacted.clear();
            codes.clear();
            threadNames.clear();
            action = onClose;
            onClose = null;
        }
        // Outside the lock: a producer takes its own lock and reports to the timeline while it holds it.
        if (action != null) action.run();
    }

    /** Returns the history recorded so far. It is final once the session is finished, except for late arrivals. */
    public synchronized CommandHistory history() {
        List<CommandEntry> commands = new ArrayList<>(entries.size());
        for (Pending pending : entries) commands.add(entry(pending));
        // Browser events are placed at the time the browser reported and can precede entries recorded before them.
        commands.sort(java.util.Comparator.comparing(CommandEntry::offset).thenComparingLong(CommandEntry::sequence));
        List<CommandScope> recorded = new ArrayList<>(scopes.size());
        long[] phases = new long[TestPhase.values().length];
        long now = closed ? closedNanos : System.nanoTime();
        for (Scope scope : scopes.values()) {
            recorded.add(scope(scope));
            if (scope.phase != null && scope.finished && !scope.shared) {
                phases[scope.phase.ordinal()] += scope.finishedNanos - scope.startedNanos;
            }
        }
        long total = 0;
        long totalNanos = 0;
        for (CommandOrigin origin : CommandOrigin.values()) {
            if (origin == CommandOrigin.BROWSER) continue;
            total += countByOrigin[origin.ordinal()];
            totalNanos += nanosByOrigin[origin.ordinal()];
        }
        CommandTiming timing = new CommandTiming(Duration.ofNanos(now - startedNanos),
                Duration.ofNanos(phases[TestPhase.SETUP.ordinal()]), Duration.ofNanos(phases[TestPhase.TEST.ordinal()]),
                Duration.ofNanos(phases[TestPhase.TEARDOWN.ordinal()]), Duration.ofNanos(totalNanos),
                nanos(CommandOrigin.TEST), nanos(CommandOrigin.LENS_OPERATION), nanos(CommandOrigin.LENS_DIAGNOSTIC),
                total, count(CommandOrigin.TEST), count(CommandOrigin.LENS_OPERATION),
                count(CommandOrigin.LENS_DIAGNOSTIC), failedCommands, count(CommandOrigin.BROWSER));
        CommandLoss loss = new CommandLoss(evictedByCount, evictedByBytes, discardedByPolicy, afterClose,
                scopesNotRecorded, recorderFailures);
        return new CommandHistory(coverage, timing, loss, recorded, commands);
    }

    private Duration nanos(CommandOrigin origin) { return Duration.ofNanos(nanosByOrigin[origin.ordinal()]); }

    private long count(CommandOrigin origin) { return countByOrigin[origin.ordinal()]; }

    private Scope top() {
        Deque<Scope> stack = openScopes.get();
        if (stack == null) return null;
        // A scope that another thread closed is over; it must not collect the later commands of this one.
        while (!stack.isEmpty() && stack.peek().finished) stack.pop();
        return stack.peek();
    }

    private synchronized void recorderFailed() { recorderFailures++; }

    /** Commands are recorded without the scope, so nothing but the scope is missing. */
    private synchronized void scopeFailed() { scopesNotRecorded++; }

    /** Counts a command that was sent but could not be reported to {@link #begin}. */
    public void lost() { recorderFailed(); }

    /**
     * While Selenium sends a command it names the thread "Forwarding ... on session ... to remote", which hides the
     * name and contains the session id. The name seen last outside a command is used then, or none.
     */
    private String threadName(Thread thread) {
        String name = thread.getName();
        synchronized (this) {
            if (name.startsWith("Forwarding ") && name.endsWith(" to remote")) {
                return threadNames.getOrDefault(thread.getId(), "");
            }
            if (!closed) threadNames.put(thread.getId(), name);
        }
        return name;
    }

    private void describe(Pending pending, CommandDescription command) {
        pending.name = text(command.name());
        pending.threadName = text(pending.threadName);
        pending.category = command.category();
        pending.target = text(command.target());
        pending.detail = text(command.detail());
    }

    private void append(Pending pending) {
        pending.sequence = ++sequence;
        pending.bytes = ENTRY_OVERHEAD + 2L * (pending.name.length() + pending.target.length()
                + pending.detail.length() + pending.via.length() + pending.threadName.length());
        entries.addLast(pending);
        bytes += pending.bytes;
        while (entries.size() > options.maxEntries()) {
            bytes -= entries.removeFirst().bytes;
            evictedByCount++;
        }
        Iterator<Pending> oldest = entries.iterator();
        while (bytes > options.maxBytes() && oldest.hasNext()) {
            bytes -= oldest.next().bytes;
            oldest.remove();
            evictedByBytes++;
        }
    }

    /** Redacted before it is shortened: a cut through a secret would hide it from the policy. */
    private String text(String value) {
        if (value == null || value.isEmpty()) return "";
        String known = redacted.get(value);
        if (known != null) return known;
        String safe = redaction.redact(value);
        if (safe == null) safe = "";
        if (safe.length() > MAX_TEXT) safe = safe.substring(0, MAX_TEXT) + "…";
        redacted.put(value, safe);
        return safe;
    }

    /** Names of classes and methods. Three of them joined with dots look like a token, so each is redacted alone. */
    private String code(String names) {
        if (names == null || names.isEmpty()) return "";
        String known = codes.get(names);
        if (known != null) return known;
        StringBuilder out = new StringBuilder();
        for (String name : names.split("\\.", -1)) out.append(out.isEmpty() ? "" : ".").append(text(name));
        String safe = out.length() > MAX_TEXT ? out.substring(0, MAX_TEXT) + "…" : out.toString();
        codes.put(names, safe);
        return safe;
    }

    private CommandEntry entry(Pending pending) {
        boolean measured = pending.origin != CommandOrigin.BROWSER && pending.outcome != CommandOutcome.UNFINISHED;
        // Never after the arrival; an event from before the session started is placed at its start.
        long started = !pending.observed ? pending.startedNanos
                : Math.max(startedNanos, Math.min(pending.startedNanos, pending.finishedNanos + eventDelayNanos));
        return new CommandEntry(pending.sequence, pending.origin, pending.name, pending.category, pending.target,
                pending.detail, pending.via, pending.api, pending.caller, pending.scope == null || !pending.scope.recorded ? "" : pending.scope.id,
                pending.threadId, pending.threadName, at(started), offset(started),
                measured ? Duration.ofNanos(Math.max(0L, pending.finishedNanos - pending.startedNanos)) : null,
                pending.outcome, pending.error, pending.resultType);
    }

    private CommandScope scope(Scope scope) {
        return new CommandScope(scope.id, scope.parentId, scope.kind, scope.phase, scope.shared, scope.name,
                scope.threadId, at(scope.startedNanos), offset(scope.startedNanos),
                (scope.kind == CommandScopeKind.WAIT ? scope.finishedNanos == 0L : !scope.finished) ? null
                        : Duration.ofNanos(scope.finishedNanos - scope.startedNanos), scope.status,
                scope.commands, scope.failedCommands, Duration.ofNanos(scope.commandNanos), scope.mixed ? 0L : scope.polls);
    }

    private Duration offset(long nanos) { return Duration.ofNanos(nanos - startedNanos); }

    /** Wall-clock times are derived from the monotonic clock, so order and distance survive clock adjustments. */
    private Instant at(long nanos) { return startedAt.plusNanos(nanos - startedNanos); }

    /** Handle of a command that was sent. Its content belongs to the timeline. @since 0.8.0 */
    public static final class Pending {
        private final CommandOrigin origin;
        private final String via;
        private final Scope scope;
        private final long threadId;
        private String threadName;
        private long sequence;
        private long bytes;
        private String name = "";
        private CommandCategory category = CommandCategory.OTHER;
        private String target = "";
        private String detail = "";
        private String api = "";
        private String caller = "";
        private volatile long startedNanos;
        /** For an event with {@link #observed}: the time the browser reported, on the axis of this timeline. */
        private long finishedNanos;
        private boolean observed;
        private CommandOutcome outcome = CommandOutcome.UNFINISHED;
        private String error = "";
        private String resultType = "";

        private Pending(CommandOrigin origin, String via, Scope scope, Thread thread, String threadName) {
            this.origin = origin;
            this.via = via;
            this.scope = scope;
            this.threadId = thread.getId();
            this.threadName = threadName;
            this.startedNanos = System.nanoTime();
        }
    }

    private static final class Scope {
        private final String id;
        private final String parentId;
        private final Scope parent;
        private final CommandScopeKind kind;
        private final TestPhase phase;
        private final String name;
        private final long threadId;
        private final boolean lensOperation;
        private boolean recorded = true;
        private boolean shared;
        private volatile long startedNanos = System.nanoTime();
        private long finishedNanos;
        private volatile boolean finished;
        private TraceStatus status = TraceStatus.STARTED;
        private long commands;
        private long failedCommands;
        private long commandNanos;
        // Of a WAIT.
        private long waitId;
        private long firstPath;
        private String firstTarget = "";
        private long polls;
        private boolean mixed;

        private Scope(String id, CommandScopeKind kind, TestPhase phase, String name, Scope parent, long threadId,
                      boolean lensOperation) {
            this.id = id;
            this.parentId = parent == null || !parent.recorded ? "" : parent.id;
            this.parent = parent;
            this.kind = kind;
            this.phase = phase;
            this.name = name;
            this.threadId = threadId;
            this.lensOperation = lensOperation;
        }

        /** A wait repeats its first command in every poll. With several targets there it could also be several waits. */
        private void polled(long path, String target) {
            if (commands == 0L) {
                firstPath = path;
                firstTarget = target;
            }
            if (path != firstPath) return;
            if (target.equals(firstTarget)) polls++; else mixed = true;
        }
    }
}
