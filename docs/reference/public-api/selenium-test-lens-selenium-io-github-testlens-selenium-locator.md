---
search:
  exclude: true
---

# selenium-test-lens-selenium: `io.github.testlens.selenium.locator`

Generated binary-surface details. For behavior and examples, return to the [functional reference](../index.md) or follow the mapped documentation link.

## `io.github.testlens.selenium.locator.UiElementState` {#io-github-testlens-selenium-locator-uielementstate}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/elements/waiting.md](../../elements/waiting.md)

```java
public static final io.github.testlens.selenium.locator.UiElementState NOT_FOUND
public static final io.github.testlens.selenium.locator.UiElementState PRESENT
public static final io.github.testlens.selenium.locator.UiElementState VISIBLE
public static final io.github.testlens.selenium.locator.UiElementState NOT_VISIBLE
public static final io.github.testlens.selenium.locator.UiElementState DISABLED
public static final io.github.testlens.selenium.locator.UiElementState DETACHED
public static final io.github.testlens.selenium.locator.UiElementState STALE
public static final io.github.testlens.selenium.locator.UiElementState CONDITION_SATISFIED
public static final io.github.testlens.selenium.locator.UiElementState UNKNOWN
public static io.github.testlens.selenium.locator.UiElementState[] values()
public static io.github.testlens.selenium.locator.UiElementState valueOf(java.lang.String)
```

## `io.github.testlens.selenium.locator.UiLocator` {#io-github-testlens-selenium-locator-uilocator}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/elements/locators.md](../../elements/locators.md)

```java
public io.github.testlens.selenium.locator.UiLocator(org.openqa.selenium.WebDriver, org.openqa.selenium.By, java.lang.String, io.github.testlens.JsOverlayDebug, io.github.testlens.selenium.locator.UiLocatorOptions, io.github.testlens.core.OverlayLogger)
public static io.github.testlens.selenium.locator.UiLocator withGeneratedDescription(org.openqa.selenium.WebDriver, org.openqa.selenium.By, java.lang.String, io.github.testlens.JsOverlayDebug, io.github.testlens.selenium.locator.UiLocatorOptions, io.github.testlens.core.OverlayLogger)
public io.github.testlens.core.logging.TargetDescriptor assertionTarget()
public io.github.testlens.selenium.locator.UiLocator click()
public io.github.testlens.selenium.locator.UiLocator fill(java.lang.String)
public io.github.testlens.selenium.locator.UiLocator clear()
public io.github.testlens.selenium.locator.UiLocator highlight()
public io.github.testlens.selenium.locator.UiLocator highlight(io.github.testlens.HighlightState)
public io.github.testlens.selenium.locator.UiLocator pressEnter()
public io.github.testlens.selenium.locator.UiLocator press(java.lang.CharSequence...)
public io.github.testlens.selenium.locator.UiLocator selectByVisibleText(java.lang.String)
public io.github.testlens.selenium.locator.UiLocator selectByValue(java.lang.String)
public io.github.testlens.selenium.locator.UiLocator selectByIndex(int)
public java.lang.String selectedText()
public java.lang.String selectedValue()
public io.github.testlens.selenium.locator.UiLocator hover()
public io.github.testlens.selenium.locator.UiLocator doubleClick()
public io.github.testlens.selenium.locator.UiLocator rightClick()
public java.lang.String textContent()
public java.lang.String accessibleName()
public boolean isVisible()
public boolean isEnabled()
public java.lang.String attribute(java.lang.String)
public java.lang.String property(java.lang.String)
public java.lang.String value()
public java.util.List<org.openqa.selenium.WebElement> resolveAll()
public int count()
public io.github.testlens.selenium.locator.UiLocator nth(int)
public io.github.testlens.selenium.locator.UiLocator first()
public io.github.testlens.selenium.locator.UiLocator last()
public io.github.testlens.selenium.locator.UiLocator locator(org.openqa.selenium.By)
public io.github.testlens.selenium.locator.UiLocator locator(org.openqa.selenium.By, java.lang.String)
public io.github.testlens.selenium.locator.UiLocator locator(io.github.testlens.selenium.locator.UiLocator)
public io.github.testlens.selenium.locator.UiLocator filterByText(java.lang.String)
public io.github.testlens.selenium.locator.UiLocator filterByTextContaining(java.lang.String)
public io.github.testlens.selenium.locator.UiLocator filterByAttribute(java.lang.String, java.lang.String)
public io.github.testlens.selenium.locator.UiLocator filterHas(org.openqa.selenium.By)
public io.github.testlens.selenium.locator.UiLocator filterHas(io.github.testlens.selenium.locator.UiLocator)
public io.github.testlens.selenium.locator.UiLocator waitUntilCount(int)
public io.github.testlens.selenium.locator.UiLocator waitUntilCount(int, java.time.Duration)
public io.github.testlens.selenium.locator.UiLocator waitUntilCountAtLeast(int)
public io.github.testlens.selenium.locator.UiLocator waitUntilCountAtLeast(int, java.time.Duration)
public io.github.testlens.selenium.locator.UiLocator waitUntilCountAtMost(int)
public io.github.testlens.selenium.locator.UiLocator waitUntilCountAtMost(int, java.time.Duration)
public io.github.testlens.selenium.locator.UiLocator waitUntilVisible()
public io.github.testlens.selenium.locator.UiLocator waitUntilVisible(java.time.Duration)
public io.github.testlens.selenium.locator.UiLocator waitUntilHidden()
public io.github.testlens.selenium.locator.UiLocator waitUntilHidden(java.time.Duration)
public io.github.testlens.selenium.locator.UiLocator waitUntilClickable()
public io.github.testlens.selenium.locator.UiLocator waitUntilClickable(java.time.Duration)
public io.github.testlens.selenium.locator.UiLocator waitUntilText(java.lang.String)
public io.github.testlens.selenium.locator.UiLocator waitUntilText(java.lang.String, java.time.Duration)
public io.github.testlens.selenium.assertions.UiExpect expect()
public io.github.testlens.selenium.assertions.UiExpect expect(io.github.testlens.selenium.assertions.UiAssertionOptions)
public org.openqa.selenium.WebElement resolve()
public io.github.testlens.selenium.actionability.ActionabilityReport checkActionability()
public io.github.testlens.selenium.actionability.ActionabilityReport checkActionability(io.github.testlens.selenium.actionability.ActionabilityOptions)
public org.openqa.selenium.By by()
public java.lang.String description()
public io.github.testlens.selenium.locator.UiLocator check()
public io.github.testlens.selenium.locator.UiLocator uncheck()
public boolean isChecked()
public io.github.testlens.selenium.locator.UiLocator upload(java.nio.file.Path...)
public io.github.testlens.selenium.locator.UiLocator focus()
public io.github.testlens.selenium.locator.UiLocator scrollIntoView()
```

## `io.github.testlens.selenium.locator.UiLocatorDescription` {#io-github-testlens-selenium-locator-uilocatordescription}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `LOW_LEVEL_API`
- Type kind: `class`

```java
public static io.github.testlens.selenium.locator.UiLocatorDescription of(org.openqa.selenium.By, java.lang.String)
public org.openqa.selenium.By by()
public java.lang.String label()
public java.lang.String displayName()
public java.lang.String toString()
```

## `io.github.testlens.selenium.locator.UiLocatorException` {#io-github-testlens-selenium-locator-uilocatorexception}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/reference/result-types.md](../../reference/result-types.md)

```java
public static final java.lang.String API_METHOD
public static final java.lang.String SELECTOR
public static final java.lang.String EXPECTED
public static final java.lang.String TIMEOUT_MS
public static final java.lang.String ELAPSED_MS
public static final java.lang.String OUTCOME
public static final java.lang.String LAST_STATE
public static final java.lang.String STATE_HISTORY
public io.github.testlens.selenium.locator.UiLocatorException(java.lang.String, java.lang.String, java.lang.String, java.lang.Throwable, java.lang.String)
public io.github.testlens.selenium.locator.UiLocatorException(java.lang.String, java.lang.String, java.lang.String, java.lang.Throwable, java.lang.String, java.util.Map<java.lang.String, java.lang.String>)
public java.lang.String action()
public java.lang.String locatorDescription()
public java.lang.String actionabilitySummary()
public java.util.Map<java.lang.String, java.lang.String> diagnostics()
public io.github.testlens.selenium.locator.UiElementState lastObservedState()
public java.util.Map<java.lang.String, java.lang.String> traceFailureDetails()
```

## `io.github.testlens.selenium.locator.UiLocatorOptions$Builder` {#io-github-testlens-selenium-locator-uilocatoroptions-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/reference/configuration.md](../../reference/configuration.md)

```java
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder actionabilityOptions(io.github.testlens.selenium.actionability.ActionabilityOptions)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder timeout(java.time.Duration)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder pollInterval(java.time.Duration)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder maxRetries(int)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder retryOnStaleElement(boolean)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder retryOnClickIntercepted(boolean)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder retryOnNotInteractable(boolean)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder highlightBeforeAction(boolean)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder javascriptClickFallback(boolean)
public io.github.testlens.selenium.locator.UiLocatorOptions$Builder postTimeoutSampleDelay(java.time.Duration)
public io.github.testlens.selenium.locator.UiLocatorOptions build()
```

## `io.github.testlens.selenium.locator.UiLocatorOptions` {#io-github-testlens-selenium-locator-uilocatoroptions}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/reference/configuration.md](../../reference/configuration.md)

```java
public static io.github.testlens.selenium.locator.UiLocatorOptions defaults()
public static io.github.testlens.selenium.locator.UiLocatorOptions$Builder builder()
public io.github.testlens.selenium.actionability.ActionabilityOptions actionabilityOptions()
public java.time.Duration timeout()
public java.time.Duration pollInterval()
public int maxRetries()
public boolean retryOnStaleElement()
public boolean retryOnClickIntercepted()
public boolean retryOnNotInteractable()
public boolean highlightBeforeAction()
public boolean javascriptClickFallback()
public java.time.Duration postTimeoutSampleDelay()
```

## `io.github.testlens.selenium.locator.UiLocatorSelectors` {#io-github-testlens-selenium-locator-uilocatorselectors}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.locator`
- Classification: `LOW_LEVEL_API`
- Type kind: `class`

```java
public static java.lang.String xpathLiteral(java.lang.String)
public static java.lang.String normalizeSpaceExpression(java.lang.String)
public static java.lang.String cssAttributeEquals(java.lang.String, java.lang.String)
public static java.lang.String cssString(java.lang.String)
```
