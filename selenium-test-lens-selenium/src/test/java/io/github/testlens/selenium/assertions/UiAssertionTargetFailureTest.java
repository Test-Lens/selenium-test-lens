package io.github.testlens.selenium.assertions;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.InMemoryLogSink;
import io.github.testlens.core.logging.TargetDescriptor;
import io.github.testlens.core.logging.UiTestLensLogger;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

class UiAssertionTargetFailureTest {
    @Test void failingLogSinkDoesNotInterruptNamedAssertionReportingOrOtherSinks() {
        var entries = new InMemoryLogSink();
        var logger = OverlayLogger.from(UiTestLensLogger.builder()
                .sink(entry -> { throw new IllegalStateException("fixture log sink unavailable"); })
                .sink(entries).build());
        var target = TargetDescriptor.label("Save status").withMetadata("labelProvenance", "EXPLICIT_USER");
        var reporter = new UiAssertionReporter(logger, false, target);
        assertDoesNotThrow(() -> {
            reporter.started("toBeVisible", "Save status (By.id: status)");
            reporter.retry("toBeVisible", "Save status (By.id: status)", 1, "visible", "hidden");
            reporter.passed(UiAssertionResult.passed("toBeVisible", "Save status (By.id: status)",
                    "visible", "visible", 2, Duration.ofMillis(1), "visible"));
        });
        assertEquals(3, entries.entries().size());
        String operationId = entries.entries().get(0).metadata().get("operationId");
        assertNotNull(operationId);
        entries.entries().forEach(entry -> {
            assertEquals("Save status", entry.target().label());
            assertEquals("EXPLICIT_USER", entry.target().metadata().get("labelProvenance"));
            assertEquals(operationId, entry.metadata().get("operationId"));
        });
    }
}
