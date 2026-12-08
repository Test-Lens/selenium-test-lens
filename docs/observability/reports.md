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

Since 0.7.0 the session report answers the first question before it shows the details. The page is one self-contained
HTML file with inline CSS, an inline SVG logo and favicon, and no font, CDN or network request. It reads the same over
`file://` and HTTP, and it stays readable with JavaScript disabled.

![Failed session report with the Why it failed panel, the step waterfall, Flakiness and Evidence](../assets/media/reports-0.7.0/failed-light.png)

From top to bottom a failed report shows:

- **Header.** The status, the test name and one line with the total duration, the browser and Selenium version, the
  test runner, the start time and the number of recovery retries. Browser, Selenium and runner values are read once
  when the session starts and are omitted when they are unknown.
- **Why it failed.** One sentence that names the failed assertion, action or wait and its timeout, followed by the
  failed step, the last passed action, the exception and the failure screenshot with a **With HUD** / **Clean**
  switch. When the [Page Health Guard](../features/page-health-guard.md) stopped the operation, the panel names the
  unhealthy page, its category, confidence and detection source. For a [sensor session](#sensor-final-failure) it adds
  the full step path and whether the final exception is confirmed to belong to the failed assertion.
- **First failed request.** A failed HTTP request from the same step is shown with the note *Time correlation only, not
  a confirmed cause*. Test Lens never presents such a request as the reason for the failure.
- **Steps.** One row per step and per operation. Events that share an operation ID (start, locator resolution, retries
  and the result) form a single row. The waterfall bar is drawn from the measured duration on the session time axis.
  An operation without a measurement shows a dash instead of `0 ms`. The **All**, **Failures**, **Retries** and
  **Network** chips filter the rows, and a step can be collapsed.
- **Flakiness.** Recovery retries, the time they cost, a short description of what was retried and the outcome policy.
- **Evidence.** The [failure bundle](failure-bundles.md) components with **Captured** or **Off**, linked when the file
  exists next to the report. **Download evidence (.zip)** in the top bar links the archive.
- **Technical details.** Collapsed by default. It keeps every section of earlier reports: session metadata, trace
  completeness, summary cards, sensor diagnostics, the flakiness table, failure-bundle components, failure summary,
  event type summary, the full timeline with event attributes, steps, artifacts and the raw JSON.

**Copy failure summary** copies a plain-text version of the explanation. Passed and skipped reports show the result line
and, when screenshots were captured, a screenshot gallery above the steps. Each screenshot also appears as a thumbnail
in the row of the step that took it.

![Passed session report with a screenshot gallery and thumbnails in the step rows](../assets/media/reports-0.7.0/passed-screenshots-light.png)

The suite report (`exportSuite`) shows the overall status with failed, flaky, passed and skipped counts, the failed tests
with their explanation and failed step, flaky tests with the retried actions, the five slowest tests and a sortable
table of all tests. A test is *flaky* when it passed after at least one recovery retry. The per-session details remain
under **Technical details**, and the test links jump to them.

![Suite report with failed, flaky and slowest tests](../assets/media/reports-0.7.0/suite-light.png)

All three themes use the same layout. `LIGHT` and `DARK` are fixed, and `AUTO` (the default) follows
`prefers-color-scheme`. Below 980 px the side column moves under the steps, and below 640 px the steps table drops
the thumbnails and, under 480 px, the waterfall column, so it fits a 375 px phone screen without horizontal scrolling.
Printing opens all collapsed sections.

![The same failed report in the dark theme](../assets/media/reports-0.7.0/failed-dark.png)

### Report options

Every `TraceHtmlExportOptions` setting still applies:

| Option | Effect in the 0.7.0 layout |
| --- | --- |
| `title` | Browser title and the first crumb of the top bar. |
| `includeJsonPayload` | Raw JSON block in Technical details. |
| `includeArtifacts` | Failure screenshot, gallery, row thumbnails and the artifact table. |
| `includeArtifactPreview` | Inline images. When off, screenshots are listed as links. |
| `includeStackTraces` | Stack frame under the exception and the collapsible full stack trace, when the failure carries one. |
| `includeAttributes` | Expandable attributes of each operation row and of timeline events. |
| `collapsePassedEvents` | Passed steps start collapsed in the steps table. |
| `groupTimelineByCategory`, `includeDurationSummary` | Legacy timeline and summary in Technical details. |
| `includeEventTypeSummary`, `includeFailureSummary` | The corresponding sections in Technical details. |
| `compactTimeline` | Plain operation names without attribute disclosures. |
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

![Sensor session report with the confirmed failed assertion and its step path](../assets/media/reports-0.7.0/sensor-light.png)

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
