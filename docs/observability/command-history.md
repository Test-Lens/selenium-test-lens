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
| API and caller | Since 0.8.0, for commands of the test: the call, such as `WebElement.click`, `PageFactory` or `BrowserStack SDK` when one of them sent the command, and up to four places in the code of the test, the innermost first: `LoginPage.signIn:42 < LoginTest.customer:18`. |
| Time | Start, offset from the start of the session, and duration measured with the monotonic clock. An event has the time the browser reported, corrected by the estimated difference of the clocks. |
| Outcome | Success, or the W3C error code or exception type. A command that was still running at the end is `UNFINISHED`. |
| Scope | The innermost step, operation, stage or lifecycle phase that was open **on the same thread**. Empty when none was. |

A command is recorded once, also when it passes through the observing facade, a Selenium decorator and a Lens
operation. A command of a thread that has no open step stays without a step. Lens does not assign it by time.

### Waits of Selenium

The commands that `WebDriverWait` and `FluentWait` send from one place of the test form a wait: one entry with its number of
polls and the time from its first command to its last answer. The sleep after the last poll is not included, because no
command marks its end. Selenium does not tell whether the condition was met, so the entry says **Ended**, and an exception
of the wait appears at the step it left. When a loop waits several times at the same place without another command in
between, those waits are one entry without a number of polls. A condition can call Lens; its operations are listed separately and
the wait stays one entry.

## In the report

- Each step and operation has a collapsed **WebDriver commands** section with everything it sent, including polls and
  element reads.
- Native actions, such as a click on a raw `WebElement`, appear in the test flow as **Selenium** entries. Reads and
  lookups do not, so the flow stays a description of the test. The flow says how many commands ran outside every step.
- A wait of Selenium is a collapsed **Wait** entry that opens to its polls.
- **WebDriver commands**, a section of the page, is the chronological axis of the whole session, with filters for the
  test, Lens operations, Lens diagnostics, browser events, polls, commands outside steps and errors, and with a search.
  Four or more commands in a row of the same wait or operation are one line that opens.
- **Time** shows the total, the fixtures before and after the test, the test body, and the time spent in commands.
- A notice says when the history is not complete and why.

The page contains each command once, as text, and builds lists and tables when they are opened. Without JavaScript the
text is readable as it is. The page holds at most `TraceHtmlExportOptions.maxCommandRows` commands (20,000 by default,
shared by the sessions of a suite report), keeps the first and the last ones and says how many it left out. The test
flow shows at most 1000 native actions and waits and says how many more there are.

`trace.json` has the same data under `commandHistory`, with all retained entries. Repeated values are stored once:

| Field | Content |
| --- | --- |
| `startedAt` | Start of the session. The `offsetMicros` of scopes and entries count from here. |
| `scopes`, `callers` | Lists. `scope` and `caller` of an entry are positions in them, starting at 0. |
| `threads`, `categories` | Objects: the name of each thread id, and the category of each command name. |
| `entries` | The commands. An empty value is left out, and so is `outcome` when the command succeeded. |

 `TraceJsonExportOptions.includeCommandHistory(false)` leaves them out of the JSON.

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
                .callSites(true)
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
| `callSites` | `true` | – | Reads the API call, the caller and the waits from the call stack. Without it the polls of Selenium waits are single commands. |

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
masked. The WebDriver session id is not part of the history; the content of a `data:` URL is not stored. Locators and URLs pass the `RedactionPolicy` of the trace.

Tests often select elements by the data they look for. In every selector, also in messages of exceptions, the policy
therefore removes e-mail addresses and numbers with nine or more digits, with or without spaces and hyphens between
them. It removes e-mail addresses from URLs as well. **It cannot recognize a name or a short customer number.** When tests select by
such data, remove all quoted literals and link texts:

```java
TestLensOptions.builder()
        .redactionPolicy(RedactionPolicy.builder().maskSelectorLiterals(true).build())
        .build();
```

`//td[text()='Jan Kowalski']` is then stored as `//td[text()='[REDACTED]']`. The names of test classes and methods in
`caller` are kept.

The locator of a [visual mask](../security/visual-redaction.md) is never stored, whatever the policy is, because it
can contain the value the mask hides. The lookup of a mask is recorded with its strategy only, for example
`css selector: locator not recorded`, and so are the lookups a `VisualMaskProvider` makes itself and the later
commands on the elements these lookups found.

## Compatibility

While a session is open, Lens replaces the command executor of the `RemoteWebDriver` with one that forwards the same
`Command` once and returns the same `Response` or throws the same exception. It sends no command, does not retry and
has no fallback. The original executor is put back when the session ends, also when it is ended through the session object.

- `driver.getCommandExecutor()` therefore returns another object during a session. It is still an
  `HttpCommandExecutor` when the original was one, with the same client and address. A cast to `DriverCommandExecutor`,
  `TracedCommandExecutor` or a browser-specific class fails; use `FACADE` or `OFF` if test code needs that cast. Commands that code
  sends through the returned executor are recorded.
- When an agent redirects the methods of the driver object to another driver, Lens does not install anything and the
  report states it. The BrowserStack SDK does this with a driver in a static field. Attach Lens to a driver that the test creates in
  its own thread.
- An executor that another tool installed before or after Lens stays in place and still sees every command. The
  BrowserStack SDK changes Selenium above and below this point. Tests repeat its changes; no run on BrowserStack was made. See the
  [qualification scenario](../maintainers/browserstack-qualification-0.8.0.md).
- A Selenium Grid needs no configuration. The recorded duration includes the network to the Grid.
- Parallel tests have a driver and a session each and do not share a history. Two sessions on one driver each record
  every command.

See the [architecture and measurements](../maintainers/webdriver-command-history.md).
