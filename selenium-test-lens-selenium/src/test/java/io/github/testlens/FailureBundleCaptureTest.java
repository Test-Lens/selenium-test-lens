package io.github.testlens;

import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.RetryPolicyViolationException;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureMode;
import io.github.testlens.selenium.network.NetworkDiagnosticsOptions;
import io.github.testlens.selenium.network.NetworkEvent;
import io.github.testlens.selenium.network.NetworkResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.Capabilities;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.HasCapabilities;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.logging.LogEntries;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.Logs;
import org.openqa.selenium.remote.DesiredCapabilities;

import java.lang.reflect.Proxy;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.*;

class FailureBundleCaptureTest {
    @TempDir Path temp;

    @Test
    void failedFinalizationBuildsManifestReportsAndDeterministicSafeZip() throws Exception {
        DriverFixture fixture = driver("<html><body>secret</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        lens.startSession("bundle");

        RuntimeException original = new RuntimeException("expected \"failure\"");
        TestLensFinalizationResult result = lens.finishFailed(original);

        assertEquals(TraceStatus.FAILED, result.session().metadata().status());
        assertEquals(2, fixture.screenshots.get());
        assertEquals(List.of("screenshot", "hide", "screenshot", "restore"), fixture.captureOrder);
        assertTrue(Files.exists(result.failureScreenshot()));
        assertTrue(result.failureBundleManifest().isPresent());
        assertTrue(result.failureBundleArchive().isPresent());
        String manifest = Files.readString(result.failureBundleManifest().orElseThrow());
        assertTrue(manifest.contains("\"schemaVersion\""));
        assertTrue(manifest.contains("\"finalStatus\""));
        assertTrue(manifest.contains("\"FAILED\""));
        assertTrue(manifest.contains("diagnosticScreenshot"));
        assertTrue(manifest.contains("pageSource"));
        assertTrue(Files.readString(result.htmlReport()).contains("Failure bundle"));
        assertTrue(Files.readString(result.outputDirectory().resolve("failure-bundle/failure.json"))
                .contains("expected \\\"failure\\\""));
        try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
            List<String> entries = zip.stream().map(java.util.zip.ZipEntry::getName).toList();
            assertTrue(entries.contains("manifest.json"));
            assertTrue(entries.contains("trace.json"));
            assertTrue(entries.contains("report.html"));
            assertTrue(entries.contains("failure-diagnostic.png"), entries.toString());
            assertTrue(entries.contains("failure-clean.png"), entries.toString());
            assertTrue(entries.stream().noneMatch(name -> name.startsWith("/") || name.contains("..")
                    || name.equals("failure-bundle.zip")));
            assertEquals(entries.stream().sorted().toList(), entries);
        }
        assertEquals(original.getClass().getName(), result.session().events().stream()
                .filter(event -> event.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow().failure().exceptionType());
    }

    /** Regression: component details used to replace the component, status, path and archive attributes. */
    @Test
    void bundleEventsKeepComponentStatusPathAndArchiveNextToDetails() throws Exception {
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        lens.startSession("bundle attributes");

        TestLensFinalizationResult result = lens.finishFailed(new RuntimeException("boom"));

        List<io.github.testlens.core.trace.TraceEvent> bundle = result.session().events().stream()
                .filter(event -> event.type() == TraceEventType.FAILURE_BUNDLE).toList();
        assertFalse(bundle.isEmpty());
        for (io.github.testlens.core.trace.TraceEvent event : bundle) {
            String component = event.name().substring("Failure bundle: ".length());
            assertEquals(component, event.attributes().get("component"), event.toString());
            assertFalse(event.attributes().getOrDefault("componentStatus", "").isBlank(), event.toString());
            assertEquals("failure-bundle.zip", event.attributes().get("archive"));
        }
        io.github.testlens.core.trace.TraceEvent screenshot = bundle.stream()
                .filter(event -> "diagnosticScreenshot".equals(event.attributes().get("component"))).findFirst().orElseThrow();
        assertEquals("CAPTURED", screenshot.attributes().get("componentStatus"));
        assertEquals("failure-diagnostic.png", screenshot.attributes().get("path"));
        assertTrue(screenshot.attributes().containsKey("width"), "component details stay next to the fixed attributes");
        io.github.testlens.core.trace.TraceEvent configuration = result.session().events().stream()
                .filter(event -> "Effective observability configuration".equals(event.name())).findFirst().orElseThrow();
        assertEquals("chrome", configuration.attributes().get("runtime.browserName"));
        assertEquals("123", configuration.attributes().get("runtime.browserVersion"));
        assertEquals("JUnit 5", configuration.attributes().get("runtime.testRunner"));
        assertFalse(configuration.attributes().getOrDefault("runtime.seleniumVersion", "").isBlank());
        assertTrue(configuration.attributes().containsKey("observabilityMode"), "runtime keys do not replace configuration keys");
        assertFalse(configuration.attributes().toString().contains("super-secret-grid-token"), "only allowlisted capabilities");
        String html = Files.readString(result.htmlReport());
        assertTrue(html.contains("Chrome 123 · Selenium "), "the header shows the runtime line");
        assertFalse(html.contains("super-secret-grid-token"));
        assertTrue(html.contains("<h2 class=\"tl-h2\" id=\"tl-evidence-title\">Evidence</h2>"));
        assertTrue(html.contains("Screenshots (2)"));
        assertTrue(html.contains("href=\"failure-bundle/failure.json\">Failure details</a>"), html);
    }

    @Test
    void pageSourceFailureRemainsBestEffortAndDoesNotCreateFalseArtifact() throws Exception {
        DriverFixture fixture = driver("<html><body>unused</body></html>", List.of(),
                new WebDriverException("simulated remote browser page-source failure"));
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        lens.startSession("page-source-failure");

        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("primary test failure"));

        assertEquals(TraceStatus.FAILED, result.session().metadata().status());
        assertEquals("Bundle test", fixture.driver.getTitle());
        assertTrue(Files.isRegularFile(result.failureBundleDirectory().orElseThrow().resolve("context.json")));
        assertTrue(Files.isRegularFile(result.failureBundleDirectory().orElseThrow().resolve("failure-clean.png")));
        assertFalse(Files.exists(result.failureBundleDirectory().orElseThrow().resolve("page-source.html")));
        String manifest = Files.readString(result.failureBundleManifest().orElseThrow());
        assertTrue(manifest.matches("(?s).*\\\"pageSource\\\"\\s*:\\s*\\{\\s*\\\"status\\\"\\s*:\\s*\\\"FAILED\\\".*"),
                manifest);
        assertTrue(manifest.contains("Page source capture failed"), manifest);
        try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
            assertNotNull(zip.getEntry("manifest.json"));
            assertNotNull(zip.getEntry("failure-clean.png"));
            assertNull(zip.getEntry("page-source.html"));
        }
    }

    @Test
    void nullFailureStillCreatesBundleWithoutSyntheticException() throws Exception {
        DriverFixture fixture = driver("<html></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.defaults()));
        lens.startSession("null failure");
        TestLensFinalizationResult result = lens.finishFailed(null);
        String failure = Files.readString(result.outputDirectory().resolve("failure-bundle/failure.json"));
        assertTrue(failure.contains("\"present\""));
        assertTrue(failure.contains("false"));
        assertTrue(failure.contains("finishFailed(null)"));
        assertNull(result.session().events().stream()
                .filter(event -> event.type() == TraceEventType.SESSION_FINISHED)
                .findFirst().orElseThrow().failure());
    }

    @Test
    void passedSkippedWarnAndReportOnlyDoNotCreateBundle() {
        for (TraceStatus status : List.of(TraceStatus.PASSED, TraceStatus.SKIPPED)) {
            DriverFixture fixture = driver("", List.of());
            TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.defaults()));
            lens.startSession(status.name());
            TestLensFinalizationResult result = status == TraceStatus.PASSED
                    ? lens.finishPassed() : lens.finishSkipped("expected");
            assertTrue(result.failureBundleDirectory().isEmpty());
            assertEquals(0, fixture.screenshots.get());
        }
        for (RetryOutcomePolicy policy : List.of(RetryOutcomePolicy.REPORT_ONLY, RetryOutcomePolicy.WARN)) {
            DriverFixture fixture = driver("", List.of());
            TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(temp)
                    .retryOutcomePolicy(policy).build());
            lens.startSession(policy.name()).addEvent(io.github.testlens.core.trace.TraceEvent.builder(
                    TraceEventType.RETRY, TraceStatus.WARNING, "retry").build());
            assertTrue(lens.finishPassed().failureBundleDirectory().isEmpty());
        }
    }

    @Test
    void disabledBundleKeepsLegacyScreenshotWhileScreenshotFlagDisablesBothBundleImages() throws Exception {
        DriverFixture legacy = driver("", List.of());
        TestLens disabled = TestLens.attach(legacy.driver, options(FailureBundleOptions.builder().enabled(false).build()));
        disabled.startSession("disabled");
        TestLensFinalizationResult legacyResult = disabled.finishFailed(new AssertionError("failure"));
        assertEquals(1, legacy.screenshots.get());
        assertNotNull(legacyResult.failureScreenshot());
        assertTrue(legacyResult.failureBundleDirectory().isEmpty());

        DriverFixture noScreens = driver("", List.of());
        TestLens lens = TestLens.attach(noScreens.driver, TestLensOptions.builder().outputRoot(temp)
                .screenshotOnFailure(false).failureBundleOptions(FailureBundleOptions.defaults()).build());
        lens.startSession("no screens");
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));
        assertEquals(0, noScreens.screenshots.get());
        String manifest = Files.readString(result.failureBundleManifest().orElseThrow());
        assertTrue(manifest.contains("Disabled by screenshotOnFailure=false"));
        assertNull(result.failureScreenshot());
    }

    @Test
    void limitsAreReportedAndCapabilitiesUseAnAllowlist() throws Exception {
        List<LogEntry> logs = List.of(
                new LogEntry(Level.INFO, 1, "one"), new LogEntry(Level.WARNING, 2, "two"));
        DriverFixture fixture = driver("0123456789", logs);
        FailureBundleOptions bundle = FailureBundleOptions.builder().pageSource(true).browserConsole(true)
                .maxTextArtifactBytes(1_024).maxConsoleEntries(1).build();
        TestLens lens = TestLens.attach(fixture.driver, options(bundle));
        lens.startSession("limits");
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));
        String manifest = Files.readString(result.failureBundleManifest().orElseThrow());
        assertTrue(manifest.contains("\"browserConsole\""));
        assertTrue(manifest.contains("\"TRUNCATED\""));
        String runtime = Files.readString(result.outputDirectory().resolve("failure-bundle/runtime.json"));
        assertTrue(runtime.contains("chrome"));
        assertFalse(runtime.contains("super-secret-grid-token"));
    }

    @Test
    void policyFailureProducesBundleBeforePropagatingViolation() {
        DriverFixture fixture = driver("", List.of());
        TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(temp)
                .retryOutcomePolicy(RetryOutcomePolicy.FAIL_ON_ANY_RETRY).build());
        var session = lens.startSession("policy bundle");
        session.addEvent(io.github.testlens.core.trace.TraceEvent.builder(
                TraceEventType.RETRY, TraceStatus.WARNING, "retry").build());

        RetryPolicyViolationException violation = assertThrows(RetryPolicyViolationException.class, lens::finishPassed);
        Path directory = temp.resolve("policy-bundle").resolve(session.id());
        assertTrue(Files.exists(directory.resolve("failure-bundle.zip")));
        assertTrue(Files.exists(directory.resolve("trace.json")));
        assertTrue(Files.exists(directory.resolve("report.html")));
        assertEquals(2, fixture.screenshots.get());
        assertEquals(TraceStatus.FAILED, session.metadata().status());
        assertTrue(violation.getSuppressed().length >= 0);
    }

    @Test
    void centralPolicyRedactsFailurePageSourceConsoleTraceReportsAndZip() throws Exception {
        String secret = "bundle-canary-81d0";
        DriverFixture fixture = driver("<html><body>token=" + secret + "</body></html>",
                List.of(new LogEntry(Level.WARNING, 1, "Authorization: Bearer " + secret)));
        TestLensOptions configured = TestLensOptions.builder().outputRoot(temp)
                .redactionPolicy(RedactionPolicy.builder().sensitiveKey("tenant-session").secret(secret).build())
                .failureBundleOptions(FailureBundleOptions.complete()).build();
        TestLens lens = TestLens.attach(fixture.driver, configured);
        var session = lens.startSession("session " + secret);
        session.addEvent(io.github.testlens.core.trace.TraceEvent.info("step " + secret,
                "tenant-session=" + secret));
        lens.network().start(NetworkDiagnosticsOptions.defaults()).addManualEvent(
                NetworkEvent.response(NetworkResponse.of("request", "https://user:pass@example.test/api"
                        + "?tenant-session=" + secret + "&safe=visible#fragment-" + secret, 503)));

        AssertionError original = new AssertionError("failure " + secret);
        TestLensFinalizationResult result = lens.finishFailed(original);

        List<Path> textFiles;
        try (var files = Files.walk(result.outputDirectory())) {
            textFiles = files.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().endsWith(".png") && !path.toString().endsWith(".zip"))
                    .toList();
        }
        for (Path file : textFiles) {
            String content = Files.readString(file);
            assertFalse(content.contains(secret), file.toString());
            assertFalse(content.contains("user:pass"), file.toString());
            assertFalse(content.contains("fragment-" + secret), file.toString());
        }
        try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
            for (var entry : zip.stream().filter(item -> !item.getName().endsWith(".png")).toList()) {
                String content = new String(zip.getInputStream(entry).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                assertFalse(content.contains(secret), entry.getName());
                assertFalse(content.contains("user:pass"), entry.getName());
            }
        }
        assertTrue(Files.readString(result.jsonReport()).contains("[REDACTED]"));
        String configuration = Files.readString(result.outputDirectory().resolve("failure-bundle/configuration.json"));
        assertTrue(configuration.contains("additionalSensitiveKeys"));
        assertTrue(configuration.contains("literalSecrets"));
    }

    @Test
    void structuredJsonCanariesDoNotEscapeFailureBundleBoundaries() throws Exception {
        String apostropheCanary = "o'BUNDLE_JSON_CANARY";
        String escapedQuoteCanary = "before\\\"BUNDLE_QUOTE_CANARY";
        String pageSource = "<html><script type=\"application/json\">{\"password\":\""
                + apostropheCanary + "\"}</script></html>";
        DriverFixture fixture = driver(pageSource,
                List.of(new LogEntry(Level.WARNING, 1,
                        "{\"access_token\":\"" + escapedQuoteCanary + "\"}")));
        TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(temp)
                .failureBundleOptions(FailureBundleOptions.complete()).build());
        var session = lens.startSession("structured JSON redaction");
        session.addEvent(io.github.testlens.core.trace.TraceEvent.info("json",
                "{\"password\":\"" + apostropheCanary + "\"}"));
        AssertionError original = new AssertionError(
                "{\"access_token\":\"" + escapedQuoteCanary + "\"}");

        TestLensFinalizationResult result = lens.finishFailed(original);

        assertEquals("{\"access_token\":\"" + escapedQuoteCanary + "\"}", original.getMessage());
        assertEquals(TraceStatus.FAILED, result.session().metadata().status());
        assertEquals(0, result.retrySummary().totalRetries());
        for (String name : List.of("failure.json", "diagnostics.json", "browser-console.json", "page-source.html")) {
            assertTrue(Files.exists(result.outputDirectory().resolve("failure-bundle").resolve(name)), name);
        }
        try (var files = Files.walk(result.outputDirectory())) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().endsWith(".png") && !path.toString().endsWith(".zip"))
                    .toList()) {
                assertNoJsonCanary(Files.readString(file), file.toString());
            }
        }
        try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
            for (var entry : zip.stream().filter(item -> !item.getName().endsWith(".png")).toList()) {
                String content = new String(zip.getInputStream(entry).readAllBytes(),
                        java.nio.charset.StandardCharsets.UTF_8);
                assertNoJsonCanary(content, entry.getName());
            }
        }
        assertTrue(Files.readString(result.jsonReport()).contains("[REDACTED]"));
    }

    private static void assertNoJsonCanary(String content, String source) {
        assertFalse(content.contains("BUNDLE_JSON_CANARY"), source);
        assertFalse(content.contains("BUNDLE_QUOTE_CANARY"), source);
        assertFalse(content.contains("o'BUNDLE"), source);
    }

    @Test
    void fullPageFailureScreenshotsUseSharedPipelineAndFinalizationDoesNotRepeatStitching() throws Exception {
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.builder()
                .screenshotCaptureMode(ScreenshotCaptureMode.FULL_PAGE).build()));
        lens.startSession("full-page-bundle");

        TestLensFinalizationResult first = lens.finishFailed(new AssertionError("failure"));
        TestLensFinalizationResult second = lens.finishPassed();

        assertSame(first, second);
        String manifest = Files.readString(first.failureBundleManifest().orElseThrow());
        assertEquals(4, fixture.screenshots.get(), manifest);
        assertEquals(6, ImageIO.read(first.failureScreenshot().toFile()).getHeight());
        Path clean = first.failureBundleDirectory().orElseThrow().resolve("failure-clean.png");
        assertEquals(6, ImageIO.read(clean.toFile()).getHeight());
        assertTrue(manifest.contains("FULL_PAGE"));
        assertTrue(manifest.contains("tileCount"));
        assertTrue(manifest.contains("durationMs"));
    }

    private TestLensOptions options(FailureBundleOptions bundle) {
        return TestLensOptions.builder().outputRoot(temp).failureBundleOptions(bundle).build();
    }

    private DriverFixture driver(String pageSource, List<LogEntry> logs) {
        return driver(pageSource, logs, null);
    }

    private DriverFixture driver(String pageSource, List<LogEntry> logs, RuntimeException pageSourceFailure) {
        try {
            Path screenshot = temp.resolve("source-" + System.nanoTime() + ".png");
            ImageIO.write(new BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB), "png", screenshot.toFile());
            AtomicInteger screenshotCalls = new AtomicInteger();
            AtomicInteger scrollY = new AtomicInteger();
            List<String> order = new ArrayList<>();
            DesiredCapabilities capabilities = new DesiredCapabilities();
            capabilities.setBrowserName("chrome");
            capabilities.setCapability("browserVersion", "123");
            capabilities.setCapability("secretToken", "super-secret-grid-token");
            Logs logManager = (Logs) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{Logs.class},
                    (proxy, method, args) -> method.getName().equals("get") ? new LogEntries(logs) : Set.of(LogTypeName.BROWSER));
            WebDriver.Window window = (WebDriver.Window) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebDriver.Window.class}, (proxy, method, args) ->
                            method.getName().equals("getSize") ? new Dimension(1200, 800) : null);
            WebDriver.Options manage = (WebDriver.Options) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebDriver.Options.class}, (proxy, method, args) -> switch (method.getName()) {
                        case "window" -> window;
                        case "logs" -> logManager;
                        default -> defaultValue(method.getReturnType());
                    });
            WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{WebDriver.class, JavascriptExecutor.class, TakesScreenshot.class, HasCapabilities.class},
                    (proxy, method, args) -> switch (method.getName()) {
                        case "findElements" -> List.of();
                        case "getScreenshotAs" -> {
                            screenshotCalls.incrementAndGet(); order.add("screenshot");
                            @SuppressWarnings("unchecked") OutputType<Object> output = (OutputType<Object>) args[0];
                            yield output.convertFromPngBytes(Files.readAllBytes(screenshot));
                        }
                        case "executeScript" -> {
                            String script = String.valueOf(args[0]);
                            if (script.contains("cloneNode(false)")) yield false;
                            if (script.contains("state.snapshot && state.snapshot.isConnected")) yield true;
                            if (script.contains("window[key] =")) yield Map.of(
                                    "documentWidth", 4, "documentHeight", 6,
                                    "viewportWidth", 4, "viewportHeight", 3,
                                    "scrollX", 0, "scrollY", scrollY.get(),
                                    "devicePixelRatio", 1.0, "topLevel", true,
                                    "contextToken", "test-context");
                            if (script.contains("querySelectorAll('*')")) yield null;
                            if (script.contains("state.hidden.length")) { scrollY.set(0); yield true; }
                            if (script.contains("style.visibility='hidden'")) { order.add("hide"); yield Map.of("present", true, "visibility", ""); }
                            if (script.contains("t&&t.present")) { order.add("restore"); yield null; }
                            if (script.contains("window.innerWidth")) yield Map.of("width", 1000, "height", 700);
                            yield null;
                        }
                        case "executeAsyncScript" -> {
                            String script = String.valueOf(args[0]);
                            Object[] scriptArguments = (Object[]) args[1];
                            String contextToken = String.valueOf(scriptArguments[0]);
                            if (script.contains("data-test-lens-screenshot-guard")) {
                                yield Map.of("documentWidth", 4, "documentHeight", 6,
                                        "viewportWidth", 4, "viewportHeight", 3,
                                        "scrollX", 0, "scrollY", scrollY.get(),
                                        "devicePixelRatio", 1.0, "topLevel", true,
                                        "contextToken", contextToken);
                            }
                            if (script.contains("window.scrollTo(x, y)")) {
                                scrollY.set(Math.min(((Number) scriptArguments[2]).intValue(), 3));
                            }
                            yield Map.of("documentWidth", 4, "documentHeight", 6,
                                    "viewportWidth", 4, "viewportHeight", 3,
                                    "scrollX", 0, "scrollY", scrollY.get(),
                                    "devicePixelRatio", 1.0, "topLevel", true,
                                    "contextToken", contextToken);
                        }
                        case "getCurrentUrl" -> "http://127.0.0.1/test";
                        case "getTitle" -> "Bundle test";
                        case "getWindowHandle" -> "window-1";
                        case "getWindowHandles" -> Set.of("window-1");
                        case "getPageSource" -> {
                            if (pageSourceFailure != null) throw pageSourceFailure;
                            yield pageSource;
                        }
                        case "manage" -> manage;
                        case "getCapabilities" -> capabilities;
                        case "toString" -> "failure-bundle-driver";
                        default -> defaultValue(method.getReturnType());
                    });
            return new DriverFixture(driver, screenshotCalls, order);
        } catch (Exception failure) {
            throw new RuntimeException(failure);
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) return false;
        if (type == int.class || type == long.class || type == short.class || type == byte.class) return 0;
        if (type == double.class || type == float.class) return 0.0;
        return null;
    }

    private record DriverFixture(WebDriver driver, AtomicInteger screenshots, List<String> captureOrder) {}
    private static final class LogTypeName { private static final String BROWSER = "browser"; }
}
