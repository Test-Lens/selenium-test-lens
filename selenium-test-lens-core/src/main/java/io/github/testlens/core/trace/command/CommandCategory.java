package io.github.testlens.core.trace.command;

/** What a command does, independent of the API that issued it. @since 0.8.0 */
public enum CommandCategory {
    /** Changes the page or the browser on behalf of the test: click, typing, form submission, input actions. */
    ACTION,
    /** Loads a document or moves through the history. */
    NAVIGATION,
    /** Searches for elements. */
    FIND,
    /** Reads element, page or browser state. */
    READ,
    /** Runs JavaScript in the page. */
    SCRIPT,
    /** Windows, tabs, frames and their geometry. */
    CONTEXT,
    /** Reads or changes cookies. */
    COOKIE,
    /** Reads, answers or types into a user prompt. */
    ALERT,
    /** Produces an image or a printed page. */
    CAPTURE,
    /** Session management, timeouts and logs. */
    SESSION,
    /** A browser event delivered over WebDriver BiDi. */
    EVENT,
    /** A vendor or extension command without a known meaning. */
    OTHER
}
