package io.github.testlens.selenium.locator;

import io.github.testlens.JsOverlayDebug;
import io.github.testlens.HighlightState;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.logging.TargetDescriptor;
import io.github.testlens.selenium.actionability.ActionabilityReport;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.assertions.UiExpect;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthGuard;
import io.github.testlens.core.trace.command.CommandContext;
import org.openqa.selenium.By;
import org.openqa.selenium.ElementClickInterceptedException;
import org.openqa.selenium.ElementNotInteractableException;
import org.openqa.selenium.Keys;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.ui.ExpectedCondition;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.Select;
import org.openqa.selenium.support.ui.WebDriverWait;
import org.openqa.selenium.interactions.Actions;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * Represents a lazy locator query and the actions, observations, waits, and assertions performed against it.
 * Derived locators preserve the configured locator options and resolve fresh elements for each operation.
 */
public final class UiLocator {
    private final WebDriver driver;
    private final JsOverlayDebug overlay;
    private final UiLocatorDescription description;
    private final TargetDescriptor assertionTarget;
    private final UiLocatorOptions options;
    private final UiLocatorResolver resolver;
    private final PageHealthGuard pageHealth;
    private final OverlayLogger logger;
    private final LongSupplier nanoTicker;
    private final String operationSession = UUID.randomUUID().toString();
    private final AtomicLong operationSequence = new AtomicLong();
    private final ThreadLocal<OperationState> activeOperation = new ThreadLocal<>();
    private volatile WebElement lastAssertionElement;
    private volatile WebElement lastWaitElement;

    public UiLocator(WebDriver driver,
                     By by,
                     String label,
                     JsOverlayDebug overlay,
                     UiLocatorOptions options,
                     OverlayLogger logger) {
        this(driver, by, label, overlay, options, logger, System::nanoTime);
    }

    UiLocator(WebDriver driver, By by, String label, JsOverlayDebug overlay,
              UiLocatorOptions options, OverlayLogger logger, LongSupplier nanoTicker) {
        this(driver, by, label, overlay, options, logger, nanoTicker, explicitAssertionTarget(label));
    }

    private UiLocator(WebDriver driver, By by, String label, JsOverlayDebug overlay,
                      UiLocatorOptions options, OverlayLogger logger, LongSupplier nanoTicker,
                      TargetDescriptor assertionTarget) {
        this.driver = Objects.requireNonNull(driver, "driver must not be null");
        this.overlay = Objects.requireNonNull(overlay, "overlay must not be null");
        this.description = UiLocatorDescription.of(by, label);
        this.assertionTarget = assertionTarget;
        this.options = options != null ? options : UiLocatorOptions.defaults();
        this.pageHealth = PageHealthGuard.of(overlay.pageHealth());
        this.resolver = new UiLocatorResolver(driver, pageHealth, description.displayName());
        this.logger = logger != null ? logger : OverlayLogger.noop();
        this.nanoTicker = nanoTicker == null ? System::nanoTime : nanoTicker;
    }

    /**
     * Internal integration factory for a generated display description. The description is preserved,
     * but is not reported as an assertion target name explicitly supplied by a test author.
     * @since 0.7.0
     */
    public static UiLocator withGeneratedDescription(WebDriver driver, By by, String displayLabel,
                                                     JsOverlayDebug overlay, UiLocatorOptions options,
                                                     OverlayLogger logger) {
        return new UiLocator(driver, by, displayLabel, overlay, options, logger, System::nanoTime,
                TargetDescriptor.none().withMetadata("labelProvenance", "GENERATED"));
    }

    /**
     * Returns assertion diagnostic input without resolving an element. Only a separately known user
     * label is included; emitted copies cross the existing logger/session redaction boundary.
     * @since 0.7.0
     */
    public TargetDescriptor assertionTarget() { return assertionTarget; }

    private static TargetDescriptor explicitAssertionTarget(String label) {
        String value = label == null ? "" : label.trim();
        return value.isBlank() ? TargetDescriptor.none().withMetadata("labelProvenance", "NONE")
                : TargetDescriptor.label(value).withMetadata("labelProvenance", "EXPLICIT_USER");
    }

    private TargetDescriptor inheritedAssertionTarget() {
        return assertionTarget.label() == null || assertionTarget.label().isBlank() ? assertionTarget
                : assertionTarget.withMetadata("labelProvenance", "INHERITED_USER");
    }

    /**
     * Activates the current element through the recommended Test Lens click path.
     * Uses one bounded NATIVE, ACTIONS, POINT, then optional JavaScript fallback cascade. Physical stages dispatch
     * only through a current hit point owned by this element or one of its descendants. The JavaScript stage is
     * enabled by default and can be disabled through {@link UiLocatorOptions.Builder#javascriptClickFallback(boolean)}.
     * Highlighting is visual decoration only and actionability reporting remains best-effort diagnostics.
     *
     * @return this locator
     */
    public UiLocator click() {
        return executeClick();
    }

    private UiLocator executeClick() {
        final String action = "click";
        final long startedNanos = System.nanoTime();
        final long timeoutNanos = options.timeout().toNanos();
        final long deadlineNanos = startedNanos > Long.MAX_VALUE - timeoutNanos
                ? Long.MAX_VALUE : startedNanos + timeoutNanos;
        emit(UiTestLensEventType.LOCATOR_ACTION_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Locator action started", action, 0, null, null);
        RuntimeException lastFailure = null;
        String lastActionabilitySummary = "";
        WebElement lastElement = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long attemptStarted = 0;
            boolean operationStarted = false;
            try {
                long remainingNanos = Math.max(1L, deadlineNanos - System.nanoTime());
                WebElement element = resolve(options.withTimeout(Duration.ofNanos(remainingNanos)));
                lastElement = element;
                attemptStarted = nanoTicker.getAsLong();
                operationStarted = true;
                ActionabilityReport report = safeActionability(element);
                lastActionabilitySummary = report == null ? "" : report.summary();
                overlay.smartClickWithOverlayHandler(
                        element, description.displayName(), options.javascriptClickFallback());
                emit(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                        "Locator action passed", action, attempt, null, null);
                overlay.automaticHighlight(element, description.displayName(), HighlightState.SUCCESS);
                return this;
            } catch (RuntimeException failure) {
                lastFailure = failure;
                boolean deadlineExhausted = System.nanoTime() >= deadlineNanos;
                if (!shouldRetryAction(failure, operationStarted) || attempt >= options.maxRetries() || deadlineExhausted) {
                    emit(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                            "Locator action failed", action, attempt, null, failure);
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.FAILURE);
                    throw locatorException(action, failure, lastActionabilitySummary);
                }
                if (operationStarted) {
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.RETRY);
                    emitRecoveryRetry("action", action, attempt, attempt + 1,
                            elapsedNanos(attemptStarted), effectiveRetryCause(failure), null);
                }
            }
        }
        throw locatorException(action, lastFailure, lastActionabilitySummary);
    }

    public UiLocator fill(String value) {
        return execute("fill", element -> {
            ActionabilityReport report = safeActionability(element);
            element.clear();
            if (value != null) {
                element.sendKeys(value);
            }
            return report;
        }, value == null ? 0 : value.length());
    }

    public UiLocator clear() {
        return execute("clear", element -> {
            ActionabilityReport report = safeActionability(element);
            element.clear();
            return report;
        });
    }

    /** Resolves this locator once and draws a neutral manual decoration only. @since 0.3.1 */
    public UiLocator highlight() { return highlight(HighlightState.ACTION); }

    /** Resolves this locator once and draws the requested manual state without interaction or scrolling. @since 0.3.1 */
    public UiLocator highlight(HighlightState state) {
        overlay.highlightElement(resolve(), description.displayName(), state);
        return this;
    }

    public UiLocator pressEnter() {
        return press(Keys.ENTER);
    }

    public UiLocator press(CharSequence... keys) {
        CharSequence[] effectiveKeys = keys == null ? new CharSequence[0] : keys;
        return execute("press", element -> {
            ActionabilityReport report = safeActionability(element);
            element.sendKeys(effectiveKeys);
            return report;
        });
    }

    public UiLocator selectByVisibleText(String text) {
        Objects.requireNonNull(text, "visible text must not be null");
        return execute("select visible text '" + safePreview(text) + "'", element -> {
            ActionabilityReport report = safeActionability(element);
            new Select(element).selectByVisibleText(text);
            return report;
        });
    }

    public UiLocator selectByValue(String value) {
        Objects.requireNonNull(value, "select value must not be null");
        return execute("select value '" + safePreview(value) + "'", element -> {
            ActionabilityReport report = safeActionability(element);
            new Select(element).selectByValue(value);
            return report;
        });
    }

    public UiLocator selectByIndex(int index) {
        return execute("select index " + index, element -> {
            ActionabilityReport report = safeActionability(element);
            new Select(element).selectByIndex(index);
            return report;
        });
    }

    public String selectedText() {
        return read("selectedText", element -> new Select(element).getFirstSelectedOption().getText());
    }

    public String selectedValue() {
        return read("selectedValue", element -> new Select(element).getFirstSelectedOption().getAttribute("value"));
    }

    public UiLocator hover() {
        return execute("hover", element -> {
            new Actions(driver).moveToElement(element).perform();
            return null;
        });
    }

    public UiLocator doubleClick() {
        return execute("doubleClick", element -> {
            ActionabilityReport report = safeActionability(element);
            new Actions(driver).doubleClick(element).perform();
            return report;
        });
    }

    public UiLocator rightClick() {
        return execute("rightClick", element -> {
            ActionabilityReport report = safeActionability(element);
            new Actions(driver).contextClick(element).perform();
            return report;
        });
    }

    public String textContent() {
        return read("textContent", WebElement::getText);
    }

    /** Returns the accessible name computed by the browser/WebDriver. */
    public String accessibleName() {
        return read("accessibleName", WebElement::getAccessibleName);
    }

    public boolean isVisible() {
        return read("isVisible", WebElement::isDisplayed);
    }

    public boolean isEnabled() {
        return read("isEnabled", WebElement::isEnabled);
    }

    public String attribute(String name) {
        Objects.requireNonNull(name, "attribute name must not be null");
        return read("attribute", element -> element.getAttribute(name));
    }

    public String property(String name) {
        Objects.requireNonNull(name, "property name must not be null");
        return read("property", element -> element.getDomProperty(name));
    }

    public String value() {
        return attribute("value");
    }

    public List<WebElement> resolveAll() {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("locator")) {
            return resolveAllMarked();
        }
    }

    private List<WebElement> resolveAllMarked() {
        emit(UiTestLensEventType.LOCATOR_RESOLVE_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Resolving locator collection", "resolveAll", 0, null, null);
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long started = nanoTicker.getAsLong();
            try {
                List<WebElement> elements = List.copyOf(CompositeBy.find(driver, by()));
                emit(UiTestLensEventType.LOCATOR_RESOLVE_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                        "Locator collection resolved", "resolveAll", elements.size(), null, null,
                        locatorObservation("FIND_MANY", "RESOLVED", elements.size(), elapsedNanos(started)));
                return elements;
            } catch (RuntimeException failure) {
                lastFailure = failure;
                if (!(effectiveRetryCause(failure) instanceof StaleElementReferenceException)
                        || !options.retryOnStaleElement() || attempt >= options.maxRetries()) {
                    emit(UiTestLensEventType.LOCATOR_RESOLVE_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                            "Locator collection resolve failed", "resolveAll", attempt, null, failure,
                            locatorObservation("FIND_MANY", outcome(failure), null, elapsedNanos(started)));
                    throw locatorException("resolveAll", failure, "");
                }
                emitRecoveryRetry("collection", "resolveAll", attempt, attempt + 1,
                        elapsedNanos(started), effectiveRetryCause(failure), null);
            }
        }
        throw locatorException("resolveAll", lastFailure, "");
    }

    public int count() {
        int count = resolveAll().size();
        emit(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                "Locator count read: " + count, "count", 1, null, null);
        return count;
    }

    /** Returns a lazy query that selects the zero-based item at the specified pipeline stage. */
    public UiLocator nth(int index) {
        return derived(CompositeBy.index(by(), index), collectionLabel("[" + index + "]"));
    }

    /** Returns a lazy query that selects the first item at the specified pipeline stage. */
    public UiLocator first() {
        return derived(CompositeBy.index(by(), 0), collectionLabel("[first]"));
    }

    /** Returns a lazy query that selects the last item at the specified pipeline stage. */
    public UiLocator last() {
        return derived(CompositeBy.last(by()), collectionLabel("[last]"));
    }

    /**
     * Returns a lazy query for matching descendants of every current parent element.
     * The returned elements cannot escape a parent's subtree, including when the supplied XPath begins with
     * {@code //}. The parent itself is not a descendant.
     */
    public UiLocator locator(By descendant) {
        Objects.requireNonNull(descendant, "descendant locator must not be null");
        return new UiLocator(driver, CompositeBy.descendants(by(), descendant),
                description() + " >> " + safePreview(String.valueOf(descendant)), overlay, options, logger, nanoTicker,
                TargetDescriptor.none().withMetadata("labelProvenance", "GENERATED"));
    }

    /** Returns the same scoped descendant query as {@link #locator(By)} with a diagnostic label. */
    public UiLocator locator(By descendant, String label) {
        Objects.requireNonNull(descendant, "descendant locator must not be null");
        return new UiLocator(driver, CompositeBy.descendants(by(), descendant), label, overlay, options, logger, nanoTicker);
    }

    /**
     * Returns a scoped descendant query using another locator from the same WebDriver.
     * This operation does not cross shadow-root, frame, or window boundaries automatically.
     */
    public UiLocator locator(UiLocator descendant) {
        requireSameDriver(descendant);
        return new UiLocator(driver, CompositeBy.descendants(by(), descendant.by()),
                description() + " >> " + descendant.description(), overlay, options, logger, nanoTicker,
                descendant.inheritedAssertionTarget());
    }

    /** Filters the current collection by exact visible text at this pipeline stage. */
    public UiLocator filterByText(String expectedText) {
        Objects.requireNonNull(expectedText, "expected text must not be null");
        return derived(CompositeBy.text(by(), expectedText, false), description() + " | text equals");
    }

    /** Filters the current collection by a case-sensitive visible-text substring at this pipeline stage. */
    public UiLocator filterByTextContaining(String expectedText) {
        Objects.requireNonNull(expectedText, "expected text must not be null");
        return derived(CompositeBy.text(by(), expectedText, true), description() + " | text contains");
    }

    /** Filters the current collection by an exact DOM attribute value at this pipeline stage. */
    public UiLocator filterByAttribute(String attributeName, String expectedValue) {
        if (attributeName == null || attributeName.isBlank()) {
            throw new IllegalArgumentException("attribute name must not be blank");
        }
        Objects.requireNonNull(expectedValue, "expected attribute value must not be null");
        return derived(CompositeBy.attribute(by(), attributeName, expectedValue),
                description() + " | attribute " + safePreview(attributeName));
    }

    /**
     * Keeps each current parent whose own subtree contains a matching descendant.
     * Unlike {@link #locator(By)}, this method returns the parent rather than the matching descendant.
     */
    public UiLocator filterHas(By descendant) {
        Objects.requireNonNull(descendant, "descendant locator must not be null");
        return derived(CompositeBy.has(by(), descendant),
                description() + " | has(" + safePreview(String.valueOf(descendant)) + ")");
    }

    /** Keeps each current parent whose own subtree matches the same-driver descendant locator. */
    public UiLocator filterHas(UiLocator descendant) {
        requireSameDriver(descendant);
        return derived(CompositeBy.has(by(), descendant.by()),
                description() + " | has(" + descendant.description() + ")");
    }

    /** Waits with the configured locator timeout until exactly {@code expected} elements match. */
    public UiLocator waitUntilCount(int expected) {
        return waitUntilCount(expected, options.timeout());
    }

    /**
     * Waits until exactly {@code expected} elements match, using {@code timeout} for this call only.
     *
     * @param expected required number of matches; must not be negative
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the count is not reached before the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilCount(int expected, Duration timeout) {
        return waitUntilCount("waitUntilCount", "count ==", expected, timeout, count -> count == expected);
    }

    /** Waits with the configured locator timeout until at least {@code minimum} elements match. */
    public UiLocator waitUntilCountAtLeast(int minimum) {
        return waitUntilCountAtLeast(minimum, options.timeout());
    }

    /**
     * Waits until at least {@code minimum} elements match, using {@code timeout} for this call only. The locator
     * options and every other operation, including operations running in parallel, keep their own timeout.
     *
     * @param minimum required minimum number of matches; must not be negative
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the count is not reached before the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilCountAtLeast(int minimum, Duration timeout) {
        return waitUntilCount("waitUntilCountAtLeast", "count >=", minimum, timeout, count -> count >= minimum);
    }

    /** Waits with the configured locator timeout until at most {@code maximum} elements match. */
    public UiLocator waitUntilCountAtMost(int maximum) {
        return waitUntilCountAtMost(maximum, options.timeout());
    }

    /**
     * Waits until at most {@code maximum} elements match, using {@code timeout} for this call only.
     *
     * @param maximum allowed maximum number of matches; must not be negative
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the count is not reached before the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilCountAtMost(int maximum, Duration timeout) {
        return waitUntilCount("waitUntilCountAtMost", "count <=", maximum, timeout, count -> count <= maximum);
    }

    /** Waits with the configured locator timeout until the first matching element is displayed. */
    public UiLocator waitUntilVisible() {
        return waitUntilVisible(options.timeout());
    }

    /**
     * Waits until the first matching element is displayed, using {@code timeout} for this call only.
     *
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the element is not displayed before the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilVisible(Duration timeout) {
        return waitUntil("waitUntilVisible", "visible", "element visible", timeout, (webDriver, observation) -> {
            WebElement element = currentElement(webDriver, observation);
            boolean displayed = element.isDisplayed();
            observation.visible(displayed);
            observation.observe(displayed ? UiElementState.VISIBLE : UiElementState.NOT_VISIBLE);
            return displayed;
        });
    }

    /** Waits with the configured locator timeout until no matching element is displayed. */
    public UiLocator waitUntilHidden() {
        return waitUntilHidden(options.timeout());
    }

    /**
     * Waits until no matching element is displayed, using {@code timeout} for this call only.
     *
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the element is still displayed after the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilHidden(Duration timeout) {
        return waitUntil("waitUntilHidden", "hidden", "element hidden or absent", timeout, (webDriver, observation) -> {
            try {
                boolean displayed = currentElement(webDriver, observation).isDisplayed();
                observation.visible(displayed);
                observation.observe(displayed ? UiElementState.VISIBLE : UiElementState.NOT_VISIBLE);
                return !displayed;
            } catch (NoSuchElementException absent) {
                observation.missing();
                return true;
            } catch (StaleElementReferenceException stale) {
                observation.observe(UiElementState.STALE);
                return true;
            }
        });
    }

    /** Waits with the configured locator timeout until the first matching element is displayed and enabled. */
    public UiLocator waitUntilClickable() {
        return waitUntilClickable(options.timeout());
    }

    /**
     * Waits until the first matching element is displayed and enabled, using {@code timeout} for this call only.
     *
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the element is not clickable before the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilClickable(Duration timeout) {
        return waitUntil("waitUntilClickable", "clickable", "element visible and enabled", timeout,
                (webDriver, observation) -> {
                    WebElement element = currentElement(webDriver, observation);
                    boolean displayed = element.isDisplayed();
                    observation.visible(displayed);
                    if (!displayed) {
                        observation.observe(UiElementState.NOT_VISIBLE);
                        return false;
                    }
                    boolean enabled = element.isEnabled();
                    observation.enabled(enabled);
                    observation.observe(enabled ? UiElementState.VISIBLE : UiElementState.DISABLED);
                    return enabled;
                });
    }

    /** Waits with the configured locator timeout until the first matching element contains the text. */
    public UiLocator waitUntilText(String expectedText) {
        return waitUntilText(expectedText, options.timeout());
    }

    /**
     * Waits until the first matching element contains the text, using {@code timeout} for this call only.
     *
     * @param expectedText text the element must contain
     * @param timeout timeout applied to this call; must not be {@code null} or negative
     * @return this locator
     * @throws UiLocatorException when the text does not appear before the timeout
     * @since 0.7.1
     */
    public UiLocator waitUntilText(String expectedText, Duration timeout) {
        return waitUntil("waitUntilText", "text '" + safePreview(expectedText) + "'",
                "element text contains '" + safePreview(expectedText) + "'", timeout, (webDriver, observation) -> {
                    boolean matched = currentElement(webDriver, observation).getText().contains(expectedText);
                    observation.observe(UiElementState.PRESENT);
                    return matched;
                });
    }

    public UiExpect expect() {
        return expect(UiAssertionOptions.defaults());
    }

    public UiExpect expect(UiAssertionOptions assertionOptions) {
        lastAssertionElement = null;
        return new UiExpect(this, assertionOptions, logger, this::probeVisibilityForAssertion,
                this::probeElementForAssertion, this::decorateAssertion, sourceNavigationEnabled(), pageHealth == null ? null : pageHealth.facade());
    }

    public WebElement resolve() {
        try (CommandContext.Mark ignoredMark = CommandContext.operation("locator")) {
            return resolve(options);
        }
    }

    private WebElement resolve(UiLocatorOptions resolutionOptions) {
        emit(UiTestLensEventType.LOCATOR_RESOLVE_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Resolving locator", "resolve", 0, null, null);
        long started = System.nanoTime();
        try {
            WebElement element = resolver.resolve(by(), resolutionOptions);
            emit(UiTestLensEventType.LOCATOR_RESOLVE_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                    "Locator resolved", "resolve", 1, null, null,
                    locatorObservation("FIND_ONE", "RESOLVED", null, systemElapsedNanos(started)));
            return element;
        } catch (RuntimeException e) {
            emit(UiTestLensEventType.LOCATOR_RESOLVE_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                    "Locator resolve failed", "resolve", 1, null, e,
                    locatorObservation("FIND_ONE", outcome(e), null, systemElapsedNanos(started)));
            CollectionSelectionException selection = selectionFailure(e);
            if (selection != null) {
                RuntimeException original = e.getCause() instanceof RuntimeException cause ? cause : e;
                throw new UiLocatorException("resolve", description(),
                        "Collection locator failed: " + description() + " | "
                                + selection.getMessage().split("\n", 2)[0], original, "");
            }
            throw e;
        }
    }

    public ActionabilityReport checkActionability() {
        return checkActionability(options.actionabilityOptions());
    }

    public ActionabilityReport checkActionability(io.github.testlens.selenium.actionability.ActionabilityOptions actionabilityOptions) {
        if (by() instanceof By.Remotable) {
            return overlay.checkActionability(by(), actionabilityOptions);
        }
        return overlay.checkActionability(resolve(), actionabilityOptions);
    }

    public By by() {
        return description.by();
    }

    public String description() {
        return description.displayName();
    }

    private WebElement currentElement(WebDriver webDriver) {
        if (by() instanceof By.Remotable) {
            WebElement element = webDriver.findElement(by());
            lastWaitElement = element;
            return element;
        }
        List<WebElement> elements = by().findElements(webDriver);
        if (elements.isEmpty()) throw new NoSuchElementException("Composite locator matched no elements");
        lastWaitElement = elements.get(0);
        return lastWaitElement;
    }

    private WebElement currentElement(WebDriver webDriver, WaitObservation observation) {
        if (by() instanceof By.Remotable) {
            WebElement element = webDriver.findElement(by());
            lastWaitElement = element;
            // findElement proves one match; it does not count the others.
            observation.matched(1, false);
            return element;
        }
        List<WebElement> elements = by().findElements(webDriver);
        if (elements.isEmpty()) throw new NoSuchElementException("Composite locator matched no elements");
        lastWaitElement = elements.get(0);
        observation.matched(elements.size(), true);
        return lastWaitElement;
    }

    private String collectionLabel(String suffix) {
        String base = description();
        return base + " " + suffix;
    }

    /** One poll of a wait condition. It records what it observed and reports whether the condition holds. */
    @FunctionalInterface
    private interface WaitProbe {
        boolean test(WebDriver webDriver, WaitObservation observation);
    }

    private UiLocator waitUntil(String apiMethod, String conditionName, String expected, Duration timeout,
                                WaitProbe probe) {
        Duration applied = requireTimeout(timeout);
        long startedNanos = System.nanoTime();
        lastWaitElement = null;
        WaitObservation observation = new WaitObservation(apiMethod, expected, applied, startedNanos);
        emit(UiTestLensEventType.WAIT, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Waiting until " + conditionName, apiMethod, 0, null, null, observation.startMetadata());
        AtomicInteger attempts = new AtomicInteger();
        overlay.automaticHighlight(lastWaitElement, description.displayName(), HighlightState.WAITING);
        PageHealthGuard.Checkpoint health = healthCheckpoint(
                "locator.waitUntil(" + conditionName + ")", startedNanos, applied);
        AtomicBoolean commandTimedOut = new AtomicBoolean();
        try {
            new WebDriverWait(driver, applied)
                    .pollingEvery(pollIntervalFor(applied))
                    .ignoring(NoSuchElementException.class)
                    .ignoring(StaleElementReferenceException.class)
                    .until(webDriver -> {
                        int attempt = attempts.incrementAndGet();
                        observation.poll();
                        boolean satisfied;
                        try {
                            satisfied = probe.test(webDriver, observation);
                        } catch (NoSuchElementException miss) {
                            observation.missing();
                            emitWaitState(observation, conditionName, apiMethod, attempt);
                            if (health != null) health.afterMiss(miss);
                            throw miss;
                        } catch (StaleElementReferenceException stale) {
                            observation.observe(UiElementState.STALE);
                            emitWaitState(observation, conditionName, apiMethod, attempt);
                            throw stale;
                        } catch (org.openqa.selenium.TimeoutException unanswered) {
                            commandTimedOut.set(true);
                            throw unanswered;
                        }
                        if (!satisfied) {
                            if (health != null) health.afterMiss();
                            // State changes are logged; identical consecutive polls are not.
                            emitWaitState(observation, conditionName, apiMethod, attempt);
                            overlay.automaticHighlight(lastWaitElement, description.displayName(), HighlightState.WAITING);
                        }
                        return satisfied;
                    });
            observation.observe(UiElementState.CONDITION_SATISFIED);
            emit(UiTestLensEventType.WAIT, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                    "Wait passed: " + conditionName, apiMethod, attempts.get(), null, null,
                    observation.terminalMetadata("SATISFIED", observation.elapsedMs()));
            overlay.automaticHighlight(lastWaitElement, description.displayName(), HighlightState.SUCCESS);
            return this;
        } catch (RuntimeException failure) {
            long elapsed = observation.elapsedMs();
            String outcome = waitOutcome(failure);
            if (health != null && !(failure instanceof PageHealthException)) failure = health.beforeFailure(failure);
            if (failure instanceof PageHealthException) outcome = "PAGE_UNHEALTHY";
            PostTimeoutSample sample = postTimeoutSample(outcome, observation, commandTimedOut.get(), probe);
            emit(UiTestLensEventType.WAIT, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                    "Wait failed: " + conditionName, apiMethod, attempts.get(), null, failure,
                    sample.addTo(observation.terminalMetadata(outcome, elapsed), ""), sample.waitEnd());
            overlay.automaticHighlight(lastWaitElement, description.displayName(), HighlightState.FAILURE);
            throw locatorException("waitUntil(" + conditionName + ")", failure,
                    "lastState=" + observation.state() + ", attempts=" + attempts.get()
                            + ", timeout=" + applied.toMillis() + "ms, elapsed=" + elapsed + "ms",
                    sample.addTo(observation.failureDetails(description.locatorDisplay(), outcome, elapsed), "operation."));
        }
    }

    /**
     * Checks the condition of a timed-out wait once more after the configured delay. This is diagnostics only: the
     * wait has already failed, and nothing that happens here changes its failure or its own record.
     *
     * @param commandTimedOut whether the browser did not answer a command of the wait; it is not asked again then
     */
    private PostTimeoutSample postTimeoutSample(String outcome, WaitObservation observation, boolean commandTimedOut,
                                                WaitProbe probe) {
        Duration delay = options.postTimeoutSampleDelay();
        if (delay.isZero() || !"TIMEOUT".equals(outcome)) return PostTimeoutSample.NONE;
        OperationState operation = activeOperation.get();
        OperationEnd waitEnd = new OperationEnd(Instant.now(), operation == null ? observation.elapsedMs()
                : systemElapsedNanos(operation.startedNanos()) / 1_000_000L);
        return new PostTimeoutSample(waitEnd, commandTimedOut ? PostTimeoutSample.UNAVAILABLE
                : samplePostTimeoutState(delay, observation.afterTimeout(), probe));
    }

    private Map<String, String> samplePostTimeoutState(Duration delay, WaitObservation sample, WaitProbe probe) {
        // The feedback of the failed wait keeps pointing at the element the wait saw.
        WebElement waitElement = lastWaitElement;
        // The wait is over: these commands belong to the diagnosis, not to the operation the test asked for.
        try (CommandContext.Mark ignoredMark = CommandContext.diagnostic("post-timeout sample")) {
            TimeUnit.NANOSECONDS.sleep(delay.toNanos());
            boolean satisfied = false;
            try {
                satisfied = probe.test(driver, sample);
            } catch (NoSuchElementException miss) {
                sample.missing();
            } catch (StaleElementReferenceException stale) {
                sample.observe(UiElementState.STALE);
            }
            return sample.postTimeoutMetadata(satisfied);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return PostTimeoutSample.UNAVAILABLE;
        } catch (RuntimeException | Error failure) {
            return PostTimeoutSample.UNAVAILABLE;
        } finally {
            lastWaitElement = waitElement;
        }
    }

    /** Result of the check after a timeout, with the end of the wait it must not be counted into. */
    private record PostTimeoutSample(OperationEnd waitEnd, Map<String, String> metadata) {
        static final Map<String, String> UNAVAILABLE = Map.of("postTimeoutSample", "UNAVAILABLE");
        static final PostTimeoutSample NONE = new PostTimeoutSample(null, Map.of());

        Map<String, String> addTo(Map<String, String> target, String prefix) {
            metadata.forEach((key, value) -> target.put(prefix + key, value));
            return target;
        }
    }

    private void emitWaitState(WaitObservation observation, String conditionName, String apiMethod, int attempt) {
        if (!observation.consumeChange()) return;
        emit(UiTestLensEventType.LOCATOR_RETRY, UiTestLensStatus.WARN, UiTestLensLogLevel.INFO,
                "Wait state " + observation.state() + ": " + conditionName, apiMethod, attempt, null, null,
                observation.stateMetadata());
    }

    private static String waitOutcome(RuntimeException failure) {
        if (failure instanceof PageHealthException) return "PAGE_UNHEALTHY";
        return failure instanceof org.openqa.selenium.TimeoutException ? "TIMEOUT" : "ERROR";
    }

    private static Duration requireTimeout(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout must not be null");
        if (timeout.isNegative()) throw new IllegalArgumentException("timeout must not be negative");
        return timeout;
    }

    /**
     * The configured timeout keeps the configured poll interval unchanged. Only a per-call timeout that is shorter
     * than both the configured timeout and the poll interval polls at the timeout, so the wait still gets its final
     * check at the deadline instead of overshooting it by one interval.
     */
    private Duration pollIntervalFor(Duration applied) {
        Duration interval = options.pollInterval();
        if (applied.compareTo(options.timeout()) >= 0) return interval;
        return !applied.isZero() && interval.compareTo(applied) > 0 ? applied : interval;
    }

    private PageHealthGuard.Checkpoint healthCheckpoint(String operation, long startedNanos, Duration timeout) {
        if (pageHealth == null) return null;
        long timeoutNanos = Math.max(0L, timeout.toNanos());
        long deadline = startedNanos + timeoutNanos;
        return pageHealth.checkpoint(operation, description.displayName(), deadline == 0L ? 1L : deadline);
    }

    private static String safePreview(String value) {
        if (value == null) return "null";
        return value.length() <= 80 ? value : value.substring(0, 77) + "...";
    }

    private UiLocator derived(By query, String label) {
        return new UiLocator(driver, query, label, overlay, options, logger, nanoTicker, inheritedAssertionTarget());
    }

    private void requireSameDriver(UiLocator descendant) {
        Objects.requireNonNull(descendant, "descendant locator must not be null");
        if (driver != descendant.driver) {
            throw new IllegalArgumentException("Composed locators must belong to the same WebDriver");
        }
    }

    private static CollectionSelectionException selectionFailure(Throwable failure) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (current instanceof CollectionSelectionException selection) return selection;
        }
        return null;
    }

    private UiLocator waitUntilCount(String apiMethod, String operator, int expected, Duration timeout,
                                     java.util.function.IntPredicate condition) {
        if (expected < 0) throw new IllegalArgumentException("expected count must be >= 0");
        Duration applied = requireTimeout(timeout);
        long startedNanos = System.nanoTime();
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger lastCount = new AtomicInteger();
        String conditionDescription = operator + " " + expected;
        WaitObservation observation = new WaitObservation(apiMethod, "element " + conditionDescription,
                applied, startedNanos);
        emit(UiTestLensEventType.WAIT, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Waiting until " + conditionDescription, apiMethod, 0, null, null, observation.startMetadata());
        PageHealthGuard.Checkpoint health = healthCheckpoint(
                "locator.waitUntilCount(" + conditionDescription + ")", startedNanos, applied);
        AtomicBoolean commandTimedOut = new AtomicBoolean();
        try {
            new WebDriverWait(driver, applied)
                    .pollingEvery(pollIntervalFor(applied))
                    .ignoring(StaleElementReferenceException.class)
                    .until(webDriver -> {
                        int attempt = attempts.incrementAndGet();
                        observation.poll();
                        int current;
                        try {
                            current = CompositeBy.find(webDriver, by()).size();
                        } catch (StaleElementReferenceException stale) {
                            observation.observe(UiElementState.STALE);
                            emitWaitState(observation, conditionDescription, apiMethod, attempt);
                            throw stale;
                        } catch (org.openqa.selenium.TimeoutException unanswered) {
                            commandTimedOut.set(true);
                            throw unanswered;
                        }
                        lastCount.set(current);
                        observation.matched(current, true);
                        boolean satisfied = condition.test(current);
                        if (!satisfied) {
                            observation.observe(current == 0 ? UiElementState.NOT_FOUND : UiElementState.PRESENT);
                            emitWaitState(observation, conditionDescription, apiMethod, attempt);
                            if (current == 0 && health != null) health.afterMiss();
                        }
                        return satisfied;
                    });
            observation.observe(UiElementState.CONDITION_SATISFIED);
            emit(UiTestLensEventType.WAIT, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                    "Count wait passed: " + conditionDescription + ", lastCount=" + lastCount.get(),
                    apiMethod, attempts.get(), null, null,
                    observation.terminalMetadata("SATISFIED", observation.elapsedMs()));
            return this;
        } catch (RuntimeException failure) {
            long elapsed = observation.elapsedMs();
            String outcome = waitOutcome(failure);
            if (health != null && !(failure instanceof PageHealthException)) failure = health.beforeFailure(failure);
            if (failure instanceof PageHealthException) outcome = "PAGE_UNHEALTHY";
            PostTimeoutSample sample = postTimeoutSample(outcome, observation, commandTimedOut.get(), (webDriver, after) -> {
                int current = CompositeBy.find(webDriver, by()).size();
                after.matched(current, true);
                after.observe(current == 0 ? UiElementState.NOT_FOUND : UiElementState.PRESENT);
                return condition.test(current);
            });
            emit(UiTestLensEventType.WAIT, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                    "Count wait failed: " + conditionDescription + ", lastCount=" + lastCount.get(),
                    apiMethod, attempts.get(), null, failure,
                    sample.addTo(observation.terminalMetadata(outcome, elapsed), ""), sample.waitEnd());
            throw locatorException("waitUntilCount(" + conditionDescription + ")", failure,
                    "lastCount=" + lastCount.get() + ", attempts=" + attempts.get()
                            + ", timeout=" + applied.toMillis() + "ms, elapsed=" + elapsed + "ms",
                    sample.addTo(observation.failureDetails(description.locatorDisplay(), outcome, elapsed), "operation."));
        }
    }

    private UiLocator changeCheckedState(String action, CheckedState target) {
        CheckedActionMetadata metadata = new CheckedActionMetadata();
        metadata.targetState = target;
        emitControl(UiTestLensEventType.LOCATOR_ACTION_STARTED, UiTestLensStatus.STARTED,
                UiTestLensLogLevel.INFO, "Locator action started", action, 0, metadata, null);
        RuntimeException lastFailure = null;
        WebElement lastElement = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long attemptStarted = 0;
            boolean operationStarted = false;
            boolean clickCompleted = false;
            try {
                WebElement element = resolve();
                lastElement = element;
                if (attempt == 1) {
                    overlay.automaticHighlight(element, description.displayName(), HighlightState.ACTION);
                }
                attemptStarted = nanoTicker.getAsLong();
                operationStarted = true;
                SemanticControl control = resolveSemanticControl(element);
                CheckedState initial = readCheckedState(control);
                metadata.observe(control, initial);
                requireTargetSupported(control, target);
                if (initial == target) {
                    metadata.finalState = initial;
                    emitControl(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED,
                            UiTestLensLogLevel.INFO, "Locator action passed", action, attempt, metadata, null);
                    overlay.automaticHighlight(element, description.displayName(), HighlightState.SUCCESS);
                    return this;
                }
                requireEnabled(control);
                requireActivation(control);
                metadata.clickPerformed = true;
                overlay.smartClickWithOverlayHandler(control.activationElement(), description.displayName(), false);
                clickCompleted = true;
                Confirmation confirmation = confirmCheckedState(target);
                metadata.confirmationAttempts += confirmation.attempts();
                metadata.finalState = confirmation.state();
                emitControl(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED,
                        UiTestLensLogLevel.INFO, "Locator action passed", action, attempt, metadata, null);
                overlay.automaticHighlight(element, description.displayName(), HighlightState.SUCCESS);
                return this;
            } catch (RuntimeException failure) {
                lastFailure = failure;
                if (clickCompleted || !shouldRetryAction(failure, operationStarted) || attempt >= options.maxRetries()) {
                    emitControl(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED,
                            UiTestLensLogLevel.ERROR, "Locator action failed", action, attempt, metadata, failure);
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.FAILURE);
                    throw locatorException(action, failure, "");
                }
                if (operationStarted) {
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.RETRY);
                    emitRecoveryRetry("action", action, attempt, attempt + 1,
                            elapsedNanos(attemptStarted), effectiveRetryCause(failure), null);
                }
            }
        }
        throw locatorException(action, lastFailure, "");
    }

    private Confirmation confirmCheckedState(CheckedState target) {
        AtomicInteger attempts = new AtomicInteger();
        CheckedState[] observed = new CheckedState[]{null};
        try {
            CheckedState state = new WebDriverWait(driver, options.timeout())
                    .pollingEvery(options.pollInterval())
                    .ignoring(NoSuchElementException.class)
                    .ignoring(StaleElementReferenceException.class)
                    .until(webDriver -> {
                        attempts.incrementAndGet();
                        SemanticControl current = resolveSemanticControl(currentElement(webDriver));
                        CheckedState value = readCheckedState(current);
                        observed[0] = value;
                        return value == target ? value : null;
                    });
            return new Confirmation(state, attempts.get());
        } catch (org.openqa.selenium.TimeoutException timeout) {
            String last = observed[0] == null ? "UNAVAILABLE" : observed[0].name();
            throw new IllegalStateException("Control state confirmation timed out; expected="
                    + target.name() + ", lastObserved=" + last, timeout);
        }
    }

    private SemanticControl resolveSemanticControl(WebElement origin) {
        return resolveSemanticControl(origin, true);
    }

    private SemanticControl resolveSemanticControl(WebElement origin, boolean validateAriaState) {
        String tag = normalized(origin.getTagName());
        String type = normalized(origin.getDomAttribute("type"));
        String role = normalized(origin.getDomAttribute("role"));
        if ("input".equals(tag) && ("checkbox".equals(type) || "radio".equals(type))) {
            ControlKind kind = "radio".equals(type) ? ControlKind.NATIVE_RADIO : ControlKind.NATIVE_CHECKBOX;
            var rect = origin.isDisplayed() ? origin.getRect() : null;
            if (rect != null && rect.getWidth() > 0 && rect.getHeight() > 0) {
                return new SemanticControl(origin, origin, kind, ActivationKind.CONTROL, tag, type, role);
            }
            WebElement label = visibleLabel(origin);
            return new SemanticControl(origin, label, kind, ActivationKind.LABEL, tag, type, role);
        }
        if ("checkbox".equals(role) || "switch".equals(role) || "radio".equals(role)) {
            ControlKind kind = switch (role) {
                case "checkbox" -> ControlKind.ARIA_CHECKBOX;
                case "switch" -> ControlKind.ARIA_SWITCH;
                default -> ControlKind.ARIA_RADIO;
            };
            if (validateAriaState) validateAriaState(origin, tag, type, role);
            return new SemanticControl(origin, origin, kind, ActivationKind.CONTROL, tag, type, role);
        }
        SemanticControl labeled = controlFromClosestLabel(origin);
        if (labeled != null) return labeled;
        throw unsupportedControl(tag, type, role, "element is not a supported checked control");
    }

    private void validateAriaState(WebElement element, String tag, String type, String role) {
        String state = normalized(element.getDomAttribute("aria-checked"));
        if (!("true".equals(state) || "false".equals(state) || "mixed".equals(state))) {
            throw unsupportedControl(tag, type, role, "ARIA control requires aria-checked=true, false, or mixed");
        }
    }

    private WebElement visibleLabel(WebElement input) {
        JavascriptExecutor executor = requireJavascript("resolve a label for a hidden native control");
        Object result = executor.executeScript("return Array.from(arguments[0].labels || []);", input);
        if (!(result instanceof List<?> labels)) return null;
        List<WebElement> visible = new ArrayList<>();
        for (Object candidate : labels) {
            if (candidate instanceof WebElement label && label.isDisplayed()) visible.add(label);
        }
        return visible.size() == 1 ? visible.get(0) : null;
    }

    private SemanticControl controlFromClosestLabel(WebElement origin) {
        if (!(driver instanceof JavascriptExecutor executor)) return null;
        Object result = executor.executeScript("""
                const origin = arguments[0];
                const label = origin && origin.closest ? origin.closest('label') : null;
                if (!label || !label.control) return null;
                return [label.control, label];
                """, origin);
        if (!(result instanceof List<?> pair) || pair.size() != 2
                || !(pair.get(0) instanceof WebElement state)
                || !(pair.get(1) instanceof WebElement label)) return null;
        String tag = normalized(state.getTagName());
        String type = normalized(state.getDomAttribute("type"));
        String role = normalized(state.getDomAttribute("role"));
        if (!"input".equals(tag) || !("checkbox".equals(type) || "radio".equals(type))) {
            throw unsupportedControl(tag, type, role, "label is not associated with a checkbox or radio");
        }
        if (!label.isDisplayed()) {
            throw unsupportedControl(tag, type, role, "associated label is not visible");
        }
        ControlKind kind = "radio".equals(type) ? ControlKind.NATIVE_RADIO : ControlKind.NATIVE_CHECKBOX;
        return new SemanticControl(state, label, kind, ActivationKind.LABEL, tag, type, role);
    }

    private CheckedState readCheckedState(SemanticControl control) {
        if (control.kind() == ControlKind.NATIVE_CHECKBOX) {
            if (Boolean.parseBoolean(control.stateElement().getDomProperty("indeterminate"))) {
                return CheckedState.MIXED;
            }
            return control.stateElement().isSelected() ? CheckedState.CHECKED : CheckedState.UNCHECKED;
        }
        if (control.kind() == ControlKind.NATIVE_RADIO) {
            return control.stateElement().isSelected() ? CheckedState.CHECKED : CheckedState.UNCHECKED;
        }
        String value = normalized(control.stateElement().getDomAttribute("aria-checked"));
        return switch (value) {
            case "true" -> CheckedState.CHECKED;
            case "false" -> CheckedState.UNCHECKED;
            case "mixed" -> CheckedState.MIXED;
            default -> throw unsupportedControl(control.tag(), control.type(), control.role(),
                    "ARIA control requires aria-checked=true, false, or mixed");
        };
    }

    private void requireTargetSupported(SemanticControl control, CheckedState target) {
        if (target == CheckedState.UNCHECKED
                && (control.kind() == ControlKind.NATIVE_RADIO || control.kind() == ControlKind.ARIA_RADIO)) {
            throw unsupportedControl(control.tag(), control.type(), control.role(), "radio controls cannot be unchecked");
        }
    }

    private void requireEnabled(SemanticControl control) {
        if ((control.kind() == ControlKind.NATIVE_CHECKBOX || control.kind() == ControlKind.NATIVE_RADIO)
                && !control.stateElement().isEnabled()) {
            throw unsupportedControl(control.tag(), control.type(), control.role(), "native control is disabled");
        }
        if (!(control.kind() == ControlKind.NATIVE_CHECKBOX || control.kind() == ControlKind.NATIVE_RADIO)
                && "true".equalsIgnoreCase(control.stateElement().getDomAttribute("aria-disabled"))) {
            throw unsupportedControl(control.tag(), control.type(), control.role(), "ARIA control is disabled");
        }
    }

    private void requireActivation(SemanticControl control) {
        if (control.activationElement() == null) {
            throw unsupportedControl(control.tag(), control.type(), control.role(),
                    "hidden control requires exactly one visible associated label");
        }
    }

    private IllegalStateException unsupportedControl(String tag, String type, String role, String reason) {
        return new IllegalStateException(reason + " [tag=" + safeControlValue(tag)
                + ", type=" + safeControlValue(type) + ", role=" + safeControlValue(role) + "]");
    }

    private static String safeControlValue(String value) {
        String normalized = normalized(value);
        return normalized.length() <= 32 ? normalized : normalized.substring(0, 32);
    }

    private static String normalized(String value) {
        return value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
    }

    private UploadPayload prepareUpload(Path[] files) {
        if (files == null) throw new IllegalArgumentException("Upload files array must not be null");
        if (files.length == 0) throw new IllegalArgumentException("Upload requires at least one file");
        List<String> paths = new ArrayList<>(files.length);
        for (int index = 0; index < files.length; index++) {
            Path file = files[index];
            if (file == null) throw new IllegalArgumentException("Upload file at index " + index + " must not be null");
            String supplied = file.toString();
            if (supplied.indexOf('\r') >= 0 || supplied.indexOf('\n') >= 0) {
                throw new IllegalArgumentException("Upload file path at index " + index + " contains a line break");
            }
            Path normalized = file.toAbsolutePath().normalize();
            if (!Files.exists(normalized) || !Files.isRegularFile(normalized)) {
                throw new IllegalArgumentException("Upload file at index " + index + " must be an existing regular file");
            }
            paths.add(normalized.toString());
        }
        return new UploadPayload(String.join("\n", paths), paths.size());
    }

    private void requireFileInput(WebElement element, int fileCount) {
        String tag = normalized(element.getTagName());
        String type = normalized(element.getDomAttribute("type"));
        if (!"input".equals(tag) || !"file".equals(type)) {
            throw unsupportedControl(tag, type, normalized(element.getDomAttribute("role")),
                    "upload requires input type=file");
        }
        if (fileCount > 1 && element.getDomAttribute("multiple") == null) {
            throw new IllegalStateException("Multiple-file upload requires a file input with the multiple attribute");
        }
    }

    private UiLocator executeJavaScript(String action, String script) {
        return execute(action, element -> {
            requireJavascript(action).executeScript(script, element);
            return null;
        });
    }

    private JavascriptExecutor requireJavascript(String operation) {
        if (driver instanceof JavascriptExecutor executor) return executor;
        throw new IllegalStateException("WebDriver must implement JavascriptExecutor to " + operation);
    }

    private UiLocator execute(String action, Function<WebElement, ActionabilityReport> operation) {
        return execute(action, operation, null);
    }

    private ActionabilityReport safeActionability(WebElement element) {
        try {
            return overlay.checkActionability(element, options.actionabilityOptions());
        } catch (RuntimeException diagnosticFailure) {
            emit(UiTestLensEventType.ACTIONABILITY_CHECK_FAILED, UiTestLensStatus.WARN, UiTestLensLogLevel.WARN,
                    "Actionability diagnostics unavailable; continuing with Selenium action",
                    "actionability", 1, null, diagnosticFailure);
            return null;
        }
    }

    private UiLocator execute(String action, Function<WebElement, ActionabilityReport> operation, Integer valueLength) {
        return execute(action, operation, valueLength, true);
    }

    private UiLocator execute(String action, Function<WebElement, ActionabilityReport> operation,
                              Integer valueLength, boolean decorateAction) {
        Instant started = Instant.now();
        emit(UiTestLensEventType.LOCATOR_ACTION_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Locator action started", action, 0, valueLength, null);
        RuntimeException lastFailure = null;
        String lastActionabilitySummary = "";
        WebElement lastElement = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long attemptStarted = 0;
            boolean operationStarted = false;
            try {
                WebElement element = resolve();
                lastElement = element;
                if (decorateAction && attempt == 1) {
                    overlay.automaticHighlight(element, description.displayName(), HighlightState.ACTION);
                }
                attemptStarted = nanoTicker.getAsLong();
                operationStarted = true;
                ActionabilityReport report = operation.apply(element);
                lastActionabilitySummary = report == null ? "" : report.summary();
                emit(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                        "Locator action passed", action, attempt, valueLength, null);
                overlay.automaticHighlight(element, description.displayName(), HighlightState.SUCCESS);
                return this;
            } catch (RuntimeException e) {
                lastFailure = e;
                if (!shouldRetryAction(e, operationStarted) || attempt >= options.maxRetries()) {
                    emit(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                            "Locator action failed", action, attempt, valueLength, e);
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.FAILURE);
                    throw locatorException(action, e, lastActionabilitySummary);
                }
                if (operationStarted) {
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.RETRY);
                    emitRecoveryRetry("action", action, attempt, attempt + 1,
                            elapsedNanos(attemptStarted), effectiveRetryCause(e), valueLength);
                }
            }
        }
        throw locatorException(action, lastFailure, lastActionabilitySummary);
    }

    private <T> T read(String action, Function<WebElement, T> operation) {
        Instant started = Instant.now();
        emit(UiTestLensEventType.LOCATOR_ACTION_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Locator read started", action, 0, null, null);
        RuntimeException lastFailure = null;
        WebElement lastElement = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long attemptStarted = 0;
            boolean operationStarted = false;
            try {
                WebElement element = resolve();
                lastElement = element;
                if (attempt == 1) {
                    overlay.automaticHighlight(element, description.displayName(), HighlightState.ACTION);
                }
                attemptStarted = nanoTicker.getAsLong();
                operationStarted = true;
                T value = operation.apply(element);
                emit(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                        "Locator read passed", action, attempt, null, null);
                overlay.automaticHighlight(element, description.displayName(), HighlightState.SUCCESS);
                return value;
            } catch (RuntimeException e) {
                lastFailure = e;
                if (!shouldRetry(e) || attempt >= options.maxRetries()) {
                    emit(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                            "Locator read failed", action, attempt, null, e);
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.FAILURE);
                    throw locatorException(action, e, "");
                }
                if (operationStarted) {
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.RETRY);
                    emitRecoveryRetry("read", action, attempt, attempt + 1,
                            elapsedNanos(attemptStarted), effectiveRetryCause(e), null);
                }
            }
        }
        throw locatorException(action, lastFailure, "");
    }

    private UiExpect.VisibilityProbeResult probeVisibilityForAssertion() {
        try {
            WebElement element = currentElement(driver);
            lastAssertionElement = element;
            try {
                return element.isDisplayed()
                        ? UiExpect.VisibilityProbeResult.visibleElement()
                        : UiExpect.VisibilityProbeResult.hiddenElement();
            } catch (NoSuchElementException e) {
                return UiExpect.VisibilityProbeResult.missingElement();
            }
        } catch (NoSuchElementException e) {
            return UiExpect.VisibilityProbeResult.missingElement();
        }
    }

    private UiExpect.ElementProbeResult probeElementForAssertion(Function<WebElement, String> operation) {
        try {
            String observation = String.valueOf(operation);
            if ("test-lens-assertion:count".equals(observation)) {
                try {
                    return UiExpect.ElementProbeResult.present(String.valueOf(CompositeBy.find(driver, by()).size()));
                } catch (CollectionSelectionException missingSelection) {
                    return UiExpect.ElementProbeResult.present("0");
                }
            }
            WebElement element = currentElement(driver);
            lastAssertionElement = element;
            try {
                if ("test-lens-assertion:checkedState".equals(observation)) {
                    return UiExpect.ElementProbeResult.present(
                            readCheckedState(resolveSemanticControl(element, false)).name());
                }
                return UiExpect.ElementProbeResult.present(operation.apply(element));
            } catch (NoSuchElementException e) {
                return UiExpect.ElementProbeResult.missingElement();
            }
        } catch (NoSuchElementException e) {
            return UiExpect.ElementProbeResult.missingElement();
        }
    }

    private void decorateAssertion(HighlightState state) {
        overlay.automaticHighlight(lastAssertionElement, description.displayName(), state);
    }

    private boolean shouldRetryAction(RuntimeException failure, boolean operationStarted) {
        // Once an action can have been dispatched, nested historical failures do not prove it was rejected.
        if (operationStarted && !(failure instanceof StaleElementReferenceException)
                && !(failure instanceof ElementClickInterceptedException)
                && !(failure instanceof ElementNotInteractableException)) {
            return false;
        }
        return shouldRetry(failure);
    }
    private boolean shouldRetry(RuntimeException e) {
        // A detected unhealthy page is final for this operation, whatever its cause chain contains.
        if (e instanceof PageHealthException) return false;
        Throwable effective = effectiveRetryCause(e);
        if (effective instanceof StaleElementReferenceException) {
            return options.retryOnStaleElement();
        }
        if (effective instanceof ElementClickInterceptedException) {
            return options.retryOnClickIntercepted();
        }
        if (effective instanceof ElementNotInteractableException) {
            return options.retryOnNotInteractable();
        }
        return false;
    }

    /** Ensures that a native or ARIA checkbox, switch, or radio is checked. */
    public UiLocator check() {
        return changeCheckedState("check", CheckedState.CHECKED);
    }

    /** Ensures that a native/ARIA checkbox or ARIA switch is unchecked. */
    public UiLocator uncheck() {
        return changeCheckedState("uncheck", CheckedState.UNCHECKED);
    }

    /** Reads the current checked state of a supported native or ARIA control. */
    public boolean isChecked() {
        CheckedActionMetadata metadata = new CheckedActionMetadata();
        emitControl(UiTestLensEventType.LOCATOR_ACTION_STARTED, UiTestLensStatus.STARTED,
                UiTestLensLogLevel.INFO, "Locator read started", "isChecked", 0, metadata, null);
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long attemptStarted = 0;
            boolean observationStarted = false;
            try {
                WebElement element = resolve();
                attemptStarted = nanoTicker.getAsLong();
                observationStarted = true;
                SemanticControl control = resolveSemanticControl(element);
                CheckedState state = readCheckedState(control);
                metadata.observe(control, state);
                metadata.finalState = state;
                emitControl(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED,
                        UiTestLensLogLevel.INFO, "Locator read passed", "isChecked", attempt, metadata, null);
                return state == CheckedState.CHECKED;
            } catch (RuntimeException failure) {
                lastFailure = failure;
                if (!shouldRetry(failure) || attempt >= options.maxRetries()) {
                    emitControl(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED,
                            UiTestLensLogLevel.ERROR, "Locator read failed", "isChecked", attempt, metadata, failure);
                    throw locatorException("isChecked", failure, "");
                }
                if (observationStarted) {
                    emitRecoveryRetry("read", "isChecked", attempt, attempt + 1,
                            elapsedNanos(attemptStarted), effectiveRetryCause(failure), null);
                }
            }
        }
        throw locatorException("isChecked", lastFailure, "");
    }

    /** Sends one or more local files to a file input without clicking it. */
    public UiLocator upload(Path... files) {
        int fileCount = files == null ? 0 : files.length;
        emit(UiTestLensEventType.LOCATOR_ACTION_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Locator action started", "upload", 0, null, null, Map.of("fileCount", String.valueOf(fileCount)));
        UploadPayload upload;
        try {
            upload = prepareUpload(files);
        } catch (RuntimeException failure) {
            emit(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                    "Locator action failed", "upload", 0, null, null,
                    Map.of("fileCount", String.valueOf(fileCount)));
            throw locatorException("upload", failure, "");
        }

        RuntimeException lastFailure = null;
        WebElement lastElement = null;
        for (int attempt = 1; attempt <= options.maxRetries(); attempt++) {
            long attemptStarted = 0;
            boolean preflightStarted = false;
            boolean sendKeysStarted = false;
            try {
                WebElement element = resolve();
                lastElement = element;
                if (attempt == 1) {
                    overlay.automaticHighlight(element, description.displayName(), HighlightState.ACTION);
                }
                attemptStarted = nanoTicker.getAsLong();
                preflightStarted = true;
                requireFileInput(element, upload.fileCount());
                sendKeysStarted = true;
                element.sendKeys(upload.payload());
                emit(UiTestLensEventType.LOCATOR_ACTION_PASSED, UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO,
                        "Locator action passed", "upload", attempt, null, null,
                        Map.of("fileCount", String.valueOf(upload.fileCount())));
                overlay.automaticHighlight(element, description.displayName(), HighlightState.SUCCESS);
                return this;
            } catch (RuntimeException failure) {
                lastFailure = failure;
                if (sendKeysStarted || !shouldRetry(failure) || attempt >= options.maxRetries()) {
                    emit(UiTestLensEventType.LOCATOR_ACTION_FAILED, UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR,
                            "Locator action failed", "upload", attempt, null, null,
                            Map.of("fileCount", String.valueOf(upload.fileCount())));
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.FAILURE);
                    throw locatorException("upload", failure, "");
                }
                if (preflightStarted) {
                    overlay.automaticHighlight(lastElement, description.displayName(), HighlightState.RETRY);
                    emitRecoveryRetry("action", "upload", attempt, attempt + 1,
                            elapsedNanos(attemptStarted), effectiveRetryCause(failure), null);
                }
            }
        }
        throw locatorException("upload", lastFailure, "");
    }

    /** Focuses the current element without scrolling or clicking it. */
    public UiLocator focus() {
        return executeJavaScript("focus", """
                const element = arguments[0];
                try { element.focus({preventScroll: true}); }
                catch (ignored) { element.focus(); }
                """);
    }

    /** Scrolls the current element to the center/nearest viewport position. */
    public UiLocator scrollIntoView() {
        return executeJavaScript("scrollIntoView", """
                arguments[0].scrollIntoView({
                  block: "center",
                  inline: "nearest",
                  behavior: "instant"
                });
                """);
    }

    private static Throwable effectiveRetryCause(Throwable failure) {
        Throwable current = failure;
        Throwable effective = failure;
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        while (current != null && seen.add(current)) {
            if (current instanceof StaleElementReferenceException
                    || current instanceof ElementClickInterceptedException
                    || current instanceof ElementNotInteractableException) {
                effective = current;
            }
            current = current.getCause();
        }
        return effective;
    }

    private long elapsedNanos(long started) {
        return Math.max(0, nanoTicker.getAsLong() - started);
    }

    private static long systemElapsedNanos(long started) {
        return Math.max(0, System.nanoTime() - started);
    }

    private void emitRecoveryRetry(String kind, String action, int attempt, int nextAttempt,
                                   long failedAttemptDurationNanos, Throwable cause, Integer valueLength) {
        try {
            UiTestLensLogEntry.Builder builder = UiTestLensLogEntry.builder()
                    .level(UiTestLensLogLevel.WARN)
                    .eventType(UiTestLensEventType.LOCATOR_RETRY)
                    .status(UiTestLensStatus.WARN)
                    .message("Retrying locator " + kind + ": " + description.displayName())
                    .action("locator." + action)
                    .metadata("locator", description.locatorDisplay())
                    .metadata("description", description.displayName())
                    .metadata("retryKind", "recovery")
                    .metadata("retryAction", action)
                    .metadata("retryLocator", description.locatorDisplay())
                    .metadata("attempt", String.valueOf(attempt))
                    .metadata("nextAttempt", String.valueOf(nextAttempt))
                    .metadata("exceptionType", cause == null ? "" : cause.getClass().getName())
                    .metadata("failedAttemptDurationNanos", String.valueOf(failedAttemptDurationNanos))
                    .throwable(cause);
            OperationState operation = activeOperation.get();
            if (operation != null) builder.metadata("operationId", operation.id());
            if (sourceNavigationEnabled()) builder.metadata("testlens.internal.captureSourceLocation", "true");
            if (valueLength != null) builder.metadata("valueLength", String.valueOf(valueLength));
            logger.emit(builder.build());
        } catch (RuntimeException ignored) {
            // Retry diagnostics must not alter the operation.
        }
    }

    private RuntimeException locatorException(String action, RuntimeException cause, String actionabilitySummary) {
        return locatorException(action, cause, actionabilitySummary, operationDetails(action, cause));
    }

    private RuntimeException locatorException(String action, RuntimeException cause, String actionabilitySummary,
                                              Map<String, String> diagnostics) {
        // A detected unhealthy page is the real cause; it is neither wrapped nor retried.
        if (cause instanceof PageHealthException unhealthy) return unhealthy;
        String message = "UiLocator action failed: " + action + " on " + description.displayName();
        if (actionabilitySummary != null && !actionabilitySummary.isBlank()) {
            message += " | actionability=" + actionabilitySummary;
        }
        return new UiLocatorException(action, description.displayName(), message, cause, actionabilitySummary,
                diagnostics);
    }

    /** Diagnostics of a failed action or read, derived only from the exception the operation produced. */
    private Map<String, String> operationDetails(String action, Throwable cause) {
        Map<String, String> out = new LinkedHashMap<>();
        out.put(UiLocatorException.API_METHOD, apiMethod(action));
        out.put(UiLocatorException.SELECTOR, description.locatorDisplay());
        out.put(UiLocatorException.TIMEOUT_MS, Long.toString(options.timeout().toMillis()));
        OperationState operation = activeOperation.get();
        if (operation != null) {
            out.put(UiLocatorException.ELAPSED_MS, Long.toString(
                    Math.max(0L, (System.nanoTime() - operation.startedNanos()) / 1_000_000L)));
        }
        out.put(UiLocatorException.OUTCOME, failureOutcome(cause));
        UiElementState state = failureState(cause);
        if (state != UiElementState.UNKNOWN) out.put(UiLocatorException.LAST_STATE, state.name());
        return out;
    }

    /** Maps an internal action label to the public method the test called. */
    static String apiMethod(String action) {
        if (action == null || action.isBlank()) return "";
        if (action.startsWith("select visible text")) return "selectByVisibleText";
        if (action.startsWith("select value")) return "selectByValue";
        if (action.startsWith("select index")) return "selectByIndex";
        return switch (action) {
            case "actionability" -> "checkActionability";
            default -> action;
        };
    }

    private static String failureOutcome(Throwable failure) {
        boolean timeout = false;
        Throwable innermost = failure;
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            if (current instanceof org.openqa.selenium.TimeoutException) timeout = true;
            if (current instanceof CollectionSelectionException) return "SELECTION_FAILED";
            innermost = current;
        }
        if (timeout) return "TIMEOUT";
        Throwable effective = effectiveRetryCause(failure);
        if (effective instanceof StaleElementReferenceException) return "STALE";
        if (effective instanceof ElementClickInterceptedException) return "CLICK_INTERCEPTED";
        if (effective instanceof ElementNotInteractableException) return "NOT_INTERACTABLE";
        return innermost instanceof NoSuchElementException ? "NOT_FOUND" : "ERROR";
    }

    private static UiElementState failureState(Throwable failure) {
        Throwable innermost = failure;
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        for (Throwable current = failure; current != null && seen.add(current); current = current.getCause()) {
            innermost = current;
        }
        if (innermost instanceof StaleElementReferenceException) return UiElementState.STALE;
        if (innermost instanceof NoSuchElementException) return UiElementState.NOT_FOUND;
        return UiElementState.UNKNOWN;
    }

    private void emit(UiTestLensEventType eventType,
                      UiTestLensStatus status,
                      UiTestLensLogLevel level,
                      String message,
                      String action,
                      int attempt,
                      Integer valueLength,
                      Throwable throwable) {
        emit(eventType, status, level, message, action, attempt, valueLength, throwable, Map.of());
    }

    private void emit(UiTestLensEventType eventType,
                      UiTestLensStatus status,
                      UiTestLensLogLevel level,
                      String message,
                      String action,
                      int attempt,
                      Integer valueLength,
                      Throwable throwable,
                      Map<String, String> extraMetadata) {
        emit(eventType, status, level, message, action, attempt, valueLength, throwable, extraMetadata, null);
    }

    /** @param end when the operation ended, if that was before this call; {@code null} means now */
    private void emit(UiTestLensEventType eventType,
                      UiTestLensStatus status,
                      UiTestLensLogLevel level,
                      String message,
                      String action,
                      int attempt,
                      Integer valueLength,
                      Throwable throwable,
                      Map<String, String> extraMetadata,
                      OperationEnd end) {
        try {
            OperationState operation = operationFor(eventType, status);
            UiTestLensLogEntry.Builder builder = UiTestLensLogEntry.builder()
                    .level(level)
                    .eventType(eventType)
                    .status(status)
                    .message(message + ": " + description.displayName())
                    .action("locator." + action)
                    .target(targetDescriptor())
                    .metadata("locator", description.locatorDisplay())
                    .metadata("description", description.displayName())
                    .metadata("attempt", String.valueOf(attempt))
                    .throwable(throwable);
            if (operation != null) {
                builder.metadata("operationId", operation.id());
                if (isOperationTerminal(eventType, status)) {
                    builder.metadata("durationMs", String.valueOf(end != null ? end.durationMs() : Math.max(0L,
                            (System.nanoTime() - operation.startedNanos()) / 1_000_000L)));
                }
            }
            if (end != null) builder.timestamp(end.at());
            if (sourceNavigationEnabled()) builder.metadata("testlens.internal.captureSourceLocation", "true");
            if (valueLength != null) {
                builder.metadata("valueLength", String.valueOf(valueLength));
            }
            builder.metadata("apiMethod", apiMethod(action));
            if (isOperationStart(eventType, status)) {
                builder.metadata("configuredTimeout", options.timeout().toString());
            }
            if (throwable != null && status == UiTestLensStatus.FAILED) {
                builder.metadata("failureOutcome", failureOutcome(throwable));
            }
            extraMetadata.forEach(builder::metadata);
            logger.emit(builder.build());
            if (operation != null && isOperationTerminal(eventType, status)) activeOperation.remove();
        } catch (Exception ignored) {
        }
    }

    private OperationState operationFor(UiTestLensEventType eventType, UiTestLensStatus status) {
        if (isOperationStart(eventType, status)) {
            OperationState operation = new OperationState(
                    operationSession + ":" + operationSequence.incrementAndGet(), System.nanoTime());
            activeOperation.set(operation);
            return operation;
        }
        return activeOperation.get();
    }

    private Map<String, String> locatorObservation(String intent, String outcome, Integer matchCount,
                                                    long durationNanos) {
        return LocatorObservationMetadata.observation(by(), description.label(), description.locatorDisplay(), intent, outcome,
                matchCount, durationNanos);
    }

    private TargetDescriptor targetDescriptor() {
        String human = description.label();
        String provenance = human.isBlank() ? "NONE" : "EXPLICIT_USER";
        return new TargetDescriptor(description.compactLocator(), human.isBlank() ? null : human,
                null, null, Map.of("labelProvenance", provenance));
    }

    private static String outcome(Throwable failure) {
        Throwable effective = effectiveRetryCause(failure);
        return effective instanceof NoSuchElementException ? "NOT_FOUND" : "ERROR";
    }

    private static boolean isOperationStart(UiTestLensEventType type, UiTestLensStatus status) {
        return status == UiTestLensStatus.STARTED
                && (type == UiTestLensEventType.LOCATOR_ACTION_STARTED || type == UiTestLensEventType.WAIT);
    }

    private static boolean isOperationTerminal(UiTestLensEventType type, UiTestLensStatus status) {
        if (status != UiTestLensStatus.PASSED && status != UiTestLensStatus.FAILED) return false;
        return type == UiTestLensEventType.LOCATOR_ACTION_PASSED
                || type == UiTestLensEventType.LOCATOR_ACTION_FAILED
                || type == UiTestLensEventType.WAIT;
    }

    private record OperationState(String id, long startedNanos) {}

    private record OperationEnd(Instant at, long durationMs) {}

    private boolean sourceNavigationEnabled() {
        return overlay.getConfig().getHudOptions().sourceNavigation().enabled();
    }

    private void emitControl(UiTestLensEventType eventType,
                             UiTestLensStatus status,
                             UiTestLensLogLevel level,
                             String message,
                             String action,
                             int attempt,
                             CheckedActionMetadata metadata,
                             Throwable throwable) {
        emit(eventType, status, level, message, action, attempt, null, throwable, metadata.asMap());
    }

    private enum ControlKind {
        NATIVE_CHECKBOX,
        NATIVE_RADIO,
        ARIA_CHECKBOX,
        ARIA_RADIO,
        ARIA_SWITCH
    }

    private enum ActivationKind { CONTROL, LABEL }

    private enum CheckedState { CHECKED, UNCHECKED, MIXED }

    private record SemanticControl(WebElement stateElement,
                                   WebElement activationElement,
                                   ControlKind kind,
                                   ActivationKind activationKind,
                                   String tag,
                                   String type,
                                   String role) {}

    private record Confirmation(CheckedState state, int attempts) {}

    private record UploadPayload(String payload, int fileCount) {}

    private static final class CheckedActionMetadata {
        private ControlKind controlKind;
        private ActivationKind activationKind;
        private CheckedState initialState;
        private CheckedState targetState;
        private CheckedState finalState;
        private boolean clickPerformed;
        private int confirmationAttempts;

        private void observe(SemanticControl control, CheckedState state) {
            controlKind = control.kind();
            activationKind = control.activationKind();
            if (initialState == null) initialState = state;
        }

        private Map<String, String> asMap() {
            Map<String, String> values = new LinkedHashMap<>();
            values.put("controlKind", name(controlKind));
            values.put("activationKind", name(activationKind));
            values.put("initialState", name(initialState));
            values.put("targetState", name(targetState));
            values.put("finalState", name(finalState));
            values.put("clickPerformed", String.valueOf(clickPerformed));
            values.put("confirmationAttempts", String.valueOf(confirmationAttempts));
            return values;
        }

        private static String name(Enum<?> value) {
            return value == null ? "" : value.name();
        }
    }
}

