package io.github.testlens;

import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.RetryPolicyViolationException;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureMode;
import io.github.testlens.selenium.network.InMemoryBiDiEndpoint;
import io.github.testlens.selenium.network.NetworkAssertionError;
import io.github.testlens.selenium.network.NetworkCaptureAvailability;
import io.github.testlens.selenium.network.NetworkCaptureMode;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.network.NetworkDiagnosticsException;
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
    /** When set, the fake browser fails every screenshot command. */
    private RuntimeException screenshotFailure;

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

    /** An announced mask that fails withholds both images, also from the finalizer, and the report names the cause. */
    @Test
    void failedMaskForTheFailureScreenshotsIsExplainedAndNeverFallsBackToAnUnmaskedImage() throws Exception {
        for (ObservabilityMode mode : ObservabilityMode.values()) {
            for (boolean bundle : new boolean[]{true, false}) {
                DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
                TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().observabilityMode(mode)
                        .outputRoot(temp.resolve(mode + "-" + bundle))
                        .visualRedaction(io.github.testlens.selenium.evidence.VisualRedactionOptions.disabled())
                        .failureBundleOptions(FailureBundleOptions.builder().enabled(bundle).build()).build());
                lens.startSession("failed mask");

                lens.captureFailureEvidence(driver -> { throw new IllegalStateException("jan@example.test"); });
                TestLensFinalizationResult result = lens.finishFailed(new AssertionError("primary"));

                assertEquals(0, fixture.screenshots.get(), "no image is taken without the requested masks");
                assertTrue(result.failureScreenshot() == null || Files.notExists(result.failureScreenshot()));
                List<io.github.testlens.core.trace.TraceArtifact> shots = result.session().artifacts().stream()
                        .filter(artifact -> artifact.type() == io.github.testlens.core.trace.TraceArtifactType.SCREENSHOT).toList();
                assertEquals(bundle ? 2 : 1, shots.size());
                for (var shot : shots) {
                    assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.REDACTION_FAILED, shot.status());
                    assertTrue(shot.statusReason().contains("mask provider #1: threw IllegalStateException"), shot.statusReason());
                }
                assertTrue(Files.readString(result.htmlReport()).contains("mask provider #1: threw IllegalStateException"));
                try (var files = Files.walk(result.outputDirectory())) {
                    for (Path file : files.filter(Files::isRegularFile).toList()) {
                        assertFalse(file.toString().endsWith(".png"), file.toString());
                        assertFalse(new String(Files.readAllBytes(file), java.nio.charset.StandardCharsets.UTF_8)
                                .contains("jan@example.test"), file.toString());
                    }
                }
            }
        }
    }

    @Test
    void missingProviderCountsAsAFailedMaskAndMasksDoNotLeakIntoTheNextSession() {
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        lens.startSession("null provider");
        lens.captureFailureEvidence(null);
        assertNull(lens.finishFailed(new AssertionError("primary")).failureScreenshot());
        assertEquals(0, fixture.screenshots.get());

        lens.startSession("next");
        assertNotNull(lens.finishFailed(new AssertionError("primary")).failureScreenshot());
        assertEquals(2, fixture.screenshots.get());
    }

    @Test
    void lensWideMaskProviderIsAskedForBothFailureImagesAndExplicitScreenshots() {
        AtomicInteger asked = new AtomicInteger();
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(temp)
                .observabilityMode(ObservabilityMode.FAST)
                .maskProvider(driver -> { asked.incrementAndGet(); return List.of(); }).build());
        lens.startSession("lens-wide");
        assertTrue(lens.captureScreenshot("explicit", io.github.testlens.selenium.evidence.ScreenshotCaptureOptions.builder()
                .outputDirectory(temp.resolve("explicit")).build()).isCaptured());
        assertEquals(1, asked.get());
        assertNotNull(lens.finishFailed(new AssertionError("primary")).failureScreenshot());
        assertEquals(3, asked.get());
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

    @Test
    void reportLinksResolveInPlaceAfterMovingAndInTheBundleUnzippedElsewhere() throws Exception {
        Path root = temp.resolve("out put").resolve("zażółć #1 (a&b)");
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(root)
                .failureBundleOptions(FailureBundleOptions.complete()).build());
        lens.startSession("login after sms pass reset");
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));

        Path report = result.htmlReport();
        String html = Files.readString(report);
        assertEquals(List.of(), ReportLinks.problems(report), "every local link of the report exists");
        assertTrue(ReportLinks.local(html).stream().anyMatch(link -> link.endsWith(".png")), "the failure screenshot is linked");
        assertTrue(ReportLinks.local(html).contains("failure-bundle.zip"), "the archive exists, so it is linked");
        assertNoMachinePath(html, root);
        assertTrue(Files.isRegularFile(report.resolveSibling("report.manifest.json")));
        Path bundleDirectory = result.outputDirectory().resolve("failure-bundle");
        assertTrue(Files.isRegularFile(bundleDirectory.resolve("manifest.json")));
        for (String archiveOnly : List.of("report.html", "report.manifest.json")) {
            assertFalse(Files.exists(bundleDirectory.resolve(archiveOnly)),
                    archiveOnly + " has links that only work inside the archive");
        }
        String manifest = Files.readString(report.resolveSibling("report.manifest.json"));
        assertTrue(manifest.contains("\"CAPTURED\""), manifest);
        assertNoMachinePath(manifest, root);

        // The session directory is copied somewhere else, as a CI artifact download does.
        Path moved = temp.resolve("downloaded").resolve("build 42");
        Files.createDirectories(moved.getParent());
        Files.move(result.outputDirectory(), moved);
        assertEquals(List.of(), ReportLinks.problems(moved.resolve("report.html")), "links survive moving the directory");

        // The Failure Bundle is unzipped on another machine.
        Path unzipped = temp.resolve("unzipped bundle");
        unzip(moved.resolve("failure-bundle.zip"), unzipped);
        Path bundled = unzipped.resolve("report.html");
        String bundledHtml = Files.readString(bundled);
        assertEquals(List.of(), ReportLinks.problems(bundled), "every link of the bundled report points into the bundle");
        Set<String> images = ReportLinks.local(bundledHtml).stream().filter(link -> link.endsWith(".png"))
                .collect(java.util.stream.Collectors.toSet());
        assertTrue(images.contains("failure-diagnostic.png"), images.toString());
        assertTrue(images.contains("failure-clean.png"), images.toString());
        assertFalse(ReportLinks.local(bundledHtml).contains("failure-bundle.zip"), "the bundle does not link an archive it does not contain");
        // The recorded event attributes still name the original relative path as text; no link may rely on it.
        assertTrue(ReportLinks.local(bundledHtml).stream().noneMatch(link -> link.contains("failure-bundle/")),
                "no link assumes the layout of the original directory");
        assertNoMachinePath(bundledHtml, root);
        assertTrue(Files.isRegularFile(unzipped.resolve("report.manifest.json")));
        // 0.7.0 consumers read these entries from the archive root.
        for (String entry : List.of("manifest.json", "trace.json", "report.html", "failure-diagnostic.png", "failure-clean.png")) {
            assertTrue(Files.isRegularFile(unzipped.resolve(entry)), entry);
        }
    }

    @Test
    void failureScreenshotIsShownInTheFailedSectionWithItsTestAndAttempt() throws Exception {
        DriverFixture fixture = driver("<html></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        io.github.testlens.core.trace.UiTestLensSession session = lens.startSession("LoginTest.loginAfterSmsPassReset");
        session.describeAttempt("LoginTest#loginAfterSmsPassReset", 2);
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));

        String html = Files.readString(result.htmlReport());
        int why = html.indexOf("id=\"tl-why-shot\"");
        assertTrue(why > 0, "the screenshot sits next to the failure explanation");
        String panel = html.substring(why, html.indexOf("</section>", why));
        assertTrue(panel.contains("<img src=\"failure-diagnostic.png\""), panel);
        assertTrue(panel.contains("data-zoom"), "the image can be enlarged");
        assertTrue(panel.contains("href=\"failure-diagnostic.png\""), "and opened in full size");
        assertTrue(panel.contains("attempt 2"), "the owner names the attempt: " + panel);
        List<io.github.testlens.core.trace.TraceArtifact> shots = result.session().artifacts().stream()
                .filter(artifact -> artifact.type() == io.github.testlens.core.trace.TraceArtifactType.SCREENSHOT).toList();
        assertEquals(List.of("failure-diagnostic", "failure-clean"), shots.stream().map(io.github.testlens.core.trace.TraceArtifact::purpose).toList());
        assertEquals(2, shots.stream().map(io.github.testlens.core.trace.TraceArtifact::id).distinct().count());
        assertTrue(shots.stream().allMatch(artifact -> artifact.sizeBytes() > 0));
    }

    @Test
    void disabledFailureScreenshotsAreReportedAsSkippedAndNeverCaptured() throws Exception {
        for (boolean bundle : List.of(true, false)) {
            DriverFixture fixture = driver("", List.of());
            TestLens lens = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(temp.resolve("skip-" + bundle))
                    .screenshotOnFailure(false)
                    .failureBundleOptions(bundle ? FailureBundleOptions.defaults() : FailureBundleOptions.builder().enabled(false).build())
                    .build());
            lens.startSession("no screenshots");
            TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));

            assertEquals(0, fixture.screenshots.get(), "a disabled capture is not worked around");
            assertNull(result.failureScreenshot());
            List<io.github.testlens.core.trace.TraceArtifact> shots = result.session().artifacts().stream()
                    .filter(artifact -> artifact.type() == io.github.testlens.core.trace.TraceArtifactType.SCREENSHOT).toList();
            assertFalse(shots.isEmpty(), "the report explains why there is no screenshot (bundle=" + bundle + ")");
            assertTrue(shots.stream().allMatch(artifact -> artifact.status()
                    == io.github.testlens.core.trace.TraceArtifactStatus.SKIPPED_BY_CONFIGURATION), shots.toString());
            String html = Files.readString(result.htmlReport());
            assertTrue(html.contains("data-artifact-status=\"SKIPPED_BY_CONFIGURATION\""));
            assertEquals(List.of(), ReportLinks.problems(result.htmlReport()));
            assertTrue(ReportLinks.local(html).stream().noneMatch(link -> link.endsWith(".png")), ReportLinks.local(html).toString());
        }
    }

    @Test
    void archiveHoldsOnlyTheAssetsTheReportPublishedNeverOtherFilesOfTheDirectory() throws Exception {
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        var session = lens.startSession("published only");
        Path external = temp.resolve("elsewhere").resolve("step.png");
        Files.createDirectories(external.getParent());
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", external.toFile());
        var attached = session.attachScreenshot("Step", external);
        // A file somebody else left in the assets directory: not captured, not redacted, not part of this report.
        Path sessionDirectory = temp.resolve("published-only").resolve(session.id());
        Path stray = sessionDirectory.resolve("assets").resolve("diagnostics").resolve("unrelated-dump.txt");
        Files.createDirectories(stray.getParent());
        Files.writeString(stray, "not part of the report");

        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));

        assertEquals(sessionDirectory, result.outputDirectory());
        String packaged = "assets/screenshots/screenshot-" + attached.id().replace("-", "").substring(0, 16) + ".png";
        try (ZipFile zip = new ZipFile(result.failureBundleArchive().orElseThrow().toFile())) {
            List<String> entries = zip.stream().map(java.util.zip.ZipEntry::getName).toList();
            assertTrue(entries.contains(packaged), packaged + " in " + entries);
            assertTrue(entries.stream().noneMatch(entry -> entry.contains("unrelated-dump")), entries.toString());
        }
        Path unzipped = temp.resolve("unzipped-published-only");
        unzip(result.failureBundleArchive().orElseThrow(), unzipped);
        assertEquals(List.of(), ReportLinks.problems(unzipped.resolve("report.html")));
    }

    @Test
    void failedFailureScreenshotIsReportedWithItsStatusInsteadOfABrokenLink() throws Exception {
        screenshotFailure = new WebDriverException("browser window was closed");
        DriverFixture fixture = driver("<html></html>", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.complete()));
        lens.startSession("capture fails");
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("original failure"));

        assertEquals("original failure", result.session().events().stream()
                .filter(event -> event.type() == TraceEventType.SESSION_FINISHED).findFirst().orElseThrow().failure().message(),
                "a failed screenshot does not replace the test failure");
        List<io.github.testlens.core.trace.TraceArtifact> shots = result.session().artifacts().stream()
                .filter(artifact -> artifact.type() == io.github.testlens.core.trace.TraceArtifactType.SCREENSHOT).toList();
        assertFalse(shots.isEmpty());
        assertTrue(shots.stream().allMatch(artifact -> artifact.status()
                == io.github.testlens.core.trace.TraceArtifactStatus.CAPTURE_FAILED), shots.toString());
        String html = Files.readString(result.htmlReport());
        assertTrue(html.contains("data-artifact-status=\"CAPTURE_FAILED\""));
        assertEquals(List.of(), ReportLinks.problems(result.htmlReport()));
        assertTrue(ReportLinks.local(html).stream().noneMatch(link -> link.endsWith(".png")), "no image is linked");
        if (result.failureBundleArchive().isPresent()) {
            Path unzipped = temp.resolve("unzipped-failed-capture");
            unzip(result.failureBundleArchive().orElseThrow(), unzipped);
            assertEquals(List.of(), ReportLinks.problems(unzipped.resolve("report.html")));
            assertFalse(Files.exists(unzipped.resolve("failure-diagnostic.png")));
        }
    }

    private static void assertNoMachinePath(String text, Path root) {
        String absolute = root.toAbsolutePath().toString();
        for (String form : List.of(absolute, absolute.replace('\\', '/'), absolute.replace("\\", "\\\\"),
                root.toAbsolutePath().toUri().toString(), root.toAbsolutePath().toUri().getRawPath())) {
            assertFalse(text.contains(form), "machine path in the output: " + form);
        }
        assertFalse(text.contains("file:///"), "file URL in the output");
    }

    private static void unzip(Path archive, Path target) throws Exception {
        Files.createDirectories(target);
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            for (java.util.zip.ZipEntry entry : java.util.Collections.list(zip.entries())) {
                Path out = target.resolve(entry.getName()).normalize();
                assertTrue(out.startsWith(target), "zip entry escapes the target: " + entry.getName());
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                    continue;
                }
                Files.createDirectories(out.getParent());
                try (java.io.InputStream in = zip.getInputStream(entry)) {
                    Files.copy(in, out);
                }
            }
        }
    }

    @Test
    void optionalNetworkCaptureThatCannotStartLeavesTheRestOfLensWorkingAndIsStatedInTheReport() throws Exception {
        String secret = "hub-access-key-91c2";
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint().unanswered("network.responseStarted");
        TestLens lens = TestLens.attach(endpoint.driver(driver("<html></html>", List.of()).driver),
                TestLensOptions.builder().outputRoot(temp)
                        .redactionPolicy(RedactionPolicy.builder().secret(secret).build())
                        .failureBundleOptions(FailureBundleOptions.complete()).build());
        lens.startSession("checkout " + secret);

        NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                .captureMode(NetworkCaptureMode.BIDI).build());
        AtomicInteger business = new AtomicInteger();
        lens.step("Add product to the cart", business::incrementAndGet);
        lens.step("Open the cart", business::incrementAndGet);

        assertEquals(2, business.get(), "business steps run although the capture is missing");
        assertEquals("requested=BIDI, active=NONE, status=FAILED, availability=OPTIONAL, category=TRANSPORT_ERROR, "
                        + "stage=REGISTER_LISTENERS, attempts=1: WebDriver BiDi network capture unavailable for BIDI "
                        + "(TRANSPORT_ERROR): BiDi connection was created but network listener registration failed",
                network.captureState().describe());
        assertThrows(NetworkAssertionError.class, network::assertNoFailedRequests,
                "a check that needs captured data does not pass without it");

        TestLensFinalizationResult result = lens.finishPassed();

        assertEquals(TraceStatus.PASSED, result.session().metadata().status(), "a missing optional capture is not a test failure");
        assertTrue(result.failureBundleManifest().isEmpty());
        assertEquals(0, endpoint.closes(), "the driver's own connection is left open");
        String report = Files.readString(result.htmlReport());
        assertTrue(report.contains("Network capture unavailable"), "the report says the capture was missing");
        assertTrue(report.contains("data-capture-status=\"FAILED\""));
        assertTrue(report.contains("<dt>Requested mode</dt><dd>BIDI</dd>"));
        assertTrue(report.contains("<dt>Active mode</dt><dd>none</dd>"));
        assertTrue(report.contains("<dt>Availability policy</dt><dd>OPTIONAL</dd>"));
        assertTrue(report.contains("TRANSPORT_ERROR · stage REGISTER_LISTENERS · listener network.responseStarted · 1 start attempt"));
        assertTrue(report.contains("<dt>Cause</dt><dd>TimeoutException"), "the exception that actually failed is named");
        assertFalse(report.contains("Why it failed"), "the missing capture is not presented as the failure of the test");
        assertFalse(report.contains(secret));
    }

    @Test
    void requiredNetworkCaptureThatCannotStartFailsTheTestWithTheCaptureStateInReportAndBundle() throws Exception {
        String secret = "hub-access-key-77aa";
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint().unanswered("network.beforeRequestSent");
        TestLens lens = TestLens.attach(endpoint.driver(driver("<html></html>", List.of()).driver),
                TestLensOptions.builder().outputRoot(temp)
                        .redactionPolicy(RedactionPolicy.builder().secret(secret).build())
                        .failureBundleOptions(FailureBundleOptions.complete()).build());
        lens.startSession("checkout " + secret);

        NetworkDiagnosticsException failure = assertThrows(NetworkDiagnosticsException.class, () ->
                lens.network().start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI)
                        .availability(NetworkCaptureAvailability.REQUIRED).build()));
        TestLensFinalizationResult result = lens.finishFailed(failure);

        assertEquals(TraceStatus.FAILED, result.session().metadata().status());
        var recorded = result.session().events().stream()
                .filter(event -> event.failure() != null && event.failure().exceptionType().endsWith("NetworkDiagnosticsException"))
                .map(io.github.testlens.core.trace.TraceEvent::failure).findFirst().orElseThrow();
        assertEquals(NetworkDiagnosticsException.class.getName(), recorded.exceptionType());
        assertEquals("BIDI", recorded.details().get("network.requestedMode"));
        assertEquals("NONE", recorded.details().get("network.activeMode"));
        assertEquals("FAILED", recorded.details().get("network.captureStatus"));
        assertEquals("REQUIRED", recorded.details().get("network.availability"));
        assertEquals("TRANSPORT_ERROR", recorded.details().get("network.failureCategory"));
        assertEquals(List.of("io.github.testlens.selenium.network.BiDiCaptureException",
                        "org.openqa.selenium.TimeoutException", "java.util.concurrent.TimeoutException"),
                recorded.causes().stream().map(io.github.testlens.core.trace.TraceFailure.Cause::exceptionType).toList(),
                "the chain names the exceptions that failed, not the redacted copies that carried them");

        String report = Files.readString(result.htmlReport());
        assertTrue(report.contains("Why it failed"));
        assertTrue(report.contains("Required network capture is unavailable: requested=BIDI, active=NONE, status=FAILED"));
        assertTrue(report.contains("Network capture unavailable"));
        assertTrue(report.contains("<dt>Availability policy</dt><dd>REQUIRED</dd>"));
        String network = Files.readString(result.outputDirectory().resolve("failure-bundle/network-summary.json"))
                .replaceAll("\\s", "");
        for (String fact : List.of("\"requestedCaptureMode\":\"BIDI\"", "\"activeCaptureMode\":\"\"", "\"status\":\"FAILED\"",
                "\"availability\":\"REQUIRED\"", "\"failureCategory\":\"TRANSPORT_ERROR\"",
                "\"failureStage\":\"REGISTER_LISTENERS\"", "\"startAttempts\":1")) {
            assertTrue(network.contains(fact), fact + " in " + network);
        }
        try (var files = Files.walk(result.outputDirectory())) {
            for (Path file : files.filter(Files::isRegularFile)
                    .filter(path -> !path.toString().endsWith(".png") && !path.toString().endsWith(".zip")).toList()) {
                assertFalse(Files.readString(file).contains(secret), file.toString());
            }
        }
    }

    @Test
    void captureLostWhileTheTestRanIsReleasedByFinalizationAndReportedAsLost() throws Exception {
        InMemoryBiDiEndpoint endpoint = new InMemoryBiDiEndpoint();
        TestLens lens = TestLens.attach(endpoint.driver(driver("<html></html>", List.of()).driver),
                TestLensOptions.builder().outputRoot(temp).failureBundleOptions(FailureBundleOptions.complete()).build());
        lens.startSession("orders");
        NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
                .captureMode(NetworkCaptureMode.BIDI).build());
        assertTrue(network.captureState().available());
        endpoint.deliver("network.beforeRequestSent", InMemoryBiDiEndpoint.requestEvent("r1", "https://app.example/api/orders"));
        endpoint.deliver("network.responseCompleted", InMemoryBiDiEndpoint.responseEvent("r1", "https://app.example/api/orders", 200));
        assertEquals(io.github.testlens.selenium.network.NetworkWaitStatus.MATCHED,
                network.waitForResponse("/api/orders", 200).status());

        endpoint.loseSession();
        AssertionError original = assertThrows(NetworkAssertionError.class, network::assertNoFailedRequests);
        assertEquals(io.github.testlens.selenium.network.NetworkDiagnosticsStatus.FAILED, network.captureState().status(),
                "the capture is lost and no longer started; it still holds its listeners");
        assertFalse(network.isStarted());

        TestLensFinalizationResult result = lens.finishFailed(original);

        assertEquals(io.github.testlens.selenium.network.NetworkDiagnosticsStatus.STOPPED, network.captureState().status(),
                "finalization stops a capture that is no longer started, which releases its listeners");
        assertEquals(0, endpoint.closes(), "the driver's own connection is left open");
        String report = Files.readString(result.htmlReport());
        assertTrue(report.contains("Network capture was lost"), "the report separates a lost capture from one that never started");
        assertTrue(report.contains("requests after the last recorded network event may be missing from this report."),
                "the report says when the loss was detected, not that it knows when it happened");
        assertTrue(report.contains("when it checked the capture before a network wait or assertion"),
                "and what detected it");
        assertTrue(report.contains("/api/orders"), "what was captured before the loss stays in the report");
    }

    /** Regression: a teardown that leaves the failed page ran before the only capture, so the images showed its page. */
    @Test
    void evidenceCapturedAtTheFailureIsUsedByALaterFinalization() throws Exception {
        DriverFixture fixture = driver("<html><body>page</body></html>", List.of());
        List<String> calls = new ArrayList<>();
        java.util.concurrent.atomic.AtomicReference<String> url = new java.util.concurrent.atomic.AtomicReference<>("https://app.test/failed");
        WebDriver browser = recording(fixture.driver, calls, url);
        TestLens lens = TestLens.attach(browser, options(FailureBundleOptions.complete()));
        var session = lens.startSession("early evidence");
        calls.clear();

        lens.captureFailureEvidence();
        lens.captureFailureEvidence();
        assertEquals(TraceStatus.STARTED, session.metadata().status());
        assertTrue(calls.stream().noneMatch(Set.of("get", "navigate", "switchTo", "close", "quit")::contains), calls.toString());
        url.set("https://app.test/after-teardown");
        calls.clear();
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("boom"));

        assertEquals(2, fixture.screenshots.get(), "one diagnostic and one clean image");
        assertEquals(List.of("screenshot", "hide", "screenshot", "restore"), fixture.captureOrder);
        assertFalse(calls.contains("getCurrentUrl"), "the page context belongs to the failure: " + calls);
        String context = Files.readString(result.outputDirectory().resolve("failure-bundle/context.json"));
        assertTrue(context.contains("app.test\\u002ffailed"), context);
        assertTrue(Files.isRegularFile(result.failureScreenshot()));
        assertTrue(Files.readString(result.outputDirectory().resolve("failure-bundle/failure.json")).contains("boom"));
        assertTrue(result.failureBundleArchive().isPresent());
        assertEquals(2, result.session().artifacts().stream()
                .filter(artifact -> artifact.name().startsWith("Failure ")).filter(artifact -> artifact.path() != null
                        && artifact.path().toString().endsWith(".png")).count());
        lens.captureFailureEvidence();
        assertEquals(2, fixture.screenshots.get(), "a finished session captures nothing");
    }

    @Test
    void earlyEvidenceBelongsToOneSessionAndDoesNotTurnASkippedSessionIntoAFailureBundle() {
        DriverFixture fixture = driver("", List.of());
        TestLens lens = TestLens.attach(fixture.driver, options(FailureBundleOptions.defaults()));
        lens.captureFailureEvidence();
        assertEquals(0, fixture.screenshots.get(), "no active session");
        lens.startSession("retried attempt");
        lens.captureFailureEvidence();
        TestLensFinalizationResult skipped = lens.finishSkipped("retried");
        assertEquals(TraceStatus.SKIPPED, skipped.session().metadata().status());
        assertTrue(skipped.failureBundleManifest().isEmpty());
        assertTrue(skipped.failureBundleArchive().isEmpty());

        lens.startSession("next attempt");
        TestLensFinalizationResult failed = lens.finishFailed(new AssertionError("boom"));
        assertEquals(4, fixture.screenshots.get(), "the next session captures its own images");
        assertTrue(failed.failureScreenshot().startsWith(failed.outputDirectory()));
    }

    @Test
    void earlyEvidenceRespectsDisabledScreenshotsAndNeverThrows() {
        DriverFixture fixture = driver("", List.of());
        TestLens disabled = TestLens.attach(fixture.driver, TestLensOptions.builder().outputRoot(temp)
                .screenshotOnFailure(false).build());
        disabled.startSession("disabled");
        disabled.captureFailureEvidence();
        disabled.finishFailed(new AssertionError("boom"));
        assertEquals(0, fixture.screenshots.get());

        screenshotFailure = new WebDriverException("browser gone");
        TestLens broken = TestLens.attach(driver("", List.of()).driver, TestLensOptions.builder().outputRoot(temp)
                .failureBundleOptions(FailureBundleOptions.builder().enabled(false).build()).build());
        broken.startSession("broken");
        broken.captureFailureEvidence();
        TestLensFinalizationResult result = broken.finishFailed(new AssertionError("boom"));
        assertTrue(Files.notExists(result.failureScreenshot()));
        assertTrue(result.diagnosticFailures().stream().anyMatch(failure -> String.valueOf(failure).contains("browser gone")));
    }

    private WebDriver recording(WebDriver target, List<String> calls, java.util.concurrent.atomic.AtomicReference<String> url) {
        return (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class, TakesScreenshot.class, HasCapabilities.class},
                (proxy, method, args) -> {
                    calls.add(method.getName());
                    if (method.getName().equals("getCurrentUrl")) return url.get();
                    try {
                        return method.invoke(target, args);
                    } catch (java.lang.reflect.InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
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
            // The setter for the name was removed in Selenium 4.55.
            capabilities.setCapability("browserName", "chrome");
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
                            if (screenshotFailure != null) throw screenshotFailure;
                            screenshotCalls.incrementAndGet(); order.add("screenshot");
                            @SuppressWarnings("unchecked") OutputType<Object> output = (OutputType<Object>) args[0];
                            yield output.convertFromPngBytes(Files.readAllBytes(screenshot));
                        }
                        case "executeScript" -> {
                            String script = String.valueOf(args[0]);
                            if (script.contains("cloneNode(false)")) yield false;
                            if (script.contains("removeAttribute(marker)")) { scrollY.set(0); yield true; }
                            if (script.contains("performance.timeOrigin")) yield Map.of(
                                    "document", "document-1", "address", "http://127.0.0.1/test", "topLevel", true);
                            if (script.contains("style.visibility='hidden'")) { order.add("hide"); yield Map.of("present", true, "visibility", ""); }
                            if (script.contains("t&&t.present")) { order.add("restore"); yield null; }
                            if (script.contains("window.innerWidth")) yield Map.of("width", 1000, "height", 700);
                            yield null;
                        }
                        case "executeAsyncScript" -> {
                            String script = String.valueOf(args[0]);
                            Object[] scriptArguments = (Object[]) args[1];
                            if (script.contains("data-test-lens-screenshot-guard")) {
                                yield Map.of("documentWidth", 4, "documentHeight", 6,
                                        "viewportWidth", 4, "viewportHeight", 3,
                                        "scrollX", 0, "scrollY", scrollY.get(),
                                        "devicePixelRatio", 1.0, "topLevel", true,
                                        "document", "document-1");
                            }
                            if (script.contains("window.scrollTo(x, y)")) {
                                scrollY.set(Math.min(((Number) scriptArguments[1]).intValue(), 3));
                            }
                            yield Map.of("documentWidth", 4, "documentHeight", 6,
                                    "viewportWidth", 4, "viewportHeight", 3,
                                    "scrollX", 0, "scrollY", scrollY.get(),
                                    "devicePixelRatio", 1.0, "topLevel", true,
                                    "document", "document-1");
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
