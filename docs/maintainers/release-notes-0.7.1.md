# Selenium Test Lens 0.7.1 — Diagnostics that say what they saw

The [production release record](production-release-0.7.1.md) contains the certification evidence and the publication
receipts.

## Overview

0.7.1 makes a failed locator, a failed login and a missing network capture explain themselves. It follows 0.7.0
directly. The public API changed by additions only, and the defaults of waits, retries and network capture are those
of 0.7.0.

![Failed session report in 0.7.1](https://test-lens.github.io/selenium-test-lens/0.7.1/assets/media/reports-0.7.1/failed-light.png)

## Locator and action observability

- A failed locator wait reports the public method that was called, the redacted selector, the expected condition, the
  applied timeout, the elapsed time, the last observed element state and the number of matches. `UiLocatorException`
  exposes the same values through `diagnostics()` and `lastObservedState()`.
- The trace records one event per change of the observed state instead of one per poll, with a bounded history.
- Every locator wait has a per-call timeout overload, for example `waitUntilVisible(Duration)`. New-window and alert
  waits have one too.
- `TraceFailure.causes()` and `rootCause()` expose the exceptions below a recorded failure. Exceptions can contribute
  structured details through `TraceFailureDetails`.
- `ManagedAuthStateException.stage()` names the lifecycle stage that failed, and each stage is a row of the report.

## Step-centric reports and artifact integrity

- The main section of a session report is the test flow: stages, steps and operations in execution order, with the
  requests each step issued.
- *Why it failed* explains the operation before any network observation. A failed request is labeled as a potential
  cause only.
- Suite reports group executions as Test → Attempt.
- Every artifact has an id, a status, a size and a SHA-256. A report written to a file is a portable package with
  `assets/` and a manifest, and never links a missing file or a machine-specific path.
- A screenshot whose required visual redaction failed is never written, packaged or linked.

## Network capture availability

- New policy `NetworkCaptureAvailability`: `OPTIONAL` (default, the behavior of 0.7.0) reports a missing capture and
  lets the test continue; `REQUIRED` makes `start(...)` throw `NetworkDiagnosticsException`.
- `NetworkDiagnostics.captureState()` reports the requested mode, the active mode, the status, the failure category,
  the stage, the failed listener, the start attempts and the redacted cause.
- A `session.subscribe` that gets no answer during listener registration is reported as `TRANSPORT_ERROR` with the
  listener that failed. It used to be reported as `PROTOCOL_ERROR` without the listener.
- Optional bounded recovery: `maxStartAttempts(1..3)`, default 1, for transient failures only.
- A capture that fails while the test runs is released at `stop()` and at the end of the session. Previously its
  listeners and its own BiDi connection stayed open until the driver quit.
- The report shows **Network capture unavailable** or **Network capture was lost**; `network-summary.json` of a
  Failure Bundle carries the reason.
- There is no fallback to CDP. No network wait or assertion passes without captured data. The policy is independent of
  `ObservabilityMode`.

## Failed steps respect their limits

- The exception attached to a failed step is bounded by `UiStepOptions.messagePreviewLimit` and `includeStackTrace`,
  including every cause, the root cause, suppressed exceptions and structured details.
- Texts are redacted as a whole before they are shortened. In 0.7.0 the `failure` text of a step event was shortened
  first, so a cut through a secret could leave its first characters unredacted in the log and the trace.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- The Lens JAR built against Selenium 4.39.0 passed the same-JAR matrix on 4.39.0, 4.40.0, 4.41.0, 4.45.0, 4.46.0,
  4.47.0, 4.51.0, 4.52.0, 4.53.0 and 4.55.0.
- The public API changed by additions only, all marked `@since 0.7.1`.
- The JSON report keeps every existing field.

Differences a consumer may notice:

- Locator wait events are named after the public method (`locator.waitUntilVisible`), and the message of a wait
  failure is longer.
- The HTML structure of reports changed. Tools that scrape report HTML should read `trace.json` or update their
  selectors.
- A report file is written together with `assets/` and `<report>.manifest.json`.
- TestNG DataProvider rows and `invocationCount` repetitions are tests of their own, not attempts.
- `failureCategory` of a failed listener registration can be `TRANSPORT_ERROR`.
- The exception of a `STEP_FAILED` log entry is a bounded copy.

## Upgrade instructions

1. Update all Test Lens artifacts together to `0.7.1`. No code change is required.
2. Follow [Migrating from 0.7.0 to 0.7.1](https://test-lens.github.io/selenium-test-lens/0.7.1/migrating-0.7.0-to-0.7.1/)
   if you parse traces, messages or report HTML, use TestNG data providers, or run network capture on a remote
   provider.

## Known limitations

- Selenium waits up to 30 seconds for the answer to one BiDi command and offers no public way to change it. `start`,
  `stop` and the health check of network waits can block that long on an endpoint that never answers.
- Lens does not reconnect a capture that was lost while a test ran, and a lost `REQUIRED` capture does not fail a
  passing test by itself.
- The provider-side cause of the `session.subscribe` timeout that motivated the availability policy was not
  reproduced. 0.7.1 classifies and reports it and releases its resources; it does not prevent it.
- Raw Selenium calls on a driver reference that Lens did not hand out are not observed.
- `UiStepResult.failure().message()` is shortened but not redacted.

The complete list is in
[Observability limitations](https://test-lens.github.io/selenium-test-lens/0.7.1/observability/limitations/).

## Links

- [What's new in 0.7.1](https://test-lens.github.io/selenium-test-lens/0.7.1/whats-new-0.7.1/)
- [Migrating from 0.7.0 to 0.7.1](https://test-lens.github.io/selenium-test-lens/0.7.1/migrating-0.7.0-to-0.7.1/)
- [Network capture availability policy](https://test-lens.github.io/selenium-test-lens/0.7.1/advanced/network/#capture-availability-policy-071)
- [Changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md)
