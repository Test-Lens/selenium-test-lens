# Selenium Test Lens 0.7.0 — Reports that explain the failure

The [production release record](production-release-0.7.0.md) contains the certification evidence and the publication
receipts.

## Overview

0.7.0 redesigns the HTML report so that a failed test explains itself on the first screen. The answer comes first:
what failed, in which step, after how long, and what the page looked like. Every earlier section is still in the
report, under a collapsed *Technical details* block. 0.7.0 follows 0.6.0 directly.

![Failed session report in 0.7.0](https://test-lens.github.io/selenium-test-lens/0.7.0/assets/media/reports-0.7.0/failed-light.png)

## Why it failed

- One sentence names the failed assertion, action or wait and its timeout, for example *Order confirmation never
  became visible within 5.0 s*.
- The panel lists the failed step, the last passed action and the exception line.
- It shows the failure screenshot in a browser frame, with a **With HUD** / **Clean** switch when the failure bundle
  captured both images.
- When the Automatic Page Health Guard stopped an operation, the panel names the category, confidence, detection
  source and page.
- For a session marked as a sensor, the panel shows the step path and whether the final exception is confirmed to
  belong to the failed assertion.
- A failed request from the same step is listed as *First failed request* and labeled as a time correlation only. The
  report never presents it as the cause.
- **Copy failure summary** copies the explanation as plain text. **Download evidence (.zip)** links the failure bundle.

## Steps, evidence and suites

- **Step waterfall.** The steps are shown with one row per operation; events that share an operation ID are merged.
  Bars use measured durations, and an operation without a measurement shows a dash. **All**, **Failures**, **Retries**
  and **Network** filter the rows, and steps can be collapsed.
- **Cards.** A Flakiness card shows recovery retries and the time they cost. An Evidence card lists the failure bundle
  contents.
- **Passed reports.** A passed report with screenshots shows a gallery and thumbnails in the step rows.
- **Suite reports.** A suite report lists failed, flaky and slowest tests and a sortable table of all tests.

## Portable, themed and accessible

- A report is still one self-contained HTML file, with an inline SVG logo and favicon.
- It supports `LIGHT`, `DARK` and `AUTO` themes.
- It fits a 375 px screen and prints with every section open.
- It makes no network request and is readable without JavaScript.
- Every `TraceHtmlExportOptions` setting keeps its effect.

## Sensor final failure

`UiTestLensSession.markSensor(SensorMetadata)` marks a session as a sensor. After it fails, the session provides two
snapshots:

- **`sensorFailure()`** returns a `SensorFailure` with:
  - the failed assertion, its outcome and author label;
  - the configured timeout and the step path;
  - a `CONFIRMED` or `UNKNOWN` correlation with the final exception.
- **`sensorDiagnostics()`** summarizes the retained evidence.

Neither snapshot copies raw exceptions, selectors, or expected and actual values.

## Other changes

- The configuration event records the browser, platform, Selenium version and test runner as `runtime.*` attributes.
  The report header shows them.
- Page waits record their measured duration, and `HtmlLogExporter` uses the same duration rules as the trace.
- Failure bundle events keep their component, status, path and archive attributes when a component reports details.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the baselines. No dependency versions changed.
- The public API changed by additions only: 14 types and 76 callables, all `@since 0.7.0`.
- The JSON report keeps every existing field. New data is added as attributes.
- The network and Page Health Guard code is unchanged since 0.6.0.
- Tools that scrape report HTML should read `trace.json` instead or update their selectors. The earlier sections are
  inside `<details id="technical-details">`.

## Upgrade instructions

1. Update all Test Lens artifacts together to `0.7.0`. No code change is required.
2. Regenerate reports to get the new layout.

See [What's new in 0.7.0](https://test-lens.github.io/selenium-test-lens/0.7.0/whats-new-0.7.0/).

## Known limitations

- Traces do not store stack traces, so automatic reports show the exception line without the first application frame.
- The URL in the screenshot frame is shown only when Test Lens knows the page URL, from the Page Health Guard or a
  recorded document request.
- The *First failed request* is chosen by time within the failed step. It is a hint, not a cause.

## Links

- [Reports](https://test-lens.github.io/selenium-test-lens/0.7.0/observability/reports/)
- [What's new in 0.7.0](https://test-lens.github.io/selenium-test-lens/0.7.0/whats-new-0.7.0/)
- [Changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md)
- [Maven Central](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.7.0)
