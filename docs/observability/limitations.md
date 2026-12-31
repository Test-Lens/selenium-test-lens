# Observability limitations (0.7.2)

Test Lens reports what it observed and says where its observation ends. This page lists the limits of 0.7.2 so that a
report is not read as saying more than it does.

## What is observed

| Code under test uses | Recorded |
| --- | --- |
| `lens.locator(...)`, `lens.expect(...)`, `lens.step(...)`, Lens actions and waits | The public method, the redacted selector, the expected condition, the applied timeout, the elapsed time, the last observed state, the match count and the state history. |
| Native Selenium on any reference to the attached driver, `PageFactory`, `WebDriverWait`, `Actions` | Since 0.8.0, every WebDriver command with its target, duration and outcome in the [command history](command-history.md), in the step that was open on the same thread. No actionability check, no element state and no wait condition: Lens does not add commands to native calls. |
| Native Selenium through `lens.observeDriver()` or `lens.observe(element, label)` | Additionally a semantic event with a label, HUD entry and highlight. |
| A driver whose command executor cannot be observed (see [What is not recorded](command-history.md#what-is-not-recorded)) | Only calls through `lens.observeDriver()`. The report says that the history is incomplete and why. When another call throws inside a step, the report shows the exception and states that the command ran outside the Lens observability boundary. |

Lens does not invent an element state, a match count or a selector for a command it did not execute.

## Command history

- Commands before `startSession`, including `newSession`, and after the end of the session are not recorded.
- The test's own BiDi or CDP connection is not a WebDriver command and is not recorded.
- A command is assigned to a step only when the step is open on the same thread. Commands of other threads stay
  outside steps.
- Typed text, script source and arguments, cookies and returned values are never recorded, so the history cannot show
  *what* a script did or returned.
- The history is bounded. The report and `CommandHistory.loss()` state what was dropped.

## Locator waits

- The **last observed state** is the state at the last poll, not at the deadline. A change between the last poll and
  the timeout is not seen.
- The **state history** records changes between polls. A state that appeared and disappeared between two polls is not
  in it. The history is bounded; the terminal event says when entries were dropped.
- A **match count** is exact for count waits. For other waits it is "at least 1" when the first match was enough to
  decide.
- A `STALE` reading means the element was replaced while it was being read. Depending on timing the same page change
  can be recorded as `STALE` followed by `DETACHED` or as `DETACHED` only.
- Per-call timeouts are not retries. Lens does not extend a timeout to collect more diagnostics.
- The **elapsed time** of a wait is measured with the monotonic clock, while Selenium ends the wait by the wall
  clock. A wait that timed out can therefore report an elapsed time a few milliseconds below its timeout (up to one
  timer tick, 15.6 ms on Windows).

## Steps and exceptions

- A failed step records its exception bounded by `UiStepOptions.messagePreviewLimit` and `includeStackTrace`; see
  [What a failed step records](../advanced/steps-business-assertions.md#what-a-failed-step-records-071). A short
  limit shortens the diagnostics in the report as well.
- The failure of the **session** (the exception passed to `finishFailed`) is recorded with its cause chain, at most
  12 causes with 2000 characters each. It is redacted, but it is not governed by the options of a step.
- `UiStepResult.failure().message()` is shortened but not redacted. It is returned to the caller and is not written
  to an artifact by Lens.
- Suppressed exceptions are attached to the log entry of a failed step. The trace and the HTML report show the cause
  chain, not the suppressed exceptions.

## Network capture

- The capture is **passive** and needs a session created with WebDriver BiDi. Lens cannot add BiDi to a running
  session and never falls back to CDP or performance logs.
- `PERFORMANCE_LOGS` is not implemented and reports `UNSUPPORTED`.
- A capture can be **unavailable** or **lost**. The report says so in its own panel. Requests made while no capture
  was running are not in the report; an empty network section then proves nothing. See
  [Capture availability policy](../advanced/network.md#capture-availability-policy-071).
- Lens does **not reconnect** a lost capture. A `REQUIRED` capture that is lost after a successful start does not
  fail a passing test by itself; end the test with `assertNoFailedRequests()` when it must.
- The time shown for a lost capture is the time of its **detection**: a failed event callback, or the health check
  before a wait, an assertion or a stop. The loss can be older, and requests after the last recorded network event
  may be missing. A driver that is quit before the capture is stopped is reported as a loss detected at stop.
- Lens records what the browser reports over BiDi and does not correct it. Stock Chrome 158 can associate response
  data with the wrong hop of a redirect chain; see the
  [browser boundary](../selenium-compatibility.md#inherited-052-bidi-qualification). In the 0.7.1 qualification on
  Windows, Chrome 158.0.8127.108 reported the final hop with the status of the previous hop (`302` instead of `200`)
  once in a full suite run and once in 6200 redirect chains of a stress run, although the page had received `200`. In
  the stress run an independent Selenium listener received the same event. A wait for the final `200` then times out.
  Both occurrences happened while the CPU was busy with other work and none in 3200 chains on an idle machine; that
  is too few to name a trigger. The release-gating browser remains Chrome 157.
- A Selenium listener that test code registers itself is outside Lens. With Selenium 4.39.0 and Chrome 158 a
  `Network.onResponseStarted` listener of Selenium cannot decode events whose `bodySize` is `null`, and a listener that
  fails to decode can keep that event from other listeners on the same connection, including the capture. The
  capture's own listeners normalize these fields and are not affected.
- Selenium waits up to **30 seconds** for the answer to one BiDi command, and Selenium's public API offers no way to
  change that. `start(...)`, `stop()` and the health check of waits and assertions can block that long on an endpoint
  that accepts the connection but never answers. `maxStartAttempts` multiplies the worst case of `start(...)`.
- After a failed start on a connection that the driver owns, a subscription that already reached the browser can
  remain active in the browser until the session ends. Lens removes its listeners, so those events are discarded.
- Request and response **bodies** are not captured. Headers are captured only when enabled and are masked by name.
- A request is assigned to the innermost step that was open **on the thread that the capture attributes it to** when
  it started. A request that started before any step, or whose start was not observed, is listed under
  *Background / Unassigned*. The assignment is a time and context correlation, not proof of causation.
- The cause of the BrowserStack `session.subscribe` timeout that led to the availability policy lies on the provider
  side of the connection and was not reproduced in the release qualification. 0.7.1 classifies it, reports it,
  releases its resources and lets the consumer choose between `REQUIRED` and `OPTIONAL`; it does not prevent it.

## Screenshots and visual redaction

- A screenshot whose required visual redaction failed is not written, packaged or linked. The report shows the
  artifact with the status `REDACTION_FAILED`. There is no unredacted fallback.
- Automatic masking of password inputs does not cover values that an application renders elsewhere, for example a
  one-time code shown as text. Projects with page-specific sensitive regions must configure their own mask rules in
  `VisualRedactionOptions` or supply them [at capture time](../security/visual-redaction.md#masks-supplied-at-capture-time-072).
- An image is confirmed to belong to the document that was open when the capture began. A page change **between the
  failure of the test and the start of the capture** is not detected, and neither is a Lens that is attached to another
  driver than the one the test uses.
- When the test code switches the window or the frame while a full-page capture runs, the capture cannot return to the
  original page. Temporary changes of Test Lens, such as masks or hidden fixed elements, can remain there.
- A capture that is disabled by configuration is reported as `SKIPPED_BY_CONFIGURATION` and is not worked around.
- Masks are resolved in the current Selenium browsing context. Child iframes are not traversed automatically, closed
  shadow roots cannot be targeted, and a `canvas` or `video` element can only be masked as a whole. See
  [Supported contexts and limits](../security/visual-redaction.md#supported-contexts-and-limits).

## Reports

- A report exported to a **string** contains no local file links. Export to a file or use `embedArtifacts(true)`.
- A report written to a file copies the artifacts it shows into `assets/`. Artifacts that are not shown, for example
  those of events dropped by retention, are not copied.
- With bounded retention the trace can drop or compact events. The report states the retention counters; a dropped
  event is not reconstructed.
- Suite reports group executions into attempts only when the integration supplied a test id and distinct attempt
  numbers. Otherwise each execution is shown on its own, and the suite status is the worst execution.
- The HTML report is static. It does not replay the test and does not contain a DOM snapshot per step.

## Managed Auth State

- The login and validator callbacks are opaque. Lens sees stages and whatever the callbacks do through Lens or
  through the observed driver; see
  [Page Objects on `lens.observeDriver()`](../advanced/auth-state.md#page-objects-on-lensobservedriver-071).
- Lifecycle events never contain the key, the state path, cookies or storage values. A report therefore cannot show
  *which* cookie was rejected.

## Performance

Observability adds work to every observed operation. The release qualification measured local Chrome and a
Selenium Grid and found no difference between 0.7.0 and 0.7.1 that exceeded the run-to-run variation, with an equal or
lower number of WebDriver commands per operation. That is a measurement on one machine, not a guarantee for another
environment.
