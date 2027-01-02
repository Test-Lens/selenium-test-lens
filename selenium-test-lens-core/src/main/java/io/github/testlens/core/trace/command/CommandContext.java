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
        return new Mark(CommandOrigin.LENS_DIAGNOSTIC, component, false);
    }

    /**
     * Marks lookups whose locator must stay out of the history because it can contain the value it helps to hide, as
     * the locator of a visual mask can. The history records the locator strategy of such a command and not the
     * locator, also for the elements the lookup found. Origin and component of an enclosing mark are kept; without
     * one the commands are diagnostic commands of {@code component}. Marks opened inside keep the locators withheld.
     *
     * @since 0.8.0
     */
    public static Mark withheldLocators(String component) {
        Mark outer = CURRENT.get();
        return outer == null ? new Mark(CommandOrigin.LENS_DIAGNOSTIC, component, true)
                : new Mark(outer.origin, outer.via, true);
    }

    /**
     * Whether the commands of the current thread are recorded without their locators.
     *
     * @since 0.8.0
     */
    public static boolean locatorsWithheld() {
        Mark mark = CURRENT.get();
        return mark != null && mark.withheldLocators;
    }

    /**
     * Marks commands of a Lens operation that reports no operation id of its own. Inside a diagnostic mark they stay
     * diagnostic: a screenshot taken as evidence is not an operation the test asked for.
     */
    public static Mark operation(String name) {
        Mark outer = CURRENT.get();
        return outer != null && outer.origin == CommandOrigin.LENS_DIAGNOSTIC
                ? new Mark(outer.origin, outer.via, false) : new Mark(CommandOrigin.LENS_OPERATION, name, false);
    }

    static Mark current() {
        return CURRENT.get();
    }

    /** An open mark. Close it on the thread that opened it. @since 0.8.0 */
    public static final class Mark implements AutoCloseable {
        final CommandOrigin origin;
        final String via;
        final boolean withheldLocators;
        private final Mark previous;

        private Mark(CommandOrigin origin, String via, boolean withheldLocators) {
            this.origin = origin;
            this.via = via == null ? "" : via;
            this.previous = CURRENT.get();
            // A mark opened while locators are withheld belongs to the same lookup.
            this.withheldLocators = withheldLocators || previous != null && previous.withheldLocators;
            CURRENT.set(this);
        }

        @Override
        public void close() {
            if (CURRENT.get() != this) return;
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        }
    }
}
