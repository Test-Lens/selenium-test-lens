package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.SensorDiagnostics;
import io.github.testlens.core.trace.SensorMetadata;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class SensorDiagnosticsHtmlIntegrationTest {
    @TempDir Path output;

    @Test void passedFacadeReportUsesClosedSnapshotOfRealStepsAndExplicitlyNamedAssertions() throws Exception {
        Fixture fixture = new Fixture();
        TestLens lens = TestLens.attach(fixture.driver, options("passed"));
        var session = lens.startSession("sensor flow");
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());
        lens.step("Check saved status", () -> lens.locator(By.id("status"), "Save status")
                .expect(UiAssertionOptions.builder().timeout(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(1)).build())
                .toHaveText("Saved"));

        var result = lens.finishPassed();

        assertTrue(result.fullySuccessful(), result.diagnosticFailures().toString());
        var snapshot = session.sensorDiagnostics().orElseThrow();
        assertEquals(TraceStatus.PASSED, snapshot.sessionStatus());
        assertEquals(SensorDiagnostics.TraceAvailability.NO_RECORDED_LOSS, snapshot.traceAvailability());
        assertEquals(2, snapshot.evidence(SensorDiagnostics.Kind.STEPS).recordedEvents());
        assertEquals(2, snapshot.evidence(SensorDiagnostics.Kind.ASSERTIONS).recordedEvents());
        assertEquals(2, snapshot.evidence(SensorDiagnostics.Kind.ASSERTIONS).namedEvents());
        assertTrue(fixture.textReads.get() > 0, "assertion must read the external element boundary");
        assertReportMatches(result, snapshot);
    }

    @Test void failedFacadeReportPreservesPrimaryExceptionAndRedactsLoggedSecret() throws Exception {
        String secret = "private-logged-secret-canary";
        TestLens lens = TestLens.attach(new Fixture().driver, TestLensOptions.builder()
                .outputRoot(output.resolve("failed")).overlayConfig(OverlayConfig.builder().enabled(false).build())
                .screenshotOnFailure(false).failureBundleOptions(FailureBundleOptions.builder().enabled(false).build())
                .redactionPolicy(RedactionPolicy.builder().secret(secret).build()).build());
        var session = lens.startSession("failed sensor");
        session.markSensor(SensorMetadata.builder("sensor", "Sensor").description(secret).build());
        IllegalArgumentException cause = new IllegalArgumentException("primary cause");
        IllegalStateException original = new IllegalStateException(secret, cause);
        assertSame(original, assertThrows(IllegalStateException.class,
                () -> lens.step("Check " + secret, () -> { throw original; })));

        var result = lens.finishFailed(original);

        assertTrue(result.fullySuccessful(), result.diagnosticFailures().toString());
        assertSame(cause, original.getCause());
        var snapshot = session.sensorDiagnostics().orElseThrow();
        assertEquals(TraceStatus.FAILED, snapshot.sessionStatus());
        assertEquals(1, snapshot.evidence(SensorDiagnostics.Kind.STEPS).recordedStatuses().get(TraceStatus.FAILED));
        assertReportMatches(result, snapshot);
        for (Path report : List.of(result.htmlReport(), result.jsonReport())) assertFalse(Files.readString(report).contains(secret));
        var terminal = session.events().stream().filter(event -> event.type() == TraceEventType.SESSION_FINISHED).findFirst().orElseThrow();
        assertEquals(original.getClass().getName(), terminal.failure().exceptionType());
        assertFalse(terminal.failure().message().contains(secret));
    }

    @Test void htmlExportDiagnosticFailureLeavesRequestedPassedAndFailedOutcomesIntact() {
        for (boolean failed : List.of(false, true)) {
            IllegalStateException diagnostic = new IllegalStateException("HTML export diagnostic");
            TestLens lens = new TestLens(new Fixture().driver, options("diagnostic-" + failed), stage -> {
                if (stage == TestLens.FinalizationStage.HTML_EXPORT) throw diagnostic;
            });
            var session = lens.startSession("sensor diagnostic failure");
            session.markSensor(SensorMetadata.builder("sensor", "Sensor").build());
            IllegalArgumentException cause = new IllegalArgumentException("original cause");
            IllegalStateException original = new IllegalStateException("original test failure", cause);

            var result = failed ? lens.finishFailed(original) : lens.finishPassed();

            assertEquals(failed ? TraceStatus.FAILED : TraceStatus.PASSED, session.metadata().status());
            assertEquals(1, result.diagnosticFailures().size());
            assertEquals(diagnostic.getMessage(), result.diagnosticFailures().get(0).getMessage());
            assertTrue(result.diagnosticFailures().get(0).toString().contains(diagnostic.getClass().getName()));
            assertSame(cause, original.getCause());
            assertTrue(Files.exists(result.jsonReport()));
            assertTrue(result.htmlReport() == null || !Files.exists(result.htmlReport()));
            var terminal = session.events().stream().filter(event -> event.type() == TraceEventType.SESSION_FINISHED).findFirst().orElseThrow();
            if (failed) {
                assertEquals(original.getClass().getName(), terminal.failure().exceptionType());
                assertEquals(original.getMessage(), terminal.failure().message());
            } else assertNull(terminal.failure());
        }
    }

    private TestLensOptions options(String directory) {
        return TestLensOptions.builder().outputRoot(output.resolve(directory))
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false).failureBundleOptions(FailureBundleOptions.builder().enabled(false).build()).build();
    }

    private static void assertReportMatches(TestLensFinalizationResult result, SensorDiagnostics snapshot) throws Exception {
        String html = Files.readString(result.htmlReport());
        int start = html.indexOf("<section id=\"sensor-diagnostics\"");
        assertTrue(start >= 0);
        String section = html.substring(start, html.indexOf("</section>", start));
        assertTrue(section.contains("data-session-status=\"" + snapshot.sessionStatus() + "\""));
        assertTrue(section.contains("data-trace-availability=\"" + snapshot.traceAvailability() + "\""));
        for (SensorDiagnostics.Kind kind : SensorDiagnostics.Kind.values()) {
            var match = Pattern.compile("<tr[^>]*data-sensor-kind=\"" + kind + "\"[^>]*>(.*?)</tr>", Pattern.DOTALL).matcher(section);
            assertTrue(match.find(), "missing " + kind);
            assertTrue(Pattern.compile("<td[^>]*>\\s*" + snapshot.evidence(kind).recordedEvents() + "\\s*</td>").matcher(match.group(1)).find());
        }
    }

    private static final class Fixture {
        final AtomicInteger textReads = new AtomicInteger();
        final WebElement element = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{WebElement.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getText" -> { textReads.incrementAndGet(); yield "Saved"; }
                    case "isDisplayed", "isEnabled" -> true;
                    case "toString" -> "sensor-html-element";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
        final WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "findElement" -> element;
                    case "findElements" -> List.of(element);
                    case "toString" -> "sensor-html-driver";
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    default -> defaultValue(method.getReturnType());
                });
        private static Object defaultValue(Class<?> type) {
            if (type == boolean.class) return false;
            if (type == int.class) return 0;
            if (type == long.class) return 0L;
            if (type == double.class) return 0D;
            return null;
        }
    }
}
