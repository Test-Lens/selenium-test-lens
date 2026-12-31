package io.github.testlens.core.trace.command;

/**
 * Marks commands that Lens sends itself, so the history separates them from the commands of the test. The mark applies
 * to the current thread until it is closed; the innermost mark wins. It sends nothing and never changes a command.
 *
 * @since 0.8.0
 */
public final class CommandContext {
    private static final ThreadLocal<Mark> CURRENT = new ThreadLocal<>();

    private CommandContext() { }

    /** Marks commands of live presentation, page health probes and evidence capture. */
    public static Mark diagnostic(String component) {
        return new Mark(CommandOrigin.LENS_DIAGNOSTIC, component);
    }

    /**
     * Marks commands of a Lens operation that reports no operation id of its own. Inside a diagnostic mark they stay
     * diagnostic: a screenshot taken as evidence is not an operation the test asked for.
     */
    public static Mark operation(String name) {
        Mark outer = CURRENT.get();
        return outer != null && outer.origin == CommandOrigin.LENS_DIAGNOSTIC
                ? new Mark(outer.origin, outer.via) : new Mark(CommandOrigin.LENS_OPERATION, name);
    }

    static Mark current() {
        return CURRENT.get();
    }

    /** An open mark. Close it on the thread that opened it. @since 0.8.0 */
    public static final class Mark implements AutoCloseable {
        final CommandOrigin origin;
        final String via;
        private final Mark previous;

        private Mark(CommandOrigin origin, String via) {
            this.origin = origin;
            this.via = via == null ? "" : via;
            this.previous = CURRENT.get();
            CURRENT.set(this);
        }

        @Override
        public void close() {
            if (CURRENT.get() != this) return;
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        }
    }
}
