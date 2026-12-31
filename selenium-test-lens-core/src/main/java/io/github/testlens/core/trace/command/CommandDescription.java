package io.github.testlens.core.trace.command;

/**
 * What a command is, without the values it carries. The producer supplies only fields that are safe by construction;
 * the timeline applies the redaction policy of the session to all of them before they are stored.
 *
 * @param name protocol or API name of the command
 * @param category what the command does
 * @param target the element or context the command addresses, or an empty string
 * @param detail safe parameters, never typed text, script sources, script arguments, cookie values or results
 * @since 0.8.0
 */
public record CommandDescription(String name, CommandCategory category, String target, String detail) {
    public CommandDescription {
        name = name == null || name.isBlank() ? "unknown" : name;
        category = category == null ? CommandCategory.OTHER : category;
        target = target == null ? "" : target;
        detail = detail == null ? "" : detail;
    }
}
