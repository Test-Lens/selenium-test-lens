# Migrating from 0.7.2 to 0.8.0

0.8.0 is a drop-in upgrade for code that calls the public API: no signature was removed or changed. Java 17 and Selenium
4.39.0 remain the baseline.

## 1. Update the version

Change the Test Lens version to `0.8.0` in every Test Lens artifact you use, and keep all of them on the same version.
Do not change the Selenium version for this upgrade.

## 2. Check casts of the command executor

While a session is open, `RemoteWebDriver.getCommandExecutor()` returns an executor of Test Lens that forwards every
command. The original executor is back after the session.

| Code during a session | Result |
| --- | --- |
| `(HttpCommandExecutor) driver.getCommandExecutor()`, `getAddressOfRemoteServer()`, `client` | Works as before |
| `driver.getCommandExecutor().execute(command)` | Works as before, and the command is recorded |
| A cast to `DriverCommandExecutor`, `TracedCommandExecutor` or a class of a browser or of your project | `ClassCastException` |

A driver that Selenium creates from a URL already has a `TracedCommandExecutor`, so the last cast depends on how the driver
was created in 0.7.2 as well. Read the executor before `startSession`, or set
`CommandCaptureMode.FACADE` if code needs that cast during a session.

## 3. Check what your tooling reads

| If you read | In 0.7.2 | In 0.8.0 |
| --- | --- | --- |
| The size of reports of passed tests with `FAST` | A summary | The full history. See the next section |
| `trace.json` | No commands | The additional object `commandHistory`. Other fields are unchanged |
| Selectors in reports, logs and exceptions stored in the trace | E-mail addresses and long numbers were kept | They are replaced by `[REDACTED]` |
| `Command: [...]`, session ids and access keys in Selenium messages | Stored with script arguments and parameters | Only the command name and a redacted selector are stored |
| E-mail addresses in the path or query of a URL | Kept, except in sensitive parameters | Replaced by `[REDACTED]` |
| The message about a native Selenium failure inside a step | "outside the Lens observability boundary" | The failed command |

## 4. Decide how much a passed test keeps

A session with 4000 commands has a report of about 1.1 MB and a `trace.json` of about 0.8 MB. For the small reports of
0.7.2 keep only summaries of passed tests:

```java
TestLensOptions.builder()
        .observabilityMode(ObservabilityMode.FAST)
        .traceRetention(PassedTraceRetention.SUMMARY_ONLY)
        .commandHistory(CommandHistoryOptions.builder()
                .passedSessionRetention(PassedTraceRetention.SUMMARY_ONLY)
                .build())
        .build();
```

A failed test always keeps everything.

## 5. Tests that select by names

E-mail addresses and long numbers in selectors are removed without configuration. No pattern recognizes a name such as
`//td[text()='Jan Kowalski']`. If your tests select customers by name, add
`RedactionPolicy.builder().maskSelectorLiterals(true)`.

## 6. Network bodies are opt-in

Nothing changes for existing network diagnostics. Request and response bodies are captured only after
`NetworkDiagnosticsOptions.Builder.bodyCapture(...)` enables them, and `MANUAL` stays the default capture mode.
Projects that built their own response capture with CDP, a proxy or a patched `fetch` can replace it with
`NetworkDiagnostics.observeResponse(...)`; see [Network bodies and response assertions](advanced/network-bodies.md).
Before you enable body capture in a shared pipeline, read
[what the browser holds](advanced/network-bodies.md#what-the-browser-holds) and review the
[payload redaction rules](security/redaction.md#request-and-response-bodies) for your application's field names.
