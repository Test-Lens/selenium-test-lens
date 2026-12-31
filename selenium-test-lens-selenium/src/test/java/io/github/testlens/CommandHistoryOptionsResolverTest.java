package io.github.testlens;

import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandHistoryOptionsResolverTest {
    @Test
    void theFullHistoryOfEverySessionIsTheDefault() {
        CommandHistoryOptions options = resolve(Map.of(), Map.of());
        assertEquals(CommandCaptureMode.SESSION, options.captureMode());
        assertEquals(PassedTraceRetention.RETAIN_TRACE, options.passedSessionRetention());
    }

    @Test
    void javaWinsOverThePropertyAndThePropertyOverTheEnvironment() {
        Map<String, String> properties = Map.of("testLens.commandCapture", " Facade ");
        Map<String, String> environment = Map.of("TEST_LENS_COMMAND_CAPTURE", "off", "TEST_LENS_COMMAND_RETENTION", "summary");
        CommandHistoryOptions resolved = resolve(properties, environment);
        assertEquals(CommandCaptureMode.FACADE, resolved.captureMode());
        assertEquals(PassedTraceRetention.SUMMARY_ONLY, resolved.passedSessionRetention());
        CommandHistoryOptions explicit = CommandHistoryOptions.defaults();
        assertSame(explicit, CommandHistoryOptionsResolver.resolve(explicit, properties::get, environment::get));
    }

    @Test
    void anInvalidValueNamesItsSourceAndTheAllowedValues() {
        IllegalArgumentException capture = assertThrows(IllegalArgumentException.class,
                () -> resolve(Map.of("testLens.commandCapture", "all"), Map.of()));
        assertTrue(capture.getMessage().contains("testLens.commandCapture"), capture.getMessage());
        IllegalArgumentException retention = assertThrows(IllegalArgumentException.class,
                () -> resolve(Map.of(), Map.of("TEST_LENS_COMMAND_RETENTION", "")));
        assertTrue(retention.getMessage().contains("full and summary"), retention.getMessage());
    }

    private static CommandHistoryOptions resolve(Map<String, String> properties, Map<String, String> environment) {
        return CommandHistoryOptionsResolver.resolve(null, properties::get, environment::get);
    }
}
