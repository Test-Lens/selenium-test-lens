# WebDriver command history

Since 0.8.0 a Test Lens session records every WebDriver command that the attached driver sends, not only calls of the
Test Lens API. Native Selenium, Page Objects with `PageFactory`, `WebDriverWait`, `Actions`, Lens locators and Managed
Auth State all send their commands through one place, the command executor of the driver, and Lens records them there.

The history is a separate record next to the semantic events of the trace. The events say what the test did, such as a
step or an assertion. The history says which commands that took, when, for how long and with which outcome.

```java
TestLens lens = TestLens.attach(driver);
lens.startSession("Checkout");
driver.get(url);                                             // recorded, outside steps
lens.step("Pay", () -> {
    new WebDriverWait(driver, Duration.ofSeconds(5))         // every poll is recorded in the step
            .until(ExpectedConditions.elementToBeClickable(By.id("pay")))
            .click();
});
CommandHistory history = lens.finishPassed().session().commandHistory();
```

No reference has to be replaced. `lens.observeDriver()` still adds labels, highlights and HUD entries to native calls;
it is not needed for the history.

## What is recorded

| Field | Content |
| --- | --- |
| Name and category | The protocol command, such as `findElement`, and its kind: `NAVIGATION`, `FIND`, `ACTION`, `READ`, `SCRIPT`, `CONTEXT`, `COOKIE`, `ALERT`, `CAPTURE`, `SESSION`, `EVENT`, `OTHER`. |
| Origin | `TEST` for commands of the test, `LENS_OPERATION` for commands of a Lens call the test made, `LENS_DIAGNOSTIC` for HUD, page health probes and failure evidence, `BROWSER` for an event. |
| Target and detail | The locator that found the element, and safe parameters. See [Redaction](#redaction). |
| Time | Start, offset from the start of the session, and duration measured with the monotonic clock. An event has the time the browser reported, corrected by the estimated difference of the clocks. |
| Outcome | Success, or the W3C error code or exception type. A command that was still running at the end is `UNFINISHED`. |
| Scope | The innermost step, operation, stage or lifecycle phase that was open **on the same thread**. Empty when none was. |

A command is recorded once, also when it passes through the observing facade, a Selenium decorator and a Lens
operation. A command of a thread that has no open step stays without a step. Lens does not assign it by time.

## In the report

- Each step and operation has a collapsed **WebDriver commands** section with everything it sent, including polls and
  element reads.
- Native actions, such as a click on a raw `WebElement`, appear in the test flow as **Selenium** entries. Reads and
  polls do not, so the flow stays a description of the test.
- **WebDriver commands**, a section of the page, is the chronological axis of the whole session, with filters for the
  test, Lens operations, Lens diagnostics, browser events, commands outside steps and errors.
- **Time** shows the total, the fixtures before and after the test, the test body, and the time spent in commands.
- A notice says when the history is not complete and why.

`trace.json` has the same data under `commandHistory`. The page shows at most
`TraceHtmlExportOptions.maxCommandRows` rows (5000 by default, shared by the sessions of a suite report), keeps the
first and the last ones and says how many it left out; the JSON has all retained
entries. `TraceJsonExportOptions.includeCommandHistory(false)` leaves them out of the JSON.

## Selenium API coverage

"0.7.2" is what `observeDriver()` recorded; a call on any other reference was not recorded at all. The last column is
the default capture mode `SESSION`, for any reference to the driver.

| API | 0.7.2, facade only | 0.8.0 |
| --- | --- | --- |
| `get`, `navigate()` | Yes | Yes |
| `findElement(s)` on driver, element, shadow root | Yes | Yes |
| `click`, `clear`, `sendKeys`, `submit` | Yes | Yes |
| `getText`, attributes, properties, CSS, geometry, `isDisplayed`, `isEnabled`, `isSelected`, tag name | Yes | Yes |
| `getAriaRole`, `getAccessibleName`, element screenshot | No | Yes |
| `getTitle`, `getCurrentUrl`, `getPageSource`, window handles | No | Yes |
| `executeScript`, `executeAsyncScript` | Yes | Yes |
| `Actions` / `perform` | Only when built on the facade | Yes |
| `switchTo()` frame, window, new window | Yes | Yes |
| Alerts: accept, dismiss, text, prompt | No | Yes |
| Cookies, timeouts, window size and state | No | Yes |
| Screenshots, print to PDF | No | Yes |
| `WebDriverWait` / `FluentWait` | Only lookups on the facade | Every command of every poll |
| `PageFactory` proxies | Only when initialized with the facade | Yes |
| Selenium decorators (`EventFiringDecorator`) | Depends on the order of wrapping | Yes, once |
| Managed Auth State: login, validation, capture, restore | Stages, without commands | Yes, in their stage |
| File upload, logs, virtual authenticator, web storage, FedCM, network conditions, casting, extensions, downloads, vendor commands | No | Yes; commands Lens does not know have the category `OTHER` and no parameters |
| CDP through `executeCdpCommand` | No | Yes, method name only |
| Network events of a Lens BiDi capture | Yes, as events | Yes, also on the axis |

## What is not recorded

- **Commands before `startSession` and after the end of the session**, including `newSession`. With JUnit 5 and TestNG
  the time of the driver creation is a fixture of its own; the commands in it are not recorded. `quit` and the last clean-up of
  the HUD run after the report was written.
- **Traffic that is not a WebDriver command**: the test's own use of `HasBiDi` or `HasDevTools`, which has its own
  connection. The network events a Lens capture receives are recorded.
- **Sessions that `UiTestLensSession.start(...)` started directly.** They have no driver.
- **Drivers without a common command executor.** This is a driver that is not a `RemoteWebDriver` and does not name one
  through `WrapsDriver`, and the Appium client. The capture is then `FACADE`: it records calls through
  `observeDriver()`. The report states the reason. Lens does not search private fields of a foreign proxy.

- **Part of the traffic around a driver made by Selenium's `Augmenter`.** The augmented driver is a copy. When it is
  created before the session and passed to `attach`, commands of its added interfaces, such as `HasCdp`, and of the
  original reference go through an executor that Lens cannot reach. The report then says that the history is partial.
  Attach the original driver, and augment it during the session, to record both.

## Configuration

```java
TestLensOptions.builder()
        .commandHistory(CommandHistoryOptions.builder()
                .captureMode(CommandCaptureMode.SESSION)
                .maxEntries(20_000)
                .maxBytes(16L * 1024 * 1024)
                .passedSessionRetention(PassedTraceRetention.RETAIN_TRACE)
                .build())
        .build();
```

| Option | Default | Property / environment | Effect |
| --- | --- | --- | --- |
| `captureMode` | `SESSION` | `testLens.commandCapture` / `TEST_LENS_COMMAND_CAPTURE`: `session`, `facade`, `off` | Where commands are observed. |
| `passedSessionRetention` | `RETAIN_TRACE` | `testLens.commandRetention` / `TEST_LENS_COMMAND_RETENTION`: `full`, `summary` | `summary` drops the entries of a passed session. Totals, steps and phases stay. |
| `maxEntries` | 20,000 | – | The oldest entries are dropped first. |
| `maxBytes` | 16 MiB | – | Estimated memory of the entries. |

Java options win over the property, and the property over the environment. Setting `commandHistory(...)` in Java
replaces both properties. `ObservabilityMode.FAST` does not shorten the history: it saves the live HUD and highlights,
not the data. `traceRetention(...)` applies to semantic events only.

`CommandHistory.loss()` counts what was observed and is missing: evictions by count and size, entries dropped by the
retention, commands after the end of the session, scopes over the limit, and recorder errors. The report and the JSON
show the same numbers. The totals in `CommandHistory.timing()` include dropped entries.

## Redaction

The history never stores typed text, script source or arguments, cookie names or values, prompt text, uploaded files or
returned values. For a script it stores the number of arguments and, for an instruction to a cloud
provider, the fixed prefix; for a result only its kind. A URL is stored without user info and with sensitive parameters
masked. The WebDriver session id is not part of the history; the content of a `data:` URL is not stored. Locators and URLs pass the same `RedactionPolicy` as
every other text of the trace. A locator or URL that contains a value which the policy does not recognize as sensitive
is stored as it is.

## Compatibility

While a session is open, Lens replaces the command executor of the `RemoteWebDriver` with one that forwards the same
`Command` once and returns the same `Response` or throws the same exception. It sends no command, does not retry and
has no fallback. The original executor is put back when the session ends, also when it is ended through the session object.

- `driver.getCommandExecutor()` therefore returns another object during a session. It is still an
  `HttpCommandExecutor` when the original was one, with the same client and address. A cast to `DriverCommandExecutor`,
  `TracedCommandExecutor` or a browser-specific class fails; use `FACADE` or `OFF` if test code needs that cast.
- An executor that another tool installed before or after Lens stays in place and still sees every command. This is
  how cloud SDKs intercept commands. The BrowserStack SDK itself was not available for the tests of this change; they use a
  foreign executor below and above Lens.
- A Selenium Grid needs no configuration. The recorded duration includes the network to the Grid.
- Parallel tests have a driver and a session each and do not share a history. Two sessions on one driver each record
  every command.

See the [architecture and measurements](../maintainers/webdriver-command-history.md).
