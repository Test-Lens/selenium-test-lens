package io.github.testlens;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactStatus;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.export.TraceHtmlExportOptions;
import io.github.testlens.core.trace.export.TraceHtmlExporter;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.evidence.ScreenshotCapture;
import io.github.testlens.selenium.evidence.ScreenshotCaptureOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureResult;
import io.github.testlens.selenium.evidence.VisualMaskProvider;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.network.NetworkEvent;
import io.github.testlens.selenium.network.NetworkEventType;
import io.github.testlens.selenium.network.NetworkSummary;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.HasCapabilities;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.UnsupportedCommandException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.logging.LogEntry;
import org.openqa.selenium.logging.LogType;
import org.openqa.selenium.json.Json;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Internal, per-finalization failure evidence collector. */
final class FailureBundleCapture {
    private static final List<String> COMPONENT_ORDER = List.of(
            "diagnosticScreenshot", "cleanScreenshot", "failure", "context", "diagnostics",
            "runtime", "configuration", "networkSummary", "browserConsole", "pageSource",
            "trace", "htmlReport");
    private final WebDriver driver;
    private final JsOverlayDebug delegate;
    private final UiTestLensSession session;
    private final TestLensOptions lensOptions;
    private final FailureBundleOptions options;
    private final RedactionPolicy redactionPolicy;
    private final Path sessionDirectory;
    private final Path bundleDirectory;
    private final Path archive;
    private final Instant capturedAt = Instant.now();
    private final Map<String, Component> components = new TreeMap<>();
    private final List<Throwable> failures = new ArrayList<>();
    private final List<VisualMaskProvider> maskProviders;
    private ScreenshotCapture failedDocument;

    FailureBundleCapture(WebDriver driver, JsOverlayDebug delegate, UiTestLensSession session,
                         TestLensOptions lensOptions, Path sessionDirectory, List<VisualMaskProvider> maskProviders) {
        this.maskProviders = List.copyOf(maskProviders);
        this.driver = driver;
        this.delegate = delegate;
        this.session = session;
        this.lensOptions = lensOptions;
        this.options = lensOptions.failureBundleOptions();
        this.redactionPolicy = lensOptions.redactionPolicy();
        this.sessionDirectory = sessionDirectory.toAbsolutePath().normalize();
        this.bundleDirectory = this.sessionDirectory.resolve("failure-bundle");
        this.archive = this.sessionDirectory.resolve("failure-bundle.zip");
    }

    List<Throwable> failures() { return List.copyOf(failures); }
    Path directory() { return bundleDirectory; }
    Path archive() { return archive; }

    Path captureDiagnosticScreenshot(boolean screenshotOnFailure) {
        if (!screenshotOnFailure) {
            component("diagnosticScreenshot", "SKIPPED", null, null,
                    "Disabled by screenshotOnFailure=false");
            absent("diagnosticScreenshot", TraceArtifactStatus.SKIPPED_BY_CONFIGURATION, "Disabled by screenshotOnFailure=false");
            return null;
        }
        if (!options.diagnosticScreenshot()) {
            component("diagnosticScreenshot", "SKIPPED", null, null,
                    "Disabled by failure bundle configuration");
            absent("diagnosticScreenshot", TraceArtifactStatus.SKIPPED_BY_CONFIGURATION, "Disabled by failure bundle configuration");
            return null;
        }
        return captureScreenshot("diagnosticScreenshot", sessionDirectory.resolve("failure-diagnostic.png"), true);
    }

    void captureCleanScreenshot(boolean screenshotOnFailure) {
        if (!screenshotOnFailure) {
            component("cleanScreenshot", "SKIPPED", null, null,
                    "Disabled by screenshotOnFailure=false");
            absent("cleanScreenshot", TraceArtifactStatus.SKIPPED_BY_CONFIGURATION, "Disabled by screenshotOnFailure=false");
            return;
        }
        if (!options.cleanScreenshot()) {
            component("cleanScreenshot", "SKIPPED", null, null,
                    "Disabled by failure bundle configuration");
            absent("cleanScreenshot", TraceArtifactStatus.SKIPPED_BY_CONFIGURATION, "Disabled by failure bundle configuration");
            return;
        }
        if (!delegate.visualRuntimeTouched()) {
            captureScreenshot("cleanScreenshot", bundleDirectory.resolve("failure-clean.png"), true);
            return;
        }
        Object token;
        try {
            token = delegate.hideDebugArtifactsTemporarily();
        } catch (RuntimeException failure) {
            failed("cleanScreenshot", "Could not hide Test Lens artifacts", failure);
            absent("cleanScreenshot", TraceArtifactStatus.CAPTURE_FAILED, "Could not hide Test Lens artifacts: " + messageFor(failure));
            return;
        }
        try {
            captureScreenshot("cleanScreenshot", bundleDirectory.resolve("failure-clean.png"), true);
        } finally {
            try {
                delegate.restoreDebugArtifacts(token);
            } catch (RuntimeException restoreFailure) {
                failures.add(restoreFailure);
                Component current = components.get("cleanScreenshot");
                if (current != null) {
                    components.put("cleanScreenshot", current.withMessage(
                            append(current.message, "HUD restore failed: " + messageFor(restoreFailure))));
                }
            }
        }
    }

    /** Collects what describes the page of the screenshots, so it has to be read together with them. */
    void captureBrowserState() {
        if (options.context()) runCollector("context", this::captureContext); else skipped("context");
        if (options.runtimeMetadata()) runCollector("runtime", this::captureRuntime); else skipped("runtime");
        if (options.browserConsole()) runCollector("browserConsole", this::captureConsole); else skippedSensitive("browserConsole");
        if (!options.pageSource()) skippedSensitive("pageSource");
        else if (pageReplaced()) component("pageSource", "SKIPPED", null, null,
                "The page was replaced during the capture; its source would not belong to the failure");
        else runCollector("pageSource", this::capturePageSource);
    }

    /** Collects what the Test Lens session knows; no browser access is needed. */
    void captureRemaining(Throwable failure, boolean policyFailure) {
        runCollector("failure", () -> captureFailure(failure, policyFailure));
        if (options.diagnostics()) runCollector("diagnostics", this::captureDiagnostics); else skipped("diagnostics");
        if (options.configurationSnapshot()) runCollector("configuration", this::captureConfiguration); else skipped("configuration");
        if (options.networkSummary()) runCollector("networkSummary", this::captureNetwork); else skipped("networkSummary");
    }

    void complete(Path trace, Path html) {
        fileComponent("trace", trace, "application/json", "Final trace export unavailable");
        fileComponent("htmlReport", html, "text/html", "Final HTML export unavailable");
        for (String name : COMPONENT_ORDER) {
            if (!components.containsKey(name)) component(name, "SKIPPED", null, null, "Not collected");
        }
        if (!options.zipArchive()) {
            writeManifest();
            return;
        }
        // The archive stores the bundle files flat, so it gets its own report whose links match that layout.
        Map<String, Path> entries = archiveEntries(html);
        Path archiveReport = html == null ? null : writeArchiveReport(entries);
        Component sessionReport = components.get("htmlReport");
        if (archiveReport != null) {
            entries.put("report.html", archiveReport);
            Path integrity = archiveReport.resolveSibling("report.manifest.json");
            if (Files.isRegularFile(integrity, LinkOption.NOFOLLOW_LINKS)) entries.put("report.manifest.json", integrity);
            components.put("htmlReport", new Component("CAPTURED", "report.html", sizeOf(archiveReport), "text/html", ""));
        }
        writeManifest();
        entries.put("manifest.json", bundleDirectory.resolve("manifest.json"));
        boolean archived = createArchive(entries);
        if (archiveReport != null) discardArchiveReport(archiveReport);
        if (html == null || !archived) return;
        // Only now does the archive exist, so only now may the session report link it.
        try {
            session.exportHtml(html);
            components.put("htmlReport", new Component("CAPTURED", "report.html", sizeOf(html), "text/html",
                    sessionReport == null ? "" : sessionReport.message));
            writeManifest();
        } catch (RuntimeException failure) {
            failures.add(failure);
        }
    }

    private static long sizeOf(Path file) {
        try { return Files.size(file); } catch (IOException | RuntimeException unreadable) { return -1; }
    }

    /** Every file the archive will hold, keyed by its entry name. */
    private Map<String, Path> archiveEntries(Path sessionReport) {
        Map<String, Path> entries = new TreeMap<>();
        try {
            for (Component component : components.values()) {
                if (!"CAPTURED".equals(component.status) && !"TRUNCATED".equals(component.status)) continue;
                if (component.path == null) continue;
                addZipEntry(entries, archiveName(component.path), sessionDirectory.resolve(component.path).normalize());
            }
            // Files stored outside the session directory were copied into assets/ by the session report. Only the
            // files that report recorded in its manifest are archived, never whatever else the directory holds.
            Path assets = sessionDirectory.resolve("assets").normalize();
            for (String packaged : packagedAssets(sessionReport)) {
                Path file = sessionDirectory.resolve(packaged).normalize();
                if (file.startsWith(assets) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                    addZipEntry(entries, sessionDirectory.relativize(file).toString(), file);
                }
            }
        } catch (IOException | RuntimeException failure) {
            failures.add(failure);
        }
        return entries;
    }

    private static String archiveName(String sessionRelativePath) {
        String name = sessionRelativePath.replace('\\', '/');
        return name.startsWith("failure-bundle/") ? name.substring("failure-bundle/".length()) : name;
    }

    /**
     * Renders the report as it will sit inside the archive: links follow the flat entry names and anything the
     * archive does not hold, including the archive itself, is named but not linked.
     */
    private Path writeArchiveReport(Map<String, Path> entries) {
        Path target = bundleDirectory.resolve("report.html");
        try {
            Map<String, Path> planned = Map.copyOf(entries);
            new TraceHtmlExporter().exportPackagedTo(session, target, sessionDirectory, relative -> {
                String name = archiveName(relative);
                Path file = planned.get(name);
                return file != null && file.equals(sessionDirectory.resolve(relative).normalize()) ? name : null;
            }, TraceHtmlExportOptions.defaults());
            return target;
        } catch (RuntimeException failure) {
            failures.add(failure);
            return null;
        }
    }

    /**
     * The archive report links files where the archive holds them. Next to the bundle files on disk those links lead
     * nowhere, so only the archive keeps it; the session directory has its own {@code report.html}.
     */
    private void discardArchiveReport(Path archiveReport) {
        for (Path file : List.of(archiveReport, archiveReport.resolveSibling("report.manifest.json"))) {
            try {
                Files.deleteIfExists(file);
            } catch (IOException | RuntimeException failure) {
                failures.add(failure);
            }
        }
    }

    private Path captureScreenshot(String componentName, Path destination, boolean attach) {
        String label = componentName.equals("diagnosticScreenshot") ? "diagnostic" : "clean";
        ScreenshotCaptureOptions.Builder screenshotOptions = ScreenshotCaptureOptions.builder()
                .outputDirectory(destination.getParent())
                .fileNamePrefix("failure")
                .includeTimestamp(false)
                .overwriteExisting(true)
                .attachToSession(false)
                .captureMode(options.screenshotCaptureMode())
                .viewportFallback(true);
        maskProviders.forEach(screenshotOptions::maskProvider);
        long captureStartedNanos = System.nanoTime();
        // Both images belong to the document that was open for the first one, or are reported as missing.
        if (failedDocument == null) {
            failedDocument = new ScreenshotCapture(driver, lensOptions.visualRedaction()).forCurrentDocument();
        }
        ScreenshotCaptureResult result = failedDocument.capture(label, screenshotOptions.build(), null);
        long durationMillis = java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(
                Math.max(0L, System.nanoTime() - captureStartedNanos));
        Map<String, String> details = new LinkedHashMap<>();
        details.put("requestedMode", result.requestedMode().name());
        details.put("capturedMode", result.capturedMode() == null ? "" : result.capturedMode().name());
        details.put("width", String.valueOf(result.width()));
        details.put("height", String.valueOf(result.height()));
        details.put("tileCount", String.valueOf(result.tileCount()));
        details.put("durationMs", String.valueOf(durationMillis));
        if (result.message().contains("maxPixelCount") || result.message().contains("maxTileCount")) {
            details.put("limitReason", result.message());
        }
        // Also set for a viewport image that replaces a failed full-page capture.
        if (result.exception() != null) failures.add(result.exception());
        if (!result.isCaptured()) {
            component(componentName, result.status().name(), null, "image/png", result.message(), details);
            absent(componentName, result.artifactStatus(), result.artifactStatus() == TraceArtifactStatus.WRITE_FAILED
                    ? "The screenshot file could not be written" + failureType(result.exception()) : result.message());
            return null;
        }
        Path capturedPath = result.path();
        if (!capturedPath.toAbsolutePath().normalize().equals(destination.toAbsolutePath().normalize())) {
            try {
                atomicMove(capturedPath, destination);
                capturedPath = destination;
            } catch (IOException renameFailure) {
                failures.add(renameFailure);
                component(componentName, "FAILED", null, "image/png",
                        "Screenshot publication failed: " + messageFor(renameFailure), details);
                // The message of a file-system failure is a path of this machine; the record keeps the type only.
                absent(componentName, TraceArtifactStatus.WRITE_FAILED,
                        "The screenshot file could not be published" + failureType(renameFailure));
                return null;
            }
        }
        // An incomplete best-effort mask is part of the evidence, so the bundle and the report have to state it.
        String notice = result.message().contains("warning(s)") ? result.message() : "";
        if (attach) session.attachArtifact(TraceArtifact.screenshot(
                componentName.equals("diagnosticScreenshot") ? "Failure diagnostic" : "Failure clean",
                capturedPath)
                .withStatus(TraceArtifactStatus.CAPTURED, notice)
                .withMetadata(TraceArtifact.PURPOSE, purpose(componentName))
                .withMetadata("capturedAt", result.capturedAt().toString())
                .withMetadata("captureMode", result.capturedMode().name())
                .withMetadata("requestedMode", result.requestedMode().name())
                .withMetadata("width", String.valueOf(result.width()))
                .withMetadata("height", String.valueOf(result.height()))
                .withMetadata("tileCount", String.valueOf(result.tileCount()))
                .withMetadata("durationMs", String.valueOf(durationMillis)));
        component(componentName, "CAPTURED", relative(capturedPath), "image/png", notice, details);
        return capturedPath;
    }

    private boolean pageReplaced() { return failedDocument != null && failedDocument.documentReplaced(); }

    private static String purpose(String componentName) {
        return componentName.equals("diagnosticScreenshot") ? "failure-diagnostic" : "failure-clean";
    }

    /**
     * Records a failure screenshot that does not exist together with the reason, so the report explains the gap
     * instead of showing nothing or linking a file that was never written.
     */
    private static String failureType(Throwable failure) {
        if (failure == null) return "";
        Throwable root = failure;
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        while (root.getCause() != null && seen.add(root)) root = root.getCause();
        return " (" + root.getClass().getSimpleName() + ")";
    }

    /** The package-relative paths under {@code assets/} that the session report recorded in its integrity manifest. */
    private static java.util.List<String> packagedAssets(Path sessionReport) {
        if (sessionReport == null) return java.util.List.of();
        String name = sessionReport.getFileName().toString();
        String stem = name.contains(".") ? name.substring(0, name.lastIndexOf('.')) : name;
        Path manifest = sessionReport.resolveSibling(stem + ".manifest.json");
        if (!Files.isRegularFile(manifest, LinkOption.NOFOLLOW_LINKS)) return java.util.List.of();
        try {
            java.util.List<String> paths = new java.util.ArrayList<>();
            java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("\"path\"\\s*:\\s*\"(assets/[A-Za-z0-9._/-]+)\"")
                    .matcher(Files.readString(manifest, StandardCharsets.UTF_8));
            while (matcher.find()) {
                if (!matcher.group(1).contains("..")) paths.add(matcher.group(1));
            }
            return paths;
        } catch (IOException | RuntimeException unreadable) {
            return java.util.List.of();
        }
    }

    private void absent(String componentName, TraceArtifactStatus status, String reason) {
        try {
            session.attachArtifact(TraceArtifact.unavailable(
                            componentName.equals("diagnosticScreenshot") ? "Failure diagnostic" : "Failure clean",
                            TraceArtifactType.SCREENSHOT, status, safe(reason))
                    .withMetadata(TraceArtifact.PURPOSE, purpose(componentName)));
        } catch (RuntimeException recordingFailure) {
            failures.add(recordingFailure);
        }
    }

    private void captureFailure(Throwable failure, boolean policyFailure) {
        Map<String, Object> data = orderedMap();
        data.put("present", failure != null);
        data.put("policyFailure", policyFailure);
        if (failure == null) {
            data.put("message", "No Throwable was supplied to finishFailed(null)");
        } else {
            data.put("type", failure.getClass().getName());
            data.put("message", safe(failure.getMessage()));
            data.put("stackTrace", stackTrace(failure));
            data.put("suppressed", throwableList(List.of(failure.getSuppressed()), 8));
            data.put("causeChain", causeChain(failure, 12));
        }
        writeJsonComponent("failure", "failure.json", data);
    }

    private void captureContext() {
        Map<String, Object> data = orderedMap();
        data.put("currentUrl", probe(driver::getCurrentUrl));
        data.put("title", probe(driver::getTitle));
        if (pageReplaced()) data.put("documentReplacedDuringCapture", true);
        data.put("currentWindowHandle", probe(driver::getWindowHandle));
        data.put("windowHandles", probe(() -> {
            Set<String> handles = driver.getWindowHandles();
            Map<String, Object> result = orderedMap();
            result.put("count", handles.size());
            result.put("values", handles.stream().sorted().toList());
            return result;
        }));
        data.put("windowSize", probe(() -> dimension(driver.manage().window().getSize())));
        data.put("viewport", probe(this::viewport));
        data.put("frameContext", frameContext());
        writeJsonComponent("context", "context.json", data);
    }

    private void captureDiagnostics() {
        Map<String, Object> data = orderedMap();
        data.put("lastLocator", lastEvent(Set.of(TraceEventType.LOCATOR_RESOLVE, TraceEventType.LOCATOR_ACTION)));
        data.put("lastAction", lastEvent(Set.of(TraceEventType.ACTION_STARTED, TraceEventType.ACTION_PASSED,
                TraceEventType.ACTION_FAILED)));
        data.put("lastRetry", lastEvent(Set.of(TraceEventType.RETRY)));
        data.put("lastAssertion", lastEvent(Set.of(TraceEventType.ASSERTION_STARTED,
                TraceEventType.ASSERTION_PASSED, TraceEventType.ASSERTION_FAILED)));
        data.put("lastActionability", lastEvent(Set.of(TraceEventType.ACTIONABILITY_CHECK)));
        data.put("lastOverlay", lastEvent(Set.of(TraceEventType.OVERLAY_DETECTED, TraceEventType.OVERLAY_HANDLED)));
        data.put("retrySummary", retrySummary());
        writeJsonComponent("diagnostics", "diagnostics.json", data);
    }

    private void captureRuntime() {
        Map<String, Object> data = orderedMap();
        if (driver instanceof HasCapabilities hasCapabilities) {
            data.put("browserName", hasCapabilities.getCapabilities().getBrowserName());
            data.put("browserVersion", hasCapabilities.getCapabilities().getBrowserVersion());
            data.put("platformName", String.valueOf(hasCapabilities.getCapabilities().getPlatformName()));
        } else {
            data.put("capabilitiesStatus", "UNSUPPORTED");
        }
        Package seleniumPackage = WebDriver.class.getPackage();
        data.put("seleniumVersion", seleniumPackage == null ? "unknown" : safe(seleniumPackage.getImplementationVersion()));
        data.put("javaVersion", System.getProperty("java.version", "unknown"));
        data.put("osName", System.getProperty("os.name", "unknown"));
        data.put("osVersion", System.getProperty("os.version", "unknown"));
        data.put("osArchitecture", System.getProperty("os.arch", "unknown"));
        data.put("windowSize", probe(() -> dimension(driver.manage().window().getSize())));
        data.put("viewport", probe(this::viewport));
        writeJsonComponent("runtime", "runtime.json", data);
    }

    private void captureConfiguration() {
        Map<String, Object> data = orderedMap();
        data.put("timeoutMs", lensOptions.locatorOptions().timeout().toMillis());
        data.put("pollIntervalMs", lensOptions.locatorOptions().pollInterval().toMillis());
        data.put("maxRetries", lensOptions.locatorOptions().maxRetries());
        data.put("maxRetriesMeaning", "maximum attempts");
        data.put("retryOnStaleElement", lensOptions.locatorOptions().retryOnStaleElement());
        data.put("retryOnClickIntercepted", lensOptions.locatorOptions().retryOnClickIntercepted());
        data.put("retryOnNotInteractable", lensOptions.locatorOptions().retryOnNotInteractable());
        data.put("retryOutcomePolicy", lensOptions.retryOutcomePolicy().name());
        data.put("allowedRetries", lensOptions.allowedRetries());
        data.put("screenshotOnFailure", lensOptions.screenshotOnFailure());
        data.put("failureBundleEnabled", options.enabled());
        data.put("diagnosticScreenshot", options.diagnosticScreenshot());
        data.put("cleanScreenshot", options.cleanScreenshot());
        data.put("screenshotCaptureMode", options.screenshotCaptureMode().name());
        data.put("pageSource", options.pageSource());
        data.put("browserConsole", options.browserConsole());
        data.put("cleanupHudOnFinish", lensOptions.cleanupHudOnFinish());
        data.put("observabilityMode", lensOptions.observabilityMode().name());
        TestLensOptions.EffectiveObservabilityPolicy observability = lensOptions.effectiveObservability();
        data.put("liveHud", observability.liveHud());
        data.put("automaticFeedback", observability.automaticFeedback());
        data.put("sourceNavigation", observability.liveSourceNavigation());
        data.put("passedTraceRetention", observability.traceRetention().passedSessionRetention().name());
        data.put("networkCaptureMode", delegate.networkDiagnosticsSnapshot()
                .map(NetworkDiagnostics::captureMode).map(Enum::name).orElse("NOT_INITIALIZED"));
        data.put("redactionEnabled", redactionPolicy.enabled());
        data.put("redactionReplacement", redactionPolicy.replacement());
        data.put("additionalSensitiveKeys", redactionPolicy.additionalSensitiveKeyCount());
        data.put("literalSecrets", redactionPolicy.literalSecretCount());
        data.put("visualRedactionEnabled", lensOptions.visualRedaction().hasMasks());
        data.put("automaticPasswordMasking", lensOptions.visualRedaction().maskPasswordInputs());
        data.put("visualMaskRuleCount", lensOptions.visualRedaction().rules().size());
        data.put("visualMaskProviderCount", maskProviders.size());
        data.put("visualRedactionFailurePolicy", lensOptions.visualRedaction().failurePolicy().name());
        writeJsonComponent("configuration", "configuration.json", data);
    }

    private void captureNetwork() {
        Optional<NetworkDiagnostics> current = delegate.networkDiagnosticsSnapshot();
        if (current.isEmpty()) {
            Map<String, Object> data = orderedMap();
            data.put("captureMode", "NOT_INITIALIZED");
            data.put("requestedCaptureMode", "NOT_INITIALIZED");
            data.put("activeCaptureMode", "");
            data.put("status", "STOPPED");
            data.put("availability", "NOT_INITIALIZED");
            data.put("failureCategory", "");
            data.put("failureStage", "");
            data.put("startAttempts", 0);
            data.put("failureMessage", "");
            data.put("totalRequests", 0);
            data.put("totalResponses", 0);
            data.put("failedResponses", 0);
            data.put("failedRequests", 0);
            data.put("pending", 0);
            data.put("ignoredEvents", 0);
            data.put("droppedEvents", 0);
            data.put("responseStatuses", Map.of());
            data.put("requestBodyCapture", "NOT_INITIALIZED");
            data.put("responseBodyCapture", "NOT_INITIALIZED");
            data.put("bodyStatuses", Map.of());
            writeJsonComponent("networkSummary", "network-summary.json", data);
            return;
        }
        try {
            NetworkDiagnostics diagnostics = current.get();
            NetworkSummary summary = diagnostics.summary();
            Map<String, Long> statuses = new TreeMap<>();
            for (NetworkEvent event : diagnostics.events()) {
                if (event.type() == NetworkEventType.RESPONSE && event.response() != null) {
                    statuses.merge(String.valueOf(event.response().status()), 1L, Long::sum);
                }
            }
            Map<String, Object> data = orderedMap();
            data.put("captureMode", diagnostics.captureMode().name());
            data.put("requestedCaptureMode", diagnostics.captureMode().name());
            data.put("activeCaptureMode", diagnostics.activeCaptureMode().map(Enum::name).orElse(""));
            data.put("status", summary.status().name());
            // Why the capture has no or only partial data; the state is already redacted.
            var capture = diagnostics.captureState();
            data.put("availability", capture.availability().name());
            data.put("failureCategory", capture.failureCategory());
            data.put("failureStage", capture.failureStage());
            data.put("startAttempts", capture.startAttempts());
            data.put("failureMessage", capture.failureCategory().isEmpty() ? "" : capture.message());
            data.put("totalRequests", summary.totalRequests());
            data.put("totalResponses", summary.totalResponses());
            data.put("failedResponses", summary.failedResponses());
            data.put("failedRequests", summary.failedRequests());
            data.put("pending", Math.max(0, summary.totalRequests() - summary.totalResponses() - summary.failedRequests()));
            data.put("ignoredEvents", summary.ignoredEvents());
            data.put("droppedEvents", summary.droppedEvents());
            data.put("responseStatuses", statuses);
            // Whether bodies could be captured and what became of the ones that were read. Never their content.
            var bodyCapture = diagnostics.bodyCapture();
            data.put("requestBodyCapture", bodyCapture.requestBodies().name());
            data.put("responseBodyCapture", bodyCapture.responseBodies().name());
            Map<String, Long> bodyStatuses = new TreeMap<>();
            for (var body : diagnostics.capturedBodies()) {
                bodyStatuses.merge(body.direction().name() + "." + body.status().name(), 1L, Long::sum);
            }
            data.put("bodyStatuses", bodyStatuses);
            writeJsonComponent("networkSummary", "network-summary.json", data);
        } catch (RuntimeException failure) {
            failed("networkSummary", "Network summary capture failed", failure);
        }
    }

    private void captureConsole() {
        try {
            List<LogEntry> all = new ArrayList<>(driver.manage().logs().get(LogType.BROWSER).getAll());
            if (all.isEmpty()) {
                component("browserConsole", "EMPTY", null, "application/json", "Browser log is empty");
                return;
            }
            boolean truncated = all.size() > options.maxConsoleEntries();
            List<Map<String, Object>> entries = all.stream().limit(options.maxConsoleEntries()).map(entry -> {
                Map<String, Object> item = orderedMap();
                item.put("timestamp", entry.getTimestamp());
                item.put("level", entry.getLevel().getName());
                item.put("message", entry.getMessage());
                return item;
            }).toList();
            Map<String, Object> data = orderedMap();
            data.put("entries", entries);
            data.put("totalAvailable", all.size());
            data.put("captured", entries.size());
            byte[] json = jsonBytes(data);
            if (json.length > options.maxTextArtifactBytes()) {
                component("browserConsole", "SKIPPED_TOO_LARGE", null, "application/json",
                        "Serialized browser log exceeds maxTextArtifactBytes");
                return;
            }
            Path path = bundleDirectory.resolve("browser-console.json");
            atomicWrite(path, json);
            component("browserConsole", truncated ? "TRUNCATED" : "CAPTURED", relative(path),
                    "application/json", truncated ? "Limited by maxConsoleEntries" : "");
        } catch (UnsupportedCommandException unsupported) {
            component("browserConsole", "UNSUPPORTED", null, "application/json", messageFor(unsupported));
        } catch (RuntimeException | IOException failure) {
            failed("browserConsole", "Browser console capture failed", failure);
        }
    }

    private void capturePageSource() {
        try {
            String source = driver.getPageSource();
            String redacted = redactionPolicy.redact(safe(source));
            byte[] bytes = redacted.getBytes(StandardCharsets.UTF_8);
            if (bytes.length == 0) {
                component("pageSource", "EMPTY", null, "text/html", "Page source is empty");
                return;
            }
            boolean truncated = bytes.length > options.maxTextArtifactBytes();
            byte[] stored = truncated ? truncateUtf8(redacted, options.maxTextArtifactBytes()) : bytes;
            Path path = bundleDirectory.resolve("page-source.html");
            atomicWrite(path, stored);
            component("pageSource", truncated ? "TRUNCATED" : "CAPTURED",
                    relative(path), "text/html", truncated ? "Limited by maxTextArtifactBytes" : "");
        } catch (RuntimeException | IOException failure) {
            failed("pageSource", "Page source capture failed", failure);
        }
    }

    private void writeJsonComponent(String componentName, String fileName, Object value) {
        try {
            byte[] bytes = jsonBytes(value);
            if (bytes.length > options.maxTextArtifactBytes()) {
                component(componentName, "SKIPPED_TOO_LARGE", null, "application/json",
                        "Serialized component exceeds maxTextArtifactBytes");
                return;
            }
            Path path = bundleDirectory.resolve(fileName);
            atomicWrite(path, bytes);
            component(componentName, bytes.length == 0 ? "EMPTY" : "CAPTURED", relative(path),
                    "application/json", "");
        } catch (IOException | RuntimeException failure) {
            failed(componentName, "Component write failed", failure);
        }
    }

    private void writeManifest() {
        try {
            Map<String, Object> root = orderedMap();
            root.put("schemaVersion", 1);
            root.put("sessionId", session.id());
            root.put("sessionName", session.metadata().name());
            root.put("finalStatus", session.metadata().status().name());
            root.put("capturedAt", capturedAt.toString());
            Map<String, Object> serialized = orderedMap();
            for (String name : COMPONENT_ORDER) serialized.put(name, components.get(name).asMap());
            root.put("components", serialized);
            atomicWrite(bundleDirectory.resolve("manifest.json"), jsonBytes(root));
        } catch (IOException | RuntimeException failure) {
            failures.add(failure);
        }
    }

    private boolean createArchive(Map<String, Path> planned) {
        Path temporary = archive.resolveSibling(archive.getFileName() + ".tmp");
        try {
            Files.createDirectories(archive.getParent());
            Map<String, Path> entries = new TreeMap<>();
            for (Map.Entry<String, Path> entry : planned.entrySet()) addZipEntry(entries, entry.getKey(), entry.getValue());
            try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(temporary,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING))) {
                for (Map.Entry<String, Path> entry : entries.entrySet()) {
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    Files.copy(entry.getValue(), zip);
                    zip.closeEntry();
                }
            }
            atomicMove(temporary, archive);
            return true;
        } catch (IOException | RuntimeException failure) {
            failures.add(failure);
            try { Files.deleteIfExists(temporary); } catch (IOException cleanupFailure) { failure.addSuppressed(cleanupFailure); }
            return false;
        }
    }

    private void addZipEntry(Map<String, Path> entries, String name, Path path) throws IOException {
        String normalizedName = name.replace('\\', '/');
        if (normalizedName.startsWith("/") || normalizedName.contains("../") || normalizedName.equals("..")) {
            throw new IOException("Unsafe ZIP entry: " + name);
        }
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(sessionDirectory) || Files.isSymbolicLink(normalized)
                || !Files.isRegularFile(normalized, LinkOption.NOFOLLOW_LINKS)) return;
        entries.put(normalizedName, normalized);
    }

    private void fileComponent(String name, Path path, String mediaType, String unavailableMessage) {
        if (path == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            components.put(name, new Component("FAILED", null, -1, mediaType, unavailableMessage));
        } else {
            String relative = relative(path);
            long size;
            try { size = Files.size(path); } catch (IOException ignored) { size = -1; }
            components.put(name, new Component("CAPTURED", relative, size, mediaType, ""));
        }
    }

    private void component(String name, String status, String path, String mediaType, String message) {
        component(name, status, path, mediaType, message, Map.of());
    }

    private void component(String name, String status, String path, String mediaType, String message,
                           Map<String, String> details) {
        long size = -1;
        if (path != null) {
            try { size = Files.size(sessionDirectory.resolve(path)); } catch (IOException ignored) { size = -1; }
        }
        Component component = new Component(status, path, size, mediaType, safe(message), details);
        components.put(name, component);
        session.addEvent(TraceEvent.builder(TraceEventType.FAILURE_BUNDLE,
                        "FAILED".equals(status) ? TraceStatus.WARNING : TraceStatus.INFO,
                        "Failure bundle: " + name)
                .message(component.message)
                // Component details first: attributes(Map) replaces the map, so the fixed keys must follow it.
                .attributes(details)
                .attribute("component", name)
                .attribute("componentStatus", status)
                .attribute("path", safe(path))
                .attribute("sizeBytes", size < 0 ? "" : String.valueOf(size))
                .attribute("mediaType", safe(mediaType))
                .attribute("archive", "failure-bundle.zip")
                .build());
    }

    private void failed(String name, String message, Throwable failure) {
        failures.add(failure);
        component(name, failure instanceof UnsupportedCommandException ? "UNSUPPORTED" : "FAILED",
                null, null, message + ": " + messageFor(failure));
    }

    private void runCollector(String name, Runnable collector) {
        try {
            collector.run();
        } catch (RuntimeException failure) {
            if (!components.containsKey(name)) failed(name, "Component capture failed", failure);
            else failures.add(failure);
        }
    }
    private void skipped(String name) { component(name, "SKIPPED", null, null, "Disabled by failure bundle configuration"); }
    private void skippedSensitive(String name) { component(name, "SKIPPED", null, null, "Disabled by default because the data may contain secrets"); }

    private Map<String, Object> lastEvent(Set<TraceEventType> types) {
        return session.events().stream().filter(event -> types.contains(event.type()))
                .max(Comparator.comparing(TraceEvent::timestamp)).map(this::eventMap)
                .orElseGet(() -> unavailable("No matching trace event"));
    }

    private Map<String, Object> eventMap(TraceEvent event) {
        Map<String, Object> data = orderedMap();
        data.put("availability", "AVAILABLE");
        data.put("type", event.type().name());
        data.put("status", event.status().name());
        data.put("name", event.name());
        data.put("message", event.message());
        data.put("timestamp", event.timestamp().toString());
        data.put("durationMs", event.duration().toMillis());
        data.put("attributes", new TreeMap<>(event.attributes()));
        if (event.failure() != null) {
            data.put("failureType", event.failure().exceptionType());
            data.put("failureMessage", event.failure().message());
        }
        return data;
    }

    private Map<String, Object> retrySummary() {
        var summary = session.retrySummary();
        Map<String, Object> data = orderedMap();
        data.put("totalRetries", summary.totalRetries());
        data.put("timeLostMs", summary.timeLost().toMillis());
        data.put("flakyCandidate", summary.flakyCandidate());
        data.put("policy", summary.policy().name());
        data.put("policyTriggered", summary.policyTriggered());
        data.put("byAction", summary.byAction());
        data.put("byLocator", summary.byLocator());
        data.put("byException", summary.byException());
        return data;
    }

    private Map<String, Object> frameContext() {
        List<TraceEvent> traceEvents = session.events();
        for (int index = traceEvents.size() - 1; index >= 0; index--) {
            TraceEvent event = traceEvents.get(index);
            String action = event.attributes().get("action");
            if (event.status() != TraceStatus.PASSED || action == null) continue;
            if (action.equals("context.frame")) return available("FRAME");
            if (action.equals("context.defaultContent")) return available("DEFAULT_CONTENT");
            if (action.equals("context.parentFrame")) return unknownFrame("Parent frame depth is not portable");
        }
        return unknownFrame("Selenium exposes no portable active-frame probe");
    }

    private Object viewport() {
        if (!(driver instanceof JavascriptExecutor executor)) throw new UnsupportedOperationException("JavascriptExecutor unavailable");
        return executor.executeScript("return {width:window.innerWidth,height:window.innerHeight};");
    }

    private static Map<String, Object> probe(Supplier<?> supplier) {
        try {
            Object value = supplier.get();
            Map<String, Object> result = orderedMap();
            result.put("status", value == null ? "EMPTY" : "AVAILABLE");
            result.put("value", value);
            return result;
        } catch (RuntimeException failure) {
            Map<String, Object> result = orderedMap();
            result.put("status", failure instanceof UnsupportedCommandException ? "UNSUPPORTED" : "FAILED");
            result.put("message", messageFor(failure));
            return result;
        }
    }

    private static Map<String, Object> dimension(Dimension dimension) {
        Map<String, Object> value = orderedMap();
        value.put("width", dimension.getWidth());
        value.put("height", dimension.getHeight());
        return value;
    }

    private static List<Map<String, Object>> causeChain(Throwable throwable, int limit) {
        List<Map<String, Object>> result = new ArrayList<>();
        Throwable current = throwable.getCause();
        for (int depth = 0; current != null && depth < limit; depth++, current = current.getCause()) {
            Map<String, Object> item = orderedMap();
            item.put("type", current.getClass().getName());
            item.put("message", safe(current.getMessage()));
            result.add(item);
        }
        return result;
    }

    private static List<Map<String, Object>> throwableList(List<Throwable> failures, int limit) {
        return failures.stream().limit(limit).map(failure -> {
            Map<String, Object> item = orderedMap();
            item.put("type", failure.getClass().getName());
            item.put("message", safe(failure.getMessage()));
            return item;
        }).toList();
    }

    private String relative(Path path) {
        Path normalized = path.toAbsolutePath().normalize();
        if (!normalized.startsWith(sessionDirectory)) throw new IllegalArgumentException("Path is outside session directory");
        return sessionDirectory.relativize(normalized).toString().replace('\\', '/');
    }

    private byte[] jsonBytes(Object value) {
        return new Json().toJson(redactJsonValue(null, value)).getBytes(StandardCharsets.UTF_8);
    }

    private Object redactJsonValue(String key, Object value) {
        if (value instanceof String text) return redactionPolicy.redact(key, text);
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> safe = orderedMap();
            map.forEach((entryKey, entryValue) -> {
                String name = String.valueOf(entryKey);
                safe.put(name, redactJsonValue(name, entryValue));
            });
            return safe;
        }
        if (value instanceof Iterable<?> values) {
            List<Object> safe = new ArrayList<>();
            values.forEach(item -> safe.add(redactJsonValue(key, item)));
            return List.copyOf(safe);
        }
        return value;
    }

    private static byte[] truncateUtf8(String value, long maximumBytes) {
        StringBuilder result = new StringBuilder();
        long used = 0;
        for (int offset = 0; offset < value.length();) {
            int codePoint = value.codePointAt(offset);
            int bytes = codePoint <= 0x7f ? 1 : codePoint <= 0x7ff ? 2 : codePoint <= 0xffff ? 3 : 4;
            if (used + bytes > maximumBytes) break;
            result.appendCodePoint(codePoint);
            used += bytes;
            offset += Character.charCount(codePoint);
        }
        return result.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void atomicWrite(Path destination, byte[] bytes) throws IOException {
        Files.createDirectories(destination.getParent());
        Path temporary = Files.createTempFile(destination.getParent(), destination.getFileName().toString(), ".tmp");
        try {
            Files.write(temporary, bytes, StandardOpenOption.TRUNCATE_EXISTING);
            atomicMove(temporary, destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void atomicMove(Path source, Path destination) throws IOException {
        try {
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException unsupported) {
            Files.move(source, destination, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static Map<String, Object> orderedMap() { return new LinkedHashMap<>(); }
    private static Map<String, Object> available(Object value) { Map<String, Object> m = orderedMap(); m.put("availability", "AVAILABLE"); m.put("value", value); return m; }
    private static Map<String, Object> unavailable(String message) { Map<String, Object> m = orderedMap(); m.put("availability", "UNAVAILABLE"); m.put("message", message); return m; }
    private static Map<String, Object> unknownFrame(String message) { Map<String, Object> m = unavailable(message); m.put("value", "UNKNOWN"); return m; }
    private static String safe(String value) { return value == null ? "" : value; }
    private static String append(String first, String second) { return first == null || first.isBlank() ? second : first + "; " + second; }
    private static String messageFor(Throwable failure) { return failure.getMessage() == null || failure.getMessage().isBlank() ? failure.getClass().getSimpleName() : failure.getMessage(); }
    private static String stackTrace(Throwable failure) { StringWriter out = new StringWriter(); failure.printStackTrace(new PrintWriter(out)); return out.toString(); }

    private record Component(String status, String path, long size, String mediaType, String message,
                             Map<String, String> details) {
        Component {
            details = details == null ? Map.of() : Map.copyOf(details);
        }
        Component(String status, String path, long size, String mediaType, String message) {
            this(status, path, size, mediaType, message, Map.of());
        }
        Component withMessage(String value) { return new Component(status, path, size, mediaType, value, details); }
        Map<String, Object> asMap() {
            Map<String, Object> data = orderedMap();
            data.put("status", status);
            if (path != null) data.put("path", path);
            if (size >= 0) data.put("sizeBytes", size);
            if (mediaType != null) data.put("mediaType", mediaType);
            if (message != null && !message.isBlank()) data.put("message", message);
            data.putAll(details);
            return data;
        }
    }
}
