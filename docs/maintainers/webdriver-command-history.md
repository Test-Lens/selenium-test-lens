# WebDriver command history architecture

Status: implemented for 0.8.0, not released. User documentation: [WebDriver command history](../observability/command-history.md).

## Audit of 0.7.2

`observeDriver()` returns a Selenium `WebDriverDecorator` proxy. It saw only calls made through that proxy, and of those
only the ones its classification knew:

| Class | Calls | Recorded as |
| --- | --- | --- |
| Action | `click`, `clear`, `sendKeys`, `submit`, `get`, `close`, `quit`, `navigate()`, `switchTo()` except alert, `executeScript`, `perform` | Semantic event |
| Technical | `findElement(s)`, reads of an element, active element | Technical event |
| None | `getTitle`, `getCurrentUrl`, `getPageSource`, window handles, alerts, cookies, timeouts, window, screenshots, print | Not recorded |

Everything else was missing: any call on the original driver or on elements found through it, `PageFactory` and
`Actions` built on it, polls of `WebDriverWait`, and the commands inside Lens operations. `ObservabilityMode.FAST`
additionally reduced a passed session to a summary. The full table is in the
[API coverage](../observability/command-history.md#selenium-api-coverage).

## Decision

Commands are recorded at the `CommandExecutor` of the attached `RemoteWebDriver`.

| Alternative | Why not |
| --- | --- |
| Extend the decorator | Sees only code that uses the returned reference. Existing Page Objects would need changes, and Lens would not see its own commands. |
| Subclass of the drivers | The consumer creates the driver. |
| Java agent | Changes the start of every consumer build, conflicts with SDK agents. |
| Selenium's `ClientConfig` filter or tracer | Fixed when the client is built, before `attach`. |
| Browser or Grid logs | Not available on every Grid, no correlation with steps, other clock. |

The executor is the one point that every command passes exactly once, below all decorators and proxies. This is why
the history cannot count a command twice, whichever layers it went through.

```text
test code ─┬─ raw driver, PageFactory, WebDriverWait, Actions ─┐
           ├─ observeDriver() ── semantic events ──────────────┤
           └─ Lens operations ── semantic events ──────────────┤
                                       │                       ▼
                                       │        RemoteWebDriver → CommandTap → original executor → browser
                                       ▼                       │
                             CommandCorrelation ── scopes ──► CommandTimeline ◄── phases ── JUnit 5 / TestNG
                                                               ▼
                                      CommandHistory → report, trace.json, API
```

| Part | Module | Task |
| --- | --- | --- |
| `CommandTap` | selenium | Installs and removes the forwarding executor. |
| `ProtocolCommands` | selenium | Describes a command from an allow-list of its parameters. |
| `FacadeCommands` | selenium | Records facade calls when the executor cannot be observed. |
| `CommandTimeline` | core | Attribution, limits, totals, losses. |
| `CommandCorrelation` | core | Opens and closes scopes from semantic events. |
| `CommandReport` | core | HTML. |

### Attribution

A scope is a phase, stage, step or operation. It belongs to the thread that opened it, and a command belongs to the
innermost open scope of its own thread. There is no attribution by time. Browser events arrive on a connection thread
and are therefore never assigned to a step on the axis.

Semantic events delimit scopes through the operation id they already carry. They do not add commands. `CommandContext`
marks commands that Lens sends without such an event, for example for the HUD or failure evidence.

### Safety

- The tap forwards the same command once and returns or throws the same object. A failure inside the recorder is
  counted in `CommandLoss.recorderFailures` and does not reach the test.
- `RemoteWebDriver.setCommandExecutor` is protected and is called through reflection. When that is refused, or the
  driver is not suitable, the session falls back to `FACADE` and states the reason.
- When another tool has wrapped the tap by the end of the session, its executor stays and the tap only forwards.
- Selenium renames the thread while it sends a command, and the temporary name contains the session id. The history
  keeps the name the thread had before.
- Each executor has one tap for as long as anything refers to it. A copy of the driver that an `Augmenter` made in one
  session is therefore observed in the next one.
- Parameters are described from an allow-list. An unknown command has a name and nothing else.

### Relation to Allure

Allure was the reference for the lifecycle: fixtures before and after the test, nested steps, attempts, and measured
start and stop times. Test Lens follows it with set-up, test and tear-down phases, shared fixtures that are shown
in each test without being added to its time, and one session per attempt. Allure records what the test declares; Lens
adds the commands and events that it observes. Lens does not turn commands into steps.

## Consequences to know

- `getCommandExecutor()` returns another type during a session. This is the only visible change for test code.
- FAST reports of passed tests are larger, because FAST no longer drops data.
- The history needs memory for each open session, at most `maxBytes`.

## Verification

| Subject | Evidence |
| --- | --- |
| Each command once, from every API | `CommandCaptureTest`, and `CommandHistoryIT` against a counter in the driver, Chrome |
| No additional command, same results and exceptions | `CommandCaptureTest` compares the wire with capture on and off |
| Selenium Grid | `CommandHistoryIT` against Selenium Grid 4.53.0 on the same machine, with and without BiDi |
| Decorators and proxies | `CommandCaptureTest`, `CommandHistoryIT` |
| Parallel tests | `CommandTimelineTest`, `CommandReportTest`, `CommandHistoryIT` with three browsers |
| Redaction | `CommandCaptureTest`, `CommandTimelineTest` with canary values in JSON and HTML |
| Lifecycle | `LifecyclePhasesTest` for JUnit 5 and TestNG |
| Firefox | `CommandHistoryIT` (without its Grid tests) and `NativeSeleniumObservationIT` |
| Selenium 4.55.0 | `CommandCaptureTest` and `CommandReportTest`, compiled against 4.39.0 and run with 4.55.0; no browser run |
| BrowserStack SDK | **Not run.** The SDK and an account were not available. Foreign executors below and above the tap stand in for it. |

Selenium 4.55.0 no longer has `NeedsLocalLogs` or `Response.getStatus()`, and closes an executor that is `Closeable`.
The tap does not use the first two and forwards `close`.

## Measurements

Before is 0.7.2, after is this change with the default options. Both ran in turn on the same Windows 11 machine with
Java 17, Selenium 4.39.0 and headless Chrome 159. The numbers are medians and describe this machine only.

### Cost of a command

A remote end that answers at once, 4000 native commands in a session without steps, three runs of 15 rounds for each
version:

| | Before | After |
| --- | --- | --- |
| Time per command, whole client | 3.4 to 4.2 µs | 3.6 to 4.8 µs |
| Finish, including both exports | 8 ms | 63 to 73 ms |
| Heap held by the open session | 5 KiB | 430 KiB |
| `trace.json` | 6 KiB | 977 KiB |
| `report.html` | 77 KiB | 2.4 MiB |

The difference per command is not larger than the spread between runs of one version. The cost is in the export and in
the size of the files. A command takes about 110 bytes of heap and 250 bytes of JSON.

### Browser workload

`RuntimeWorkloadPerformanceIT`, two runs of three repetitions for each version:

| Profile, passed test | Commands sent | Finish, ms | `report.html`, KiB | `trace.json`, KiB |
| --- | --- | --- | --- | --- |
| FAST | 87 → 87 | 7 → 17 | 73 → 385 | 5 → 133 |
| DEFAULT | 176 → 176 | 29 → 27 | 384 → 500 | 129 → 189 |
| DEBUG | 190 → 190 | 30 → 32 | 384 → 506 | 129 → 193 |

FAST grows most because it used to drop the events of a passed test.

Native Selenium actions with `observeDriver()`, two runs of ten repetitions for each version:

| Profile | Before, ms | After, ms |
| --- | --- | --- |
| Selenium without Lens | 182 | 170 |
| Observed, FAST | 194 | 213 |
| Observed, DEFAULT | 652 | 603 |
| Observed, DEBUG | 724 | 752 |

The first row runs the same code in both versions and shows the noise. No difference in the table is clearly larger.

With a controlled failure the number of commands varies by the number of polls that fit in the assertion timeout, in
both versions. The last HUD clean-up runs after the report was written, so a report never contains it.
