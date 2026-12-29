# What's new in 0.7.1: Reports that follow the test, diagnostics that say what they saw

**Test Lens 0.7.1 makes a failed locator, a failed login and a missing network capture explain themselves.** It
follows 0.7.0 directly. Java 17 and Selenium 4.39.0 remain the baseline, the public API changed by additions only, and
the default behavior of waits, retries and network capture is the behavior of 0.7.0.

All screenshots on this page were taken from reports that Test Lens 0.7.1 generated for real Chrome sessions.

![Failed session report with the Why it failed panel and the test flow opened on the failed operation](assets/media/reports-0.7.1/failed-light.png)

Upgrading from 0.7.0? Read [Migrating from 0.7.0 to 0.7.1](migrating-0.7.0-to-0.7.1.md).

## A failed wait says what it observed

A locator wait that fails still throws `UiLocatorException` with the Selenium `TimeoutException` as its cause. The
exception, the trace and the report now also carry the public method that was called, the selector after redaction,
the expected condition, the timeout that was applied, the elapsed time and the last state Lens observed:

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

The trace records one event per change of the observed state instead of one per poll, and the terminal event carries
a bounded history of those changes. See [What a failed wait reports](elements/waiting.md#what-a-failed-wait-reports-071).

## Per-call timeouts

Every locator wait has an overload that takes the timeout for that call only:

```java
lens.locator(By.cssSelector("tr.result"), "Result rows").waitUntilCountAtLeast(1, Duration.ofSeconds(1));
lens.locator(By.id("export-ready"), "Export ready banner").waitUntilVisible(Duration.ofSeconds(45));
```

The locator, its options and every other wait keep the configured timeout. The same form exists for
`lens.waitForNewWindow(existingHandles, timeout)` and `lens.alert().waitUntilPresent(timeout)`. More examples are in
[Per-call timeout](elements/waiting.md#per-call-timeout-071).

## Step-centric reports

The main section of a session report is the test flow: stages, steps and operations in execution order, each with its
status, duration, screenshots and the network requests it issued.

- **Why it failed** explains the operation first: what the test tried, on which element, what it expected, what was
  observed. A failed request of the same step is listed as a *potential* cause and never as a confirmed one.
- **Requests belong to steps.** A request is stored once, under the innermost step that was open when it started.
  Requests without a step are listed under *Background / Unassigned*, and **Session telemetry** shows the complete
  chronology.
- **Suite reports** group executions as Test → Attempt when the integration supplies a test id and attempt numbers.

![A passed report with several hundred requests assigned to the steps that issued them](assets/media/reports-0.7.1/many-requests-light.png)

See [HTML, JSON & ZIP reports](observability/reports.md).

## Managed Auth State shows where it failed

`ManagedAuthStateException.stage()` names the part of the lifecycle that failed: `RESTORE`, `SESSION_VALIDATION`,
`RECOVERY`, `LOGIN`, `RELOGIN`, `LOGIN_VALIDATION`, `CAPTURE` and others. Each stage is a row of the test flow, and a
failed stage carries the cause chain. The report shows the Selenium exception, the selector and the wait condition
under the wrapper instead of only `Managed auth state login failed`.

![The test flow of a failed Managed Auth State login with the stage, the step and the failed wait](assets/media/reports-0.7.1/auth-lens-light.png)

Page Objects built on `lens.observeDriver()` have their native Selenium commands recorded inside the stages. See
[Page Objects on `lens.observeDriver()`](advanced/auth-state.md#page-objects-on-lensobservedriver-071).

## Network capture: required or optional

A BiDi capture can be unavailable for reasons a test does not control, for example a remote provider that accepts the
BiDi connection and then does not answer `session.subscribe`. 0.7.1 lets the consumer decide what that means:

```java
NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
        .captureMode(NetworkCaptureMode.BIDI)
        .availability(NetworkCaptureAvailability.REQUIRED)   // OPTIONAL is the default, as in 0.7.0
        .maxStartAttempts(2)                                 // optional bounded recovery; the default is 1
        .build());
```

- `OPTIONAL` (default): `start(...)` returns, the missing capture is reported and the test continues.
- `REQUIRED`: `start(...)` throws `NetworkDiagnosticsException` with the capture state.
- `network.captureState()` reports the requested mode, the active mode, the status, the failure category, the stage,
  the failed listener, the number of start attempts and the redacted cause.
- A command that got no answer is `TRANSPORT_ERROR`. `PROTOCOL_ERROR` now means that the browser answered with an
  error.
- No fallback to CDP or to another capture source, under either policy. No network wait or assertion passes without
  captured data.
- A capture that fails while the test runs is released at `stop()` and at the end of the session. Previously its
  listeners and its own BiDi connection stayed open.
- The report states the outcome in a panel named **Network capture unavailable** or **Network capture was lost**.

The policy is independent of `ObservabilityMode`. See
[Capture availability policy](advanced/network.md#capture-availability-policy-071).

## Failed steps respect their limits

The exception attached to a failed step is now bounded by `UiStepOptions` on every route it takes: the log entry, the
trace event and the log exports.

- `messagePreviewLimit` applies to the message of the exception, of every cause including the root cause, of every
  suppressed exception, and to its structured details.
- `includeStackTrace(false)`, the default, attaches no stack frame.
- Each text is redacted as a whole and shortened afterwards. Previously the `failure` text of a step event was
  shortened first, so a cut through a secret could leave its first characters unredacted.
- The exception thrown to the test is not changed.

See [What a failed step records](advanced/steps-business-assertions.md#what-a-failed-step-records-071).

## Artifact integrity and portable reports

- Every artifact has an id, a status (`CAPTURED`, `CAPTURE_FAILED`, `REDACTION_FAILED`, `WRITE_FAILED`, `MISSING`,
  `SKIPPED_BY_CONFIGURATION`), a size and a SHA-256 when it was produced.
- A report written to a file copies the artifacts it shows into `assets/`, links them with relative paths and writes
  `<report>.manifest.json`. It opens after being moved or unzipped anywhere.
- A report never links a file that does not exist and never contains a machine-specific path.
- A screenshot whose required visual redaction failed is not written, packaged or linked.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- The Lens JAR built against Selenium 4.39.0 passed the same-JAR matrix through **Selenium 4.55.0**. See
  [Selenium compatibility](selenium-compatibility.md).
- The public API changed by additions only, all marked `@since 0.7.1`.
- Differences a consumer may notice are listed in the [migration guide](migrating-0.7.0-to-0.7.1.md).

## Known limits

What 0.7.1 cannot observe, and what a report does not prove, is listed in
[Observability limitations](observability/limitations.md).

See the [changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md) for the complete list.
