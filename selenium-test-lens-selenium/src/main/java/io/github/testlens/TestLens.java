package io.github.testlens;

import io.github.testlens.selenium.health.PageHealth;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandContext;
import io.github.testlens.core.trace.command.CommandTimeline;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.RetryPolicyViolationException;
import io.github.testlens.core.trace.RetrySummary;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.selenium.assertions.UiExpect;
import io.github.testlens.selenium.assertions.UiPageExpect;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.auth.AuthStateManager;
import io.github.testlens.selenium.evidence.ScreenshotCaptureOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureResult;
import io.github.testlens.selenium.evidence.VisualMaskProvider;
import io.github.testlens.selenium.locator.UiLocator;
import io.github.testlens.selenium.network.NetworkDiagnostics;
import io.github.testlens.selenium.steps.UiStepOptions;
import io.github.testlens.selenium.steps.UiStepResult;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.NoSuchWindowException;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.LinkedHashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

/** Public, runner-agnostic entry point for attaching Test Lens to an existing WebDriver. */
public final class TestLens {
    private final JsOverlayDebug delegate;
    private final TestLensOptions options;
    private final TestLensOptions.EffectiveObservabilityPolicy observability;
    private final Object finalizationLock = new Object();
    private UiTestLensSession finalizedSession;
    private FacadeFinalization finalization;
    private FailureEvidence failureEvidence;
    private VisualMaskProvider failureMasks;
    private final Map<UiTestLensSession, ScenarioScope> scenarioScopes = new IdentityHashMap<>();
    private final FinalizationObserver finalizationObserver;
    private final SuiteStateManager suiteState;
    private volatile NativeSeleniumObserver nativeObserver;
    private volatile CommandTap.Installation commandCapture;

    private TestLens(WebDriver driver, TestLensOptions options) {
        this(driver, options, ignored -> { }, null);
    }

    TestLens(WebDriver driver, TestLensOptions options, FinalizationObserver finalizationObserver) {
        this(driver, options, finalizationObserver, null);
    }

    TestLens(WebDriver driver, TestLensOptions options, FinalizationObserver finalizationObserver,
             SuiteStateManager suiteState) {
        this.options = options == null ? TestLensOptions.defaults() : options;
        this.observability = this.options.effectiveObservability();
        this.finalizationObserver = finalizationObserver == null ? ignored -> { } : finalizationObserver;
        this.suiteState = suiteState;
        this.delegate = new JsOverlayDebug(driver,
                this.options.overlayConfig().withPresentationPolicy(
                        observability.liveHud(), observability.automaticFeedback()),
                this.options.redactionPolicy(),
                this.options.locatorOptions(), this.options.visualRedaction(), this.options.pageHealth());
        this.delegate.configureMaskProviders(this.options.maskProviders());
        this.delegate.configureAutomaticTargetLabels(observability.mode() != ObservabilityMode.FAST);
    }

    public static TestLens attach(WebDriver driver) { return new TestLens(driver, TestLensOptions.defaults()); }
    public static TestLens attach(WebDriver driver, OverlayConfig config) {
        return new TestLens(driver, TestLensOptions.builder().overlayConfig(config).build());
    }
    public static TestLens attach(WebDriver driver, TestLensOptions options) { return new TestLens(driver, options); }

    public WebDriver driver() { return delegate.getDriver(); }

    /**
     * Returns the Page Health Guard API of this Lens. The guard is active by default and runs automatically inside
     * element lookups, waits and assertions; use this API for manual inspection, expected error pages and temporary
     * overrides.
     *
     * @return page health API
     * @since 0.6.0
     */
    public PageHealth pageHealth() { return delegate.pageHealth(); }

    /**
     * Returns a stable observing facade over the attached driver. Native Selenium commands keep their original
     * execution semantics; Test Lens adds only diagnostics and visual feedback while a Lens session is active.
     *
     * @since 0.4.0
     */
    public WebDriver observeDriver() { return nativeObserver().observeDriver(); }

    /**
     * Returns a lazy observing view of an existing element without issuing a Selenium command.
     *
     * @since 0.4.0
     */
    public WebElement observe(WebElement element) { return nativeObserver().observe(element, ""); }

    /**
     * Returns a lazy observing view with a per-view diagnostic label.
     *
     * @since 0.4.0
     */
    public WebElement observe(WebElement element, String label) { return nativeObserver().observe(element, label); }

    private NativeSeleniumObserver nativeObserver() {
        NativeSeleniumObserver current = nativeObserver;
        if (current != null) return current;
        synchronized (this) {
            if (nativeObserver == null) nativeObserver = new NativeSeleniumObserver(driver(), delegate);
            return nativeObserver;
        }
    }
    public UiTestLensSession startSession(String name) {
        closeTerminalReplacedScenario();
        NativeSeleniumObserver observer = nativeObserver;
        if (observer != null) observer.beginSession();
        UiTestLensSession session = delegate.startSession(name, options.retryOutcomePolicy(), options.allowedRetries(),
                options.redactionPolicy(), observability.traceRetention(), options.commandHistory());
        observeCommands(session);
        synchronized (finalizationLock) {
            finalizedSession = null;
            finalization = null;
            failureEvidence = null;
            failureMasks = null;
        }
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.INFO,
                        "Effective observability configuration")
                .attributes(runtimeEnvironment())
                .attribute("observabilityMode", observability.mode().name())
                .attribute("liveHud", String.valueOf(observability.liveHud()))
                .attribute("automaticFeedback", String.valueOf(observability.automaticFeedback()))
                .attribute("sourceNavigation", String.valueOf(observability.liveSourceNavigation()))
                .attribute("passedTraceRetention",
                        observability.traceRetention().passedSessionRetention().name())
                .attribute("commandCapture", session.commandTimeline().coverage().effective().name())
                .attribute("commandRetention", options.commandHistory().passedSessionRetention().name())
                .build());
        if (observability.liveHud()) {
            // Safe even before the first document exists; subsequent native events lazily reinject it.
            try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("hud")) {
                delegate.initHud(session.metadata().name(), "");
            } catch (RuntimeException ignored) {
                // The browser may not have a document yet. Native events will retry lazily.
            }
        }
        return session;
    }

    private void observeCommands(UiTestLensSession session) {
        releaseCommands();
        CommandTimeline timeline = session.commandTimeline();
        switch (options.commandHistory().captureMode()) {
            case SESSION -> commandCapture = CommandTap.install(
                    NativeSeleniumObserver.root(driver()), timeline, options.redactionPolicy());
            case FACADE -> timeline.coverage(CommandCaptureMode.FACADE, "");
            case OFF -> { }
        }
    }

    /** Puts the original command executor of the driver back. Repeated calls have no effect. */
    private void releaseCommands() {
        CommandTap.Installation current = commandCapture;
        commandCapture = null;
        if (current != null) current.close();
    }

    /**
     * Browser, Selenium and runner labels shown in the report header. Capabilities are read locally from the
     * driver session; no WebDriver command is issued. Values that cannot be determined are omitted.
     */
    private Map<String, String> runtimeEnvironment() {
        Map<String, String> runtime = new java.util.LinkedHashMap<>();
        try {
            if (driver() instanceof org.openqa.selenium.HasCapabilities hasCapabilities) {
                org.openqa.selenium.Capabilities capabilities = hasCapabilities.getCapabilities();
                putRuntime(runtime, "runtime.browserName", capabilities.getBrowserName());
                putRuntime(runtime, "runtime.browserVersion", capabilities.getBrowserVersion());
                putRuntime(runtime, "runtime.platformName", capabilities.getPlatformName() == null ? "" : capabilities.getPlatformName().toString());
            }
        } catch (RuntimeException ignored) {
            // Capabilities are optional report metadata.
        }
        Package seleniumPackage = WebDriver.class.getPackage();
        String seleniumVersion = seleniumPackage == null ? null : seleniumPackage.getImplementationVersion();
        if (seleniumVersion == null || seleniumVersion.isBlank()) {
            try {
                seleniumVersion = new org.openqa.selenium.BuildInfo().getReleaseLabel();
            } catch (RuntimeException | LinkageError ignored) {
                seleniumVersion = "";
            }
        }
        if (!"unknown".equalsIgnoreCase(seleniumVersion)) putRuntime(runtime, "runtime.seleniumVersion", seleniumVersion);
        putRuntime(runtime, "runtime.testRunner", detectTestRunner());
        return runtime;
    }

    private static void putRuntime(Map<String, String> runtime, String key, String value) {
        if (value != null && !value.isBlank()) runtime.put(key, value.trim());
    }

    private static String detectTestRunner() {
        try {
            return StackWalker.getInstance().walk(frames -> frames
                    .map(StackWalker.StackFrame::getClassName)
                    .map(TestLens::runnerName)
                    .filter(name -> !name.isEmpty())
                    .findFirst()
                    .orElse(""));
        } catch (RuntimeException ignored) {
            return "";
        }
    }

    private static String runnerName(String className) {
        if (className.startsWith("org.testng.")) return "TestNG";
        if (className.startsWith("org.junit.jupiter.") || className.startsWith("org.junit.platform.")) return "JUnit 5";
        if (className.startsWith("org.junit.runner.") || className.startsWith("junit.framework.")) return "JUnit 4";
        return "";
    }

    private void closeTerminalReplacedScenario() {
        UiTestLensSession previous = delegate.session().orElse(null);
        if (previous == null) return;
        ScenarioScope scope;
        synchronized (finalizationLock) {
            scope = scenarioScopes.get(previous);
        }
        if (scope == null) return;
        if (previous.metadata().status() == TraceStatus.STARTED) {
            throw new TestStateException("The active scenario must be finalized before another session starts");
        }
        Throwable failure = cleanupScenario(previous);
        if (failure instanceof RuntimeException runtimeException) throw runtimeException;
        if (failure != null) throw new TestStateException("Scenario resource cleanup failed", failure);
    }
    public Optional<UiTestLensSession> session() { return delegate.session(); }

    /** Returns typed state owned by the currently active physical test invocation. @since 0.3.0 */
    public ScenarioStateManager scenarioState() { return currentScenarioScope().state(); }

    /** Returns resources owned by the currently active physical test invocation. @since 0.3.0 */
    public ScenarioResourceManager resources() { return currentScenarioScope().resources(); }

    /**
     * Returns state shared by this Lens's logical runner or manual run scope.
     * @throws TestStateException when this Lens was not attached through a managed run scope
     * @since 0.3.0
     */
    public SuiteStateManager suiteState() {
        if (suiteState == null) {
            throw new TestStateException("Suite state requires a runner-managed or explicit TestRunScope");
        }
        return suiteState;
    }
    public RetrySummary retrySummary() {
        return delegate.session().map(UiTestLensSession::retrySummary)
                .orElseGet(() -> new RetrySummary(0, java.time.Duration.ZERO, false,
                        options.retryOutcomePolicy(), false, java.util.Map.of(), java.util.Map.of(), java.util.Map.of()));
    }

    public UiLocator locator(By by) { return delegate.locator(by); }
    public UiLocator locator(By by, String label) { return delegate.locator(by, label); }
    /** Highlights an already resolved element without clicking, focusing, typing, or scrolling. @since 0.3.1 */
    public WebElement highlight(WebElement element, String label) {
        return delegate.highlightElement(element, label, HighlightState.ACTION);
    }
    /** Highlights an already resolved element with an explicit visual state. @since 0.3.1 */
    public WebElement highlight(WebElement element, String label, HighlightState state) {
        return delegate.highlightElement(element, label, state);
    }
    public UiExpect expect(By by) { return locator(by).expect(); }
    public UiExpect expect(By by, String label) { return locator(by, label).expect(); }
    public UiPageExpect expectPage() { return delegate.expectPage(); }
    public UiPageExpect expectPage(UiAssertionOptions options) { return delegate.expectPage(options); }
    /** Waits for {@code document.readyState == "complete"} using configured locator wait options. */
    public void waitForPageReady() { delegate.waitForPageReady(); }
    /** Waits for {@code document.readyState == "complete"} within the supplied total timeout. */
    public void waitForPageReady(Duration timeout) { delegate.waitForPageReady(timeout); }
    /** Waits for an interactive or complete document using configured locator wait options. */
    public void waitForInteractiveOrComplete() { delegate.waitForInteractiveOrComplete(); }
    /** Waits for an interactive or complete document within the supplied total timeout. */
    public void waitForInteractiveOrComplete(Duration timeout) { delegate.waitForInteractiveOrComplete(timeout); }
    /**
     * Waits for the default idle window in the XHR/fetch tracker. This is not complete browser-network-idle
     * detection; see {@link io.github.testlens.core.PageWaits#waitForNetworkIdle()}.
     */
    public void waitForNetworkIdle() { delegate.waitForNetworkIdle(); }
    /** Waits for the supplied XHR/fetch idle window within the supplied total timeout. */
    public void waitForNetworkIdle(Duration idleDuration, Duration timeout) {
        delegate.waitForNetworkIdle(idleDuration, timeout);
    }
    public UiLocator getByTestId(String testId) { return delegate.getByTestId(testId); }
    public UiLocator getByText(String text) { return delegate.getByText(text); }
    public UiLocator getByText(String text, String label) { return delegate.getByText(text, label); }
    public UiLocator getByTextContaining(String text) { return delegate.getByTextContaining(text); }
    public UiLocator getByPlaceholder(String placeholder) { return delegate.getByPlaceholder(placeholder); }
    public UiLocator getByLabel(String label) { return delegate.getByLabel(label); }
    public UiLocator getByAltText(String altText) { return delegate.getByAltText(altText); }
    public UiLocator getByRole(String role) { return delegate.getByRole(role); }
    public UiLocator getByRole(String role, String accessibleName) { return delegate.getByRole(role, accessibleName); }
    public ScreenshotCaptureResult captureScreenshot(String name) { return delegate.captureScreenshot(name); }
    public ScreenshotCaptureResult captureScreenshot(String name, ScreenshotCaptureOptions options) { return delegate.captureScreenshot(name, options); }
    public void scrollToElementWithArrow(WebElement element) { delegate.scrollToElementWithArrow(element); }
    public void smartUploadFile(WebElement element, String absolutePath) { delegate.smartUploadFile(element, absolutePath); }
    public <T> T apiCallWithModal(String title, String method, String url, String payloadPreview,
                                  long timeoutMs, Callable<T> call, Function<T, String> responsePreview) {
        return delegate.apiCallWithModal(title, method, url, payloadPreview, timeoutMs, call, responsePreview);
    }
    public UiStepResult step(String name, Runnable body) { return delegate.step(name, body); }
    public UiStepResult step(String name, UiStepOptions options, Runnable body) { return delegate.step(name, options, body); }

    public TestLens switchToFrame(By frame, String label) { return switchToFrame(locator(frame, label)); }
    public TestLens switchToFrame(UiLocator frame) {
        return contextOperation("context.frame", "Switch to frame: " + frame.description(),
                () -> driver().switchTo().frame(frame.resolve()));
    }
    public TestLens switchToFrame(int index, String label) {
        return contextOperation("context.frame", "Switch to frame " + label + " index=" + index,
                () -> driver().switchTo().frame(index));
    }
    public TestLens switchToParentFrame() {
        return contextOperation("context.parentFrame", "Switch to parent frame", () -> driver().switchTo().parentFrame());
    }
    public TestLens switchToDefaultContent() {
        return contextOperation("context.defaultContent", "Switch to default content", () -> driver().switchTo().defaultContent());
    }

    public String currentWindowHandle() {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("window handles")) {
            return driver().getWindowHandle();
        }
    }
    public Set<String> windowHandles() {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("window handles")) {
            return Set.copyOf(driver().getWindowHandles());
        }
    }
    public TestLens switchToWindow(String handle) { return switchToWindow(handle, handle); }
    public TestLens switchToWindow(String handle, String label) {
        return contextOperation("context.window", "Switch to window: " + label + " handle=" + handle,
                () -> driver().switchTo().window(handle));
    }
    public String waitForNewWindow(Set<String> existingHandles) {
        return waitForNewWindow(existingHandles, options.locatorOptions().timeout());
    }

    /**
     * Waits for exactly one new window with a timeout that applies to this call only. The configured locator
     * timeout and every other operation are unaffected.
     *
     * @param existingHandles the window handles that were open before the action that opens the new window
     * @param timeout the longest time to wait for the new window
     * @return the handle of the new window
     * @throws IllegalArgumentException if {@code timeout} is negative
     * @since 0.7.1
     */
    public String waitForNewWindow(Set<String> existingHandles, Duration timeout) {
        java.util.Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative()) throw new IllegalArgumentException("timeout must not be negative");
        Set<String> before = existingHandles == null ? Set.of() : Set.copyOf(existingHandles);
        emit("context.newWindow", "Waiting for one new window (timeout=" + timeout.toMillis() + " ms)",
                io.github.testlens.core.logging.UiTestLensStatus.STARTED,
                io.github.testlens.core.logging.UiTestLensLogLevel.INFO, null);
        try {
            Set<String> difference = new WebDriverWait(driver(), timeout)
                    .pollingEvery(pollIntervalFor(timeout, options.locatorOptions()))
                    .until(webDriver -> {
                        Set<String> found = new LinkedHashSet<>(webDriver.getWindowHandles());
                        found.removeAll(before);
                        return found.isEmpty() ? null : found;
                    });
            if (difference.size() != 1) {
                throw new NoSuchWindowException("Expected exactly one new window; found " + difference.size() + ": " + difference);
            }
            String handle = difference.iterator().next();
            emit("context.newWindow", "New window detected: " + handle,
                    io.github.testlens.core.logging.UiTestLensStatus.PASSED,
                    io.github.testlens.core.logging.UiTestLensLogLevel.INFO, null);
            return handle;
        } catch (RuntimeException failure) {
            emit("context.newWindow", "New window detection failed (timeout=" + timeout.toMillis() + " ms)",
                    io.github.testlens.core.logging.UiTestLensStatus.FAILED,
                    io.github.testlens.core.logging.UiTestLensLogLevel.ERROR, failure);
            throw failure;
        }
    }
    /**
     * The configured timeout keeps the configured poll interval unchanged. Only a per-call timeout that is shorter
     * than both the configured timeout and the poll interval polls at the timeout, so the wait still gets its final
     * check at the deadline instead of overshooting it by one interval.
     */
    static Duration pollIntervalFor(Duration applied, io.github.testlens.selenium.locator.UiLocatorOptions locatorOptions) {
        Duration interval = locatorOptions.pollInterval();
        if (applied.compareTo(locatorOptions.timeout()) >= 0) return interval;
        return !applied.isZero() && interval.compareTo(applied) > 0 ? applied : interval;
    }

    public TestLens switchToNewWindow(Set<String> existingHandles, String label) {
        return switchToWindow(waitForNewWindow(existingHandles), label);
    }

    public TestLensAlert alert() { return new TestLensAlert(driver(), options.locatorOptions(), delegate); }

    /** Returns the network diagnostics owned by this Lens facade. */
    public NetworkDiagnostics network() { return delegate.network(); }

    /**
     * Returns the managed and low-level authentication-state service owned by this Lens instance.
     *
     * @return the persistent per-Lens authentication-state manager
     * @since 0.3.0
     */
    public AuthStateManager authState() { return delegate.auth(); }

    /**
     * Runs the facade finalization pipeline once and requests a passed terminal outcome.
     * The first finalizer wins, concurrent callers share the same result, and the WebDriver is never quit.
     */
    public TestLensFinalizationResult finishPassed() {
        return finish(FinalizationOutcome.PASSED, null, null);
    }

    /** Runs the facade finalization pipeline once and requests a failed terminal outcome. */
    public TestLensFinalizationResult finishFailed(Throwable originalFailure) {
        return finish(FinalizationOutcome.FAILED, originalFailure, null);
    }

    /**
     * Captures the evidence that only the live page can give: the failure screenshots and, with the failure bundle,
     * the page context, browser metadata, console and page source that are enabled. Call it as soon as a test has
     * failed when teardown code signs out, navigates or clears cookies before {@link #finishFailed(Throwable)} runs.
     *
     * <p>The session stays open. A failed finalization of the same session uses this evidence instead of capturing
     * again. Only the first call for a session captures; without an active session, or after its finalization, the
     * call does nothing. Capture problems are reported by the finalization result and are not thrown. The browser is
     * not navigated and no window or session is opened.</p>
     *
     * @since 0.7.2
     */
    public void captureFailureEvidence() { captureEvidenceNow(null); }

    /**
     * Captures like {@link #captureFailureEvidence()} and asks the provider for the masks the failed page needs. They
     * add to the masks of {@link TestLensOptions} and cover the diagnostic and the clean screenshot. If they cannot be
     * applied, neither image is written and the report states the reason. A {@code null} provider counts as such a
     * failure. The provider has no effect when the evidence of the session has already been captured.
     *
     * @param masks provider of the masks for the failure screenshots
     * @since 0.7.2
     */
    public void captureFailureEvidence(VisualMaskProvider masks) {
        // Sensitive content was announced, so a missing provider must not lead to an unmasked image.
        captureEvidenceNow(masks == null ? driver -> null : masks);
    }

    private void captureEvidenceNow(VisualMaskProvider masks) {
        UiTestLensSession session = delegate.session().orElse(null);
        if (session == null || session.metadata().status() != TraceStatus.STARTED) return;
        // The lock is held while capturing so that a concurrent finalizer waits for the evidence.
        synchronized (finalizationLock) {
            if (finalization != null && finalizedSession == session) return;
            if (failureEvidence == null || failureEvidence.session() != session) {
                // Kept for the finalizer, which has to apply the same masks if it captures again.
                if (masks != null) failureMasks = masks;
                try {
                    failureEvidence = captureEvidence(session, sessionOutputDirectory(session));
                } catch (RuntimeException | Error unavailable) {
                    // The finalizer captures again and reports what is wrong; the test failure stays the failure.
                    failureEvidence = null;
                }
            }
        }
    }

    private FailureEvidence evidenceFor(UiTestLensSession session, Path directory) {
        synchronized (finalizationLock) {
            if (failureEvidence != null && failureEvidence.session() == session) return failureEvidence;
        }
        return captureEvidence(session, directory);
    }

    private FailureEvidence captureEvidence(UiTestLensSession session, Path directory) {
        try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("failure evidence")) {
            return captureMarkedEvidence(session, directory);
        }
    }

    private FailureEvidence captureMarkedEvidence(UiTestLensSession session, Path directory) {
        List<Throwable> diagnostics = new ArrayList<>();
        FailureBundleCapture bundle = null;
        Path screenshot = null;
        VisualMaskProvider requested;
        synchronized (finalizationLock) { requested = failureMasks; }
        if (options.failureBundleOptions().enabled()) {
            List<VisualMaskProvider> providers = new ArrayList<>(options.maskProviders());
            if (requested != null) providers.add(requested);
            bundle = new FailureBundleCapture(driver(), delegate, session, options, directory, providers);
            screenshot = bundle.captureDiagnosticScreenshot(options.screenshotOnFailure());
            bundle.captureCleanScreenshot(options.screenshotOnFailure());
            bundle.captureBrowserState();
        } else if (options.screenshotOnFailure()) {
            screenshot = captureLegacyFailureScreenshot(directory, diagnostics, requested);
        } else {
            recordFailureScreenshotDisabled(session);
        }
        return new FailureEvidence(session, bundle, screenshot, diagnostics);
    }

    /** Runs the facade finalization pipeline once and requests a skipped terminal outcome. */
    public TestLensFinalizationResult finishSkipped(String reason) {
        return finish(FinalizationOutcome.SKIPPED, null, reason);
    }

    private TestLensFinalizationResult finish(FinalizationOutcome outcome,
                                              Throwable originalFailure,
                                              String skipReason) {
        // Cleanup can quit or detach the browser; a session ended on purpose is not a page health failure.
        delegate.pageHealthGuard().close();
        UiTestLensSession session = delegate.session().orElse(null);
        if (session == null) {
            List<Throwable> diagnostics = new ArrayList<>();
            diagnostics.add(new IllegalStateException("No Test Lens session was started"));
            return new TestLensFinalizationResult(null, null, null, null, null, safeDiagnostics(diagnostics));
        }

        FinalizationRequest request = requestFor(session, outcome, originalFailure, skipReason);
        FacadeFinalization finalization;
        boolean owner;
        synchronized (finalizationLock) {
            if (finalizedSession != session || this.finalization == null) {
                finalizedSession = session;
                this.finalization = new FacadeFinalization(request);
            }
            finalization = this.finalization;
            owner = finalization.claim();
        }
        if (owner) {
            try {
                finalization.complete(runFinalization(session, finalization.request()));
            } catch (Throwable failure) {
                // A critical evidence failure must not abandon invocation-owned resources.
                try {
                    abortFinalization(session, finalization.request(), failure);
                } finally {
                    finalization.complete(new FinalizationCompletion(null, failure));
                }
            }
        }
        return finalization.await();
    }

    private void abortFinalization(UiTestLensSession session, FinalizationRequest request, Throwable failure) {
        Throwable original = request.originalFailure();
        if (original != null) addSuppressed(original, failure);
        try {
            Throwable cleanupFailure = cleanupScenario(session);
            if (cleanupFailure != null) addSuppressed(failure, cleanupFailure);
        } catch (Throwable cleanupFailure) {
            addSuppressed(failure, cleanupFailure);
        } finally {
            try {
                delegate.stopNetworkDiagnostics();
            } catch (Throwable stopFailure) {
                addSuppressed(failure, stopFailure);
            } finally {
                if (session.metadata().status() == TraceStatus.STARTED) {
                    try {
                        session.finishFailed(original == null ? failure : original);
                    } catch (Throwable finishFailure) {
                        addSuppressed(failure, finishFailure);
                    }
                }
                releaseCommands();
            }
        }
    }

    private FinalizationRequest requestFor(UiTestLensSession session, FinalizationOutcome requested,
                                           Throwable originalFailure, String skipReason) {
        TraceStatus current = session.metadata().status();
        if (current == TraceStatus.STARTED) {
            return new FinalizationRequest(requested, originalFailure, skipReason, true);
        }
        FinalizationOutcome effective = switch (current) {
            case PASSED -> FinalizationOutcome.PASSED;
            case FAILED -> FinalizationOutcome.FAILED;
            case SKIPPED -> FinalizationOutcome.SKIPPED;
            default -> requested;
        };
        return new FinalizationRequest(effective, null, null, false);
    }

    private FinalizationCompletion runFinalization(UiTestLensSession session, FinalizationRequest request) {
        List<Throwable> diagnostics = new ArrayList<>();
        FinalizationOutcome outcome = request.outcome();
        Throwable originalFailure = request.originalFailure();
        String skipReason = request.skipReason();

        Path directory = sessionOutputDirectory(session);
        RetryPolicyViolationException policyViolation = null;
        RetryPolicyViolationException predictedPolicyViolation = request.finishSession()
                ? policyViolationFor(outcome, session) : null;
        boolean failedOutcome = outcome == FinalizationOutcome.FAILED || predictedPolicyViolation != null;
        if (failedOutcome) markFailureFreeze(session,
                outcome == FinalizationOutcome.FAILED ? originalFailure : predictedPolicyViolation);
        FailureBundleCapture bundle = null;
        Path screenshotPath = null;

        if (failedOutcome) {
            observe(FinalizationStage.FAILURE_EVIDENCE);
            Throwable effectiveFailure = outcome == FinalizationOutcome.FAILED
                    ? originalFailure : predictedPolicyViolation;
            FailureEvidence evidence = evidenceFor(session, directory);
            bundle = evidence.bundle();
            screenshotPath = evidence.screenshot();
            diagnostics.addAll(evidence.diagnostics());
            if (bundle != null) captureRemaining(bundle, effectiveFailure, predictedPolicyViolation != null);
        }

        Throwable cleanupFailure = cleanupScenario(session);
        if (cleanupFailure != null) {
            diagnostics.add(cleanupFailure);
            if (outcome == FinalizationOutcome.FAILED && originalFailure != null) {
                addSuppressed(originalFailure, cleanupFailure);
            } else if (predictedPolicyViolation != null) {
                addSuppressed(predictedPolicyViolation, cleanupFailure);
            } else {
                outcome = FinalizationOutcome.FAILED;
                originalFailure = cleanupFailure;
                failedOutcome = true;
                markFailureFreeze(session, cleanupFailure);
                FailureEvidence evidence = evidenceFor(session, directory);
                bundle = evidence.bundle();
                screenshotPath = evidence.screenshot();
                diagnostics.addAll(evidence.diagnostics());
                if (bundle != null) captureRemaining(bundle, cleanupFailure, false);
            }
        }

        try {
            observe(FinalizationStage.NETWORK_STOP);
            delegate.stopNetworkDiagnostics();
        } catch (RuntimeException failure) {
            diagnostics.add(failure);
        }

        if (request.finishSession()) {
            try {
                observe(FinalizationStage.SESSION_FINISH);
                switch (outcome) {
                    case PASSED -> session.finishPassed();
                    case FAILED -> session.finishFailed(originalFailure);
                    case SKIPPED -> session.finishSkipped(skipReason);
                }
            } catch (RetryPolicyViolationException failure) {
                policyViolation = failure;
            } catch (RuntimeException failure) {
                diagnostics.add(failure);
            }
        }

        releaseCommands();
        Path json = directory.resolve("trace.json");
        Path html = directory.resolve("report.html");
        try {
            observe(FinalizationStage.JSON_EXPORT);
            session.exportJson(json);
        } catch (RuntimeException failure) { diagnostics.add(failure); json = null; }
        try {
            observe(FinalizationStage.HTML_EXPORT);
            session.exportHtml(html);
        } catch (RuntimeException failure) { diagnostics.add(failure); html = null; }
        if (options.cleanupHudOnFinish() && delegate.visualRuntimeTouched()) {
            try {
                observe(FinalizationStage.HUD_CLEANUP);
                delegate.clearDebugArtifacts();
            } catch (RuntimeException failure) { diagnostics.add(failure); }
        }
        if (bundle != null) {
            observe(FinalizationStage.BUNDLE_COMPLETE);
            bundle.complete(json, html);
            diagnostics.addAll(bundle.failures());
        }
        List<Throwable> safeDiagnostics = safeDiagnostics(diagnostics);
        TestLensFinalizationResult result = new TestLensFinalizationResult(
                session, directory, json, html, screenshotPath, safeDiagnostics);
        if (cleanupFailure instanceof Error) {
            return new FinalizationCompletion(result, cleanupFailure);
        }
        if (policyViolation != null) {
            RetryPolicyViolationException finalPolicyViolation = policyViolation;
            safeDiagnostics.forEach(failure -> {
                if (failure != finalPolicyViolation) finalPolicyViolation.addSuppressed(failure);
            });
            return new FinalizationCompletion(result, finalPolicyViolation);
        }
        if (cleanupFailure != null && request.outcome() != FinalizationOutcome.FAILED) {
            return new FinalizationCompletion(result, cleanupFailure);
        }
        return new FinalizationCompletion(result, null);
    }

    private static void captureRemaining(FailureBundleCapture bundle, Throwable failure, boolean policyFailure) {
        try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("failure evidence")) {
            bundle.captureRemaining(failure, policyFailure);
        }
    }

    private ScenarioScope currentScenarioScope() {
        UiTestLensSession current = delegate.session()
                .orElseThrow(() -> new TestStateException("No active Test Lens scenario session"));
        if (current.metadata().status() != TraceStatus.STARTED) {
            throw new TestStateException("Scenario state scope is closed");
        }
        synchronized (finalizationLock) {
            return scenarioScopes.computeIfAbsent(current, ignored -> new ScenarioScope());
        }
    }

    private Throwable cleanupScenario(UiTestLensSession session) {
        observe(FinalizationStage.RESOURCE_CLEANUP);
        ScenarioScope scope;
        synchronized (finalizationLock) {
            scope = scenarioScopes.get(session);
        }
        if (scope == null) return null;
        List<Throwable> failures;
        try {
            failures = scope.close();
        } finally {
            synchronized (finalizationLock) {
                if (scenarioScopes.get(session) == scope) scenarioScopes.remove(session);
            }
        }
        if (failures.isEmpty()) return null;
        for (Throwable failure : failures) {
            if (failure instanceof Error) {
                for (Throwable secondary : failures) addSuppressed(failure, secondary);
                return failure;
            }
        }
        TestStateException aggregate = new TestStateException("One or more scenario resources could not be cleaned",
                failures.get(0));
        for (int index = 1; index < failures.size(); index++) aggregate.addSuppressed(failures.get(index));
        return aggregate;
    }

    private static void addSuppressed(Throwable primary, Throwable secondary) {
        if (primary == secondary) return;
        for (Throwable existing : primary.getSuppressed()) if (existing == secondary) return;
        primary.addSuppressed(secondary);
    }

    private static void markFailureFreeze(UiTestLensSession session, Throwable failure) {
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.FAILED,
                        "Terminal failure accepted")
                .message(failure == null ? "Terminal failure" : failure.getMessage())
                .failure(failure == null ? null : TraceFailure.from(failure, false))
                .attribute("testlens.recorder.failureFreeze", "true")
                .build());
    }

    private void observe(FinalizationStage stage) {
        finalizationObserver.before(stage);
    }

    private RetryPolicyViolationException policyViolationFor(FinalizationOutcome outcome, UiTestLensSession session) {
        if (outcome != FinalizationOutcome.PASSED) return null;
        long retries = session.retrySummary().totalRetries();
        boolean triggered = switch (options.retryOutcomePolicy()) {
            case REPORT_ONLY, WARN -> false;
            case FAIL_ON_ANY_RETRY -> retries >= 1;
            case FAIL_AFTER_N -> retries > options.allowedRetries();
        };
        return triggered ? new RetryPolicyViolationException(options.retryOutcomePolicy(), session.retrySummary()) : null;
    }

    private List<Throwable> safeDiagnostics(List<Throwable> failures) {
        return failures.stream().map(failure -> diagnosticCopy(failure, 0)).toList();
    }

    private Throwable diagnosticCopy(Throwable failure, int depth) {
        if (failure == null || depth >= 16) return null;
        DiagnosticFailure safe = new DiagnosticFailure(failure.getClass().getName(),
                options.redactionPolicy().redact(failure.getMessage()), diagnosticCopy(failure.getCause(), depth + 1));
        safe.setStackTrace(failure.getStackTrace());
        for (Throwable suppressed : failure.getSuppressed()) {
            Throwable copy = diagnosticCopy(suppressed, depth + 1);
            if (copy != null) safe.addSuppressed(copy);
        }
        return safe;
    }

    /** States in the trace that no failure screenshot exists because the configuration disabled it. */
    private static void recordFailureScreenshotDisabled(UiTestLensSession session) {
        try {
            session.attachArtifact(io.github.testlens.core.trace.TraceArtifact.unavailable("Failure diagnostic",
                            io.github.testlens.core.trace.TraceArtifactType.SCREENSHOT,
                            io.github.testlens.core.trace.TraceArtifactStatus.SKIPPED_BY_CONFIGURATION,
                            "Disabled by screenshotOnFailure=false")
                    .withMetadata(io.github.testlens.core.trace.TraceArtifact.PURPOSE, "failure-diagnostic"));
        } catch (RuntimeException ignored) {
            // The record is diagnostic only.
        }
    }

    private Path captureLegacyFailureScreenshot(Path directory, List<Throwable> diagnostics, VisualMaskProvider masks) {
        try {
            ScreenshotCaptureOptions.Builder capture = ScreenshotCaptureOptions.builder()
                    .outputDirectory(directory.resolve("screenshots"))
                    .fileNamePrefix("failure")
                    .includeTimestamp(false)
                    .overwriteExisting(false)
                    .attachToSession(true)
                    .purpose("failure-diagnostic");
            if (masks != null) capture.maskProvider(masks);
            ScreenshotCaptureResult screenshot = delegate.captureScreenshot("failure", capture.build());
            if (!screenshot.isCaptured() && screenshot.exception() != null) diagnostics.add(screenshot.exception());
            return screenshot.path();
        } catch (RuntimeException failure) {
            diagnostics.add(failure);
            return null;
        }
    }

    private enum FinalizationOutcome {
        PASSED,
        FAILED,
        SKIPPED
    }

    enum FinalizationStage {
        FAILURE_EVIDENCE,
        RESOURCE_CLEANUP,
        NETWORK_STOP,
        SESSION_FINISH,
        JSON_EXPORT,
        HTML_EXPORT,
        HUD_CLEANUP,
        BUNDLE_COMPLETE
    }

    @FunctionalInterface
    interface FinalizationObserver {
        void before(FinalizationStage stage);
    }

    private record FailureEvidence(UiTestLensSession session, FailureBundleCapture bundle, Path screenshot,
                                   List<Throwable> diagnostics) { }

    private record FinalizationRequest(FinalizationOutcome outcome, Throwable originalFailure,
                                       String skipReason, boolean finishSession) { }

    private record FinalizationCompletion(TestLensFinalizationResult result, Throwable terminalFailure) { }

    private static final class FacadeFinalization {
        private final FinalizationRequest request;
        private final CompletableFuture<FinalizationCompletion> completion = new CompletableFuture<>();
        private boolean claimed;

        private FacadeFinalization(FinalizationRequest request) {
            this.request = request;
        }

        private boolean claim() {
            if (claimed) return false;
            claimed = true;
            return true;
        }

        private FinalizationRequest request() {
            return request;
        }

        private void complete(FinalizationCompletion value) {
            completion.complete(value);
        }

        private TestLensFinalizationResult await() {
            FinalizationCompletion value = completion.join();
            Throwable failure = value.terminalFailure();
            if (failure instanceof RuntimeException runtimeException) throw runtimeException;
            if (failure instanceof Error error) throw error;
            if (failure != null) throw new RuntimeException(failure);
            return value.result();
        }
    }

    private static final class DiagnosticFailure extends RuntimeException {
        private final String originalType;
        private DiagnosticFailure(String originalType, String message, Throwable cause) {
            super(message, cause, true, true);
            this.originalType = originalType;
        }
        @Override public String toString() {
            return originalType + (getMessage() == null ? "" : ": " + getMessage());
        }
    }

    private TestLens contextOperation(String action, String description, Runnable operation) {
        emit(action, description, io.github.testlens.core.logging.UiTestLensStatus.STARTED,
                io.github.testlens.core.logging.UiTestLensLogLevel.INFO, null);
        try {
            operation.run();
            emit(action, description, io.github.testlens.core.logging.UiTestLensStatus.PASSED,
                    io.github.testlens.core.logging.UiTestLensLogLevel.INFO, null);
            return this;
        } catch (RuntimeException failure) {
            emit(action, description, io.github.testlens.core.logging.UiTestLensStatus.FAILED,
                    io.github.testlens.core.logging.UiTestLensLogLevel.ERROR, failure);
            throw failure;
        }
    }

    private void emit(String action, String description,
                      io.github.testlens.core.logging.UiTestLensStatus status,
                      io.github.testlens.core.logging.UiTestLensLogLevel level,
                      Throwable failure) {
        delegate.emitConsumerOperation(action, description, status, level, failure);
    }

    private static final int MAX_READABLE_DIRECTORY = 48;

    private Path sessionOutputDirectory(UiTestLensSession session) {
        return options.outputRoot().resolve(sanitize(session.metadata().name())).resolve(session.id());
    }

    private static String sanitize(String value) {
        String safe = value == null ? "session" : value.trim().toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^a-z0-9._-]+", "-").replaceAll("-+", "-")
                .replaceAll("(^[-.]+|[-.]+$)", "");
        if (safe.isBlank()) return "session";
        // The session id below this directory keeps sessions apart; this part is for the reader. It is bounded because
        // browsers on Windows cannot open the report files of a long path. The digest separates equal prefixes.
        if (safe.length() <= MAX_READABLE_DIRECTORY) return safe;
        String digest = java.util.UUID.nameUUIDFromBytes(safe.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        return safe.substring(0, MAX_READABLE_DIRECTORY - 9).replaceAll("[-._]+$", "") + "-" + digest.substring(0, 8);
    }
}
