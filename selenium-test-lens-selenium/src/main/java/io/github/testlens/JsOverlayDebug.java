package io.github.testlens;

import lombok.Getter;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandContext;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandTimeline;
import org.openqa.selenium.*;
import io.github.testlens.actions.*;
import io.github.testlens.api.ApiOverlayJs;
import io.github.testlens.api.ApiOverlayPanel;
import io.github.testlens.core.Guards;
import io.github.testlens.core.HudPanelJs;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.OverlayRootManager;
import io.github.testlens.core.PageWaits;
import io.github.testlens.core.PopupDetector;
import io.github.testlens.core.UiTestLensRuntimeNames;
import io.github.testlens.core.WaitHudJs;
import io.github.testlens.core.browser.BrowserScriptExecutor;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensLogSink;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.logging.TargetDescriptor;
import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceLogSink;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.TraceHtmlExportOptions;
import io.github.testlens.hud.HudPanel;
import io.github.testlens.scroll.ScrollElementEdge;
import io.github.testlens.scroll.ScrollViewportEdge;
import io.github.testlens.selenium.SeleniumOverlayFactory;
import io.github.testlens.selenium.health.PageHealth;
import io.github.testlens.selenium.health.PageHealthGuard;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.actionability.ActionabilityChecker;
import io.github.testlens.selenium.actionability.ActionabilityOptions;
import io.github.testlens.selenium.actionability.ActionabilityReport;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.assertions.UiExpect;
import io.github.testlens.selenium.assertions.UiPageExpect;
import io.github.testlens.selenium.auth.AuthRestoreOptions;
import io.github.testlens.selenium.auth.AuthRestoreResult;
import io.github.testlens.selenium.auth.AuthState;
import io.github.testlens.selenium.auth.AuthStateManager;
import io.github.testlens.selenium.auth.AuthStateOptions;
import io.github.testlens.selenium.business.BusinessAssertionOptions;
import io.github.testlens.selenium.business.BusinessAssertions;
import io.github.testlens.selenium.evidence.ScreenshotCapture;
import io.github.testlens.selenium.evidence.ScreenshotCaptureOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureResult;
import io.github.testlens.selenium.evidence.ScreenshotCaptureStatus;
import io.github.testlens.selenium.evidence.VideoEvidence;
import io.github.testlens.selenium.evidence.VideoEvidenceOptions;
import io.github.testlens.selenium.evidence.VideoEvidenceResult;
import io.github.testlens.selenium.evidence.VideoEvidenceStatus;
import io.github.testlens.selenium.evidence.VisualRedactionOptions;
import io.github.testlens.selenium.locator.UiLocator;
import io.github.testlens.selenium.locator.UiLocatorSelectors;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.network.NetworkDiagnosticsResult;
import io.github.testlens.selenium.overlay.OverlayPolicy;
import io.github.testlens.selenium.overlay.OverlayPolicyExecutor;
import io.github.testlens.selenium.steps.UiStepError;
import io.github.testlens.selenium.steps.UiStepOptions;
import io.github.testlens.selenium.steps.UiStepResult;
import io.github.testlens.selenium.steps.UiStepScope;
import io.github.testlens.selenium.steps.UiStepStatus;


import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;



public final class JsOverlayDebug {

    @Getter
    private final WebDriver driver;
    @Getter
    private final OverlayConfig config;

    private final OverlayRootManager rootManager;
    private final HighlightActions highlightActions;
    private final TypingActions typingActions;
    private final SemanticHudPanel hudPanel;
    private final PageWaits pageWaits;
    private final PopupDetector popupDetector;
    private final ConfiguredSmartClickActions smartClickActions;
    private final SmartInputActions smartInputActions;
    private final ScrollActions scrollActions;
    private final AssertActions assertActions;
    private final TargetResolverActions targetResolverActions;
    private final ApiOverlayPanel apiPanel;
    private boolean waitHudInjected = false;
    private final Guards guards;
    private final OverlayLogger logger;
    private final RedactionPolicy redactionPolicy;
    private final UiLocatorOptions locatorOptions;
    private final VisualRedactionOptions visualRedaction;
    private volatile List<io.github.testlens.selenium.evidence.VisualMaskProvider> maskProviders = List.of();
    private final SessionTraceLogSink sessionTraceLogSink = new SessionTraceLogSink();
    private final HudLogSink hudLogSink = new HudLogSink();
    private OverlayPolicy overlayPolicy = OverlayPolicy.none();
    private UiTestLensSession session;
    private NetworkDiagnostics networkDiagnostics;
    private AuthStateManager authStateManager;
    private final String consumerOperationSession = java.util.UUID.randomUUID().toString();
    private final java.util.concurrent.atomic.AtomicLong consumerOperationSequence = new java.util.concurrent.atomic.AtomicLong();
    private final ThreadLocal<ConsumerOperationState> consumerOperation = new ThreadLocal<>();
    private final AtomicBoolean visualRuntimeTouched = new AtomicBoolean();
    private volatile boolean automaticTargetLabels = true;
    private final PageHealthGuard pageHealthGuard;

    // ======================================================================
    //  CTOR
    // ======================================================================



    public JsOverlayDebug(WebDriver driver) {
        this(driver, OverlayConfig.builder().build());
    }

    public JsOverlayDebug(WebDriver driver, OverlayConfig config) {
        this(driver, config, RedactionPolicy.defaults());
    }

    JsOverlayDebug(WebDriver driver, OverlayConfig config, RedactionPolicy redactionPolicy) {
        this(driver, config, redactionPolicy, UiLocatorOptions.defaults(), VisualRedactionOptions.defaults());
    }

    JsOverlayDebug(WebDriver driver, OverlayConfig config, RedactionPolicy redactionPolicy,
                   UiLocatorOptions locatorOptions) {
        this(driver, config, redactionPolicy, locatorOptions, VisualRedactionOptions.defaults());
    }

    JsOverlayDebug(WebDriver driver, OverlayConfig config, RedactionPolicy redactionPolicy,
                   UiLocatorOptions locatorOptions, VisualRedactionOptions visualRedaction) {
        this(driver, config, redactionPolicy, locatorOptions, visualRedaction, PageHealthOptions.defaults());
    }

    JsOverlayDebug(WebDriver driver, OverlayConfig config, RedactionPolicy redactionPolicy,
                   UiLocatorOptions locatorOptions, VisualRedactionOptions visualRedaction,
                   PageHealthOptions pageHealth) {
        this(driver, config, redactionPolicy, locatorOptions, createDefaultComponents(driver, config,
                OverlayLogger.from(UiTestLensLogger.builder().redactionPolicy(redactionPolicy).build())), visualRedaction,
                pageHealth);
    }

    private JsOverlayDebug(WebDriver driver, OverlayConfig config, RedactionPolicy redactionPolicy,
                           UiLocatorOptions locatorOptions, DefaultComponents components,
                           VisualRedactionOptions visualRedaction,
                           PageHealthOptions pageHealth) {
        this(driver, config, redactionPolicy, locatorOptions,
                components.apiPanel(), components.guards(), components.logger(), visualRedaction, pageHealth);
    }

    private JsOverlayDebug(WebDriver driver,
                           OverlayConfig config,
                           RedactionPolicy redactionPolicy,
                           UiLocatorOptions locatorOptions,
                           ApiOverlayPanel apiPanel,
                           Guards guards,
                           OverlayLogger logger,
                           VisualRedactionOptions visualRedaction,
                           PageHealthOptions pageHealth) {
        this.apiPanel = apiPanel;
        this.guards = guards;
        this.redactionPolicy = redactionPolicy == null ? RedactionPolicy.defaults() : redactionPolicy;
        this.locatorOptions = locatorOptions == null ? UiLocatorOptions.defaults() : locatorOptions;
        this.visualRedaction = visualRedaction == null ? VisualRedactionOptions.defaults() : visualRedaction;
        OverlayLogger baseLogger = logger != null ? logger : OverlayLogger.noop();
        this.logger = baseLogger.withSink(sessionTraceLogSink).withSink(hudLogSink);
        if (driver == null) {
            throw new IllegalArgumentException("driver must not be null");
        }
        if (config == null) {
            throw new IllegalArgumentException("config must not be null");
        }
        this.driver = driver;
        this.config = config;
        this.pageHealthGuard = new PageHealthGuard(driver, pageHealth, this.logger, this.redactionPolicy);

        BrowserScriptExecutor scriptExecutor = SeleniumOverlayFactory.scriptExecutor(driver);

        this.rootManager = new TrackingOverlayRootManager(scriptExecutor, config, visualRuntimeTouched);
        this.highlightActions = new HighlightActions(driver, rootManager, config, this.logger);
        this.typingActions = new TypingActions(driver, rootManager, config, this.logger);
        this.smartClickActions = new ConfiguredSmartClickActions(driver, config, rootManager, highlightActions, this.logger);
        this.smartInputActions = new SmartInputActions(driver, config, rootManager, typingActions, this.logger);
        this.hudPanel = new SemanticHudPanel(scriptExecutor, rootManager, config);
        this.hudLogSink.attach(this.hudPanel, driver, config.getHudOptions(),
                config.isEnabled() && config.isShowHudPanel(),
                this::automaticTargetLabelEnabled, this::redactObservationLabel);
        this.pageWaits = new ConfiguredPageWaits(driver, config, this.locatorOptions.timeout(),
                this.locatorOptions.pollInterval(), this.logger);
        this.popupDetector = new PopupDetector(driver, config, rootManager, highlightActions);
        this.scrollActions = new ScrollActions(driver, config, rootManager, this.logger);
        this.assertActions = new AssertActions(driver, rootManager, config, hudPanel, this.logger, highlightActions);
        this.targetResolverActions = new TargetResolverActions(driver, this.logger);
    }

    private static DefaultComponents createDefaultComponents(WebDriver driver, OverlayConfig config, OverlayLogger logger) {
        OverlayRootManager rootManager = SeleniumOverlayFactory.overlayRoot(driver, config);
        ApiOverlayPanel apiPanel = SeleniumOverlayFactory.apiOverlayPanel(driver, rootManager, config);
        return new DefaultComponents(apiPanel, new Guards(driver, logger), logger);
    }

    private record DefaultComponents(ApiOverlayPanel apiPanel, Guards guards, OverlayLogger logger) {}

    public void setOverlayPolicy(OverlayPolicy overlayPolicy) {
        this.overlayPolicy = overlayPolicy != null ? overlayPolicy : OverlayPolicy.none();
        this.smartClickActions.setOverlayPolicy(this.overlayPolicy);
    }

    public ActionabilityReport checkActionability(By locator, ActionabilityOptions options) {
        return actionabilityChecker().check(locator, options);
    }

    public ActionabilityReport checkActionability(WebElement element, ActionabilityOptions options) {
        return actionabilityChecker().check(element, options);
    }

    public UiLocator locator(By by) {
        return locator(by, "", locatorOptions);
    }

    public UiLocator locator(By by, String label) {
        return locator(by, label, locatorOptions);
    }

    public UiLocator locator(By by, UiLocatorOptions options) {
        return locator(by, "", options);
    }

    public UiLocator locator(By by, String label, UiLocatorOptions options) {
        return new UiLocator(driver, by, label, this, options, logger);
    }

    private UiLocator generatedLocator(By by, String displayLabel) {
        return UiLocator.withGeneratedDescription(driver, by, displayLabel, this, locatorOptions, logger);
    }


    public UiLocator getByTestId(String testId) {
        return getByTestId(testId, "");
    }

    public UiLocator getByTestId(String testId, String label) {
        return locator(By.cssSelector(UiLocatorSelectors.cssAttributeEquals("data-testid", testId)), label);
    }

    public UiLocator getByPlaceholder(String placeholder) {
        return generatedLocator(By.xpath("//*[@placeholder = " + UiLocatorSelectors.xpathLiteral(placeholder) + "]"),
                "placeholder: " + safeLabelValue(placeholder));
    }

    public UiLocator getByPlaceholder(String placeholder, String label) {
        return locator(By.xpath("//*[@placeholder = " + UiLocatorSelectors.xpathLiteral(placeholder) + "]"), label);
    }

    public UiLocator getByText(String text) {
        String literal = UiLocatorSelectors.xpathLiteral(text);
        return generatedLocator(By.xpath("//*[" + UiLocatorSelectors.normalizeSpaceExpression(".") + " = " + literal + "]"),
                "text: " + safeLabelValue(text));
    }

    public UiLocator getByText(String text, String label) {
        String literal = UiLocatorSelectors.xpathLiteral(text);
        return locator(By.xpath("//*[" + UiLocatorSelectors.normalizeSpaceExpression(".") + " = " + literal + "]"), label);
    }

    public UiLocator getByTextContaining(String text) {
        String literal = UiLocatorSelectors.xpathLiteral(text);
        return generatedLocator(By.xpath("//*[contains(" + UiLocatorSelectors.normalizeSpaceExpression(".") + ", " + literal + ")]"),
                "text contains: " + safeLabelValue(text));
    }

    public UiLocator getByTextContaining(String text, String label) {
        String literal = UiLocatorSelectors.xpathLiteral(text);
        return locator(By.xpath("//*[contains(" + UiLocatorSelectors.normalizeSpaceExpression(".") + ", " + literal + ")]"), label);
    }

    public UiLocator getByLabel(String labelText) {
        return generatedLocator(SemanticBy.label(labelText), "label: " + safeLabelValue(labelText));
    }

    public UiLocator getByLabel(String labelText, String label) {
        return locator(SemanticBy.label(labelText), label);
    }

    public UiLocator getByRole(String role) {
        return getByRole(role, "");
    }

    public UiLocator getByRole(String role, String accessibleName) {
        String label = accessibleName == null || accessibleName.isBlank()
                ? "role: " + safeLabelValue(role)
                : "role: " + safeLabelValue(role) + ", name: " + safeLabelValue(accessibleName);
        return generatedLocator(SemanticBy.role(role, accessibleName), label);
    }

    public UiLocator getByAltText(String altText) {
        return generatedLocator(SemanticBy.altText(altText), "alt: " + safeLabelValue(altText));
    }

    public UiLocator getByAltText(String altText, String label) {
        return locator(SemanticBy.altText(altText), label);
    }

    public UiExpect expect(By by) {
        return expect(locator(by));
    }

    public UiExpect expect(By by, String label) {
        return expect(locator(by, label));
    }

    public UiExpect expect(UiLocator locator) {
        return expect(locator, UiAssertionOptions.defaults());
    }

    public UiExpect expect(UiLocator locator, UiAssertionOptions options) {
        return locator.expect(options);
    }

    public UiPageExpect expectPage() {
        return expectPage(UiAssertionOptions.defaults());
    }

    public UiPageExpect expectPage(UiAssertionOptions options) {
        return new UiPageExpect(driver, options, logger, pageHealthGuard.facade());
    }

    /**
     * Returns the Page Health Guard API of this session. The guard runs automatically inside element lookups, waits
     * and assertions; use this API for manual inspection, expected error pages and temporary overrides.
     *
     * @return page health API
     * @since 0.6.0
     */
    public PageHealth pageHealth() {
        return pageHealthGuard.facade();
    }

    PageHealthGuard pageHealthGuard() {
        return pageHealthGuard;
    }

    /** Runs a page wait and lets the Page Health Guard classify its final failure. */
    private void pageWait(String operation, Runnable wait) {
        pageWaitResult(operation, () -> {
            wait.run();
            return null;
        });
    }

    private <T> T pageWaitResult(String operation, java.util.function.Supplier<T> wait) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("page wait")) {
            PageHealthGuard.Checkpoint checkpoint = pageHealthGuard.checkpoint(operation, "page", 0L);
            try {
                return wait.get();
            } catch (RuntimeException failure) {
                throw checkpoint.beforeFailure(failure);
            }
        }
    }

    public BusinessAssertions business(String subject) {
        return business(subject, BusinessAssertionOptions.defaults());
    }

    public BusinessAssertions business(String subject, BusinessAssertionOptions options) {
        return new BusinessAssertions(subject, options, logger);
    }

    public synchronized AuthStateManager auth() {
        if (authStateManager == null) {
            authStateManager = new AuthStateManager(driver, logger);
        }
        return authStateManager;
    }

    public AuthState captureAuthState(AuthStateOptions options) {
        return auth().captureState(options);
    }

    public AuthRestoreResult restoreAuthState(AuthState state, AuthRestoreOptions options) {
        return auth().restoreState(state, options);
    }

    public AuthRestoreResult restoreAuthState(Path path, AuthRestoreOptions options) {
        return auth().restoreState(path, options);
    }

    public NetworkDiagnostics network() {
        if (networkDiagnostics == null) {
            networkDiagnostics = new NetworkDiagnostics(driver, logger);
        }
        return networkDiagnostics;
    }

    public NetworkDiagnosticsResult attachNetworkLog(Path outputPath) {
        return network().attachToSession(requireSession(), outputPath);
    }

    public void attachSession(UiTestLensSession session) {
        this.session = session;
        this.sessionTraceLogSink.attach(session);
        this.hudLogSink.beginSession();
    }

    public Optional<UiTestLensSession> session() {
        return Optional.ofNullable(session);
    }

    public UiTestLensSession startSession(String name) {
        UiTestLensSession started = UiTestLensSession.start(name);
        attachSession(started);
        return started;
    }

    Optional<NetworkDiagnostics> networkDiagnosticsSnapshot() {
        return Optional.ofNullable(networkDiagnostics);
    }

    void stopNetworkDiagnostics() {
        NetworkDiagnostics current = networkDiagnostics;
        // Also when the capture is no longer started: a capture that failed while it was running still holds its
        // listeners and, for a remote session, its own BiDi connection. stop() releases them and is a no-op otherwise.
        if (current != null) {
            current.stop();
        }
    }

    UiTestLensSession startSession(String name,
                                   io.github.testlens.core.trace.RetryOutcomePolicy policy,
                                   int allowedRetries,
                                   RedactionPolicy redactionPolicy,
                                   io.github.testlens.core.trace.TraceRetentionOptions traceRetention,
                                   CommandHistoryOptions commandHistory) {
        UiTestLensSession started = UiTestLensSession.start(
                name, policy, allowedRetries, redactionPolicy, traceRetention, commandHistory);
        attachSession(started);
        return started;
    }

    public TraceArtifact attachScreenshot(String name, Path path) {
        return requireSession().attachScreenshot(name, path);
    }

    public TraceArtifact attachVideo(String name, Path path) {
        VideoEvidenceResult result = attachVideoFile(name, path);
        if (result.artifact() == null) {
            throw new IllegalStateException(result.message());
        }
        return result.artifact();
    }

    public TraceArtifact attachArtifact(TraceArtifact artifact) {
        return requireSession().attachArtifact(artifact);
    }

    public String exportTraceHtml() {
        return requireSession().exportHtml();
    }

    public String exportTraceHtml(TraceHtmlExportOptions options) {
        return requireSession().exportHtml(options);
    }

    public Path exportTraceHtml(Path outputPath) {
        return requireSession().exportHtml(outputPath);
    }

    public Path exportTraceHtml(Path outputPath, TraceHtmlExportOptions options) {
        return requireSession().exportHtml(outputPath, options);
    }

    public ScreenshotCaptureResult captureScreenshot(String name) {
        return captureScreenshot(name, ScreenshotCaptureOptions.defaults());
    }

    public ScreenshotCaptureResult captureScreenshot(String name, ScreenshotCaptureOptions options) {
        ScreenshotCaptureOptions.Builder masked = (options == null ? ScreenshotCaptureOptions.defaults() : options).toBuilder();
        maskProviders.forEach(masked::maskProvider);
        ScreenshotCaptureOptions effectiveOptions = masked.build();
        long started = System.nanoTime();
        emitScreenshotCaptureStarted(name, effectiveOptions);
        ScreenshotCaptureResult result;
        try (CommandContext.Mark ignoredMark = CommandContext.operation("screenshot")) {
            result = new ScreenshotCapture(driver, visualRedaction).capture(name, effectiveOptions, session);
        }
        emitScreenshotCaptureFinished(result, Duration.ofNanos(Math.max(0, System.nanoTime() - started)));
        return result;
    }

    public VideoEvidenceResult attachVideoFile(String name, Path path) {
        return attachVideoFile(name, path, VideoEvidenceOptions.defaults());
    }

    public VideoEvidenceResult attachVideoFile(String name, Path path, VideoEvidenceOptions options) {
        VideoEvidenceOptions effectiveOptions = options == null ? VideoEvidenceOptions.defaults() : options;
        VideoEvidenceResult result = new VideoEvidence().attachFile(name, path, effectiveOptions, session);
        emitVideoEvidenceResult(result);
        return result;
    }

    public VideoEvidenceResult attachVideoUrl(String name, String url) {
        return attachVideoUrl(name, url, VideoEvidenceOptions.defaults());
    }

    public VideoEvidenceResult attachVideoUrl(String name, String url, VideoEvidenceOptions options) {
        VideoEvidenceOptions effectiveOptions = options == null ? VideoEvidenceOptions.defaults() : options;
        VideoEvidenceResult result = new VideoEvidence().attachUrl(name, url, effectiveOptions, session);
        emitVideoEvidenceResult(result);
        return result;
    }

    public UiStepResult step(String name, Runnable body) {
        return step(name, UiStepOptions.defaults(), body);
    }

    public UiStepResult step(String name, UiStepOptions options, Runnable body) {
        UiStepScope scope = new UiStepScope(
                logger,
                this::setStep,
                message -> hudLog("info", message, null)
        );
        try {
            UiStepResult result = runStepWithDiagnostics(scope, name, options, body, session);
            captureFailedStepScreenshotIfNeeded(name, options, result, scope.lastOperationId());
            return result;
        } catch (RuntimeException | Error originalFailure) {
            captureFailedStepScreenshotBestEffort(name, options, originalFailure, scope.lastOperationId());
            throw originalFailure;
        }
    }

    private UiStepResult runStepWithDiagnostics(UiStepScope scope, String name, UiStepOptions options,
                                                Runnable body, UiTestLensSession capturedSession) {
        UiTestLensSession.DiagnosticStepScope diagnostic = null;
        try {
            if (capturedSession != null) diagnostic = capturedSession.openDiagnosticStepScope();
        } catch (RuntimeException | LinkageError | AssertionError ignored) {
            // Optional context must not change the existing step runner's exception behavior.
        }
        try {
            UiTestLensSession.DiagnosticStepScope captured = diagnostic;
            Runnable observedBody = body == null ? null : () -> {
                if (captured != null) captured.bodyStarted();
                body.run();
            };
            return scope.run(name, options, observedBody);
        } finally {
            if (diagnostic != null) diagnostic.close();
        }
    }

    /** The failed-step screenshot belongs to the step that failed, not to whatever runs when it is captured. */
    private static ScreenshotCaptureOptions failedStepOptions(UiStepOptions options, String stepOperationId) {
        ScreenshotCaptureOptions configured = options.screenshotCaptureOptions();
        ScreenshotCaptureOptions.Builder builder = (configured == null ? ScreenshotCaptureOptions.defaults() : configured).toBuilder();
        if (configured == null || configured.purpose().isEmpty()) builder.purpose("failed-step");
        if (configured == null || configured.operationId().isEmpty()) builder.operationId(stepOperationId);
        return builder.build();
    }

    private void captureFailedStepScreenshotBestEffort(String stepName, UiStepOptions options, Throwable originalFailure,
                                                       String stepOperationId) {
        UiStepOptions effectiveOptions = options == null ? UiStepOptions.defaults() : options;
        if (!effectiveOptions.captureScreenshotOnFailure()) return;
        try {
            ScreenshotCaptureResult result = captureScreenshot("failed-step-" + safeString(stepName),
                    failedStepOptions(effectiveOptions, stepOperationId));
            if (!result.isCaptured() && result.exception() != null) originalFailure.addSuppressed(result.exception());
        } catch (RuntimeException diagnosticFailure) {
            originalFailure.addSuppressed(diagnosticFailure);
        }
    }

    private void captureFailedStepScreenshotIfNeeded(String stepName, UiStepOptions options, UiStepResult result,
                                                     String stepOperationId) {
        UiStepOptions effectiveOptions = options == null ? UiStepOptions.defaults() : options;
        if (!effectiveOptions.captureScreenshotOnFailure() || result == null || result.status() != UiStepStatus.FAILED) {
            return;
        }
        try {
            ScreenshotCaptureResult screenshot = captureScreenshot("failed-step-" + safeString(stepName),
                    failedStepOptions(effectiveOptions, stepOperationId));
            if (!screenshot.isCaptured() && screenshot.exception() != null && result.failure() != null && result.failure().cause() != null) {
                result.failure().cause().addSuppressed(screenshot.exception());
            }
        } catch (RuntimeException screenshotFailure) {
            if (result.failure() != null && result.failure().cause() != null) {
                result.failure().cause().addSuppressed(screenshotFailure);
            }
        }
    }

    private UiTestLensSession requireSession() {
        if (session == null) {
            throw new IllegalStateException("No UiTestLensSession attached");
        }
        return session;
    }

    void emitConsumerOperation(String action,
                               String description,
                               UiTestLensStatus status,
                               UiTestLensLogLevel level,
                               Throwable failure) {
        emitNativeOperation(action, description, status, level, TargetDescriptor.none(), failure);
    }

    /** The history that facade calls are recorded in, or {@code null} when the driver itself is observed. */
    CommandTimeline facadeTimeline() {
        UiTestLensSession current = session;
        if (current == null) return null;
        CommandTimeline timeline = current.commandTimeline();
        return timeline.coverage().effective() == CommandCaptureMode.FACADE && observationActive() ? timeline : null;
    }

    RedactionPolicy redactionPolicy() { return redactionPolicy; }

    /** Live presentation. The scripts of the test and of Lens operations do not go through here. */
    private Object overlayScript(String script, Object... arguments) {
        try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("overlay")) {
            return ((JavascriptExecutor) driver).executeScript(script, arguments);
        }
    }

    boolean observationActive() {
        UiTestLensSession current = session;
        return current != null && current.metadata().status() == io.github.testlens.core.trace.TraceStatus.STARTED;
    }

    void configureMaskProviders(List<io.github.testlens.selenium.evidence.VisualMaskProvider> providers) {
        maskProviders = List.copyOf(providers);
    }

    void configureAutomaticTargetLabels(boolean enabled) {
        automaticTargetLabels = enabled;
    }

    boolean automaticTargetLabelEnabled() {
        return automaticTargetLabels && observationActive() && config.isEnabled() && config.isShowHudPanel();
    }

    void emitNativeOperation(String action,
                             String description,
                             UiTestLensStatus status,
                             UiTestLensLogLevel level,
                             TargetDescriptor target,
                             Throwable failure) {
        try {
            description = description == null ? null : redactObservationLabel(description);
            target = redactObservationTarget(target);
            ConsumerOperationState operation = consumerOperation.get();
            if (status == UiTestLensStatus.STARTED || operation == null) {
                operation = new ConsumerOperationState(consumerOperationSession + ":"
                        + consumerOperationSequence.incrementAndGet(), System.nanoTime());
                consumerOperation.set(operation);
            }
            UiTestLensLogEntry.Builder builder = UiTestLensLogEntry.builder()
                    .level(level)
                    .eventType(UiTestLensEventType.ACTION)
                    .status(status)
                    .message(description == null ? action : description)
                    .action(action)
                    .target(target == null ? TargetDescriptor.none() : target)
                    .metadata("description", description == null ? "" : description)
                    .metadata("operationId", operation.id())
                    .metadata("mechanism", action != null && action.contains("execute") ? "JavaScript" : "Selenium")
                    .metadata("testlens.internal.captureSourceLocation", "true")
                    .throwable(failure);
            if (status == UiTestLensStatus.PASSED || status == UiTestLensStatus.FAILED) {
                builder.metadata("durationMs", String.valueOf(Math.max(0L,
                        (System.nanoTime() - operation.startedNanos()) / 1_000_000L)));
            }
            logger.emit(builder.build());
            if (status == UiTestLensStatus.PASSED || status == UiTestLensStatus.FAILED) consumerOperation.remove();
        } catch (RuntimeException ignored) {
            // Trace/HUD presentation is observability and cannot alter the browser operation.
        }
    }

    void emitNativeTechnical(String action, String description, TargetDescriptor target, Throwable failure,
                             Map<String, String> observationMetadata) {
        if (!observationActive()) return;
        try {
            description = description == null ? null : redactObservationLabel(description);
            target = redactObservationTarget(target);
            UiTestLensLogEntry.Builder builder = UiTestLensLogEntry.builder()
                    .level(UiTestLensLogLevel.DEBUG)
                    .eventType(UiTestLensEventType.LOCATOR_RESOLVE_PASSED)
                    .status(UiTestLensStatus.INFO)
                    .message(description == null ? action : description)
                    .action(action)
                    .target(target == null ? TargetDescriptor.none() : target)
                    .metadata("observerOutcome", failure == null ? "returned" : "threw")
                    .metadata("exceptionType", failure == null ? "" : failure.getClass().getName());
            if (observationMetadata != null && !observationMetadata.isEmpty()) {
                builder.metadata("testlens.internal.captureSourceLocation", "true");
                observationMetadata.forEach(builder::metadata);
            }
            logger.emit(builder.build());
        } catch (RuntimeException ignored) {
            // Observation diagnostics are best effort and never change Selenium behavior.
        }
    }

    private record ConsumerOperationState(String id, long startedNanos) {}

    private ActionabilityChecker actionabilityChecker() {
        OverlayPolicyExecutor policyExecutor = overlayPolicy == null || overlayPolicy.isEmpty()
                ? null
                : new OverlayPolicyExecutor(driver, overlayPolicy, logger);
        return new ActionabilityChecker(driver, policyExecutor, logger);
    }

    private static String safeLabelValue(String value) {
        String input = SemanticBy.normalizeText(value);
        return input.length() <= 80 ? input : input.substring(0, 77) + "...";
    }

    // ======================================================================
    //  HUD
    // ======================================================================

    /** Initializes the HUD with test name and pipeline ID. */
    public void initHud(String testName, String pipelineId) {
        visualRuntimeTouched.set(true);
        hudPanel.init(redact(testName), redact(pipelineId));
    }

    /** Updates the description of the current step in the HUD. */
    public void setStep(String stepDescription) {
        hudPanel.updateStep(redact(stepDescription));
        emit(UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.STEP)
                .status(UiTestLensStatus.INFO)
                .message(stepDescription)
                .step(stepDescription)
                .action("hud.setStep")
                .build());
    }

    public void hudLog(String level, String message, String timestamp) {
        hudLogEntry(level, message, timestamp, null);
    }

    /**
     * Adds a user-authored HUD message with an optional decorative category icon.
     * Null, empty, and blank icons use the default USER icon.
     *
     * @since 0.4.0
     */
    public void hudLog(String level, String message, String timestamp, String icon) {
        hudLogEntry(level, message, timestamp, icon);
    }

    private void hudLogEntry(String level, String message, String timestamp, String icon) {
        Instant eventTimestamp = hudTimestamp(timestamp);
        String canonicalTimestamp = eventTimestamp.toString();
        UiTestLensLogEntry.Builder entry = UiTestLensLogEntry.builder()
                .timestamp(eventTimestamp)
                .level(toLogLevel(level))
                .eventType(UiTestLensEventType.HUD)
                .status(toStatus(level))
                .message(message)
                .action("hud.log")
                .metadata("hudLevel", safeString(level))
                .metadata("timestamp", canonicalTimestamp);
        if (icon != null && !icon.isBlank()) {
            entry.metadata(HudEventSemantics.USER_ICON_METADATA, icon);
        }
        emit(entry.build());
    }

    private static Instant hudTimestamp(String value) {
        if (value != null && !value.isBlank()) {
            try {
                return Instant.parse(value.trim());
            } catch (DateTimeParseException ignored) {
                // Labels and local/ambiguous date strings are not timestamps. Assign one instant below.
            }
        }
        return Instant.now();
    }

    private void emit(UiTestLensLogEntry entry) {
        try {
            logger.emit(entry);
        } catch (Exception ignored) {}
    }

    private void emitScreenshotCaptureStarted(String name, ScreenshotCaptureOptions options) {
        emit(UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.SCREENSHOT_CAPTURE_STARTED)
                .status(UiTestLensStatus.STARTED)
                .message("Screenshot capture started")
                .action("screenshot.capture")
                .metadata("name", safeString(name))
                .metadata("outputDirectory", options == null ? "" : options.outputDirectory().toString())
                .metadata("requestedMode", options == null ? "" : options.captureMode().name())
                .build());
    }

    private void emitScreenshotCaptureFinished(ScreenshotCaptureResult result, Duration elapsed) {
        if (result == null) {
            return;
        }
        boolean captured = result.status() == ScreenshotCaptureStatus.CAPTURED;
        emit(UiTestLensLogEntry.builder()
                .level(captured ? UiTestLensLogLevel.INFO : UiTestLensLogLevel.ERROR)
                .eventType(captured ? UiTestLensEventType.SCREENSHOT_CAPTURE_PASSED : UiTestLensEventType.SCREENSHOT_CAPTURE_FAILED)
                .status(captured ? UiTestLensStatus.PASSED : UiTestLensStatus.FAILED)
                .message(result.message())
                .action("screenshot.capture")
                .metadata("name", result.name())
                .metadata("path", result.path() == null ? "" : result.path().toString())
                .metadata("requestedMode", result.requestedMode().name())
                .metadata("capturedMode", result.capturedMode() == null ? "" : result.capturedMode().name())
                .metadata("captureStatus", result.status().name())
                .metadata("artifactStatus", result.artifactStatus().name())
                .metadata("width", String.valueOf(result.width()))
                .metadata("height", String.valueOf(result.height()))
                .metadata("tileCount", String.valueOf(result.tileCount()))
                .metadata("durationMs", String.valueOf(elapsed.toMillis()))
                .metadata("limitReason", result.message().contains("maxPixelCount") || result.message().contains("maxTileCount")
                        ? result.message() : "")
                .throwable(result.exception())
                .build());
    }

    private void emitVideoEvidenceResult(VideoEvidenceResult result) {
        if (result == null) {
            return;
        }
        boolean attached = result.status() == VideoEvidenceStatus.ATTACHED;
        boolean skipped = result.status() == VideoEvidenceStatus.SKIPPED;
        UiTestLensEventType eventType = attached
                ? UiTestLensEventType.VIDEO_ATTACHED
                : skipped ? UiTestLensEventType.VIDEO_ATTACH_SKIPPED : UiTestLensEventType.VIDEO_ATTACH_FAILED;
        UiTestLensStatus status = attached
                ? UiTestLensStatus.PASSED
                : skipped ? UiTestLensStatus.SKIPPED : UiTestLensStatus.FAILED;
        UiTestLensLogLevel level = attached
                ? UiTestLensLogLevel.INFO
                : skipped ? UiTestLensLogLevel.WARN : UiTestLensLogLevel.ERROR;
        emit(UiTestLensLogEntry.builder()
                .level(level)
                .eventType(eventType)
                .status(status)
                .message(result.message())
                .action("video.attach")
                .metadata("name", result.name())
                .metadata("source", result.source().name())
                .metadata("path", result.path() == null ? "" : result.path().toString())
                .metadata("url", videoUrlPreview(result.url()))
                .throwable(result.exception())
                .build());
    }

    private static String videoUrlPreview(String url) {
        String safe = safeString(url);
        int query = safe.indexOf('?');
        String withoutQuery = query >= 0 ? safe.substring(0, query) : safe;
        return withoutQuery.length() <= 160 ? withoutQuery : withoutQuery.substring(0, 157) + "...";
    }

    private static UiTestLensLogLevel toLogLevel(String level) {
        String normalized = safeString(level).toLowerCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case "trace" -> UiTestLensLogLevel.TRACE;
            case "debug" -> UiTestLensLogLevel.DEBUG;
            case "warn", "warning" -> UiTestLensLogLevel.WARN;
            case "error", "failed", "fail" -> UiTestLensLogLevel.ERROR;
            default -> UiTestLensLogLevel.INFO;
        };
    }

    private static UiTestLensStatus toStatus(String level) {
        String normalized = safeString(level).toLowerCase(java.util.Locale.ROOT);
        return switch (normalized) {
            case "success", "done", "passed", "pass" -> UiTestLensStatus.PASSED;
            case "warn", "warning" -> UiTestLensStatus.WARN;
            case "error", "failed", "fail" -> UiTestLensStatus.FAILED;
            default -> UiTestLensStatus.INFO;
        };
    }

    private static String safeString(String value) {
        return value == null ? "" : value;
    }

    private static final class SessionTraceLogSink implements UiTestLensLogSink {
        private volatile TraceLogSink delegate;

        void attach(UiTestLensSession session) {
            this.delegate = session == null ? null : new TraceLogSink(session);
        }

        @Override
        public void accept(UiTestLensLogEntry entry) {
            TraceLogSink current = delegate;
            if (current != null) {
                current.accept(entry);
            }
        }
    }

    static final class HudLogSink implements UiTestLensLogSink {
        private static final long COMPATIBILITY_REFRESH_NANOS = java.time.Duration.ofSeconds(5).toNanos();
        private static final int MAX_OPERATION_BATCH_ENTRIES = 64;
        private static final int MAX_DEFERRED_ENTRIES = 250;
        private static final int MAX_BUFFERED_BYTES = 262_144;
        private volatile HudPanel hud;
        private volatile WebDriver driver;
        private volatile io.github.testlens.hud.HudOptions options;
        private volatile boolean renderingEnabled;
        private java.util.function.BooleanSupplier automaticTargetLabelEnabled = () -> false;
        private java.util.function.UnaryOperator<String> labelRedactor = value -> value;
        private volatile SourceFileResolver sourceResolver;
        private volatile boolean localDriver;
        private volatile Path sourceNavigationExecutionRoot = Path.of("").toAbsolutePath().normalize();
        private volatile Optional<IntellijProjectContext> intellijProject = Optional.empty();
        private final SourceNavigationCompatibilityProbe compatibilityProbe;
        private volatile SourceNavigationCompatibility compatibility;
        private volatile long compatibilityCheckedAt;
        private volatile String publishedCompatibilityFingerprint;
        private static final java.util.logging.Logger SOURCE_NAVIGATION_LOGGER =
                java.util.logging.Logger.getLogger("io.github.testlens.source-navigation");
        private final java.util.Queue<UiTestLensLogEntry> deferredDuringAlert = new java.util.concurrent.ConcurrentLinkedQueue<>();
        private final java.util.concurrent.atomic.AtomicInteger deferredBytes = new java.util.concurrent.atomic.AtomicInteger();
        private final java.util.concurrent.atomic.AtomicLong sessionGeneration = new java.util.concurrent.atomic.AtomicLong();
        private final ThreadLocal<OperationBatch> operationBatch = ThreadLocal.withInitial(OperationBatch::new);

        HudLogSink() { this(SourceNavigationCompatibilityProbe.system()); }

        HudLogSink(SourceNavigationCompatibilityProbe compatibilityProbe) {
            this.compatibilityProbe = compatibilityProbe;
        }

        void attach(HudPanel hud, WebDriver driver, io.github.testlens.hud.HudOptions options) {
            attach(hud, driver, options, true);
        }

        void attach(HudPanel hud, WebDriver driver, io.github.testlens.hud.HudOptions options,
                    boolean renderingEnabled) {
            attach(hud, driver, options, renderingEnabled, () -> false, value -> value);
        }

        void attach(HudPanel hud, WebDriver driver, io.github.testlens.hud.HudOptions options,
                    boolean renderingEnabled, java.util.function.BooleanSupplier labelEnabled,
                    java.util.function.UnaryOperator<String> redactor) {
            this.hud = hud;
            this.driver = driver;
            this.options = options;
            this.renderingEnabled = renderingEnabled;
            this.automaticTargetLabelEnabled = labelEnabled == null ? () -> false : labelEnabled;
            this.labelRedactor = redactor == null ? value -> value : redactor;
            this.sourceNavigationExecutionRoot = Path.of("").toAbsolutePath().normalize();
            this.intellijProject = options == null ? Optional.empty()
                    : IntellijProjectContext.resolve(options.sourceNavigation(), sourceNavigationExecutionRoot);
            Path resolutionRoot = intellijProject.map(IntellijProjectContext::root)
                    .orElse(sourceNavigationExecutionRoot);
            this.sourceResolver = options != null && options.sourceNavigation().enabled()
                    ? new SourceFileResolver(resolutionRoot, options.sourceNavigation().sourceRoots()) : null;
            this.localDriver = LocalWebDriverDetector.isLocal(driver);
            this.compatibility = options == null || !options.sourceNavigation().enabled() ? null
                    : compatibilityProbe.assess(options.sourceNavigation(), sourceNavigationExecutionRoot);
            this.compatibilityCheckedAt = System.nanoTime();
            this.publishedCompatibilityFingerprint = null;
            logCompatibility(compatibility);
        }

        void beginSession() {
            sessionGeneration.incrementAndGet();
            operationBatch.remove();
            deferredDuringAlert.clear();
            deferredBytes.set(0);
        }

        @Override
        public void accept(UiTestLensLogEntry entry) {
            HudPanel current = hud;
            if (current == null || entry == null || !renderingEnabled) return;
            // HUD rendering issues browser commands. A canceled thread must not issue further browser commands
            // for presentation only; the trace still receives the entry through its own sink.
            if (Thread.currentThread().isInterrupted()) return;
            try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("hud")) {
                render(current, entry);
            }
        }

        private void render(HudPanel current, UiTestLensLogEntry entry) {
            HudEventSemantics semantics = HudEventSemantics.from(entry);
            if (!semanticVisible(options, entry, semantics)) return;
            if (!eventVisible(options, entry.eventType())) return;
            if (isRawNetworkEntry(entry.eventType())
                    && "false".equalsIgnoreCase(entry.metadata().get("hudVisible"))) return;
            OperationBatch batch = currentBatch();
            if (operationTargetUpdate(entry)) {
                batch.updateTarget(entry.target());
                flushPending(current, batch);
                deliver(current, List.of(entry));
                return;
            }
            if (startsOperation(semantics)) {
                flushPending(current, batch);
                deliver(current, List.of(entry));
                batch.start(semantics.operationId(), entry.action(), entry.target());
                return;
            }
            if (batch.active()) {
                if (endsOperation(batch, semantics)) {
                    batch.add(entry);
                    flushPending(current, batch);
                    batch.clear();
                    return;
                }
                if (requiresImmediateDelivery(semantics)) {
                    batch.add(entry);
                    flushPending(current, batch);
                    return;
                }
                if (batch.canAdd(entry)) {
                    batch.add(entry);
                    return;
                }
                flushPending(current, batch);
                if (estimatedBytes(entry) > MAX_BUFFERED_BYTES) deliver(current, List.of(entry));
                else batch.add(entry);
                return;
            }
            deliver(current, List.of(entry));
        }

        private OperationBatch currentBatch() {
            OperationBatch current = operationBatch.get();
            long generation = sessionGeneration.get();
            if (current.generation != generation) current.reset(generation);
            return current;
        }

        private static boolean startsOperation(HudEventSemantics semantics) {
            return semantics != null && !semantics.operationId().isBlank()
                    && "RUNNING".equals(semantics.phase())
                    && ("ACTION".equals(semantics.category()) || "ASSERTION".equals(semantics.category()));
        }

        private static boolean operationTargetUpdate(UiTestLensLogEntry entry) {
            return entry != null && "true".equals(entry.metadata()
                    .get("testlens.internal.hud.operationTargetUpdate"));
        }

        private static boolean endsOperation(OperationBatch batch, HudEventSemantics semantics) {
            return semantics != null && batch.operationId.equals(semantics.operationId())
                    && ("PASSED".equals(semantics.phase()) || "FAILED".equals(semantics.phase()));
        }

        private static boolean requiresImmediateDelivery(HudEventSemantics semantics) {
            return semantics != null && ("USER".equals(semantics.category())
                    || "WARNING".equals(semantics.phase()) || "FAILED".equals(semantics.phase())
                    || "RETRYING".equals(semantics.phase()));
        }

        private void flushPending(HudPanel hud, OperationBatch batch) {
            if (batch.entries.isEmpty()) return;
            List<UiTestLensLogEntry> ready = List.copyOf(batch.entries);
            batch.entries.clear();
            batch.bytes = 0;
            deliver(hud, ready);
        }

        private void deliver(HudPanel current, List<UiTestLensLogEntry> entries) {
            if (entries == null || entries.isEmpty()) return;
            // Executing JavaScript while a modal prompt is open can apply the driver's
            // unhandled-prompt policy (including dismissing the prompt). Probe first so HUD
            // rendering remains observational and cannot change the browser operation.
            AlertProbe alertProbe = probeAlert();
            if (alertProbe == AlertProbe.OPEN) {
                entries.forEach(this::deferDuringAlert);
                return;
            }
            if (alertProbe == AlertProbe.UNAVAILABLE) return;
            // Retry only the entries that were queued before this accept call. If a prompt
            // appears concurrently and append requeues an entry, leave it for a later event
            // instead of cycling forever in this call.
            int deferredCount = Math.min(MAX_DEFERRED_ENTRIES, deferredDuringAlert.size());
            List<UiTestLensLogEntry> ready = new ArrayList<>(deferredCount + entries.size());
            for (int index = 0; index < deferredCount; index++) {
                UiTestLensLogEntry deferred = deferredDuringAlert.poll();
                if (deferred == null) break;
                deferredBytes.updateAndGet(value -> Math.max(0, value - estimatedBytes(deferred)));
                ready.add(deferred);
            }
            ready.addAll(entries);
            appendBatch(current, ready);
        }

        private void deferDuringAlert(UiTestLensLogEntry entry) {
            int size = estimatedBytes(entry);
            deferredDuringAlert.add(entry);
            deferredBytes.addAndGet(size);
            while (deferredDuringAlert.size() > MAX_DEFERRED_ENTRIES
                    || deferredBytes.get() > MAX_BUFFERED_BYTES) {
                UiTestLensLogEntry evicted = deferredDuringAlert.poll();
                if (evicted == null) break;
                deferredBytes.updateAndGet(value -> Math.max(0, value - estimatedBytes(evicted)));
            }
        }

        private AlertProbe probeAlert() {
            WebDriver currentDriver = driver;
            if (currentDriver == null) return AlertProbe.CLEAR;
            try {
                WebDriver.TargetLocator target = currentDriver.switchTo();
                return target != null && target.alert() != null ? AlertProbe.OPEN : AlertProbe.CLEAR;
            } catch (org.openqa.selenium.NoAlertPresentException ignored) {
                return AlertProbe.CLEAR;
            } catch (RuntimeException ignored) {
                return AlertProbe.UNAVAILABLE;
            }
        }

        private enum AlertProbe { CLEAR, OPEN, UNAVAILABLE }

        private static boolean isRawNetworkEntry(UiTestLensEventType eventType) {
            return eventType == UiTestLensEventType.NETWORK_REQUEST_RECORDED
                    || eventType == UiTestLensEventType.NETWORK_RESPONSE_RECORDED
                    || eventType == UiTestLensEventType.NETWORK_FAILURE_RECORDED
                    || eventType == UiTestLensEventType.NETWORK_BODY_RECORDED;
        }

        private static boolean semanticVisible(io.github.testlens.hud.HudOptions options,
                                               UiTestLensLogEntry entry,
                                               HudEventSemantics semantics) {
            if ("poll".equals(entry.metadata().get("retryKind"))) return false;
            if (!semantics.technical() || "WARNING".equals(semantics.phase())) return true;
            return options != null && options.preset() == io.github.testlens.hud.HudPreset.DEBUG;
        }

        private static boolean eventVisible(io.github.testlens.hud.HudOptions options, UiTestLensEventType type) {
            if (options == null) return true;
            String name = type.name();
            if (name.startsWith("NETWORK_") && !options.showNetwork()) return false;
            if ((type == UiTestLensEventType.LOCATOR_RETRY || type == UiTestLensEventType.ASSERTION_RETRY)
                    && !options.showRetries()) return false;
            if ((type == UiTestLensEventType.WAIT || name.startsWith("NETWORK_WAIT_")) && !options.showWaits()) return false;
            return !(name.startsWith("ASSERTION_") || name.startsWith("BUSINESS_ASSERTION_")
                    || name.startsWith("NETWORK_ASSERTION_")) || options.showAssertions();
        }

        private void appendBatch(HudPanel hud, List<UiTestLensLogEntry> entries) {
            if (entries == null || entries.isEmpty()) return;
            refreshCompatibilityIfNeeded();
            List<SemanticHudPanel.SemanticEntry> prepared = new ArrayList<>(entries.size());
            for (UiTestLensLogEntry entry : entries) {
                HudEventSemantics semantics = HudEventSemantics.from(entry);
                prepared.add(prepare(hud, entry, semantics));
            }
            if (hud instanceof SemanticHudPanel semanticHud) {
                SemanticHudPanel.AppendResult result = semanticHud.appendSemanticBatch(prepared);
                if (result == SemanticHudPanel.AppendResult.DEFERRED_BY_ALERT) {
                    entries.forEach(this::deferDuringAlert);
                }
                return;
            }
            for (SemanticHudPanel.SemanticEntry item : prepared) {
                UiTestLensLogEntry entry = item.entry();
                if (item.sourceLabel() == null && item.navigationTarget() == null) {
                    hud.appendLog(entry.level().name().toLowerCase(java.util.Locale.ROOT), item.message(), entry.timestamp().toString());
                } else {
                    hud.appendLog(entry.level().name().toLowerCase(java.util.Locale.ROOT), item.message(), entry.timestamp().toString(),
                            entry.eventType().name(), item.sourceLabel(), item.navigationTarget());
                }
            }
        }

        private SemanticHudPanel.SemanticEntry prepare(HudPanel hud, UiTestLensLogEntry entry,
                                                        HudEventSemantics semantics) {
            String description = entry.metadata().getOrDefault("description", "");
            String action = entry.action() == null ? "" : entry.action();
            TargetDescriptor presentationTarget = currentBatch().target(semantics.operationId(), entry.target());
            String message = hudMessage(entry, semantics, action, description, presentationTarget);
            String sourceLabel = entry.sourceLocation().map(io.github.testlens.core.logging.SourceLocation::displayName).orElse(null);
            String navigationTarget = null;
            Optional<Path> resolved = Optional.empty();
            if (localDriver && sourceResolver != null && options != null) {
                Optional<io.github.testlens.core.logging.SourceLocation> sourceLocation = entry.sourceLocation();
                resolved = sourceLocation.flatMap(sourceResolver::resolve);
                navigationTarget = resolved.flatMap(path -> IdeNavigationUriProvider.target(
                        options.sourceNavigation(), path, sourceLocation.orElseThrow().lineNumber(), null,
                        sourceNavigationExecutionRoot)).orElse(null);
                String requestedTarget = navigationTarget;
                Path resolvedPath = resolved.orElse(null);
                SOURCE_NAVIGATION_LOGGER.fine(() -> sourceNavigationDiagnostic(
                        options.sourceNavigation().ide().name(), sourceLabel, resolvedPath,
                        sourceLocation.map(io.github.testlens.core.logging.SourceLocation::lineNumber).orElse(0),
                        null, intellijProject.map(IntellijProjectContext::name).orElse("<unresolved>"),
                        requestedTarget));
            }
            SourceNavigationCompatibility effectiveCompatibility = compatibility;
            if (sourceLabel != null && resolved.isEmpty() && effectiveCompatibility != null) {
                effectiveCompatibility = effectiveCompatibility.sourceUnresolved(sourceLabel);
            }
            if (publishedCompatibilityFingerprint == null || sourceLabel != null) {
                publishCompatibilityIfChanged(hud, effectiveCompatibility);
            }
            return new SemanticHudPanel.SemanticEntry(entry, message, sourceLabel, navigationTarget, semantics);
        }

        private static int estimatedBytes(UiTestLensLogEntry entry) {
            if (entry == null) return 0;
            int total = utf8Length(entry.message()) + utf8Length(entry.action());
            for (var item : entry.metadata().entrySet()) {
                total += utf8Length(item.getKey()) + utf8Length(item.getValue());
            }
            return Math.max(1, total);
        }

        private static int utf8Length(String value) {
            return value == null ? 0 : value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
        }

        private final class OperationBatch {
            private long generation = sessionGeneration.get();
            private String operationId = "";
            private final List<UiTestLensLogEntry> entries = new ArrayList<>();
            private int bytes;
            private String action = "";
            private TargetDescriptor presentationTarget = TargetDescriptor.none();
            private boolean automaticLabelAttempted;

            private boolean active() { return !operationId.isBlank(); }
            private void start(String value, String operationAction, TargetDescriptor target) {
                operationId = value;
                action = operationAction == null ? "" : operationAction;
                presentationTarget = target == null ? TargetDescriptor.none() : target;
                automaticLabelAttempted = false;
                entries.clear();
                bytes = 0;
            }
            private void add(UiTestLensLogEntry entry) {
                entries.add(entry);
                bytes += estimatedBytes(entry);
            }
            private boolean canAdd(UiTestLensLogEntry entry) {
                return entries.size() < MAX_OPERATION_BATCH_ENTRIES
                        && bytes + estimatedBytes(entry) <= MAX_BUFFERED_BYTES;
            }
            private void updateTarget(TargetDescriptor target) {
                if (target != null) presentationTarget = target;
            }
            private TargetDescriptor target(String candidateOperation, TargetDescriptor fallback) {
                return active() && operationId.equals(candidateOperation) ? presentationTarget : fallback;
            }
            private void clear() {
                operationId = "";
                action = "";
                presentationTarget = TargetDescriptor.none();
                automaticLabelAttempted = false;
                entries.clear();
                bytes = 0;
            }
            private void reset(long value) { generation = value; clear(); }
        }

        private static String hudMessage(UiTestLensLogEntry entry,
                                         HudEventSemantics semantics,
                                         String action,
                                         String description,
                                         TargetDescriptor presentationTarget) {
            if ("ASSERTION".equals(semantics.category()) && "RUNNING".equals(semantics.phase())) {
                String assertion = entry.metadata().getOrDefault("assertion", action);
                String locator = entry.metadata().getOrDefault("locator", "");
                return locator.isBlank() ? assertion : assertion + " · " + locator;
            }
            if ("ACTION".equals(semantics.category())) {
                String actionLabel = actionLabel(action);
                TargetDescriptor target = presentationTarget == null ? entry.target() : presentationTarget;
                String human = safe(target.label());
                String locator = safe(target.selector());
                String targetPresentation = joinTarget(human, locator);
                if (safe(action).isBlank() && targetPresentation.isBlank()) return entry.message();
                return targetPresentation.isBlank() ? actionLabel : actionLabel + " :: " + targetPresentation;
            }
            if (!description.isBlank()) return action.isBlank() ? description : action + ": " + description;
            return entry.message();
        }

        private static String joinTarget(String human, String locator) {
            if (human.isBlank()) return locator;
            if (locator.isBlank() || human.equals(locator)) return human;
            return human + " :: " + locator;
        }

        private static String safe(String value) { return value == null ? "" : value.trim(); }

        private static String actionLabel(String action) {
            String value = safe(action);
            int separator = value.lastIndexOf('.');
            if (separator >= 0) value = value.substring(separator + 1);
            return switch (value) {
                case "click" -> "Click";
                case "fill", "sendKeys" -> "Fill";
                case "clear" -> "Clear";
                case "submit" -> "Submit";
                case "executeScript" -> "Execute script";
                case "executeAsyncScript" -> "Execute async script";
                default -> value.isBlank() ? "Action"
                        : Character.toUpperCase(value.charAt(0)) + value.substring(1);
            };
        }

        private void enrichCurrentOperationTarget(WebElement element) {
            try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("hud")) {
                if (element == null || !automaticTargetLabelEnabled.getAsBoolean()) return;
                OperationBatch batch = currentBatch();
                if (!batch.active() || batch.automaticLabelAttempted
                        || (batch.presentationTarget.label() != null && !batch.presentationTarget.label().isBlank())) return;
                batch.automaticLabelAttempted = true;
                String label;
                try {
                    label = labelRedactor.apply(element.getAccessibleName());
                } catch (RuntimeException ignored) {
                    return;
                }
                if (label == null || label.isBlank()) return;
                TargetDescriptor updated = new TargetDescriptor(batch.presentationTarget.selector(), label.trim(),
                        batch.presentationTarget.tagName(), batch.presentationTarget.text(),
                        Map.of("labelProvenance", "AUTO_ACCESSIBLE_NAME"));
                accept(UiTestLensLogEntry.builder()
                        .level(UiTestLensLogLevel.INFO)
                        .eventType(UiTestLensEventType.ACTION)
                        .status(UiTestLensStatus.STARTED)
                        .message(batch.action)
                        .action(batch.action)
                        .target(updated)
                        .metadata("operationId", batch.operationId)
                        .metadata("testlens.internal.hud.operationTargetUpdate", "true")
                        .build());
            }
        }

        private void refreshCompatibilityIfNeeded() {
            if (options == null || !options.sourceNavigation().enabled()) return;
            boolean requested = consumeCompatibilityRetryRequest();
            long now = System.nanoTime();
            if (!requested && now - compatibilityCheckedAt < COMPATIBILITY_REFRESH_NANOS) return;
            SourceNavigationCompatibility refreshed = compatibilityProbe.assess(
                    options.sourceNavigation(), sourceNavigationExecutionRoot);
            compatibilityCheckedAt = now;
            if (compatibility == null || !compatibility.fingerprint().equals(refreshed.fingerprint())) {
                compatibility = refreshed;
                publishedCompatibilityFingerprint = null;
                logCompatibility(refreshed);
            } else if (requested) {
                publishedCompatibilityFingerprint = null;
            }
        }

        private boolean consumeCompatibilityRetryRequest() {
            if (!(driver instanceof JavascriptExecutor executor)) return false;
            try {
                Object value = executor.executeScript(HudPanelJs.bridgeScript()
                        + "return !!(hud && hud.consumeSourceNavigationCompatibilityRetry"
                        + " && hud.consumeSourceNavigationCompatibilityRetry());");
                return Boolean.TRUE.equals(value);
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        private void publishCompatibilityIfChanged(HudPanel hud, SourceNavigationCompatibility value) {
            if (value == null || options == null || !options.sourceNavigation().enabled()) return;
            String fingerprint = value.fingerprint();
            if (fingerprint.equals(publishedCompatibilityFingerprint)) return;
            publishedCompatibilityFingerprint = fingerprint;
            String level = value.readiness() == SourceNavigationCompatibility.Readiness.ACTION_REQUIRED ? "warn" : "info";
            UiTestLensLogEntry compatibilityEntry = UiTestLensLogEntry.builder()
                    .timestamp(java.time.Instant.now())
                    .level(value.readiness() == SourceNavigationCompatibility.Readiness.ACTION_REQUIRED
                            ? UiTestLensLogLevel.WARN : UiTestLensLogLevel.INFO)
                    .eventType(UiTestLensEventType.GENERAL)
                    .status(value.readiness() == SourceNavigationCompatibility.Readiness.ACTION_REQUIRED
                            ? UiTestLensStatus.WARN : UiTestLensStatus.INFO)
                    .message(value.javaSummary())
                    .action("source-navigation.compatibility")
                    .metadata("sourceNavigationEventType", value.hudEventType())
                    .build();
            if (hud instanceof SemanticHudPanel semanticHud) {
                semanticHud.appendSemantic(compatibilityEntry, value.javaSummary(), null, null,
                        HudEventSemantics.from(compatibilityEntry));
            } else {
                hud.appendLog(level, value.javaSummary(), compatibilityEntry.timestamp().toString(),
                        value.hudEventType(), null, null);
            }
            if (driver instanceof JavascriptExecutor executor) {
                try {
                    JetBrainsEnvironment environment = value.environment();
                    String ide = environment.ide().map(JetBrainsIdeInstallation::name).orElse("IntelliJ IDEA");
                    String version = environment.ide().map(item -> item.version().display()).orElse("unknown");
                    executor.executeScript(HudPanelJs.bridgeScript()
                                    + "if(hud&&hud.setSourceNavigationCompatibility){hud.setSourceNavigationCompatibility("
                                    + "arguments[0],arguments[1],arguments[2],arguments[3],arguments[4],arguments[5],"
                                    + "arguments[6],arguments[7],arguments[8],arguments[9],arguments[10]);}",
                            value.state().name(), value.readiness().name(), value.navigationAllowed(), value.summary(),
                            value.detail(), value.recommendedAction(), ide, version,
                            environment.protocolHandler().display(), environment.jetbrainsDaemon().display(),
                            value.projectStatus());
                } catch (RuntimeException ignored) {
                    // Compatibility presentation is best-effort and cannot alter the browser operation.
                }
            }
        }

        private static void logCompatibility(SourceNavigationCompatibility value) {
            if (value == null) return;
            if (value.readiness() == SourceNavigationCompatibility.Readiness.ACTION_REQUIRED) {
                SOURCE_NAVIGATION_LOGGER.warning(value.javaSummary());
            } else {
                SOURCE_NAVIGATION_LOGGER.info(value.javaSummary());
            }
        }

        private static String sourceNavigationDiagnostic(String ide, String sourcePath, Path resolvedPath,
                                                         int line, Integer column, String project, String uri) {
            return "Source navigation " + (uri == null ? "unavailable" : "requested target prepared")
                    + System.lineSeparator() + "IDE: " + ide
                    + System.lineSeparator() + "project: " + project
                    + System.lineSeparator() + "source path: " + (sourcePath == null ? "<missing>" : sourcePath)
                    + System.lineSeparator() + "resolved IDE path: "
                    + (resolvedPath == null ? "<unresolved>" : resolvedPath)
                    + System.lineSeparator() + "line: " + line
                    + System.lineSeparator() + "column: " + (column == null ? "<none>" : column)
                    + System.lineSeparator() + "URI: " + (uri == null ? "<unavailable>" : uri);
        }
    }

    // ======================================================================
    //  HIGHLIGHT
    // ======================================================================

    /** Draws a click decoration around an element (border + label). */
    public void highlightClick(WebElement element, String label) {
        highlightActions.highlightClick(element, label);
    }

    /** Alias for highlightClick – “highlight the element” without clicking. */
    public WebElement highlightElement(WebElement element, String label) {
        highlightActions.highlightClick(element, label);
        return element;
    }

    /** Draws a typed manual decoration without interacting with the element. @since 0.3.1 */
    public WebElement highlightElement(WebElement element, String label, HighlightState state) {
        highlightActions.highlight(element, label, state, false);
        return element;
    }

    /** Internal operation feedback; failures are deliberately swallowed by the decorator. @since 0.3.1 */
    public void automaticHighlight(WebElement element, String label, HighlightState state) {
        hudLogSink.enrichCurrentOperationTarget(element);
        highlightActions.highlight(element, label, state, true);
    }

    boolean automaticFeedbackEnabled() {
        return config.isEnabled() && config.getHighlightOptions().enabled()
                && config.getHighlightOptions().automaticFeedback();
    }

    String redactObservationLabel(String value) {
        return redactionPolicy().redactSelector(value == null ? "" : value);
    }

    /** The label, the scope and the description of an observed element can all contain its selector. */
    private TargetDescriptor redactObservationTarget(TargetDescriptor target) {
        if (target == null) return null;
        Map<String, String> metadata = new java.util.LinkedHashMap<>(target.metadata());
        metadata.replaceAll((key, value) -> redactObservationLabel(value));
        return new TargetDescriptor(target.selector() == null ? null : redactObservationLabel(target.selector()),
                target.label() == null ? null : redactObservationLabel(target.label()), target.tagName(),
                target.text() == null ? null : redactObservationLabel(target.text()), metadata);
    }

    /** Draws a border around the direct parent of the given element. */
    public void highlightParent(WebElement element, String label) {
        highlightActions.highlightParent(element, 1, label);
    }

    /** Draws a border around an ancestor N levels up. */
    public void highlightAncestor(WebElement element, int levelsUp, String label) {
        highlightActions.highlightParent(element, levelsUp, label);
    }

    /** Draws a border around the closest ancestor matching a CSS selector. */
    public void highlightClosest(WebElement element, String cssSelector, String label) {
        highlightActions.highlightClosest(element, cssSelector, label);
    }

    /** Common case: decoration + classic click(). */
    public void highlightThenClick(WebElement element, String label) {
        highlightActions.automaticAction(element, label);
        if (element != null) {
            element.click();
        }
    }

    // ======================================================================
    //  INPUT / TYPING
    // ======================================================================

    /** Types text + shows a tooltip with information about the set value. */
    public void typeWithHint(WebElement element, String value) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("typing")) {
            typingActions.typeWithHint(element, value);
        }
    }

    public void clearAndType(WebElement element, String value) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("typing")) {
            typingActions.clearAndType(element, value);
        }
    }

    /** Basic smart type (without highlight). */
    public void smartTypeWithHint(WebElement element, String value) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("typing")) {
            smartInputActions.smartTypeWithHint(element, value, "OVERLAY");
        }
    }

    /** Smart typing + highlight with default label “SET”. */
    public void smartTypeWithHintHighlighted(WebElement element, String value) {
        smartTypeWithHintHighlighted(element, value, "SET");
    }

    /** Smart typing and highlight with a custom label. */
    public void smartTypeWithHintHighlighted(WebElement element, String value, String label) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("typing")) {
            String effectiveLabel = (label == null || label.isBlank()) ? "SET" : label;
            highlightActions.automaticAction(element, effectiveLabel);
            smartInputActions.smartTypeWithHint(element, value, effectiveLabel);
        }
    }

    // ======================================================================
    //  CLICK
    // ======================================================================

    /**
     * Smart click – tries to close global overlays/popups first and then clicks.
     */
    public void smartClickWithOverlayHandler(WebElement element, String label) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("click")) {
            hudLogSink.enrichCurrentOperationTarget(element);
            smartClickActions.clickWithOverlayHandling(element, label);
        }
    }

    /**
     * Runs the bounded physical click cascade and optionally its final JavaScript fallback.
     * The policy is immutable for this invocation and does not alter the legacy two-argument method.
     *
     * @since 0.4.0
     */
    public void smartClickWithOverlayHandler(WebElement element, String label, boolean javascriptClickFallback) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("click")) {
            hudLogSink.enrichCurrentOperationTarget(element);
            smartClickActions.clickWithFallbackCascade(element, label, javascriptClickFallback);
        }
    }

    private static final class ConfiguredSmartClickActions extends SmartClickActions {
        private ConfiguredSmartClickActions(WebDriver driver,
                                            OverlayConfig config,
                                            OverlayRootManager rootManager,
                                            HighlightActions highlightActions,
                                            OverlayLogger logger) {
            super(driver, config, rootManager, highlightActions, logger);
        }

        private void clickWithFallbackCascade(WebElement element, String label, boolean javascriptClickFallback) {
            clickWithOverlayHandling(element, label, javascriptClickFallback);
        }
    }

    // ======================================================================
    //  CLEANUP
    // ======================================================================

    /** Clears all overlay elements (HUD, borders, tooltips). */
    public void clearDebugArtifacts() {
        rootManager.clearAll();
    }

    boolean visualRuntimeTouched() {
        return visualRuntimeTouched.get();
    }

    Object hideDebugArtifactsTemporarily() {
        try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("overlay")) {
            if (!(driver instanceof JavascriptExecutor executor)) {
                throw new UnsupportedOperationException("WebDriver does not implement JavascriptExecutor");
            }
            return executor.executeScript(
                    "var h=document.getElementById('selenium-overlay-host');"
                            + "if(!h){return {present:false};}"
                            + "var v=h.style.visibility;h.style.visibility='hidden';"
                            + "return {present:true,visibility:v};");
        }
    }

    void restoreDebugArtifacts(Object token) {
        try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("overlay")) {
            if (!(driver instanceof JavascriptExecutor executor)) {
                throw new UnsupportedOperationException("WebDriver does not implement JavascriptExecutor");
            }
            executor.executeScript(
                    "var t=arguments[0],h=document.getElementById('selenium-overlay-host');"
                            + "if(t&&t.present&&h){h.style.visibility=t.visibility||'';}", token);
        }
    }

    private static final class TrackingOverlayRootManager extends OverlayRootManager {
        private final AtomicBoolean touched;

        private TrackingOverlayRootManager(BrowserScriptExecutor executor, OverlayConfig config,
                                           AtomicBoolean touched) {
            super(executor, config);
            this.touched = touched;
        }

        @Override
        public void ensureRootExists() {
            touched.set(true);
            super.ensureRootExists();
        }
    }

    // ======================================================================
    //  PAGE WAITS + HUD
    // ======================================================================

    /** Waits until document.readyState == 'complete' and logs the info into HUD. */
    public void waitForPageReady() {
        pageWait("pageWait.waitForDocumentReady", () -> pageWaits.waitForDocumentReady());
        showLastWaitInHud();
    }

    public void waitForPageReady(Duration timeout) {
        pageWait("pageWait.waitForDocumentReady", () -> pageWaits.waitForDocumentReady(timeout));
        showLastWaitInHud();
    }

    /** Waits for "network idle" and logs the info into HUD. */
    public void waitForNetworkIdle() {
        pageWait("pageWait.waitForNetworkIdle", () -> pageWaits.waitForNetworkIdle());
        showLastWaitInHud();
    }

    public void waitForNetworkIdle(Duration idleDuration, Duration timeout) {
        pageWait("pageWait.waitForNetworkIdle", () -> pageWaits.waitForNetworkIdle(idleDuration, timeout));
        showLastWaitInHud();
    }

    /** Waits until document.readyState is 'interactive' or 'complete' and logs the info into HUD. */
    public void waitForInteractiveOrComplete() {
        pageWait("pageWait.waitForInteractiveOrComplete", () -> pageWaits.waitForInteractiveOrComplete());
        showLastWaitInHud();
    }

    public void waitForInteractiveOrComplete(Duration timeout) {
        pageWait("pageWait.waitForInteractiveOrComplete", () -> pageWaits.waitForInteractiveOrComplete(timeout));
        showLastWaitInHud();
    }

    // 1) Inject the wait HUD scripts once per session/page.

    public void ensureWaitHudInjected() {
        try {
            Object present = overlayScript(
                    WaitHudJs.bridgeScript() +
                            "return !!(waitHud && waitHud.start && waitHud.stop);"
            );
            if (present instanceof Boolean && (Boolean) present) {
                return;
            }
        } catch (Exception ignored) {}

        overlayScript(WaitHudJs.INIT);
    }


    public void waitHudStart(String label) {
        waitHudStart(label, "");
    }

    /**
     * Starts the wait HUD for one {@link OverlayWait} execution. The wait identifier correlates the start and
     * terminal events of the same execution without turning the wait into an HUD operation batch.
     */
    void waitHudStart(String label, String waitId) {
        try {
            ensureWaitHudInjected();
            overlayScript(
                    WaitHudJs.bridgeScript() +
                            "if (waitHud && waitHud.start) { waitHud.start(arguments[0]); }",
                    label
            );
        } catch (Exception ignored) {}
        UiTestLensLogEntry.Builder entry = UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.WAIT)
                .status(UiTestLensStatus.STARTED)
                .message("Wait HUD started: " + safeString(label))
                .action("waitHud.start")
                .metadata("label", safeString(label));
        if (waitId != null && !waitId.isBlank()) entry.metadata("waitId", waitId);
        emit(entry.build());
    }

    /**
     * Stops the wait HUD and records a successful stop.
     *
     * <p>This method does not know the outcome of the wait. It keeps its historical behavior and always records
     * {@code PASSED}; {@link OverlayWait} uses an internal outcome-aware path instead.
     */
    public void waitHudStop(String prefix, long elapsedMs) {
        stopWaitHudInBrowser(prefix, elapsedMs);
        emit(UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.WAIT)
                .status(UiTestLensStatus.PASSED)
                .message("Wait HUD stopped: " + safeString(prefix))
                .action("waitHud.stop")
                .metadata("prefix", safeString(prefix))
                .metadata("elapsedMs", String.valueOf(elapsedMs))
                .build());
    }

    /**
     * Stops the wait HUD for one {@link OverlayWait} execution and records its real outcome as the single
     * terminal wait event of the presentation channel.
     *
     * @param prefix HUD label shown by the browser indicator
     * @param message complete terminal message shown in the HUD log and trace
     * @param outcome real wait outcome; {@code DONE} maps to PASSED/INFO, {@code TIMEOUT} to FAILED/WARN and
     *                {@code ERROR} to FAILED/ERROR
     * @param waitId identifier shared by all events of the same wait execution
     * @param elapsedNanos monotonic duration of the wait
     * @param browserUpdate whether the browser indicator may still be updated; false after cancellation
     */
    void waitHudStop(String prefix, String message, WaitHudOutcome outcome, String waitId, long elapsedNanos,
                     boolean browserUpdate) {
        WaitHudOutcome effective = outcome == null ? WaitHudOutcome.ERROR : outcome;
        long durationNanos = Math.max(0L, elapsedNanos);
        long elapsedMs = durationNanos / 1_000_000L;
        if (browserUpdate) stopWaitHudInBrowser(prefix, elapsedMs);
        emit(UiTestLensLogEntry.builder()
                .level(effective.level())
                .eventType(UiTestLensEventType.WAIT)
                .status(effective.status())
                .message(message == null || message.isBlank() ? "Wait HUD stopped: " + safeString(prefix) : message)
                .action("waitHud.stop")
                .metadata("prefix", safeString(prefix))
                .metadata("outcome", effective.name())
                .metadata("waitId", safeString(waitId))
                .metadata("elapsedMs", String.valueOf(elapsedMs))
                .metadata("durationNanos", String.valueOf(durationNanos))
                .metadata("browserIndicatorUpdated", String.valueOf(browserUpdate))
                .build());
    }

    private void stopWaitHudInBrowser(String prefix, long elapsedMs) {
        try {
            ensureWaitHudInjected();
            overlayScript(
                    WaitHudJs.bridgeScript() +
                            "window.__uiTestLens.state.wait.lastElapsedMs = arguments[1];" +
                            "window.__seleniumLastWaitElapsedMs = window.__uiTestLens.state.wait.lastElapsedMs;" +
                            "return waitHud && waitHud.stop ? waitHud.stop(arguments[0], arguments[1]) : null;",
                    prefix, elapsedMs
            );
        } catch (Exception ignored) {}
    }

    public void forceHideWaitHud() {
        try {
            ensureWaitHudInjected();
            overlayScript(
                    WaitHudJs.bridgeScript() +
                            "if (waitHud && waitHud.forceHide) { waitHud.forceHide(); }"
            );
        } catch (Exception ignored) {}
    }


    // ======================================================================
    //  WAIT INDICATOR (hourglass)
    // ======================================================================

    /** Shows a decorative wait indicator in the overlay. */
    public void showWaitIndicator(String label) {
        try {
            ensureWaitHudInjected();
            overlayScript(
                    WaitHudJs.bridgeScript() +
                            "if (waitHud && waitHud.showIndicator) { waitHud.showIndicator(arguments[0]); }",
                    label
            );
        } catch (Exception ignored) {
            // HUD failures must not break the test.
        }
        emit(UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.WAIT)
                .status(UiTestLensStatus.STARTED)
                .message("Wait indicator shown: " + safeString(label))
                .action("waitIndicator.show")
                .metadata("label", safeString(label))
                .build());
    }

    /** Hides the decorative wait indicator. */
    public void hideWaitIndicator() {
        try {
            ensureWaitHudInjected();
            overlayScript(
                    WaitHudJs.bridgeScript() +
                            "if (waitHud && waitHud.hideIndicator) { waitHud.hideIndicator(); }"
            );
        } catch (Exception ignored) {
            // HUD failures must not break the test.
        }
        emit(UiTestLensLogEntry.builder()
                .level(UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.WAIT)
                .status(UiTestLensStatus.INFO)
                .message("Wait indicator hidden")
                .action("waitIndicator.hide")
                .build());
    }

    // ======================================================================
    //  REACT / SPA HELPERS
    // ======================================================================

    public void waitForReactRootMounted(By rootLocator) {
        pageWait("pageWait.waitForReactRootMounted", () -> pageWaits.waitForReactRootMounted(rootLocator));
        showLastWaitInHud();
    }

    public void waitForReactRootMounted(By rootLocator, Duration timeout) {
        pageWait("pageWait.waitForReactRootMounted", () -> pageWaits.waitForReactRootMounted(rootLocator, timeout));
        showLastWaitInHud();
    }

    public void waitForSpaDomStableUnder(By rootLocator) {
        pageWait("pageWait.waitForSpaDomStableUnder", () -> pageWaits.waitForSpaDomStableUnder(rootLocator));
        showLastWaitInHud();
    }

    public void waitForSpaDomStableUnder(By rootLocator,
                                         Duration idleDuration,
                                         Duration timeout) {
        pageWait("pageWait.waitForSpaDomStableUnder", () -> pageWaits.waitForSpaDomStableUnder(rootLocator, idleDuration, timeout));
        showLastWaitInHud();
    }

    public WebElement waitForReactComponentVisible(By rootLocator, By componentLocator) {
        WebElement el = pageWaitResult("pageWait.waitForReactComponentVisible", () -> pageWaits.waitForReactComponentVisible(rootLocator, componentLocator));
        showLastWaitInHud();
        return el;
    }

    public WebElement waitForReactComponentVisible(By rootLocator,
                                                   By componentLocator,
                                                   Duration timeout) {
        WebElement el = pageWaitResult("pageWait.waitForReactComponentVisible", () -> pageWaits.waitForReactComponentVisible(rootLocator, componentLocator, timeout));
        showLastWaitInHud();
        return el;
    }

    public void waitForReactAndNetworkIdle(By rootLocator) {
        pageWait("pageWait.waitForReactAndNetworkIdle", () -> pageWaits.waitForReactAndNetworkIdle(rootLocator));
        showLastWaitInHud();
    }

    public void waitForReactAndNetworkIdle(By rootLocator, Duration timeout) {
        pageWait("pageWait.waitForReactAndNetworkIdle", () -> pageWaits.waitForReactAndNetworkIdle(rootLocator, timeout));
        showLastWaitInHud();
    }

    /** Copies the last {@link PageWaits} diagnostic message to the HUD. */
    public void showLastWaitInHud() {
        // 1) HUD – best effort (must not break the test)
        try {
            overlayScript(
                    UiTestLensRuntimeNames.ensureNamespaceScript() +
                            "var shadow = window.__uiTestLens.state.overlay.root || window.__seleniumOverlayRoot;" +
                            "if (shadow) { window.__uiTestLens.state.overlay.root = shadow; window.__seleniumOverlayRoot = shadow; }" +
                            "if (!shadow) { return; }" +
                            "var step = shadow.querySelector('#selenium-hud-step');" +
                            "if (!step) { return; }" +
                            "var msg = (window.__uiTestLens.state.wait && window.__uiTestLens.state.wait.lastMessage) || window.__seleniumLastWaitMessage || '';" +
                            "window.__seleniumLastWaitMessage = msg;" +
                            "step.textContent = '';" +
                            "var label = document.createElement('b');" +
                            "label.textContent = 'Step:';" +
                            "step.appendChild(label);" +
                            "step.appendChild(document.createTextNode(' ' + (msg || '-')));"
            );
        } catch (Exception ignored) {
            // The HUD is best effort only.
        }

    }

    // ======================================================================
    //  POPUPS
    // ======================================================================

    public java.util.Optional<WebElement> detectPopup() {
        return popupDetector.findTopMostPopup();
    }

    /** Detects a popup and, if present, highlights it with an overlay. */
    public boolean highlightPopupIfPresent(String label) {
        return popupDetector.highlightPopupIfPresent(label);
    }

    /** Shorthand version with default label "POPUP". */
    public boolean highlightPopupIfPresent() {
        return popupDetector.highlightPopupIfPresent("POPUP");
    }

    /**
     * Attempts to close a popup/overlay:
     * - first using globalOverlayCloseButtonSelector,
     * - then heuristically.
     */
    public boolean closePopupIfPresent(String overlayLabel, String closeButtonLabel) {
        return popupDetector.closePopupIfPresent(overlayLabel, closeButtonLabel);
    }

    public boolean closePopupIfPresent() {
        return popupDetector.closePopupIfPresent();
    }

    // ======================================================================
    //  SCROLL – scrolling with visual arrow
    // ======================================================================

    /** Smoothly scrolls to the element (CENTER to CENTER) with an arrow. */
    public void scrollToElementWithArrow(WebElement element) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("scroll")) {
            scrollActions.scrollToElementWithArrow(element);
        }
    }

    /** Smoothly scrolls to the element in given time with default alignment and an arrow. */
    public void scrollToElementWithArrow(WebElement element, long durationMs) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("scroll")) {
            scrollActions.scrollToElementWithArrow(element, durationMs);
        }
    }

    /** Smooth scrolling with full control (time, element edge, viewport edge) + arrow. */
    public void scrollToElementWithArrow(WebElement element,
                                         long durationMs,
                                         ScrollElementEdge elementEdge,
                                         ScrollViewportEdge viewportEdge) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("scroll")) {
            scrollActions.scrollToElementWithArrow(element, durationMs, elementEdge, viewportEdge);
        }
    }

    /** Smooth scrolling with custom edges, duration taken from config. */
    public void scrollToElementWithArrow(WebElement element,
                                         ScrollElementEdge elementEdge,
                                         ScrollViewportEdge viewportEdge) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("scroll")) {
            scrollActions.scrollToElementWithArrow(
                    element,
                    config.getDecorationDurationMs(),
                    elementEdge,
                    viewportEdge
            );
        }
    }

    // ======================================================================
    //  ASSERTIONS – SINGLE (top-level helpers)
    // ======================================================================

    /** Text equals on element. */
    public boolean assertTextEquals(WebElement element,
                                    String expected,
                                    String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertTextEquals(element, expected, contextLabel);
        return r.isSuccess();
    }

    /** Text contains on element (getText().contains). */
    public boolean assertTextContains(WebElement element,
                                      String expectedSubstring,
                                      String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertTextContains(element, expectedSubstring, contextLabel);
        return r.isSuccess();
    }

    /** HTML attribute equals. */
    public boolean assertAttributeEquals(WebElement element,
                                         String attributeName,
                                         String expected,
                                         String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertAttributeEquals(element, attributeName, expected, contextLabel);
        return r.isSuccess();
    }

    /** CSS property equals. */
    public boolean assertCssEquals(WebElement element,
                                   String cssProperty,
                                   String expected,
                                   String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertCssEquals(element, cssProperty, expected, contextLabel);
        return r.isSuccess();
    }

    /** Color equals (normalized to #rrggbb). */
    public boolean assertColorEquals(WebElement element,
                                     String cssProperty,
                                     String expectedColor,
                                     String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertColorEquals(element, cssProperty, expectedColor, contextLabel);
        return r.isSuccess();
    }

    /** Class presence. */
    public boolean assertHasClass(WebElement element,
                                  String className,
                                  boolean expectedPresent,
                                  String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertHasClass(element, className, expectedPresent, contextLabel);
        return r.isSuccess();
    }

    /** Visibility. */
    public boolean assertVisible(WebElement element,
                                 boolean expectedVisible,
                                 String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertVisible(element, expectedVisible, contextLabel);
        return r.isSuccess();
    }

    /** Enabled state. */
    public boolean assertEnabled(WebElement element,
                                 boolean expectedEnabled,
                                 String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertEnabled(element, expectedEnabled, contextLabel);
        return r.isSuccess();
    }

    /** Selected state. */
    public boolean assertSelected(WebElement element,
                                  boolean expectedSelected,
                                  String contextLabel) {
        AssertActions.OverlayAssertionResult r =
                assertActions.assertSelected(element, expectedSelected, contextLabel);
        return r.isSuccess();
    }

    // ======================================================================
    //  ASSERTIONS – GROUPED (SoftAssertions)
    // ======================================================================

    public static final class AssertionSummary {

        public enum AssertionTextFormat {
            MESSAGE, // human readable string (toMessage())
            JSON     // JSON string (toJson())
        }

        private final String groupName;
        private final List<AssertActions.OverlayAssertionResult> results = new ArrayList<>();

        public AssertionSummary(String groupName) {
            this.groupName = groupName;
        }

        void addResult(AssertActions.OverlayAssertionResult result) {
            if (result != null) {
                results.add(result);
            }
        }

        /** All assertions (OK + FAIL) as objects. */
        public List<AssertActions.OverlayAssertionResult> getAllResults() {
            return Collections.unmodifiableList(results);
        }

        /** Only failed assertions as objects. */
        public List<AssertActions.OverlayAssertionResult> getFailuresObjects() {
            List<AssertActions.OverlayAssertionResult> fails = new ArrayList<>();
            for (AssertActions.OverlayAssertionResult r : results) {
                if (!r.isSuccess()) {
                    fails.add(r);
                }
            }
            return Collections.unmodifiableList(fails);
        }

        public boolean hasFailures() {
            for (AssertActions.OverlayAssertionResult r : results) {
                if (!r.isSuccess()) {
                    return true;
                }
            }
            return false;
        }

        public String getGroupName() {
            return groupName;
        }

        /** All assertions as strings (MESSAGE or JSON). */
        public List<String> getAll(AssertionTextFormat format) {
            List<String> out = new ArrayList<>();
            for (AssertActions.OverlayAssertionResult r : results) {
                out.add(format == AssertionTextFormat.JSON ? r.toJson() : r.toMessage());
            }
            return Collections.unmodifiableList(out);
        }

        /** Only failures as strings (MESSAGE or JSON). */
        public List<String> getFailures(AssertionTextFormat format) {
            List<String> out = new ArrayList<>();
            for (AssertActions.OverlayAssertionResult r : results) {
                if (!r.isSuccess()) {
                    out.add(format == AssertionTextFormat.JSON ? r.toJson() : r.toMessage());
                }
            }
            return Collections.unmodifiableList(out);
        }

        /** Text for AssertionError – uses only failures in MESSAGE format. */
        public String formatForException() {
            StringBuilder sb = new StringBuilder();
            sb.append("Overlay assertions failed");
            if (groupName != null && !groupName.isBlank()) {
                sb.append(" (").append(groupName).append(")");
            }
            sb.append(":\n");
            for (String msg : getFailures(AssertionTextFormat.MESSAGE)) {
                sb.append(" - ").append(msg).append("\n");
            }
            return sb.toString();
        }
    }

    public static final class SoftAssertions {
        private final AssertActions actions;
        private final AssertionSummary summary;

        private SoftAssertions(AssertActions actions,
                               AssertionSummary summary) {
            this.actions = actions;
            this.summary = summary;
        }

        // =================================================================
        //  ELEMENT-BASED ASSERTIONS (WebElement)
        // =================================================================

        /** Preserves the legacy name as an alias for {@link #equals(WebElement, String, String)}. */
        public boolean textEquals(WebElement element,
                                  String expected,
                                  String contextLabel) {
            return equals(element, expected, contextLabel);
        }

        /** Compares the modified element text with the modified expected text. */
        public boolean equals(WebElement element,
                              String expected,
                              java.util.function.Function<String, String> modifier,
                              String contextLabel) {
            var r = actions.assertTextEqualsModified(element, expected, modifier, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean contains(WebElement element,
                                String expectedSubstring,
                                java.util.function.Function<String, String> modifier,
                                String contextLabel) {
            var r = actions.assertTextContainsModified(element, expectedSubstring, modifier, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }


        public boolean attributeEquals(WebElement element,
                                       String attributeName,
                                       String expected,
                                       String contextLabel) {
            var r = actions.assertAttributeEquals(element, attributeName, expected, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean cssEquals(WebElement element,
                                 String cssProperty,
                                 String expected,
                                 String contextLabel) {
            var r = actions.assertCssEquals(element, cssProperty, expected, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean colorEquals(WebElement element,
                                   String cssProperty,
                                   String expectedColor,
                                   String contextLabel) {
            var r = actions.assertColorEquals(element, cssProperty, expectedColor, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean hasClass(WebElement element,
                                String className,
                                boolean expectedPresent,
                                String contextLabel) {
            var r = actions.assertHasClass(element, className, expectedPresent, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean isVisible(WebElement element,
                                 boolean expectedVisible,
                                 String contextLabel) {
            var r = actions.assertVisible(element, expectedVisible, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean isEnabled(WebElement element,
                                 boolean expectedEnabled,
                                 String contextLabel) {
            var r = actions.assertEnabled(element, expectedEnabled, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean isSelected(WebElement element,
                                  boolean expectedSelected,
                                  String contextLabel) {
            var r = actions.assertSelected(element, expectedSelected, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        /** Checks the element text and records the result in the HUD and grouped assertion summary. */
        public boolean contains(WebElement element,
                                String expectedSubstring,
                                String contextLabel) {
            var r = actions.assertTextContains(element, expectedSubstring, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        // =================================================================
        //  GENERIC / VALUE-BASED ASSERTIONS (bez WebElement, bez locatora)
        // =================================================================

        /** Compares values without an associated element. */
        public boolean equals(Object actual,
                              Object expected,
                              String contextLabel) {
            var r = actions.assertEquals(expected, actual, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean notEquals(Object actual,
                                 Object expected,
                                 String contextLabel) {
            var r = actions.assertNotEquals(expected, actual, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean contains(String actual,
                                String expectedSubstring,
                                String contextLabel) {
            var r = actions.assertContains(actual, expectedSubstring, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean notContains(String actual,
                                   String expectedSubstring,
                                   String contextLabel) {
            var r = actions.assertNotContains(actual, expectedSubstring, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean isTrue(boolean condition,
                              String contextLabel) {
            var r = actions.assertTrue(condition, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }

        public boolean isFalse(boolean condition,
                               String contextLabel) {
            var r = actions.assertFalse(condition, contextLabel);
            summary.addResult(r);
            return r.isSuccess();
        }
    }

    /**
     * Creates a group of soft assertions:
     * - consumer receives SoftAssertions and can perform many assert* calls,
     * - results are written to AssertionSummary,
     * - if failTestOnErrors == true and there are failures -> throws AssertionError.
     */
    public AssertionSummary assertGroup(String groupName,
                                        Consumer<SoftAssertions> consumer,
                                        boolean failTestOnErrors) {
        AssertionSummary summary = new AssertionSummary(groupName);
        SoftAssertions soft = new SoftAssertions(assertActions, summary);

        consumer.accept(soft);
        emitAssertionSummary(summary);

        if (failTestOnErrors && summary.hasFailures()) {
            throw new AssertionError(summary.formatForException());
        }

        return summary;
    }

    private void emitAssertionSummary(AssertionSummary summary) {
        if (summary == null) return;
        int total = summary.getAllResults().size();
        int failed = summary.getFailuresObjects().size();
        int passed = Math.max(0, total - failed);
        emit(UiTestLensLogEntry.builder()
                .level(failed > 0 ? UiTestLensLogLevel.WARN : UiTestLensLogLevel.INFO)
                .eventType(UiTestLensEventType.ASSERTION)
                .status(failed > 0 ? UiTestLensStatus.FAILED : UiTestLensStatus.PASSED)
                .message("Assertion group " + safeString(summary.getGroupName()) + " total=" + total + " failed=" + failed)
                .action("assertGroup")
                .metadata("groupName", safeString(summary.getGroupName()))
                .metadata("total", String.valueOf(total))
                .metadata("passed", String.valueOf(passed))
                .metadata("failed", String.valueOf(failed))
                .metadata("soft", "true")
                .build());
    }

    // ======================================================================
    //  TARGET RESOLVER – RETURNS WEBELEMENT OR SELECTOR
    // ======================================================================

    /** Returns a “reasonable” click target for the given element. */
    public WebElement resolveClickTarget(WebElement element) {
        return targetResolverActions.resolveClickTarget(element);
    }

    /** Returns an {@code input[type=file]} associated with the given element, or {@code null}. */
    public WebElement resolveFileInputTarget(WebElement element) {
        return targetResolverActions.resolveFileInputTarget(element);
    }

    /** Returns CSS selector of the click target (e.g. button#save.btn.btn-primary). */
    public String resolveClickTargetCssSelector(WebElement element) {
        return targetResolverActions.resolveClickTargetSelector(element);
    }

    /** Returns a CSS selector for the associated {@code input[type=file]}. */
    public String resolveFileInputCssSelector(WebElement element) {
        return targetResolverActions.resolveFileInputSelector(element);
    }

    /**
     * Convenience action:
     * - find the click target based on container/label,
     * - highlight the target element,
     * - smartClick it (with popup handling, etc.).
     */
    public void smartClickResolved(WebElement containerOrLabel, String label) {
        WebElement target = resolveClickTarget(containerOrLabel);
        if (target == null) {
            if (config.isShowHudPanel()) {
                hudPanel.updateStep("smartClickResolved: no clickable target found");
            }
            return;
        }
        highlightActions.automaticAction(target, label);
        smartClickActions.smartClick(target, label);
    }

    /**
     * Convenience action for file upload:
     * - find {@code input[type=file]} associated with the given element,
     * - highlight it,
     * - send file path via sendKeys(path).
     */
    public void smartUploadFile(WebElement containerOrLabel, String absoluteFilePath) {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("upload")) {
            emit(UiTestLensLogEntry.builder()
                    .level(UiTestLensLogLevel.INFO)
                    .eventType(UiTestLensEventType.ACTION)
                    .status(UiTestLensStatus.STARTED)
                    .message("Upload file action started")
                    .action("upload")
                    .metadata("method", "smartUploadFile")
                    .metadata("pathLength", absoluteFilePath == null ? "0" : String.valueOf(absoluteFilePath.length()))
                    .build());
            WebElement fileInput = resolveFileInputTarget(containerOrLabel);
            if (fileInput == null) {
                if (config.isShowHudPanel()) {
                    hudPanel.updateStep("smartUploadFile: file input not found for given element");
                }
                emit(UiTestLensLogEntry.builder()
                        .level(UiTestLensLogLevel.WARN)
                        .eventType(UiTestLensEventType.ERROR)
                        .status(UiTestLensStatus.FAILED)
                        .message("Upload file input not found")
                        .action("upload")
                        .metadata("method", "smartUploadFile")
                        .build());
                return;
            }
            try {
                highlightActions.automaticAction(fileInput, "UPLOAD");
                fileInput.sendKeys(absoluteFilePath);
                if (config.isShowHudPanel()) {
                    hudPanel.updateStep("File sent to <input type='file'>");
                }
                emit(UiTestLensLogEntry.builder()
                        .level(UiTestLensLogLevel.INFO)
                        .eventType(UiTestLensEventType.ACTION)
                        .status(UiTestLensStatus.PASSED)
                        .message("Upload file action passed")
                        .action("upload")
                        .metadata("method", "smartUploadFile")
                        .metadata("pathLength", absoluteFilePath == null ? "0" : String.valueOf(absoluteFilePath.length()))
                        .build());
            } catch (RuntimeException e) {
                emit(UiTestLensLogEntry.builder()
                        .level(UiTestLensLogLevel.ERROR)
                        .eventType(UiTestLensEventType.ERROR)
                        .status(UiTestLensStatus.FAILED)
                        .message("Upload file action failed")
                        .action("upload")
                        .metadata("method", "smartUploadFile")
                        .metadata("pathLength", absoluteFilePath == null ? "0" : String.valueOf(absoluteFilePath.length()))
                        .throwable(e)
                        .build());
                throw e;
            }
        }
    }

    // ======================================================================
    //  API shooter
    // ======================================================================
    public void showApiCall(String title, String method, String url, String payloadPreview, long timeoutMs) {
        String id = apiPanel.showRequest(redact(title), redact(method), redactUrl(url), redact(payloadPreview));
        apiPanel.setPending(id, timeoutMs);
    }

    public void showApiResponse(String requestId, int status, long durationMs, String headersPreview, String bodyPreview) {
        apiPanel.setResponse(requestId, status, durationMs, redact(headersPreview), redact(bodyPreview));
    }

    public void hideApiModal() {
        apiPanel.hide();
    }
    public <T> T apiCallWithModal(String title,
                                  String method,
                                  String url,
                                  String payloadPreview,
                                  long timeoutMs,
                                  java.util.concurrent.Callable<T> call,
                                  java.util.function.Function<T, String> responsePreview) {
        apiPanel.ensureOpen();
        String requestId = apiPanel.showRequest(redact(title), redact(method), redactUrl(url), redact(payloadPreview));
        if (requestId == null) {
            throw new IllegalStateException("API modal requestId is null - modal not initialized correctly");
        }
        apiPanel.setPending(requestId, timeoutMs);

        long startedNanos = System.nanoTime();
        try {
            T result = call.call();
            long elapsed = (System.nanoTime() - startedNanos) / 1_000_000L;
            String body = responsePreview != null ? responsePreview.apply(result) : String.valueOf(result);
            apiPanel.setResponse(requestId, 200, elapsed, "", redact(trimApiPreview(body)));
            return result;
        } catch (Exception failure) {
            long elapsed = (System.nanoTime() - startedNanos) / 1_000_000L;
            apiPanel.setError(requestId,
                    failure.getClass().getSimpleName() + " after " + elapsed + "ms",
                    redact(trimApiPreview(stackTrace(failure))));
            throw new RuntimeException(failure);
        }
    }

    private static String trimApiPreview(String value) {
        if (value == null) {
            return "";
        }
        int maxLength = 7000;
        return value.length() > maxLength ? value.substring(0, maxLength) + "\n...(trimmed)" : value;
    }

    private static String stackTrace(Throwable failure) {
        java.io.StringWriter output = new java.io.StringWriter();
        failure.printStackTrace(new java.io.PrintWriter(output));
        return output.toString();
    }
    public String apiShowRequest(String title, String method, String url, String payloadPreview) {
        try {
            return (String) overlayScript(
                    ApiOverlayJs.INIT_MODAL +
                            "return window.__seleniumApiModal.showRequest(arguments[0], arguments[1], arguments[2], arguments[3]);",
                    redact(title), redact(method), redactUrl(url), redact(payloadPreview)
            );
        } catch (Exception e) {
            return null;
        }
    }

    public void apiSetPending(String reqId, long timeoutMs) {
        try {
            overlayScript(
                    ApiOverlayJs.INIT_MODAL +
                            "window.__seleniumApiModal.setPending(arguments[0], arguments[1]);",
                    reqId, timeoutMs
            );
        } catch (Exception ignored) {}
    }

    public void apiSetResponse(String reqId, int status, long durationMs, String headersPreview, String bodyPreview) {
        try {
            overlayScript(
                    ApiOverlayJs.INIT_MODAL +
                            "window.__seleniumApiModal.setResponse(arguments[0], arguments[1], arguments[2], arguments[3], arguments[4]);",
                    reqId, status, durationMs, redact(headersPreview), redact(bodyPreview)
            );
        } catch (Exception ignored) {}
    }

    private String redact(String value) {
        return redactionPolicy.redact(value);
    }

    private String redactUrl(String value) {
        return redactionPolicy.redactUrl(value);
    }

    public boolean apiHighlightJsonPath(String path) {
        try {
            Object r = overlayScript(
                    ApiOverlayJs.INIT_MODAL +
                            "return window.__seleniumApiModal.highlightPath(arguments[0]);",
                    redact(path)
            );
            return r instanceof Boolean && (Boolean) r;
        } catch (Exception ignored) {
            return false;
        }
    }

    public int apiHighlightKeyAnimated(String key, long delayMs, int maxHits) {
        try {
            Object r = overlayScript(
                    ApiOverlayJs.INIT_MODAL +
                            "return window.__seleniumApiModal.highlightKeyAnimated(arguments[0], arguments[1], arguments[2]);",
                    redact(key), delayMs, maxHits
            );
            return (r instanceof Number) ? ((Number) r).intValue() : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    public void highlightPathAnimated(String path, int stepDelayMs) {
        overlayScript(
                "return window.__seleniumApiModal && window.__seleniumApiModal.highlightPathAnimated"
                        + " ? window.__seleniumApiModal.highlightPathAnimated(arguments[0], arguments[1]) : false;",
                redact(path), stepDelayMs
        );
    }
    public void apiHighlightJsonPathsAnimated(List<String> paths, long delayMs) {
        if (paths == null || paths.isEmpty()) return;

        try {
            overlayScript(
                    ApiOverlayJs.INIT_MODAL +
                            "window.__seleniumApiModal.highlightManyPaths(arguments[0], arguments[1]);",
                    paths.stream().map(this::redact).toList(), delayMs
            );
        } catch (Exception ignored) {
            // Overlay failures must not break the test.
        }
    }
}

