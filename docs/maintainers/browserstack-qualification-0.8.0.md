# BrowserStack qualification of 0.8.0

**Status: not run.** Test Lens 0.8.0 was not tested against BrowserStack, because no account was available. This page says
what was examined without an account and how to qualify a project that has one.

## What was examined without an account

The public artifact `com.browserstack:browserstack-java-sdk:1.85.18` was read, not run. Its agent changes these places of
Selenium:

| Place | Purpose in the SDK | Relation to Test Lens |
| --- | --- | --- |
| `RemoteWebDriver.execute(...)` | Reports commands, errors and screenshots | Above the observer of Lens. It sees every command, also those of Lens |
| `HttpCommandExecutor.execute(...)` and its constructor | Moves the connection to the nearest hub | Below the observer. Lens calls the original executor, so the change stays effective |
| Constructors of `RemoteWebDriver`, `startSession`, `quit` | Capabilities and the session status | Not touched by Lens |
| All public methods of `RemoteWebDriver` | Redirects a driver in a static field to the driver of the thread | See below |

`CommandTapCompatibilityTest` repeats these changes with Selenium's own HTTP executor. In addition, `CommandHistoryIT`,
`MixedSeleniumJourneyIT` and `NativeSeleniumObservationIT` ran in Chrome with a Java agent that changes the first two
places: 891 commands entered the driver and 891 passed the HTTP executor. **This is a simulation. It does not show that
Test Lens works on BrowserStack.**

The redirection of a static driver was a defect during development: Lens would have installed the executor of one driver in
another. Lens now detects it, leaves both drivers alone and states in the report that the driver is not observed. Attach
Lens to a driver that is created for each test, in the thread of the test.

## Scenario to run

Run it against a test environment. **Do not run it against production**, and do not use real customer data.

### Preparation

1. Take a project that already runs on BrowserStack with the SDK and `-javaagent`. Run it once unchanged with 0.7.2 and
   keep the link of the build.
2. Change only the Test Lens version to 0.8.0. Keep the SDK, Selenium and `browserstack.yml`.
3. Choose six tests: one that passes, one that fails with an assertion, one that fails with a Selenium timeout, one that
   is retried and passes, and two that can run in parallel. Use `FAST` as in the normal configuration.

### Runs

| Run | Configuration | Purpose |
| --- | --- | --- |
| A | 0.8.0, one thread | Completeness |
| B | 0.8.0, `parallelsPerPlatform: 2` or more | Separation of sessions |
| C | 0.8.0 with `-DtestLens.commandCapture=off` | Comparison without the observer |
| D | 0.8.0 with a BiDi network capture, if the project uses it | Browser events |

### Checks

| # | Check | Expected |
| --- | --- | --- |
| 1 | Number of sessions on the BrowserStack dashboard in A and C | Equal, one for each attempt |
| 2 | Status and name of each session on the dashboard | The same in A, B and C; a failed test is failed, a retried one has both attempts |
| 3 | Reason of a failed session | The original message, not one of Test Lens |
| 4 | `browserstack_executor` calls in the text log of a session | The same number in A and C, none twice |
| 5 | Commands in the text log of a passed session in A and C | The same commands of the test. Polls can differ by the time the page needed |
| 6 | `report.html`: notice about the coverage | None. A notice about redirected calls means the driver is in a static field |
| 7 | `report.html`, section WebDriver commands, compared with the text log | The commands between `startSession` and the end of the session, in the same order |
| 8 | A `browserstack_executor` call in the report | Shown as `vendor instruction browserstack_executor`, without its arguments |
| 9 | Failure screenshots in the report and on the dashboard | Both show the page of the failure |
| 10 | Reports of run B | No command of one test in the report of another |
| 11 | Duration of the suite in A and C | No difference beyond the usual spread between two runs |
| 12 | Search for the access key, tokens and customer data in `target` | Not found |

### What to send back

The versions of the SDK, Selenium and the browser, the result of each check, and for a failed check the `report.html` and the
part of the BrowserStack text log. Remove the access key, session links and customer data first.

### If a check fails

Set `testLens.commandCapture=facade` (or `off`). The observer is then not installed. With
`facade` Test Lens records only the calls through `observeDriver()`, as 0.7.2 did.
