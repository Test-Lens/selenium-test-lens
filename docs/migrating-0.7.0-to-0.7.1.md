# Migrating from 0.7.0 to 0.7.1

0.7.1 is a drop-in upgrade for code that calls the public API: no signature was removed or changed, default timeouts,
the retry policy and the order of WebDriver commands are the same, and network capture starts as it did in 0.7.0.
Java 17 and Selenium 4.39.0 remain the baseline.

Read this page if you parse traces, messages, report HTML or output directories, if you use TestNG data providers, or
if you run network capture against a remote provider.

## 1. Update the version

Change the Test Lens version to `0.7.1` in every Test Lens artifact you use, and keep all of them on the same version:

```text
mvn dependency:tree -Dincludes=io.github.test-lens
```

Do not change the Selenium version for this upgrade. Selenium 4.39.0 through 4.55.0 were verified with the same Lens
JAR; see [Selenium compatibility](selenium-compatibility.md).

## 2. Check what your tooling reads

| If you read | In 0.7.0 | In 0.7.1 | What to do |
| --- | --- | --- | --- |
| The action of locator wait events | `action=locator.wait`, one event per poll | `action=locator.<method>`, for example `locator.waitUntilVisible`; one event per change of state | Match on the prefix `locator.wait`, or read the metadata `apiMethod`. |
| The message of `UiLocatorException` from a wait | One line | Lists the method, the expected condition, the timeout, the elapsed time and the last observed state | Assert on the type and on `diagnostics()`, not on the text. The type and the cause are unchanged. |
| The messages of a new-window wait and an alert wait | No timeout | End with `(timeout=N ms)` | Do not compare the whole message. |
| Report HTML | Step waterfall: `tr.tl-row`, `.tl-op-name`; network responses repeated in the timeline | Test flow as nested disclosures; a request is an entry `li.tl-net` under its step and a row of `table.tl-telemetry-table` | Read `trace.json` instead of scraping HTML. If you must scrape, update the selectors. Session anchors `#session-<id>` and `<details id="technical-details">` are unchanged. |
| The directory of a report file | The HTML file | The HTML file, `assets/` with the artifacts it shows, and `<report>.manifest.json` | Publish the whole directory, or set `packageArtifacts(false)` to write the HTML file alone. |
| Directory of a session with a name longer than 48 characters | The full sanitized name | The first characters and a short digest, for example `loginaftersmspasswordresettest.customersi-1a2b3c4d` | Use `TestLensFinalizationResult.outputDirectory()` instead of rebuilding the path from the test name. |
| Screenshot file with a prefix and label longer than 60 characters | The full sanitized label; a very long one could not be written | The first characters and a short digest | Use the path of the capture result. |
| `failure-bundle.zip` | `report.html` pointed to `failure-bundle/...` paths | A report written for the archive layout with `assets/` and `report.manifest.json` | Nothing. Entries of earlier versions keep their names. |
| The summary count of screenshots | Every screenshot record | Only screenshots that were produced | Read `TraceArtifact.status()` to see the others. |
| `BiDiFailureCategory` of a failed listener registration, in log metadata `failureCategory` | Always `PROTOCOL_ERROR` | `TRANSPORT_ERROR` when a command got no answer or the connection broke; `PROTOCOL_ERROR` when the browser answered with an error | Treat both as "capture did not start", or branch on the new value. |
| The `failure` metadata and the exception of a `STEP_FAILED` log entry | Message shortened, then redacted; exception with full messages and stack trace | Redacted, then shortened; exception bounded by `UiStepOptions` | Raise `messagePreviewLimit` or set `includeStackTrace(true)` on the step if you need more. See [What a failed step records](advanced/steps-business-assertions.md#what-a-failed-step-records-071). |

## 3. TestNG: attempts

A session is a further attempt of a test only when TestNG reported the previous execution as retried through a
`RetryAnalyzer`. DataProvider rows and `invocationCount` repetitions are tests of their own, labeled
`Class#method [data set N]` and `Class#method [invocation N]`. If you grouped suite reports by the attempt label, a
data-driven test now shows one test per row instead of one test with many attempts. See
[Attempts in reports](integrations/testng.md#attempts-in-reports-071).

## 4. Network capture on a remote provider

Nothing changes unless you opt in. `start(...)` with `BIDI` or `AUTO` still returns when the capture cannot start, and
network waits and assertions still fail without captured data.

Decide once per suite what a missing capture means:

```java
// A: the capture is evidence. The business flow must run without it.
NetworkDiagnosticsOptions evidence = NetworkDiagnosticsOptions.builder()
        .captureMode(NetworkCaptureMode.BIDI)
        .build();                                             // OPTIONAL is the default

// B: the test asserts on network traffic. Without the capture it must fail at once, with the reason.
NetworkDiagnosticsOptions asserted = NetworkDiagnosticsOptions.builder()
        .captureMode(NetworkCaptureMode.BIDI)
        .availability(NetworkCaptureAvailability.REQUIRED)
        .maxStartAttempts(2)
        .build();
```

If your framework built its own message such as `requested=BIDI, active=NONE, status=FAILED` from `captureMode()`,
`activeCaptureMode()` and `summary().status()`, you can replace it with `network.captureState().describe()`, which
adds the failure category, the stage and the number of attempts.

If your framework threw its own exception after `start(...)` when `isStarted()` was `false`, you can keep it. To let
Lens do it, use `REQUIRED` and catch `NetworkDiagnosticsException`; `captureState()` on the exception has the details.

Two things to know before enabling `maxStartAttempts`:

- Selenium waits up to 30 seconds for the answer to one BiDi command. Each attempt against an endpoint that never
  answers can take that long.
- Only failures another attempt can change are retried. A session created without BiDi is not.

See [Capture availability policy](advanced/network.md#capture-availability-policy-071).

## 5. Optional: use what is new

- Replace a locator with a second, shorter-timeout copy by a per-call timeout:
  `locator.waitUntilVisible(Duration.ofSeconds(1))`. See [Per-call timeout](elements/waiting.md#per-call-timeout-071).
- Read `ManagedAuthStateException.stage()` instead of parsing the message. See
  [Diagnosing a failed lifecycle](advanced/auth-state.md#diagnosing-a-failed-lifecycle-071).
- Build login Page Objects on `lens.observeDriver()` so the report shows the commands of a failed login. See
  [Page Objects on `lens.observeDriver()`](advanced/auth-state.md#page-objects-on-lensobservedriver-071).
- Let your own exceptions contribute structured details by implementing `TraceFailureDetails`.

## What did not change

- Public signatures, default timeouts, poll intervals of waits that use the configured timeout, retry policy and the
  order of WebDriver commands. While the HUD is shown, managed auth state also writes its lifecycle stages to the HUD
  log, which adds HUD script calls; with the HUD off there are none.
- The default network capture mode (`MANUAL`), the non-throwing start of `BIDI` and `AUTO`, and the absence of any
  CDP fallback.
- `ObservabilityMode` and its presets. The network availability policy is independent of it.
- The redaction policy and the visual redaction rules. Existing masks keep working; 0.7.1 adds no way to switch a
  required redaction off.
- `trace.json`: every field of 0.7.0 is still there. New data is added as optional fields and attributes.

## Rolling back

0.7.1 writes no persistent state that 0.7.0 cannot read. Managed Auth State files have the same format. To roll back,
set the version to `0.7.0` and remove the calls to API marked `@since 0.7.1`.
