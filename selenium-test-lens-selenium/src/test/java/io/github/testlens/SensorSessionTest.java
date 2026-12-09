package io.github.testlens;

import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SensorSessionTest {
    @Test
    void publicFacadeExportsSensorUsingItsConfiguredRedactionPolicy(@TempDir Path output) throws Exception {
        String secret = "sensor-test-private-value";
        TestLens lens = TestLens.attach(driver(new ArrayList<>()), TestLensOptions.builder()
                .outputRoot(output).overlayConfig(OverlayConfig.builder().enabled(false).build())
                .screenshotOnFailure(false)
                .redactionPolicy(io.github.testlens.core.redaction.RedactionPolicy.builder().secret(secret).build())
                .build());
        var session = lens.startSession("Contact page scenario");
        session.markSensor(SensorMetadata.builder("contact-chat", "Contact page chat")
                .category("CHAT").description(secret).environment("UAT").build());
        assertSame(session, lens.session().orElseThrow());
        assertEquals("[REDACTED]", session.sensor().orElseThrow().description());

        TestLensFinalizationResult result = lens.finishPassed();

        assertTrue(result.fullySuccessful(), result.diagnosticFailures().toString());
        assertEquals(TraceStatus.PASSED, result.session().metadata().status());
        for (Path report : List.of(result.jsonReport(), result.htmlReport())) {
            String text = Files.readString(report);
            assertTrue(text.contains("contact-chat"));
            assertTrue(text.contains("Contact page chat"));
            assertFalse(text.contains(secret));
        }
    }

    @Test
    void markAndReadDoNotCallTheDriverOrGenerateAutomationEvents() {
        List<String> calls = new ArrayList<>();
        JsOverlayDebug overlay = new JsOverlayDebug(driver(calls));
        var session = overlay.startSession("checkout");
        var events = session.events();
        List<String> before = List.copyOf(calls);

        session.markSensor(SensorMetadata.builder("checkout", "Checkout").build());

        assertEquals("checkout", session.sensor().orElseThrow().id());
        assertSame(session, overlay.session().orElseThrow());
        assertEquals(before, calls);
        assertEquals(events, session.events());
        assertEquals(TraceStatus.STARTED, session.metadata().status());
        assertTrue(session.artifacts().isEmpty());
    }

    @Test
    void failingStepKeepsOriginalExceptionAndSensorMetadataThroughFinalization() {
        JsOverlayDebug overlay = new JsOverlayDebug(driver(new ArrayList<>()));
        var session = overlay.startSession("checkout");
        session.markSensor(SensorMetadata.builder("checkout", "Checkout availability").build());
        IllegalArgumentException cause = new IllegalArgumentException("application cause");
        IllegalStateException original = new IllegalStateException("application failure", cause);

        IllegalStateException thrown = assertThrows(IllegalStateException.class,
                () -> overlay.step("checkout step", () -> { throw original; }));
        assertSame(original, thrown);
        assertSame(cause, thrown.getCause());
        session.finishFailed(thrown);

        assertEquals(TraceStatus.FAILED, session.metadata().status());
        assertEquals("checkout", session.sensor().orElseThrow().id());
        var terminal = session.events().stream().filter(event -> event.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow();
        assertEquals(original.getClass().getName(), terminal.failure().exceptionType());
        assertEquals(original.getMessage(), terminal.failure().message());
        assertTrue(overlay.exportTraceHtml().contains("Checkout availability"));
    }

    @Test
    void restartingTheFacadeSessionDoesNotLeakSensorIdentityOrTerminalStatus() {
        JsOverlayDebug overlay = new JsOverlayDebug(driver(new ArrayList<>()));
        var first = overlay.startSession("first");
        first.markSensor(SensorMetadata.builder("checkout", "Checkout").environment("staging").build());
        first.finishPassed();

        var next = overlay.startSession("next");

        assertNotEquals(first.id(), next.id());
        assertSame(next, overlay.session().orElseThrow());
        assertTrue(next.sensor().isEmpty());
        assertEquals("", next.metadata().environment());
        assertFalse(next.exportJson().contains("testlens.sensor."));
        assertEquals(TraceStatus.STARTED, next.metadata().status());
        assertEquals(TraceStatus.PASSED, first.metadata().status());
        assertEquals("checkout", first.sensor().orElseThrow().id());
        next.markSensor(SensorMetadata.builder("search", "Search").build());
        next.finishSkipped("unavailable");
        assertEquals(TraceStatus.SKIPPED, next.metadata().status());
        assertEquals("search", next.sensor().orElseThrow().id());
    }

    private static WebDriver driver(List<String> calls) {
        return (WebDriver) Proxy.newProxyInstance(SensorSessionTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    calls.add(method.getName());
                    if ("toString".equals(method.getName())) return "sensor-test-driver";
                    if (method.getReturnType() == boolean.class) return false;
                    if (method.getReturnType() == int.class) return 0;
                    return null;
                });
    }
}
