# Element waiting and retry

Waiting occurs at two levels: operation retry and explicit condition waits. A recovery retry exists only after a physical operation attempt fails with a configured retryable exception and the library schedules another attempt. Expected-condition checks, resolver DOM reads, missing-element waits, and unsatisfied assertions are polling, not recovery retries.

Collection-size waits are available directly on a composed locator: `waitUntilCount`, `waitUntilCountAtLeast`, and `waitUntilCountAtMost`. Each poll evaluates exactly one fresh query snapshot using `UiLocatorOptions.timeout()` and `pollInterval()`. This is ordinary polling, not recovery retry, so it does not affect `RetrySummary` or flaky-candidate policy. See [Element collections](collections.md#count-waits).

## waitUntilVisible()

<!-- API SIGNATURES: io.github.testlens.selenium.locator.UiLocator -->
```java
UiLocator waitUntilVisible()
```

Polls Selenium's visibility condition until success/timeout, emits wait feedback, and returns the same locator. Timeout/fatal WebDriver failures become `UiLocatorException`.

```java
lens.getByTestId("dialog").waitUntilVisible();
```

## waitUntilHidden()

<!-- API SIGNATURES: io.github.testlens.selenium.locator.UiLocator -->
```java
UiLocator waitUntilHidden()
```

Polls invisibility; an absent element satisfies the condition. Returns the same locator.

## waitUntilClickable()

<!-- API SIGNATURES: io.github.testlens.selenium.locator.UiLocator -->
```java
UiLocator waitUntilClickable()
```

Waits for Selenium's clickable condition (visible and enabled). This is not proof that no overlay will intercept the later click; actionability/overlay handling still runs in `click()`.

```java
lens.getByRole("button", "Save").waitUntilClickable().click();
```

## waitUntilText(String expectedText)

<!-- API SIGNATURES: io.github.testlens.selenium.locator.UiLocator -->
```java
UiLocator waitUntilText(String expectedText)
```

Waits until `WebElement.getText().contains(expectedText)` using the configured polling interval and timeout, then returns the same locator. Matching is case-sensitive and is a substring check. A null expectation causes a failure rather than matching empty text.

All four waits resolve against the current DOM on every poll, ignore missing/stale elements while polling, emit wait and retry events to the attached log/trace/HUD pipeline, and do not capture evidence automatically. They return the same locator. Timeout or a fatal condition error is wrapped in `UiLocatorException` with elapsed context.

Related: [Assertions](assertions.md), [`UiLocatorOptions`](../reference/configuration.md#uilocatoroptions), [`click()`](actions.md#click-contract-bounded-fallback-cascade).

## Per-call timeout (0.7.1)

<!-- API SIGNATURES: io.github.testlens.selenium.locator.UiLocator -->
```java
UiLocator waitUntilVisible(Duration timeout)
UiLocator waitUntilHidden(Duration timeout)
UiLocator waitUntilClickable(Duration timeout)
UiLocator waitUntilText(String expectedText, Duration timeout)
UiLocator waitUntilCount(int expected, Duration timeout)
UiLocator waitUntilCountAtLeast(int minimum, Duration timeout)
UiLocator waitUntilCountAtMost(int maximum, Duration timeout)
```

Every locator wait has an overload that takes the timeout for that call only. The overloads without a `Duration` are
unchanged and keep using `UiLocatorOptions.timeout()` (3 seconds unless configured otherwise).

```java
// One second for this check; the locator and every other wait keep the configured timeout.
lens.locator(By.cssSelector("tr.result"), "Result rows").waitUntilCountAtLeast(1, Duration.ofSeconds(1));
```

The timeout is a local value of the call. It does not change the locator, its options or waits that run in parallel
on other threads. `timeout` must not be `null` or negative. When a per-call timeout is shorter than both the configured
timeout and the poll interval, the wait polls at the timeout instead, so a short wait still makes its final check at
the deadline. A wait that uses the configured timeout polls exactly as before. The trace, the report and
`UiLocatorException` show the timeout that was actually applied.

The same per-call form exists for `lens.waitForNewWindow(existingHandles, timeout)` and
`lens.alert().waitUntilPresent(timeout)`. Page waits such as `waitForPageReady(Duration)` already took a timeout, and
an assertion takes its timeout from the `UiAssertionOptions` passed to `locator.expect(options)`.

### Examples

A short timeout for a check that should already be true, without lowering the timeout of the locator:

```java
UiLocator rows = lens.locator(By.cssSelector("tr.result"), "Result rows");
rows.waitUntilCountAtLeast(1, Duration.ofSeconds(1));
```

A long timeout for one slow operation, without raising the timeout of every other wait:

```java
lens.locator(By.id("export-ready"), "Export ready banner").waitUntilVisible(Duration.ofSeconds(45));
```

A spinner that must disappear before the next action, and the text that replaces it:

```java
lens.locator(By.cssSelector(".spinner"), "Loading spinner").waitUntilHidden(Duration.ofSeconds(10));
lens.locator(By.id("order-status"), "Order status").waitUntilText("Confirmed", Duration.ofSeconds(5));
```

An exact number of items, and an upper bound after a filter was applied:

```java
UiLocator cartItems = lens.locator(By.cssSelector(".cart-item"), "Cart items");
cartItems.waitUntilCount(3, Duration.ofSeconds(2));
cartItems.waitUntilCountAtMost(1, Duration.ofSeconds(2));
```

The wait before a click, inside a step so the report shows which step spent the time:

```java
lens.step("Submit the order", () ->
        lens.locator(By.id("submit"), "Submit order").waitUntilClickable(Duration.ofSeconds(8)).click());
```

A new window and an alert:

```java
Set<String> before = driver.getWindowHandles();
lens.locator(By.linkText("Open invoice"), "Open invoice").click();
String invoiceWindow = lens.waitForNewWindow(before, Duration.ofSeconds(5));

lens.alert().waitUntilPresent(Duration.ofSeconds(2));
```

A per-call timeout is not a retry and not a sleep. The wait returns as soon as the condition holds, and it fails with
`UiLocatorException` at the deadline. The exception, the trace and the report show the timeout that was applied to
that call, for example `Timeout: 1000 ms`.

## What a failed wait reports (0.7.1)

A wait that fails throws `UiLocatorException`, as before, with the Selenium `TimeoutException` as its cause. Since
0.7.1 the exception, the trace and the HTML report also say what the wait observed:

```text
Action: waitUntilVisible
Locator: By.cssSelector: input[type='email']
Expected: element visible
Timeout: 15000 ms
Elapsed: 15012 ms
Outcome: TIMEOUT
Last observed state: Element present, not visible · matched elements: at least 1 · first match visible: no
Cause: TimeoutException
```

<!-- API SIGNATURES: io.github.testlens.selenium.locator.UiLocatorException -->
```java
Map<String, String> diagnostics()
UiElementState lastObservedState()
```

`diagnostics()` returns the same values under stable keys (`UiLocatorException.API_METHOD`, `SELECTOR`, `EXPECTED`,
`TIMEOUT_MS`, `ELAPSED_MS`, `OUTCOME`, `LAST_STATE`, `STATE_HISTORY`), and `lastObservedState()` returns the last
`UiElementState`:

| State | Meaning |
| --- | --- |
| `NOT_FOUND` | No element has matched the locator since the wait started. |
| `PRESENT` | At least one element matches; the condition did not ask about visibility. |
| `VISIBLE` | The first match is displayed. |
| `NOT_VISIBLE` | The first match exists but is not displayed. |
| `DISABLED` | The first match is displayed but disabled. |
| `DETACHED` | An element matched earlier and no longer does. |
| `STALE` | The element reference went stale while it was being read. |
| `CONDITION_SATISFIED` | The wait passed. |
| `UNKNOWN` | Nothing was observed, for example because the first browser command failed. |

Three rules keep these values honest:

- **Only what the wait already read.** A wait condition issues the same WebDriver commands as before 0.7.1. Nothing
  is queried for telemetry alone. `waitUntilVisible()` uses `findElement`, which proves one match, so it reports
  *matched elements: at least 1*; only the count waits report an exact number. A value that was not read is absent,
  never `0` or `false`.
- **State changes, not polls.** The trace records one event when the observed state changes, not one per poll. The
  terminal event carries the history as offsets from the start of the wait, for example
  `420=NOT_VISIBLE;2180=DETACHED;3010=NOT_VISIBLE`, and the report renders it as a timeline.
- **Bounded.** A wait keeps at most 24 state changes: the first 12 and the most recent 12. Further changes are counted
  and shown as omitted. A state that keeps flapping therefore cannot fill the trace.

The selector is recorded after the session [redaction policy](../observability/reports.md#security) was applied, and
values typed into fields are never part of these diagnostics.

## Retryable failures

`StaleElementReferenceException`, `ElementClickInterceptedException`, and `ElementNotInteractableException` are retried only when their corresponding flags are enabled. In 0.5.2, a started locator action requires one of these exceptions to be reported directly before another action attempt is allowed. A generic WebDriver failure with a retryable nested cause can represent an already delivered action and is terminal. Read-only observations and locator resolution retain their existing cause-chain classification; retry classification never uses message text. Other WebDriver exceptions fail immediately. The historical name `maxRetries` is retained for compatibility, but its value is the maximum number of physical **attempts**, not retries: three failed attempts schedule only two retries. Poll/timeout durations must be positive.

Runner-level retry is separate again: for example, every TestNG `IRetryAnalyzer` attempt owns a new Lens session and is not aggregated across sessions. See [Flakiness and retry outcomes](../observability/flakiness.md).

Assertions have their own [`UiAssertionOptions`](../reference/configuration.md#uiassertionoptions) and retry loop; see [Assertions](assertions.md).

State assertions such as `toHaveCount`, `toHaveAttribute`, `toBeChecked`, and `toBeAttached` use that assertion loop and take exactly one current observation per attempt. Their `ASSERTION_RETRY` events remain polling diagnostics and do not contribute to recovery-retry flakiness.

Page assertions created by `expectPage()` follow the same distinction: each attempt performs one `getCurrentUrl()` or `getTitle()` on the active window. A mismatch is assertion polling, not recovery retry; the assertion never wraps a second `WebDriverWait` or changes the active window.

In 0.5.2, `OverlayWait.until(...)` checks interruption before invoking the next condition. Smart click/input, `TypingActions`, and the legacy overlay-close helpers also stop at their interruption checkpoints and preserve the thread's interrupt flag. `ReactSafeExecutor` has its own [cancellation checkpoints](../features/react-spa.md#rerender-recovery-with-reactsafeexecutor). These guarantees concern those patched paths; other waits retain their documented Selenium or helper-specific behavior.

## Unhealthy pages

Since 0.6.0, a wait that keeps missing checks whether the page itself is broken. Examples are a browser error page
such as "This site can't be reached", an HTTP 5xx main document or a lost session. When one of these is found, the
wait ends early with `PageHealthException` instead of polling until the timeout. A wait that succeeds immediately runs
no extra WebDriver commands. See [Automatic Page Health Guard](../features/page-health-guard.md).

## Page and JavaScript waits

The `TestLens` page-wait facade was added in 0.2.0. The lower-level `PageWaits` and corresponding `JsOverlayDebug` methods already existed in 0.1.0.

<!-- API SIGNATURES: io.github.testlens.TestLens -->
```java
void waitForPageReady()
void waitForPageReady(Duration timeout)
void waitForInteractiveOrComplete()
void waitForInteractiveOrComplete(Duration timeout)
void waitForNetworkIdle()
void waitForNetworkIdle(Duration idleDuration, Duration timeout)
```

The no-argument facade methods use `TestLensOptions.locatorOptions().timeout()` and `pollInterval()`. An explicit timeout takes precedence. Timeout and idle duration must not be negative, and the configured polling interval must be positive. Every operation owns one monotonic total deadline; a timeout always throws Selenium `TimeoutException`. Terminal WebDriver or JavaScript failures stop immediately with the original failure preserved.

`waitForPageReady` polls one `return document.readyState` observation at a time and accepts only `complete`. `waitForInteractiveOrComplete` accepts only `interactive` or `complete`. Neither method promises that an SPA has rendered its data. With Selenium's usual `PageLoadStrategy.NORMAL`, `get()` normally already waits for classic document loading; explicit readiness waits are mainly useful with `EAGER`, `NONE`, asynchronous navigation, or when re-observing the active document.

`waitForNetworkIdle` installs an idempotent in-page tracker and requires zero observed active XHR/fetch operations for the complete idle window. The tracker balances successful, rejected, aborted, and synchronously failed calls, and is installed again in a new document after navigation. It sees **only** XHR/fetch started after installation. It does not guarantee visibility into earlier requests, images, CSS, scripts, WebSocket, EventSource, beacon, or full browser traffic. This is a bounded SPA heuristic, not browser network idle. Use [WebDriver BiDi network diagnostics](../advanced/network.md) when passive browser-level evidence is required.

The existing React/SPA combinations retain their public API but now share one deadline across document, network, root, component, and DOM-stability stages. Wait polling emits one `WAIT/STARTED` and one terminal `WAIT/PASSED` or `WAIT/FAILED`; it does not emit recovery retries, affect `RetrySummary`, or mark the session flaky. HUD state is removed in `finally`, and diagnostic DOM text is inserted with text nodes rather than unescaped HTML.
