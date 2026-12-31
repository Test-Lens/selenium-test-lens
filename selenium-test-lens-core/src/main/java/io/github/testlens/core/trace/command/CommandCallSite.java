package io.github.testlens.core.trace.command;

/**
 * Where in the test code a command came from. A producer reads it from the call stack; nothing is sent for it.
 *
 * @param api public API call that sent the command, for example {@code WebElement.click}, or an empty string
 * @param via Selenium support class the call went through, for example {@code PageFactory}, or an empty string
 * @param caller calling methods of the test code, the nearest first, or an empty string
 * @param waitId identifies the place of the running Selenium wait, or {@code 0} outside a wait
 * @param path identifies the place that sent the command within that wait
 * @since 0.8.0
 */
public record CommandCallSite(String api, String via, String caller, long waitId, long path) {
    /** A command whose origin in the code is not known. */
    public static final CommandCallSite UNKNOWN = new CommandCallSite("", "", "", 0L, 0L);

    public CommandCallSite {
        api = api == null ? "" : api;
        via = via == null ? "" : via;
        caller = caller == null ? "" : caller;
    }
}
