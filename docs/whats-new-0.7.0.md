# What's new in 0.7.0: Reports that explain the failure

**Test Lens 0.7.0 redesigns the HTML report so that a failed test explains itself on the first screen.** It follows
0.6.0 directly. Java 17 and Selenium 4.39.0 remain the baseline. Existing public signatures are unchanged, and the
JSON report keeps every field it had.

All screenshots on this page were taken from reports that Test Lens 0.7.0 generated for real Chrome sessions.

![Failed session report in 0.7.0](assets/media/reports-0.7.0/failed-light.png)

## Why it failed

A failed report starts with one sentence, for example *Order confirmation never became visible within 5.0 s*. Below it:

- the failed assertion, action or wait, with the time it ran and its configured timeout;
- the failed step and the last action that passed;
- the exception line;
- the failure screenshot in a browser frame, with a **With HUD** / **Clean** switch when the
  [failure bundle](observability/failure-bundles.md) captured both images.

**Copy failure summary** in the top bar copies the same explanation as plain text, ready for a ticket or a chat.
**Download evidence (.zip)** links the failure bundle.

A failed HTTP request from the same step is listed as *First failed request* with the note *Time correlation only,
not a confirmed cause*. The sentence mentions it ("During the same step, POST /api/orders returned 500") but never
claims that the request caused the failure.

When the [Automatic Page Health Guard](features/page-health-guard.md) stopped an operation, the panel says so first
and names the category, confidence, detection source and page:

![Failed report with a Page Health Guard explanation](assets/media/reports-0.7.0/page-health-light.png)

Multi-line diagnostics, such as the full `PageHealthException` text, stay one click away under **Full message**.

## Steps as a waterfall

The steps table has one row per step and per operation. The start, locator resolution, retries and result of one
operation share an operation ID and form one row instead of four timeline entries. Each bar is drawn from the measured
duration on the session time axis, so a slow step is visibly long. An operation that was never measured shows a dash,
not `0 ms`.

- **All**, **Failures**, **Retries** and **Network** filter the rows and keep the parent steps of each match.
- Steps can be collapsed. With `collapsePassedEvents`, passed steps start collapsed.
- Network responses appear as rows such as `POST /api/orders → 500`.
- Screenshots taken during a step appear as thumbnails in its row.

Next to the steps, **Flakiness** shows recovery retries, the time they cost and the outcome policy, and **Evidence**
lists the failure-bundle components as *Captured* or *Off*.

## Passed, skipped and suite reports

Passed and skipped reports show their result line, then a screenshot gallery when screenshots were captured:

![Passed report with a screenshot gallery](assets/media/reports-0.7.0/passed-screenshots-light.png)

The suite report shows the overall status and counts, failed tests with their explanation and failed step, flaky tests
(passed after a recovery retry), the slowest tests and a sortable table of all tests:

![Suite report](assets/media/reports-0.7.0/suite-light.png)

## Nothing removed

Every section of earlier reports is still there, under a collapsed **Technical details** block: session metadata, trace
completeness, summary cards, the flakiness table, failure-bundle components, failure summary, event type summary, the
full timeline with event attributes, artifacts and raw JSON. All `TraceHtmlExportOptions` settings keep working. See
[Report options](observability/reports.md#report-options).

## Portable, themed and accessible

- One self-contained HTML file with inline CSS, an inline SVG logo and favicon. No fonts, CDNs or network requests. It
  works from `file://` and over HTTP.
- Readable with JavaScript disabled. Filters, the screenshot switch, sorting and the copy button are added by a small
  inline script.
- `LIGHT`, `DARK` and `AUTO` (follows `prefers-color-scheme`) share the same layout.
- Fits a 375 px phone screen. Printing opens all collapsed sections.
- Buttons expose `aria-pressed` and `aria-expanded`, sortable columns expose `aria-sort`, and the copy result is
  announced to screen readers.

![Failed report on a 375 px screen](assets/media/reports-0.7.0/failed-mobile.png){ width="320" }

## Sensor final failure

A session marked with `UiTestLensSession.markSensor(SensorMetadata)` now exposes `sensorFailure()` after it fails. The
`SensorFailure` snapshot names the failed assertion, its outcome and author label, the configured timeout and the full
step path. `correlation()` is `CONFIRMED` only when the final exception carries a unique reference to a retained
assertion event. Otherwise it is `UNKNOWN` with a `reason()`. `sensorDiagnostics()` summarizes the retained evidence.
The report uses both in **Why it failed**. See [Sensor final failure](observability/reports.md#sensor-final-failure).

## Other changes

- The configuration event records the browser, platform, Selenium version and test runner as `runtime.*` attributes.
  The report header shows them, for example *Chrome 158 · Selenium 4.39.0 · JUnit 5*.
- Page waits record their measured duration, and `HtmlLogExporter` uses the same duration rules as the trace.
- Failure bundle events keep their component, status, path and archive attributes when a component reports details.

See the [changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md) for the complete list.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- The public API changed by additions only: 14 public types and 76 public callables for the sensor final-failure
  model, all `@since 0.7.0`.
- The JSON report keeps every existing field. New data is added as attributes.

## Upgrade guide

1. Update the Test Lens version. No code change is required.
2. Regenerate reports to get the new layout. Archived HTML files keep the layout of the version that wrote them.
3. If your own tooling scrapes report HTML, read `trace.json` instead or update the selectors. The legacy sections are
   inside `<details id="technical-details">`, and session anchors such as `#session-<id>` are unchanged.

## Known limitations

- Traces do not store stack traces, so automatic reports show the exception line without the first application frame.
- The URL in the screenshot frame is shown only when Test Lens knows the page URL, for example from the Page Health
  Guard or a recorded document request.
- The *First failed request* is chosen by time within the failed step. It is a hint for the investigation, not a cause.

## Links

- [Reports](observability/reports.md)
- [Failure bundles](observability/failure-bundles.md)
- [Flakiness and retry outcomes](observability/flakiness.md)
- [Automatic Page Health Guard](features/page-health-guard.md)
