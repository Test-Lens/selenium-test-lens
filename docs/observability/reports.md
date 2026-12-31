# Reports

Test Lens produces two complementary session reports: `report.html` is a human-readable investigation view, while `trace.json` is the machine-readable event model for CI tooling or custom processing. Use the HTML report to understand a failed journey and the JSON report when another system needs structured results.

## Get the reports from a normal session

Reports are attempted automatically when an active `TestLens` session is finalized; no exporter setup is required for the standard path:

```java
TestLens lens = TestLens.attach(driver);
lens.startSession("Checkout");

lens.getByRole("button", "Pay").click();
TestLensFinalizationResult result = lens.finishPassed();

Path htmlReport = result.htmlReport();
Path jsonReport = result.jsonReport();
```

Open the returned HTML path in a browser to inspect the status, the failure explanation, the steps, the evidence and the dedicated `Flakiness` section (see [Reading the HTML report](#reading-the-html-report)). Feed the JSON path to reporting or archival tooling when structured data is required. On failure, call `finishFailed(Throwable)` with the original exception; for an aborted or skipped test, call `finishSkipped(reason)`.

All three facade finalizers—`finishPassed()`, `finishFailed(Throwable)`, and `finishSkipped(String)`—attempt per-session `trace.json` and `report.html`. One caller owns the complete pipeline; concurrent callers wait and receive the same fully built result, while later calls reuse it without rewriting either report or recreating evidence. The reports retain the first `PASSED`, `FAILED`, or `SKIPPED` outcome, and a skip reason is stored on the single `SESSION_FINISHED` event. Each export is best effort: its `Path` can be null and the error appears in `TestLensFinalizationResult.diagnosticFailures()` without changing the session status.

The session JSON always contains a top-level `flakiness` object with `flakyCandidate`, `totalRetries`, `timeLostMs`, `policy`, `policyTriggered`, `byAction`, `byLocator`, and `byException`. HTML renders the same data neutrally for zero retries, as information for `REPORT_ONLY`, as a warning for `WARN`, and as a failure for a triggered fail policy. The destination is derived from the session output configuration. See [Flakiness and retry outcomes](flakiness.md), [session lifecycle and finalization](../reference/test-lens.md#creation-and-lifecycle), and [`TestLensOptions`](../reference/configuration.md#testlensoptions).

For final `FAILED`, HTML also contains an `Evidence` card and, in Technical details, a `Failure bundle` section linking the predictable ZIP and listing every component status, size, path, or collection error. The ZIP is assembled after final trace/report exports, so it contains their final versions without recursively containing itself. See [Failure bundles](failure-bundles.md).

Completed reports stay local unless application or teardown code explicitly invokes `ReportUploader`. The uploader streams exactly one completed ZIP after finalization, without appending trace events or requiring a live WebDriver. See [Report upload](report-upload.md) for the HTTP, idempotency, retry, proxy, and receiver contract.

## Reading the HTML report

Since 0.7.1 the report follows the execution of the test. The steps the test declared are the main narrative, and
network, locator, screenshot and exception diagnostics are attached to the step or operation they belong to. The page
is one HTML file with inline CSS and script, an inline SVG logo and favicon, and no font, CDN or network request. It
reads the same over `file://` and HTTP, and it stays readable with JavaScript disabled.

![Failed session report with the Why it failed panel and the test flow opened on the failed operation](../assets/media/reports-0.7.1/failed-light.png)

From top to bottom a failed report shows:

- **Header.** The status, the test name and one line with the total duration, the browser and Selenium version, the
  test runner, the start time, the attempt number when the runner reported one, and the number of recovery retries.
- **Why it failed.** The failed operation, in the order a reader asks about it: the step, the action (the public
  method that was called, such as `waitUntilVisible`), the locator, what was expected, the timeout and the elapsed
  time, the outcome, the last observed state with the number of matched elements, and the exception with its cause
  chain. The failure screenshot is shown next to it with a **With HUD** / **Clean** switch; select it to enlarge it.
  When the [Page Health Guard](../features/page-health-guard.md) stopped the operation, the panel names the unhealthy
  page. For a [sensor session](#sensor-final-failure) it adds the step path and whether the final exception is
  confirmed to belong to the failed assertion.
- **Related network observations.** Failed requests come after the operation, never instead of it. A request that
  overlapped the failed operation and carried page or data traffic is labeled *Potentially related*. A request that
  only happened earlier in the failed step, or in a stage or step that encloses it, is labeled *Time correlation only*.
  Test Lens does not present either as the cause, and the headline never names a request.
- **Test flow.** The stages, steps and operations in execution order. See below.
- **Flakiness** and **Evidence.** Recovery retries with their cost, and the [failure bundle](failure-bundles.md)
  components with their status. **Download evidence (.zip)** links the archive when it was written.
- **Time** and **WebDriver commands** (since 0.8.0). The duration of the fixtures and the test body, and every
  command the driver sent in chronological order. See [WebDriver command history](command-history.md).
- **Session telemetry.** Collapsed. Every recorded network request of the session in chronological order.
- **Technical details.** Collapsed. Session metadata, trace completeness, the event timeline with attributes, the
  artifact table and the raw JSON.

**Copy failure summary** copies a plain-text version of the explanation.

### Test flow

The flow is a tree: **Stage → Step → Operation**. A stage is a part of a Test Lens lifecycle, such as
**Managed Auth State :: Login**. A step is one `lens.step(...)` call with the name the test gave it; nested steps are
nested in the tree. Test Lens does not invent steps: operations that ran outside every step are grouped as
**Before the first step**, **Between steps** or **After the last step**.

Each step shows its status, its measured duration, the number of operations and counters for what was recorded while
it ran, for example `3 operations · 12 requests, 1 failed · 1 screenshot`. Below a step or an operation, diagnostics
are grouped in sections. A section is rendered only when it has data:

| Section | Content |
| --- | --- |
| **Locator diagnostics** | Locator, search context, expected condition, timeout, elapsed time, outcome, matched elements, the last observed state and the state history of a wait. |
| **WebDriver commands** | Since 0.8.0. Every command the step or operation sent, including polls and element reads. |
| **Network / BiDi** | The requests that started while the step was open, as `Network (12 requests, 1 failed)`. Since 0.8.0 each request has expandable details: request and response headers, query parameters, request and response body, network timing and the capture status of each body. Bodies appear only with [body capture](../advanced/network-bodies.md) enabled, always redacted, and each body is written once. |
| **Screenshots** | Screenshots linked to the step or operation, with their purpose. An unavailable screenshot is listed with its status and reason. |
| **Exception details** | The exception, its cause chain and the stack trace when one was recorded. |
| **Retry & recovery** | Recovery retries of the operation. |
| **Recorded attributes** | The raw attributes of the operation's events. |

When a failed report opens, the failed stage, step and operation are expanded, the cause is visible without a click and
the failure screenshot is shown inside the failed operation. Network sections and passed steps start collapsed. In a
passed report the steps start expanded unless `collapsePassedEvents` is set.

The toolbar above the flow has **Expand all**, **Collapse all**, **Failures only**, **Retries only** (when something
was retried), **Diagnostics** and **Network events** switches, and a search field that matches step names, operations
and selectors. All disclosures are native `<details>` elements, so they work from the keyboard and without JavaScript.

![The test flow of a failed Managed Auth State login with the stage, the step and the failed wait](../assets/media/reports-0.7.1/auth-lens-light.png)

### How events are assigned to steps

A network request is stored once, under the innermost step that was open on the thread of the test when the request
started. The time of a request is the time the browser reported for it, not the time Test Lens processed the event.
Other places only reference the request:

- an operation lists the requests that overlapped it, at most 30, failed ones first;
- a step in which a request finished, but did not start, links to the step that owns it.

A request is listed under **Background / Unassigned events** when no step was open, or when steps of more than one
thread were open, because nothing in the trace says which of them issued it. Test Lens does not assign such a request
by proximity. Sessions do not share events: tests running in parallel each have their own report, and a suite report
keeps each attempt separate.

Every request in a step links to its row in **Session telemetry**, and every telemetry row links back to its step.
The telemetry view has its own filter for failed requests and a search over method, URL and status.

![A passed report with several hundred requests assigned to the steps that issued them](../assets/media/reports-0.7.1/many-requests-light.png)

### What the report does not claim

- A value that was not measured is absent. `Matched elements` appears only when the wait counted the elements, and
  an unknown state is shown as unknown, not as a negative result.
- Selenium commands issued directly on the `WebDriver` are recorded since 0.8.0 in the
  [command history](command-history.md). When the history does not cover the driver, a failure inside a step or a
  [Managed Auth State](../advanced/auth-state.md#diagnosing-a-failed-lifecycle-071) callback shows the exception and
  its causes and says that the command ran outside the Lens observability boundary.
- Test Lens records network requests only. Browser console entries are collected as a
  [failure bundle](failure-bundles.md) component, and window or navigation ids are shown with a request when the
  browser reported them.
- When BiDi is unavailable, the report keeps the complete operation diagnostics and has no network sections.

### Passed, retried and suite reports

Passed and skipped reports show the result line, the test flow and, when screenshots were captured, a screenshot
gallery above the flow.

![Passed session report with a screenshot gallery and screenshots in the steps that took them](../assets/media/reports-0.7.1/passed-screenshots-light.png)

The suite report (`exportSuite`) shows the overall status with failed, flaky, passed and skipped counts, the failed
tests with their explanation, flaky tests with the retried actions, the five slowest tests and a sortable table of
all tests. A test is *flaky* when it passed after at least one recovery retry. Below it, **Test executions** groups
the sessions as **Test → Attempt** and shows the test flow of each attempt, so a test that was run again by the
runner appears once with every attempt. The status of such a test is the status of its last attempt, and the number
of failed attempts stays visible next to it. Sessions that only share a name, because no runner integration labeled
them, are listed together as *executions*: nothing says one retried the other, so a single failed execution marks
the group as failed. The per-session details remain under **Technical details**.

![Suite report with the failed tests, their explanations and the test executions grouped by test and attempt](../assets/media/reports-0.7.1/suite-light.png)

All three themes use the same layout. `LIGHT` and `DARK` are fixed, and `AUTO` (the default) follows
`prefers-color-scheme`. The layout fits a 375 px phone screen without horizontal scrolling. Printing opens all
collapsed sections.

![The same failed report in the dark theme](../assets/media/reports-0.7.1/failed-dark.png)

![The failed report at a phone width](../assets/media/reports-0.7.1/failed-mobile.png){ width="320" }

### Report package and artifact integrity (0.7.1)

A report written to a file is a package:

```text
report.html
report.manifest.json
assets/
  screenshots/failed-step-<start of the artifact id>.png
failure-diagnostic.png
failure-bundle.zip
```

- **Relative links only.** A file that already lives in the report directory is linked where it is. A file that lives
  elsewhere, for example a screenshot written to a shared directory, is copied to `assets/` and linked there. The
  report never contains an absolute path, a drive letter or a `file:` URL, so it opens after it is copied, downloaded
  from CI, unzipped, or moved between Windows and Linux, and it needs no HTTP server.
- **Verified files.** A file is linked only after Test Lens confirmed that it exists and is not empty. Otherwise the
  report shows the artifact's [status](screenshots-evidence.md#artifact-status-and-identity-071) and reason:
  `CAPTURE_FAILED`, `REDACTION_FAILED`, `WRITE_FAILED`, `MISSING` or `SKIPPED_BY_CONFIGURATION`.
- **Manifest.** `<report name>.manifest.json` lists every artifact with its id, type, purpose, session, test and
  attempt, the operation it belongs to, its relative path, status, size and SHA-256.
- **Bounded paths.** Test names and screenshot labels can be long, and Windows browsers open paths of at most 259
  characters. The files Test Lens creates for a session add at most 150 characters to `outputRoot`: the readable
  directory name is limited to 48 characters and the label in a screenshot file name to 60. A longer name is cut and
  ends with a short digest, so two tests with the same beginning do not share a directory. The report shows the full
  test name. On Windows, keep the absolute path of `outputRoot` within 109 characters; no system setting is needed.
- **Redaction.** A screenshot whose required [visual redaction](../security/visual-redaction.md) failed is never
  written, so it cannot be packaged. Disabled captures stay disabled.

Three options control packaging:

| Option | Default | Effect |
| --- | --- | --- |
| `packageArtifacts` | `true` | Copy artifacts from outside the report directory into `assets/`. When `false`, such artifacts are listed without a link. |
| `embedArtifacts` | `false` | Embed images in the HTML as data URLs, for a single file that can be sent on its own. |
| `maxPackagedArtifactBytes` | 64 MiB | Total size that may be copied or embedded. Artifacts beyond it are listed without a link. |

```java
TraceHtmlExportOptions selfContained = TraceHtmlExportOptions.builder()
        .embedArtifacts(true)
        .build();
Path html = new TraceHtmlExporter().exportTo(session, Path.of("target/report.html"), selfContained);
```

A report exported to a string has no directory to resolve links against, so it lists local artifacts without links
unless `embedArtifacts` is set.

### Report options

Every `TraceHtmlExportOptions` setting still applies:

| Option | Effect |
| --- | --- |
| `title` | Browser title and the first crumb of the top bar. |
| `includeJsonPayload` | Raw JSON block in Technical details. |
| `includeArtifacts` | Failure screenshot, gallery, screenshots in the steps and the artifact table. |
| `includeArtifactPreview` | Inline images. When off, screenshots are listed as links. |
| `includeStackTraces` | Stack frame under the exception and the collapsible full stack trace, when the failure carries one. |
| `includeAttributes` | **Recorded attributes** of each operation and the attributes of timeline events. |
| `collapsePassedEvents` | Passed steps start collapsed in a passed report. In a failed report they always start collapsed. |
| `groupTimelineByCategory`, `includeDurationSummary` | Legacy timeline and summary in Technical details. |
| `includeEventTypeSummary`, `includeFailureSummary` | The corresponding sections in Technical details. |
| `compactTimeline` | Operations without the **Recorded attributes** disclosure. |
| `packageArtifacts`, `embedArtifacts`, `maxPackagedArtifactBytes` | See [Report package and artifact integrity](#report-package-and-artifact-integrity-071). |
| `maxCommandRows` | Since 0.8.0. WebDriver commands stored in the page, 20,000 by default. The page says how many were left out; the JSON has all of them. |
| `theme` | `LIGHT`, `DARK` or `AUTO`. |
| `maxMessageLength` | Length of messages and the exception text in Why it failed. |

Trace events do not store stack traces, so automatic session reports show the exception line without a stack frame.

### Sensor final failure

A session marked with `UiTestLensSession.markSensor(SensorMetadata)` gets a passive final-failure description after it
fails. `session.sensorFailure()` returns a `SensorFailure` with:

- `correlation()`: `CONFIRMED` only when the final exception carries a unique reference to a retained terminal
  assertion event, otherwise `UNKNOWN` with a `reason()` such as `NO_ASSERTION_REFERENCE`;
- `assertion()`: the assertion operation, its outcome (`FAILED` or `TIMED_OUT`), the author label and its origin,
  and the elapsed time;
- `configuredTimeout()`, `step()`, `stepPath()` and `stepPathComplete()`.

`session.sensorDiagnostics()` summarizes the retained evidence per kind: steps, locator and native operations,
assertions, assertion polling, recovery retries and technical observations. The counts are events, not operations or
test coverage. A missing event does not prove that code did not run, because raw Selenium, external JavaScript and
JUnit or TestNG assertions may be unobserved. `traceAvailability()` tells how complete the retained trace is:
`IN_PROGRESS` for an active session, `INCOMPLETE` when the recorder reported loss or truncation, `SUMMARY_ONLY` when
retention discarded passed-session detail, `NO_RECORDED_LOSS` when no loss was reported, and `UNKNOWN` when the
information is unavailable. Both snapshots never copy raw exceptions,
selectors, expected or actual values. The HTML report uses them in **Why it failed** and shows the full tables in
Technical details. Ordinary sessions return empty and render as before.

![Sensor session report with the confirmed failed assertion and its step path](../assets/media/reports-0.7.1/sensor-light.png)

The automatic failure-bundle section and hardened exactly-once facade finalization were added in 0.2.0. Session HTML/JSON reports were already available in 0.1.0.

An explicitly attached network JSON export is an object containing the requested and active capture modes, capture status, ignored/dropped counters, and request/response/fetch-error events with correlation attributes. Its public models and assertion diagnostics are immutable redacted snapshots; raw URLs and headers remain private to matching and correlation. A failed session's bundle contains a smaller `network-summary.json` snapshot taken before Lens stops its active capture; it does not start capture or include request/response bodies.

Polling assertions add their start/retry/pass/timeout/failure events to the normal trace and HTML timeline. Count and state results include actual attempt and elapsed values, while attribute diagnostics expose only the attribute name, presence, and value lengths. Class diagnostics bound the expected token, and CSS previews redact `url(...)` contents. These assertion events do not create recovery `RETRY` entries or affect the Flakiness section.

## Advanced exporters

Use the exporter classes only when you need an in-memory string, an explicit destination, a suite report, or a ZIP bundle.

### TraceHtmlExporter

`TraceHtmlExporter` has only a public no-argument constructor:

<!-- API SIGNATURES: io.github.testlens.core.trace.export.TraceHtmlExporter -->
```java
TraceHtmlExporter()
```

Export overloads cover a single session and suites, returning HTML strings or writing explicit/default paths. Pass `TraceHtmlExportOptions` to the corresponding option-bearing `export(...)`, `exportTo(...)`, `exportToDefault(...)`, `exportSuite(...)`, `exportSuiteTo(...)`, or `exportSuiteToDefault(...)` overload. Options control title, embedded JSON, artifacts, stack traces, attributes, grouping/summary sections, previews, compact mode, theme, and maximum message length.

The standalone HTML has no external runtime dependency and works from `file://` as well as an HTTP server. The layout is described in [Reading the HTML report](#reading-the-html-report). Inside Technical details, the sections use the available viewport; long values stay inside their cards, code blocks, or table regions instead of widening the document. Event attributes are controlled from the event row and rendered in a full-width row below it. The control exposes `aria-expanded`/`aria-controls`, works from the keyboard, and uses report-scoped identifiers in suites. With JavaScript blocked, the native attribute `<details>` content remains present and operable.

An overflowing timeline has its own bounded vertical region with sticky column headings and native scrolling. A progressively enhanced horizontal scrollbar follows the overflowing timeline currently visible in the viewport and synchronizes `scrollLeft` in both directions. It hides when no visible timeline overflows, responds to resize/zoom and opened details, and leaves the native scrollbar as a fallback. LIGHT, DARK, and AUTO use the same semantic surfaces; AUTO follows `prefers-color-scheme` changes without regenerating or reloading the report.

HTML generated by an older Test Lens version contains that version's embedded markup and CSS. Upgrade and regenerate the report to receive renderer fixes; updating the JAR does not mutate archived HTML files.

Suite status uses one shared aggregation rule for HTML, JSON, and portable bundles: failed/error state first, then warnings, then an unfinished `STARTED` session, followed by empty `INFO`, all-skipped `SKIPPED`, and finally `PASSED` for completed passed/skipped suites containing at least one pass. A `STARTED` suite is an incomplete diagnostic snapshot and is never presented as passed. HTML shows a `Started / incomplete` count and warning; JSON exposes the additive `summary.started` count. An unfinished session has no `endedAt` or completed `durationMs` in its suite entry.

Exporting is observational. It does not finish a session, add `SESSION_FINISHED`, set `finishedAt`, invent a failure, or wait for completion. The same session can be finalized later, after which a new export reflects its terminal outcome.

`TraceHtmlReportSection` names the renderer's logical `HEADER`, `SUMMARY`, `TIMELINE`, `STEPS`, `FAILURES`, `ARTIFACTS`, and `RAW_JSON` sections. It is useful when an integration needs to identify report sections; section presence in normal exports is controlled by `TraceHtmlExportOptions` rather than by passing this enum to the exporter constructor.

### TraceJsonExporter

Exports equivalent trace data as JSON with `TraceJsonExportOptions`. Default suite JSON is `target/ui-test-lens-report/report.json`.

### TraceReportBundleExporter

Creates a report directory/ZIP for one or many sessions. `TraceBundleExportOptions` controls stack traces, artifact metadata, missing artifacts, copying artifacts, bundle name, output directory, and HTML theme. Default suite targets include `target/ui-test-lens-report/index.html` and `ui-test-lens-report.zip`.

When screenshot artifact metadata is included, reports preserve the completed mode, dimensions, and tile count. The report exporter does not recapture pixels; full-page stitching occurs only in the Selenium evidence producer.

```java
List<UiTestLensSession> sessions = List.of(firstSession, secondSession);
Path html = new TraceHtmlExporter().exportSuiteToDefault(sessions);
Path json = new TraceJsonExporter().exportSuiteToDefault(sessions);
Path zip = new TraceReportBundleExporter().exportSuiteToDefault(sessions);
```

Each exporter provides string/default-path and explicit-path method families; option-bearing overloads accept the corresponding immutable options type. The [binary catalog](../reference/public-api-catalog.md) records every overload, while [configuration](../reference/configuration.md#trace-and-report-options) explains their behavior.

## Result paths

Never assume an automatic output exists solely because finalization returned. Check nullable paths and `diagnosticFailures()`. Bundle/export methods can throw I/O-related runtime failures; callers decide whether report failure should fail a test/build.

## Security

HTML/JSON/ZIP diagnostic text is written from already-redacted logger/session data, and failure-bundle collectors apply the same effective policy at their write boundary. Complete JSON documents use structural, escape-aware redaction; malformed fragments use a fail-closed tolerant fallback. This protects recognized structured secrets and configured literals, including with new sinks/exporters. It is not arbitrary personal-data detection: screenshot pixels require the separate [`VisualRedactionOptions`](../security/visual-redaction.md) contract, attached video is unchanged, and optional DOM/console processing is best effort. Review artifacts before publishing them and see [Sensitive-data redaction](../security/redaction.md).

Failure records preserve the original exception class in their structural `exceptionType` field. This does not expose the original throwable to a report or sink: the persisted message, cause, suppressed failures, and stack representation come from the redacted diagnostic copy. Internal wrapper class names are implementation details and are not reported as the source failure type.

## HTML link safety in 0.5.2

HTML log/trace reports validate artifact and failure-archive links as well as escaping their text. Relative paths, Windows paths, and HTTP/HTTPS/file links remain supported; executable schemes such as javascript: and data: are rendered as escaped diagnostic text instead of active links. This validation does not create missing attachments or upload files. JSON and HTML retain the same measured operation durations, including legitimate zero-millisecond values. The central redaction policy continues to apply to custom configured sensitive header names; the change is covered together with Unicode, missing attachments and bounded event sizes.

## HTML link safety in 0.7.1

Since 0.7.1 a report links only two kinds of targets: files inside the report package, by a relative path that does
not leave the package, and `http`/`https` URLs. Absolute local paths, Windows drive paths, `file:` URLs, paths
containing `..` and executable schemes such as `javascript:` and `data:` are rendered as escaped text. Earlier versions
linked Windows paths and `file:` URLs; those links worked only on the machine that produced the report. Local
artifacts are instead [packaged with the report](#report-package-and-artifact-integrity-071).
