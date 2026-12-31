# WebDriver command history architecture

Status: implemented for 0.8.0. User documentation: [WebDriver command history](../observability/command-history.md).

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
| `CallSites` | selenium | Reads the API call, the calling code and the waits from the call stack. |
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

### Call sites and waits

The recorder walks the stack once for each command of the test. It skips Selenium, proxies of drivers and elements, overrides
of `execute` in drivers of the project, and Lens itself, which it recognizes by its code source and not by its package.
Places are cached, so names are built once for each place. A command below `FluentWait.until` belongs to the wait at the
place where the test called it. Two waits are different when their places differ or when another command ran between them.

### Page

The page stores commands as tab-separated text, with tables for scopes, callers and threads. A script builds a list or
the table when a reader opens it, with `textContent` only and in parts of 1000 rows. Without the script the text is visible.

## Consequences to know

- `getCommandExecutor()` returns another type during a session. This is the only visible change for test code.
- FAST reports of passed tests are larger, because FAST no longer drops data.
- The history needs memory for each open session, at most `maxBytes`.
- The public getter of the executor can be redirected by an agent while the protected setter is not. The tap therefore
  reads the field of the driver and does not install itself when both answers differ.

## Verification

| Subject | Evidence |
| --- | --- |
| Each command once, from every API | `CommandCaptureTest`; `CommandHistoryIT` and `MixedSeleniumJourneyIT` against a counter in the driver |
| Classic Selenium, PageFactory, waits, Actions, Shadow DOM and Lens in one test, and what the report shows of it | `MixedSeleniumJourneyIT`, in FAST and DEFAULT |
| No additional command, same results and exceptions | `CommandCaptureTest` compares the wire with capture on and off |
| Attach and start repeatedly, retry, commands after the session, usual casts, parallel sessions | `CommandTapCompatibilityTest` |
| Selenium Grid | `CommandHistoryIT` against Selenium Grid 4.53.0 on the same machine, with and without BiDi |
| Decorators and proxies | `CommandCaptureTest`, `CommandReportTest`, `CommandHistoryIT` |
| Redaction | `RedactionPolicyTest`, `CommandCaptureTest`, `CommandTimelineTest` with canary values in JSON and HTML |
| Lifecycle | `LifecyclePhasesTest` for JUnit 5 and TestNG |
| Selenium versions | The unit tests, compiled against 4.39.0, run with ten versions up to 4.55.0. See the [release record](production-release-0.8.0.md) |
| BrowserStack SDK | **Not run.** See the [qualification scenario](browserstack-qualification-0.8.0.md) for what was simulated |

Selenium 4.55.0 no longer has `NeedsLocalLogs` or `Response.getStatus()`, and closes an executor that is `Closeable`.
The tap does not use the first two and forwards `close`.

## Measurements

Before is 0.7.2, after is 0.8.0 with the default options. Both ran in turn on the same Windows 11 machine with
Java 17, Selenium 4.39.0 and headless Chrome 159. The numbers are medians and describe this machine only.

### Size of a session

Native commands without steps and a remote end that answers at once, so the whole time is time of the client. A command of a
real browser takes milliseconds.

| Commands | WebDriver commands sent | Test, ms | Finish with both exports, ms | Heap of the open session, KiB | `trace.json`, KiB | `report.html`, KiB |
| --- | --- | --- | --- | --- | --- | --- |
| 100 | 100 → 100 | 0.4 → 1.8 | 7 → 11 | 5 → 27 | 6 → 26 | 77 → 122 |
| 1000 | 1000 → 1000 | 7 → 14 | 6 → 20 | 5 → 133 | 6 → 200 | 77 → 354 |
| 4000 | 4000 → 4000 | 12 → 46 | 5 → 43 | 5 → 472 | 6 → 780 | 77 → 1134 |
| 20,000 | 20,000 → 20,000 | 67 → 242 | 10 → 127 | 5 → 2290 | 6 → 3906 | 77 → 2589 |

Eight parallel sessions with 1000 commands each took 18 ms before and 49 ms after. Recording costs about 9 µs for a
command, most of it for the call stack; `callSites(false)` saves that part.

### Opening the report

Headless Chrome, median of seven loads of the file, until the load event, and from opening the command axis to the second
frame:

| Commands | Load, ms | Open the axis, ms | Elements in the page |
| --- | --- | --- | --- |
| 0.7.2, 4000 (none shown) | 19 | – | 419 |
| 100 | 25 | 25 | 2092 |
| 1000 | 69 | 142 | 16,492 |
| 4000 | 159 | 107 | 26,995 |
| 20,000 | 204 | 151 | 26,997 |

A first version of the page during development had a table row for each command: 2451 KiB, 270 ms to load and 266 ms to
open the axis with 4000 commands.

### Browser workload

`RuntimeWorkloadPerformanceIT` with an earlier build of this change, two runs of three repetitions for each version.
The sizes are now smaller; the number of commands is the result that matters:

| Profile, passed test | Commands sent | Finish, ms |
| --- | --- | --- |
| FAST | 87 → 87 | 7 → 17 |
| DEFAULT | 176 → 176 | 29 → 27 |
| DEBUG | 190 → 190 | 30 → 32 |

With a controlled failure the number of commands varies by the number of polls that fit in the assertion timeout, in
both versions. The last HUD clean-up runs after the report was written, so a report never contains it.
