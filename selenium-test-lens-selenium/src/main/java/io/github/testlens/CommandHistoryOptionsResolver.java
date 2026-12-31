package io.github.testlens;

import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandHistoryOptions;

import java.util.Locale;
import java.util.function.Function;

/** Resolves the command history configuration: Java options, then system property, then environment, then defaults. */
final class CommandHistoryOptionsResolver {
    static final String CAPTURE_PROPERTY = "testLens.commandCapture";
    static final String CAPTURE_ENVIRONMENT = "TEST_LENS_COMMAND_CAPTURE";
    static final String RETENTION_PROPERTY = "testLens.commandRetention";
    static final String RETENTION_ENVIRONMENT = "TEST_LENS_COMMAND_RETENTION";

    private CommandHistoryOptionsResolver() { }

    static CommandHistoryOptions resolve(CommandHistoryOptions explicit) {
        return resolve(explicit, System::getProperty, System::getenv);
    }

    static CommandHistoryOptions resolve(CommandHistoryOptions explicit, Function<String, String> properties,
                                         Function<String, String> environment) {
        if (explicit != null) return explicit;
        CommandHistoryOptions.Builder builder = CommandHistoryOptions.builder();
        Setting capture = setting(CAPTURE_PROPERTY, CAPTURE_ENVIRONMENT, properties, environment);
        if (capture != null) {
            builder.captureMode(switch (capture.value()) {
                case "session" -> CommandCaptureMode.SESSION;
                case "facade" -> CommandCaptureMode.FACADE;
                case "off" -> CommandCaptureMode.OFF;
                default -> throw capture.invalid("session, facade and off");
            });
        }
        Setting retention = setting(RETENTION_PROPERTY, RETENTION_ENVIRONMENT, properties, environment);
        if (retention != null) {
            builder.passedSessionRetention(switch (retention.value()) {
                case "full" -> PassedTraceRetention.RETAIN_TRACE;
                case "summary" -> PassedTraceRetention.SUMMARY_ONLY;
                default -> throw retention.invalid("full and summary");
            });
        }
        return builder.build();
    }

    private static Setting setting(String property, String variable, Function<String, String> properties,
                                   Function<String, String> environment) {
        String value = properties.apply(property);
        if (value != null) return new Setting("system property " + property, value.trim().toLowerCase(Locale.ROOT));
        value = environment.apply(variable);
        return value == null ? null
                : new Setting("environment variable " + variable, value.trim().toLowerCase(Locale.ROOT));
    }

    private record Setting(String source, String value) {
        IllegalArgumentException invalid(String allowed) {
            return new IllegalArgumentException("Invalid " + source + " value '" + value + "'; allowed values are "
                    + allowed);
        }
    }
}
