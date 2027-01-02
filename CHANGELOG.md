# Changelog

All notable changes to Test Lens for Selenium will be documented in this file.

## [Unreleased]

## [0.8.0] - 2027-01-02

A report shows the whole test, whichever API it uses. The public API changed by additions only.

### Added

- A session records every WebDriver command of the attached driver, whichever API sent it: native Selenium, Page Objects, `PageFactory`, `WebDriverWait`, `Actions`, Lens operations and Managed Auth State. Each command is recorded once, with target, duration, outcome, origin and the step that was open on the same thread. See [WebDriver command history](docs/observability/command-history.md).
- `CommandHistoryOptions` (`TestLensOptions.Builder.commandHistory(...)`, `testLens.commandCapture`, `testLens.commandRetention`) configures the capture mode, limits and the retention for passed sessions independently of FAST and of `traceRetention`. `CommandHistory.loss()` counts everything that was observed and dropped.
- The HTML report shows the commands of each step and operation, native actions in the test flow, a chronological axis of all commands and browser events with filters, and a **Time** section with the fixtures and the test body. `trace.json` has the additive object `commandHistory`.
- Commands of the test carry the API call and the code they came from (`CommandEntry.api()`, `caller()`, `via()`), for example `WebElement.click` and `LoginPage.signIn:42 < LoginTest.customer:18`. The commands of a `WebDriverWait` form one collapsed entry with its number of polls. `CommandHistoryOptions.Builder.callSites(false)` turns both off.
- `RedactionPolicy.redactValues(Map)`, `RedactionPolicy.redactSelector(String)`, and `RedactionPolicy.Builder.maskSelectorLiterals(boolean)` (default `false`), which removes every quoted literal and link text from selectors.
- JUnit 5 and TestNG integrations measure fixtures, test body and creation of the browser as lifecycle phases.
- `UiLocatorOptions.Builder.postTimeoutSampleDelay(Duration)` (default `Duration.ZERO`, disabled) checks the condition of a timed-out `UiLocator` wait exactly once more after the delay and records the result as `postTimeoutSample`, `postTimeoutState`, `postTimeoutElapsedMs` and `postTimeoutMatchedElements` or `postTimeoutMatchedElementsAtLeast` in the wait event, and with the prefix `operation.` in `TraceFailure.details()`. A trace can then tell a wrong locator from an element that appeared shortly after the timeout. The wait still fails with the same exception, and its own fields and times do not include the delay. The option makes every wait that times out longer by the delay, including a timeout the test handles on purpose, and it detects only elements that are late by at most the delay. A failure screenshot is taken after the check and can already show the late element.
- Optional capture of HTTP request and response bodies and assertions on responses, through WebDriver BiDi data collectors only. `NetworkDiagnostics.observeResponse(NetworkRequestCriteria)` prepares an observation before the UI action; `NetworkResponseObservation.await(...)`, `outcome(...)` and `awaitAll(...)` return the response to the request the action sent, correlated by BiDi request id across parallel requests and redirects. `NetworkObservedResponse` asserts the HTTP status, `NetworkBody` and `NetworkJsonBody` the content (`assertValue`, `assertEmpty`, `assertSize`, ...), so a business error inside an HTTP 200 response fails the test. A missing, unavailable, oversized or unreadable body never satisfies an assertion. Body capture is off by default and is configured with `NetworkDiagnosticsOptions.Builder.bodyCapture(NetworkBodyCaptureOptions)`: request and response independently, URL, method and content-type filters, size limits, browsing contexts. `NetworkDiagnostics.bodyCapture()` reports whether the browser accepted a collector, before the action. No CDP, proxy or script injection is used and no request is sent again. See [Network bodies and response assertions](docs/advanced/network-bodies.md).
- `RedactionPolicy.redactPayload(...)` with `PayloadRedactionRules` redacts JSON, form and text bodies: secrets, personal and financial data by field name, JSON path and value pattern, with allow and deny lists, in nested objects and arrays. It fails closed: content that cannot be made safe is withheld with a reason. Reports, trace JSON, log sinks and Failure Bundles receive only this redacted form; the content used by assertions stays in memory and is dropped when the observation is closed. `RedactionPolicy.containsSecret(String)` reports whether a value holds a credential.
- The HTML report shows expandable details for each request: request and response headers, query parameters, request and response body, network timing and the capture status of each body. `NetworkDiagnosticsOptions.Builder.includeQueryParameters(boolean)` (default `false`) records redacted query values instead of names only. `TraceJsonExportOptions.Builder.includeNetworkBodies(boolean)` (default `true`) controls the body text in `trace.json`.

### Changed

- `ObservabilityMode.FAST` no longer reduces passed sessions to a summary. It saves the live presentation, not the data, so reports of passed tests are larger than before. Set `traceRetention(...)` and `commandHistory(...)` to `SUMMARY_ONLY` for the previous size.
- During a session `RemoteWebDriver.getCommandExecutor()` returns a forwarding executor. A cast to `HttpCommandExecutor` works as before; a cast to a more specific class needs `CommandCaptureMode.FACADE` or `OFF`.
- E-mail addresses and numbers with nine or more digits are removed from selectors in reports, logs and stored exception messages, and e-mail addresses from URLs. Tests select elements by the data they look for, and that data was stored.
- A failure of native Selenium inside a step names the failed WebDriver command instead of stating that it ran outside the observability boundary.
- `accessKey`, `access-key` and `access_key` are sensitive keys by default, also inside nested maps such as the `bstack:options` that Selenium prints with the capabilities.
- Commands of the React module are marked as Lens operations.
- Network response events record the timing phases, the protocol, the body size and the names of the query parameters where the browser reports them, for the request details of the report. A trace with network capture is about 8% larger for it (0.75 KiB a request in the measured workload).

### Security

- The line `Command: [...]` that Selenium adds to its exception messages no longer reaches reports, logs or failure bundles with the WebDriver session id and the parameters, for example script arguments. Earlier versions stored it. The name of the command and a redacted selector remain.
- The command history records the lookups of visual masks with the locator strategy only (`CommandContext.withheldLocators(...)`). The locator of a mask can contain the value the mask hides and stays out of every report, as in 0.7.2.

## [0.7.2] - 2026-12-30

Failure screenshots show the page that failed, or the report says why there is none. The public API changed by additions only.

### Added

- `TestLens.captureFailureEvidence()` captures the failure screenshots and the page-bound parts of the failure bundle at once and keeps the session open. A later failed finalization uses this evidence instead of capturing again. Custom listeners that finalize after teardown code can call it as soon as a test has failed.
- Masks supplied when a screenshot is taken. A `VisualMaskProvider` is asked for masks before every image and every full-page tile and works independently of `VisualRedactionOptions`. Set it for all screenshots of a Lens with `TestLensOptions.Builder.maskProvider(...)`, for one screenshot with `ScreenshotCaptureOptions.Builder.maskProvider(...)`, or for the failure screenshots with `TestLens.captureFailureEvidence(VisualMaskProvider)`. Supplied masks are always fail-closed. `VisualMaskRule.ifPresent(...)` masks an element that a page may not have, and `named(...)` gives a mask the name reports use.
- `ScreenshotCaptureOptions.Builder.viewportFallback(boolean)` (default `false`) allows a viewport image when a full-page capture fails. It requires the original document and newly verified masks. Failure bundles use it; the report states the full-page failure next to the image.
- `ScreenshotCapture.forCurrentDocument()` returns a service that refuses images of any other document, and `documentReplaced()` reports whether the browser has left it.

### Fixed

- A `FULL_PAGE` screenshot never shows a page that replaced the original one. After a navigation or a reload between two tiles the capture was repeated on the new page, which was then published as the failure screenshot, for example an HTTP 403 page. After a navigation directly behind a tile the capture failed with `javascript error: Full-page capture state is unavailable` and the clean screenshot showed the new page. Every image is now confirmed to belong to the document that was open when the capture began, and the diagnostic and the clean screenshot to the same document. Otherwise the report states `DOCUMENT_CHANGED` or `BROWSING_CONTEXT_CHANGED`. The first part of the original page is kept if it had already been captured. The page source of a page that replaced the failed one is no longer stored.
- Losing the temporary script state of a full-page capture in an unchanged document no longer fails the capture and no longer leaves the animation guard or hidden fixed elements in the page.
- Screenshots that several threads take in one browser session are taken one after another. They could scroll, mask and restore the page of each other.
- A password input that is not displayed, for example in a closed login dialog, no longer withholds every screenshot under the default `STRICT` masking. An element in a `display: none` subtree has no pixels to mask.
- A failed mask is reported with its cause: which mask failed (its name or number and its locator strategy, never the locator) and why, for example `no element matched on the current page`. A failed element lookup was reported as `TARGET_MISSING`. An incomplete mask under `BEST_EFFORT` was not visible in the report at all and is now stated next to the image and in the bundle manifest.
- Failure screenshots of TestNG tests with `DriverScope.PER_CLASS` and an `@AfterMethod`, and of JUnit 5 tests with an `@AfterEach`, show the page on which the test failed. They were taken after those methods, so a teardown that signed out, cleared cookies or navigated left its own page, for example an HTTP 403, in the images, in `context.json` and in the optional page source. The order was the same in 0.7.0 and earlier versions. `PER_METHOD` was not affected.
- An attempt that TestNG retries with `PER_CLASS` and an `@AfterMethod` now keeps its failure screenshots. It is still reported as `SKIPPED` and has no failure bundle archive.

## [0.7.1] - 2026-12-29

### Added

- Locator and action observability. A failed locator wait now reports the public method that was called (for example `waitUntilVisible`), the selector after redaction, the expected condition, the applied timeout, the elapsed time, the outcome, the last observed element state and the number of matched elements. The values are available from `UiLocatorException.diagnostics()` and `lastObservedState()`, in the trace and in the HTML report. `UiElementState` names the states `NOT_FOUND`, `PRESENT`, `VISIBLE`, `NOT_VISIBLE`, `DISABLED`, `DETACHED`, `STALE`, `CONDITION_SATISFIED` and `UNKNOWN`. Only values the wait condition already read are reported; a value that was not measured is absent rather than `0` or `false`.
- State history of a wait. The trace records one event per change of the observed state instead of one per poll, and the terminal event carries a bounded history with offsets from the start of the wait. A wait keeps at most 24 state changes and counts the rest as omitted.
- Per-call timeouts for locator waits: `waitUntilVisible(Duration)`, `waitUntilHidden(Duration)`, `waitUntilClickable(Duration)`, `waitUntilText(String, Duration)`, `waitUntilCount(int, Duration)`, `waitUntilCountAtLeast(int, Duration)` and `waitUntilCountAtMost(int, Duration)`. The timeout applies to that call only; the overloads without a `Duration` and `UiLocatorOptions.timeout()` are unchanged. `TestLens.waitForNewWindow(Set, Duration)` and `TestLensAlert.waitUntilPresent(Duration)` follow the same rule.
- Cause chain in failures. `TraceFailure.causes()` and `rootCause()` expose the exceptions below a recorded failure, and `TraceFailureDetails` lets an exception contribute structured details. Failed steps record their failure.
- Managed Auth State stages. `ManagedAuthStateException.stage()` returns the `ManagedAuthStateStage` in which the lifecycle failed (`RESTORE`, `SESSION_VALIDATION`, `RECOVERY`, `LOGIN`, `RELOGIN`, `LOGIN_VALIDATION`, `CAPTURE`, `PERSIST` and others), and each stage is recorded in the trace as a started and a passed or failed event.
- Artifact integrity. Every artifact has an id, a status (`TraceArtifactStatus`: `CAPTURED`, `CAPTURE_FAILED`, `REDACTION_FAILED`, `WRITE_FAILED`, `MISSING`, `SKIPPED_BY_CONFIGURATION`), a size and, in the report manifest, a SHA-256 checksum. A screenshot that was not produced is recorded with its status and a reason. `ScreenshotCaptureResult.artifactStatus()`, `ScreenshotCaptureOptions.Builder.purpose(String)` and `operationId(String)`, and `UiStepScope.lastOperationId()` are new.
- Portable report packages. A report written to a file copies the artifacts it shows into `assets/` next to it when they live elsewhere, links every file with a relative path and writes `<report>.manifest.json`. `TraceHtmlExportOptions` adds `packageArtifacts` (default `true`), `embedArtifacts` (default `false`, a single self-contained HTML file) and `maxPackagedArtifactBytes` (default 64 MiB). `TraceHtmlExporter.exportPackagedTo(...)` writes a report for a different directory layout.
- Test and attempt identity. `UiTestLensSession.describeAttempt(testId, attempt)` labels a session; the JUnit 5 extension and the TestNG listener set it automatically.
- Browsing context and navigation ids of BiDi network events are recorded when the browser reports them.
- Network capture availability policy. `NetworkDiagnosticsOptions.Builder.availability(NetworkCaptureAvailability)` decides what an unavailable browser capture means: `OPTIONAL` (default, the behavior of 0.7.0) reports it and lets the test continue, `REQUIRED` makes `start(...)` throw `NetworkDiagnosticsException`. The policy is independent of `ObservabilityMode`, never selects another capture source and applies to `BIDI`, `AUTO` and `PERFORMANCE_LOGS`.
- `NetworkDiagnostics.captureState()` returns a `NetworkCaptureState` with the requested mode, the active mode, the status, the availability policy, the failure category, the stage, the number of start attempts, redacted diagnostics and a redacted copy of the cause. `NetworkDiagnosticsException.captureState()` carries it for a required capture that could not start, and the exception contributes it to the recorded failure as `network.*` details.
- Bounded start recovery. `NetworkDiagnosticsOptions.Builder.maxStartAttempts(int)` (1 to 3, default 1) retries a capture start after a transient failure (`TRANSPORT_ERROR`, `REMOTE_ENDPOINT_UNAVAILABLE`, or `INITIALIZATION_FAILED` of a session that advertises BiDi) with a short backoff. Unsupported sessions, incompatible Selenium versions, closed sessions and rejected subscriptions are not retried; `stop()` cancels the remaining attempts.
- A session report states an unavailable or lost network capture in its own panel with the requested mode, the active mode, the status, the policy, the failure category, stage and listener, the start attempts and the root cause. `network-summary.json` of a Failure Bundle carries `availability`, `failureCategory`, `failureStage`, `startAttempts` and `failureMessage`.

### Changed

- Step-centric HTML reports. The main section of a session report is the test flow: stages, steps and operations in execution order as a tree of native disclosures. Each step shows its status, duration, operations and counters; its diagnostics are grouped below it as **Network / BiDi**, **Locator diagnostics**, **Screenshots & artifacts**, **Exception details** and **Retry & recovery**, and only sections with data are rendered. A failed report opens with the failed step and operation expanded, the cause visible and the failure screenshot shown next to the explanation and inside the failed operation. Passed steps of a failed test start collapsed. The toolbar offers **Expand all**, **Collapse all**, **Failures only**, **Retries only**, **Diagnostics**, **Network events** and a search over step names, operations and selectors.
- Network events are assigned by execution context instead of proximity. A request is stored once, under the innermost step that was open on its thread when it started; operations it overlapped and the step in which it finished only reference it. A request seen while steps of more than one thread were open, or outside every step, is listed under **Background / Unassigned events**. A collapsed **Session telemetry** view lists every request chronologically with a filter and a search, and links to and from the owning step.
- "Why it failed" explains the operation before any network observation: what the test tried, on which element, what it expected, what was observed and why it failed. A failed request is labeled *Potentially related* when it overlapped the failed operation and *Time correlation only* otherwise, and neither is presented as the cause. The headline no longer mentions a request.
- Suite reports group sessions as Test → Attempt and show the test flow of each attempt.
- The archive `failure-bundle.zip` contains a report written for the layout of the archive, with `assets/` and `report.manifest.json`, so it opens after unzipping anywhere. Entries of earlier versions keep their names.
- Recorded network exchanges are no longer repeated in the Timeline of Technical details; they are listed with the step that issued them and in Session telemetry.
- An inconclusive or rejected validation now fails the Managed Auth State validation stage itself, so the trace shows one failed stage instead of a passed stage followed by a separate failure.
- A failed BiDi listener registration is classified by its cause. A command that got no answer or a broken connection, such as the `TimeoutException` of `session.subscribe` behind `BiDi.addListener`, is `TRANSPORT_ERROR`; a subscription the browser rejected stays `PROTOCOL_ERROR`. The diagnostics name the listener that failed (`failedListener`), how many were registered before it (`registeredListeners`) and `listenerCount`. Previously every registration failure was `PROTOCOL_ERROR` without the listener.
- Network lifecycle log entries carry the metadata `captureStatus`, `availability` and `captureStartAttempts` next to `requestedMode` and `activeMode`. The event of a lost capture also carries `lossDetectedBy` (`EVENT`, `WAIT`, `ASSERTION` or `STOP`), and the capture state keeps the reason of the loss in its message after `stop()`. `PERFORMANCE_LOGS` now reports the failure category `UNSUPPORTED` like every other unavailable capture. Under `REQUIRED` an unavailable or lost capture is logged at `ERROR` with status `FAILED`; under `OPTIONAL` it stays a `WARN`, as before.
- The exception attached to a failed step is a bounded copy. `UiStepOptions.messagePreviewLimit` applies to its message, to every cause including the root cause, to every suppressed exception and to its structured details; without `UiStepOptions.includeStackTrace` no stack frame is attached, and with it the leading frames that fit the limit are kept. At most 12 causes, 4 suppressed exceptions per exception and 24 exceptions in total are attached. The exception thrown to the test is unchanged.

### Fixed

- Paths of generated files are bounded, so reports open from nested CI work directories on Windows, where browsers open paths of at most 259 characters. The files of a session add at most 150 characters to `outputRoot`. A readable directory name above 48 characters and a screenshot label above 60 characters are cut and end with a short digest. A screenshot whose label exceeded the file name limit of the file system used to fail.
- Reports no longer contain links to machine-specific paths such as `C:/test-failures/...` or `file:///...`. A screenshot captured outside the report directory used to be linked with its absolute path, which broke as soon as the report was copied, downloaded from CI or opened on another machine. Absolute paths, drive letters, `file:` URLs and `..` are no longer accepted as report links.
- A report no longer links a file that does not exist: the archive link appears only after the archive was written, and a missing, empty, failed or disabled screenshot is shown with its status.
- `report.html` inside `failure-bundle.zip` no longer points to `failure-bundle/...` paths that do not exist in the flattened archive.
- `ManagedAuthStateException` and other wrappers no longer hide the failed operation. Previously only the wrapper's message was recorded, and the report fell back to the first failed request of the step, for example `GET /css`.
- Two screenshots with the same name taken at the same moment, for example by tests running in parallel, no longer overwrite each other.
- A request known only from its response is placed at its real start, one measured duration before the response, when it is assigned to a step.
- A network capture that failed while the test was running is released. Its listeners and, for a remote session, the BiDi connection Lens opened for it used to stay open until the driver quit, because the end of the session stopped only a capture that was still started. `stop()` and the end of the session now release it, and the reason of the failure stays readable in `captureState()`.
- A `LinkageError` raised while closing a capture no longer escapes `start(...)` or `stop()`.

### Security

- Selectors, exception messages, cause messages and artifact metadata pass through the session redaction policy before they are stored. Machine directories recorded in event metadata are removed from the HTML report. A failed write is recorded by its exception type, without the path.
- A screenshot whose required visual redaction failed is never written, packaged or linked. Disabled captures are reported as skipped and are not worked around.
- The failure text of a failed step is redacted as a whole before it is shortened. In 0.7.0 the `failure` metadata of a `STEP_FAILED` entry was shortened to `messagePreviewLimit` first, so a cut through a secret left its first characters outside the reach of the redaction policy in the log and the trace. The exception of the entry, its causes, suppressed exceptions and details are handled the same way, and a text whose redaction fails is replaced by `[REDACTION_FAILED]`.
- Capture state, the message and the cause of `NetworkDiagnosticsException`, and the capture panel of the report pass through the central redaction policy; a hub URL with credentials is not part of them.

### Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- The public API changed by additions only, all marked `@since 0.7.1`. Existing signatures, default timeouts, retry policy and the order of WebDriver commands are unchanged.
- `TraceHtmlExportOptions.collapsePassedEvents` keeps its default (`false`). In a failed report passed steps start collapsed regardless of it; in a passed report they start expanded unless the option is set.
- Reports exported to a string contain no local file links, because there is no directory to resolve them against. Export to a file, or use `embedArtifacts(true)`.
- Observable differences from 0.7.0 that a consumer parsing traces, messages or output directories may notice:
  - Locator wait events are named after the public method, for example `action=locator.waitUntilVisible` instead of `locator.wait`, and state changes are recorded instead of every poll.
  - The message of a `UiLocatorException` thrown by a wait lists the method, the expected condition, the timeout, the elapsed time and the last observed state. Its type and the cause are unchanged.
  - The messages of a new-window wait and an alert wait end with `(timeout=N ms)`.
  - A report written to a file copies artifacts that live outside its directory into `assets/` and writes `<report>.manifest.json` next to itself. Set `packageArtifacts(false)` to write the HTML file only.
  - With `overwriteExisting(false)` a screenshot whose name was claimed by a concurrent capture is published under a unique sibling name instead of failing. `ScreenshotCaptureResult.artifact()` returns the artifact as the session stored it, after redaction.
  - The summary counts only screenshots that were produced; a record of a failed, skipped or missing screenshot is not counted.
- TestNG: a session is a further attempt only when TestNG reported the previous execution as retried (`RetryAnalyzer`). DataProvider rows and `invocationCount` repetitions are tests of their own.
- The Lens JAR built against Selenium 4.39.0 was verified with the same-JAR matrix through Selenium 4.55.0, which was added to `consumer-tests/selenium-bidi/matrix.json`. The minimum version is unchanged.
- Network capture keeps the defaults of 0.7.0: `start(...)` does not throw for an unavailable `BIDI` or `AUTO` capture unless `availability(REQUIRED)` is set, a start is attempted once unless `maxStartAttempts` is raised, and there is no CDP fallback.
- Further observable differences from 0.7.0:
  - The HTML structure of reports changed with the step-centric layout. A request is an entry `li.tl-net` in the test flow and a row of `table.tl-telemetry-table`; the 0.7.0 waterfall selectors `tr.tl-row` and `.tl-op-name` no longer exist. Read `trace.json` instead of scraping HTML.
  - `failureCategory` of a failed BiDi listener registration can be `TRANSPORT_ERROR` where 0.7.0 reported `PROTOCOL_ERROR`.
  - The exception of a `STEP_FAILED` log entry is a bounded, redacted copy that keeps the type of the original through `TraceFailureDetails.traceFailureType()`; a custom sink that read its full stack trace needs `includeStackTrace(true)` and a larger `messagePreviewLimit` on the step.

## [0.7.0] - 2026-12-08

### Added

- Sensor final-failure model. A session marked with `UiTestLensSession.markSensor(SensorMetadata)` exposes `sensorFailure()`, a passive `SensorFailure` snapshot with the failed assertion, its outcome and author label, the configured timeout, the step path and whether the final exception is `CONFIRMED` to belong to that assertion or `UNKNOWN` with a reason. `sensorDiagnostics()` summarizes the retained evidence per kind. Neither copies raw exceptions, selectors or expected and actual values. Cancelled and Page Health Guard-ended assertions stay `UNKNOWN`.
- Runtime details in the trace. The configuration event records the browser name and version, the platform, the Selenium version and the detected test runner (JUnit 5, JUnit 4 or TestNG) as additional `runtime.*` attributes. Only these allowlisted capability values are read. Existing JSON fields are unchanged.

### Changed

- Redesigned HTML session and suite reports. A failed report now opens with a "Why it failed" panel: one sentence naming the failed assertion, action or wait and its timeout, the failed step, the last passed action, the exception and the failure screenshot with a With HUD / Clean switch. Page Health Guard and sensor final-failure details appear in the same panel. A failed request from the same step is shown as a time correlation only, never as the confirmed cause. Steps are shown as a waterfall with one row per operation (events that share an operation ID are merged) and measured durations, with All / Failures / Retries / Network filters. Flakiness and failure-bundle Evidence cards sit beside the steps, and every earlier section remains under a collapsed "Technical details" block. Passed reports with screenshots show a gallery and thumbnails in the step rows. The suite report lists failed, flaky and slowest tests and a sortable table of all tests. Reports use an inline SVG logo and favicon, support LIGHT, DARK and AUTO, fit a 375 px screen, print with all sections open, make no network request and stay readable without JavaScript. All `TraceHtmlExportOptions` keep working, and the JSON report is unchanged apart from the additions above.

### Fixed

- Failure bundle events no longer lose their `component`, `componentStatus`, `path`, `sizeBytes`, `mediaType` and `archive` attributes when the component reports details such as screenshot dimensions. Previously the details replaced these attributes in the trace and in the JSON report.
- Page waits (`waitForDocumentReady`, `waitForNetworkIdle`, React waits) now record their measured duration in the trace, the HTML report and the JSON export. The HTML report generated from log entries (`HtmlLogExporter`) uses the same duration rules as the trace, so a measured wait no longer shows 0 ms there, and an operation that was never measured is no longer shown with a 0 ms duration.

## [0.6.0] - 2026-12-08

### Added

- Automatic Page Health Guard, enabled by default. When a locator lookup, wait or assertion misses, Test Lens checks whether the page itself failed and ends the operation early with `PageHealthException` instead of waiting for the full timeout. Detected failures include DNS and connection errors, timeouts, TLS and certificate errors, proxy errors, HTTP 5xx main documents, browser crashes, lost sessions and custom error signatures. Successful operations run no extra WebDriver commands; probes are throttled, bounded per operation and never refresh, retry or resubmit anything.
- `PageHealthOptions` (`TestLensOptions.Builder.pageHealth(...)`) with the modes `FAIL_FAST`, `REPORT_ONLY` and `DISABLED`, per-category and per-HTTP-status policies, a confidence threshold, ignored URLs, custom `PageHealthSignature`s and `PageHealthDetector`s. HTTP 4xx and 429 pages are report-only by default.
- `lens.pageHealth()` with `inspect()`, `check()`, `isHealthy()`, `assertHealthy()`, `assertUnhealthy(category)`, `assertHttpStatus(status)` and `AutoCloseable` scopes for expected errors and temporary overrides (`expect`, `expectHttpStatus`, `withMode`, `withPolicy`, `withoutDetector`).
- Page health events (`PAGE HEALTH FAILURE`, `WARNING`, `EXPECTED`) in the trace, HUD and HTML/JSON reports with category, confidence, detection source, HTTP status, browser error code and a sanitized URL. Query strings, fragments and user information are removed; visible page text is never reported.

### Changed

- The Page Health Guard is enabled by default (`PageHealthMode.FAIL_FAST`). A Lens operation on a page that failed to load (for example DNS or connection errors, certificate errors or an HTTP 5xx main document) now fails early with `PageHealthException` instead of a later locator or assertion timeout. HTTP 4xx and 429 pages are report-only by default. Use `PageHealthMode.REPORT_ONLY` or `PageHealthOptions.disabled()` to keep the 0.5.2 timing for a suite.
- 105 production source files with lines longer than 400 characters were reformatted with google-java-format (AOSP style) in a separate formatting-only commit. A token-level verifier, a bytecode comparison of 1215 classes and the full test suite show no behavior change.
- Remaining Polish source comments were translated to English. User-visible strings, such as cookie banner keywords, are unchanged.

### Fixed

- A timed-out or failing `OverlayWait.until(...)` is no longer reported as passed. The wait HUD stop event now carries the real outcome (`DONE` as PASSED, `TIMEOUT` as FAILED with WARN level, `ERROR` as FAILED with ERROR level) and is the single terminal wait event of the HUD channel, so traces, HTML and JSON reports no longer show the same wait as both failed and passed or count it twice. The public `JsOverlayDebug.waitHudStop(String, long)` keeps its historical behavior.
- Wait and step durations are now recorded in traces and reports. `lens.step(...)` with a real body and `OverlayWait` previously appeared with a duration of 0 ms in the timeline, HTML and JSON reports.
- `ReactSelectHelper.pickByLabel(...)` now stops immediately when the test thread is interrupted, preserves the interrupt flag and does not start another recovery attempt. Previously both of its polling loops swallowed the interruption and kept polling until their deadlines.
- `ReactSelectHelper.pickByLabel(...)` now confirms the selection within the remaining `timeoutMs` budget instead of an additional fixed 8-second window per attempt. The hidden value is still evaluated at least once.
- Canceled `expect(...)` and `expectPage()` assertions now stop before the next browser read, report one failed assertion and preserve the interrupt flag. Previously an interrupted assertion polled the browser without pausing until its deadline.
- A canceled `OverlayWait` no longer issues browser commands to start, stop or hide the wait HUD, and the HUD no longer renders events in the browser from an interrupted thread. Trace events are still recorded.
- Durations and deadlines of `OverlayWait`, `ReactSelectHelper`, `expect(...)`, `expectPage()`, locator waits, step results and the API modal timing use a monotonic clock. Wall-clock adjustments can no longer shorten or extend these timeouts or produce negative or inflated durations. Event timestamps still use the wall clock.
- Technical identifiers no longer depend on the JVM default locale. Under a Turkish locale, HTML report CSS classes (for example `category-session`), image detection for upper-case extensions such as `.GIF`, HUD level names such as `FAILED` and `WARNING`, React `css=`/`xpath=` locator prefixes, colors, page wait messages and migration tooling OS/Git checks previously used locale-sensitive case conversion.

### Performance

- A successful locator lookup and click issues the same 15 WebDriver commands in 0.5.2, with the Page Health Guard disabled and with it enabled, in Chrome and Firefox. Median and p95 time differences are within measurement noise.
- A "This site can't be reached" page is detected in about 45 ms (median, Chrome and Firefox) instead of after the 10-second locator timeout. While an element is missing on a healthy page, the guard runs at most one probe per second (about 10 to 12 ms each).

### Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- The public API manifest changed by additions only: 18 public types and 134 public callables, all `@since 0.6.0`. No existing public signature was changed or removed.
- WebDriver exceptions are never replaced by the Page Health Guard. Their classification is recorded and attached as a suppressed `PageHealthException`.

### Documentation

- New [Automatic Page Health Guard](docs/features/page-health-guard.md) guide and [What's new in 0.6.0](docs/whats-new-0.6.0.md) with an upgrade guide and known limitations.
- Waiting, assertions, configuration, network diagnostics, getting started and the landing page link to the guard.
- Maintainer records: [runtime reliability audit](docs/maintainers/runtime-reliability-audit-0.6.0.md), [source formatting](docs/maintainers/code-formatting-0.6.0.md) and [Page Health Guard performance campaign](docs/maintainers/page-health-guard-performance-0.6.0.md).

## [0.5.2] - 2026-11-20

### Fixed

- Isolated Selenium BiDi size-getter and listener-ID descriptor changes behind a cached internal compatibility boundary while retaining the Selenium 4.39.0 compile baseline. Network callbacks invalidate capture on mapping/linkage failure, wake waiters and reject assertions against incomplete snapshots.
- Replaced event-type-wide Network cleanup with removal of Lens-owned listener IDs, preserving other listeners on shared BiDi connections and cleaning up partial subscriptions.
- Preserved real redirect-hop `RequestData` from `responseStarted`/`responseCompleted` when `beforeRequestSent` is missing, as reproduced in hosted Chrome 158. Deduplicated request observations by ID and redirect count, retained actual observation timestamps and trace provenance (`requestObservationSource`), and added focused regressions. No responses or request-start times are invented; public signatures are unchanged.
- Prevented a delayed restart health check from replacing or leaking a newer capture generation. Added deterministic source-ownership regression and server-journal comparisons of JSON/HTML/failure-bundle data across the same-JAR matrix.
- Initialized lazy BiDi connections and privately augment raw remote drivers when required; preserve the caller-owned driver and foreign listeners. Added same-connection health checks to protect successful assertions/waits and stopped-snapshot preservation. The health command can add up to 30 seconds on the baseline. Legacy Selenium 4.39 through 4.45 may retain server event interest until connection closure.

### Fixed runtime regressions

- Prevented ambiguous click/input redispatch, including outer locator recovery and checkbox confirmation after a completed click.
- Stopped cancelled waits and React recovery promptly; replaced fixed overlay-dismissal sleeps with conditional observation within the existing limit. Made null input consistent between overlay modes.
- Preserved critical finalization failures, cleanup interruption and fatal locator-metadata errors without changing public signatures.
- Preserved measured trace durations and terminal HUD status; rejected executable artifact-link schemes in HTML exports. Added regression coverage for redaction, Unicode and report boundaries.

### Migration

- Update Lens and its optional JUnit 5/TestNG/React integrations together to 0.5.2. No public API or test-source migration is required. Keep Selenium explicitly configured with one aligned version, preferably through its BOM; do not downgrade applications that need newer Selenium APIs.
- Users of 0.5.1 who disabled Lens diagnostic network capture as a workaround can re-enable it after upgrading and verifying a known response. Browser/Grid BiDi capability configuration remains required.
- Ambiguous transport failures now fail the action instead of possibly repeating a delivered click/input. A checkbox confirmation failure no longer clicks again. Handle such failures explicitly; do not add blind application-level retries.

### Tested compatibility

- Retained Java 17 and Selenium 4.39.0 as compile/minimum tested baselines. Required hosted CI at `9f13b89b1928b7cbb9de46d3c9568733dcd5201a` passed all nine Selenium runtimes through 4.53.0 using one Linux-built frozen JAR: Linux binary 1332 PASS (36 browser scenarios explicitly NOT RUN there); Windows stock Chrome/ChromeDriver 157.0.8103.78 browser/report matrix **1368 PASS, zero failures/skips**, plus **50 standalone redirects each direct/Grid 4.53.0**. Reactor: **1817 PASS, 34 intentional SKIP, zero failures**. Chrome and headed integration profiles each recorded 121 PASS / 11 optional SKIP; Firefox integration, consumer, API, packaging and strict documentation gates passed. Subsequent documentation-only candidate checks and publication receipts remain separate.
- Kept Linux stock Chrome 157/158 network limitations explicit. Controlled raw-Selenium/Lens/Grid HTTP diagnostics show request-start gaps and terminal failures; a failing stock-158 CDP trace and exact mapper source identify early ExtraInfo assigned to the previous redirect hop in that case. Loopback high-port HTTP evidence rules out HTTPS upgrading for the original failures. Separate public-host HTTPS controls do not change Lens browser security defaults. Chrome 156 was rejected for total-transfer/body-size confusion (144 reported versus 11 actual bytes); the official mapper-159 override also failed its hosted gate. No HTTP, body-size, response-count or completion assertion was weakened. Windows-158 diagnostic passes do not certify Linux 158 or change the release gate. BrowserStack remains NOT RUN.
- Added an independent same-JAR Selenium runtime matrix, a frozen 4.39 bytecode regression reproducer, artifact hash/version checks and Chrome/Grid coverage in CI. Imported Selenium BOM to align dependencies. All 791 published public types retain their declarations and members. Optional raw-wire probes default OFF. See `docs/maintainers/production-release-0.5.2.md` for exact failed/passing runs, A/B/C evidence and limitations; `docs/whats-new-0.5.2.md` covers migration. Published 0.5.1 is unchanged.

## [0.5.1] - 2026-10-11

### Documentation availability update

Test Engineering Studio remains experimental and has been temporarily withdrawn from publicly recommended features pending further stabilization and end-to-end certification. This documentation hotfix does not change the released artifacts.

### Fixed

- Stabilized the reviewed Test Engineering Studio Architect, Implementer, and Reviewer workflow, including bounded
  diagnostics, persisted-run recovery, and evidence-backed reviewer decisions. Interrupted `RUN` work is recovered
  conservatively and is never reported as completed.
- Hardened Page Object manifest readiness and canonical API-reference validation. Generated tests are checked against
  the indexed source API before compilation, and missing or ambiguous capabilities fail closed instead of being
  replaced with invented selectors or direct Selenium calls.
- Added the Reviewer Evidence Pack so compilation, required-API assertions, swallowed-failure checks, control-path
  status, and quality findings remain explicit inputs to review rather than an inferred green result.
- Tightened controlled selector self-healing. A repair still requires selector-instability evidence, exact trusted
  source/declaration fingerprints, an approved proposal, and post-apply verification; opening a proposal or obtaining
  a passing rerun alone cannot authorize a source change.
- Hardened external-agent and generated-source handling with value-free redaction findings, bounded structured
  diagnostics, artifact-reference validation, and protections against credential-shaped output, mutable provenance,
  and false-green tests that swallow assertion failures.

### Compatibility

- Preserved the existing runtime, JUnit 5, TestNG, React, and Allure public contracts and Maven coordinates. The new
  classified `USER_API` additions are `RedactionPolicy.SensitiveContentRule`,
  `RedactionPolicy.SensitiveContentFinding`, and `RedactionPolicy.StructuredRedactionFinding`, together with the
  corresponding generated-source and structured-agent-output inspection methods on `RedactionPolicy`.
- The complete Studio generated-test execution path targets JUnit 5. TestNG remains supported by the published
  runtime adapter, but TestNG execution is outside the current end-to-end Studio workflow.

## [0.5.0] - 2026-10-08

### Added

- Added the 0.5.0 Test Engineering Studio Maven entry point, project/test-classpath bootstrap, split commit-safe and
  machine-local configuration, local browser and Codex CLI preflight, persistent reviewed workflows, and explicit
  trusted repair approval.
- Added a canonical Studio getting-started guide for the fully qualified `0.5.0:studio` goal, including
  workspace ignore policy, security boundaries, preflight limits, and migration guidance that leaves 0.4.x runtime
  behavior unchanged.
- Added deterministic Application Mapping, existing Page Object/source correlation, bounded usage graphs and agent
  context, Page-Object-only generated-test validation, targeted compile/run orchestration, and evidence-based failure
  classification and repair proposals.
- Added local Chrome and Firefox browser providers plus provider-neutral browser and external-agent extension points.

### Fixed

- Isolated the complete targeted JUnit lifecycle in a bounded child JVM so timeouts, interrupt-resistant tests,
  crashes, and `System.exit(...)` cannot terminate or permanently block Studio; results use a strict versioned
  protocol with bounded redacted output.
- Replaced the client-side documentation-root redirect with a crawlable self-canonical version gateway, aligned
  latest/historical/dev canonical and robots behavior, and added redirect, canonical, sitemap, and HTTP SEO gates.

- Preserved per-operation source locations when semantic HUD rows advance to a terminal payload that omits repeated
  source metadata, and refined active source links with compact purple JetBrains Mono-first typography, distinct
  hover/focus treatment, and accessible active/unavailable labels.

## [0.4.0] - 2026-09-29

### Fixed

- Added a fully local Maven wrapper-main execution fixture and Windows source-transaction coverage for DOS read-only,
  exact BOM/CRLF/Unicode rollback, digest verification, and repository locking without adding shell or network access.
- Reduced selector pattern-policy preview complexity by accumulating bounded use counts during the catalog pass,
  without changing policy precedence, matching, conflict, or ordering semantics.
- Reduced Compatibility Analyzer report-copy overhead with exact-size bounded JSON/HTML rendering and added explicit
  aggregate manifest-input budgets with structured failures instead of truncation or expected out-of-memory control.
- Corrected compatibility BUILD comparisons so an intentional source/build revision change establishes the axis
  while browser, viewport, dataset, execution, headless, observability, and configuration controls remain enforced.
- Propagated bounded selector source-scan exhaustion into Audit, trusted source/use coverage, blast radius, and
  migration proposal eligibility instead of reporting complete coverage.
- Hardened release validation around the tracked Maven reactor and the explicit published/nonpublished module matrix,
  with maintainer runbooks and bounded 0.4.x patch-release helpers that never commit, tag, push, or publish.

### Added

- Added final local Migration Assistant Apply reports with transaction-owned diff references, explicit verification
  coverage, recovery and rollback diagnostics, current-state comparison, and manual commit readiness. Reports remain
  read-only and sanitized; they do not commit, push, run verification, or embed source patches.
- Added Migration Assistant post-apply verification orchestration with plan-bound compile/test stages, typed Java
  wrapper-main execution, source-state guards, fresh compatibility evidence, and BUILD/headless/observability
  comparisons. Verification failure never rolls source back, and no commit automation is included.
- Added guarded Migration Assistant source-apply transactions with exact content-addressed plans, source backups and
  targets, an integrity-linked journal, repository-scoped apply locking, partial-apply compensation, explicit
  ownership-checked rollback, and crash-recovery inspection. Successful apply ends at `VERIFICATION_PENDING`; it
  does not compile, test, verify, commit, or contact Git remotes.
- Added explicit Migration Assistant run orchestration with separate project-code and business-side-effect approvals,
  fresh artifact validation, original/instrumented baseline tracking, approved branch/worktree isolation, and
  conservative exact-OID stash create/restore. It does not apply source, verify a source patch, commit, or contact
  Git remotes.
- Added the internal Migration Assistant proposal foundation with strict evidence import, a narrow trusted selector
  source projection, source-safe in-memory locator patch previews, deterministic proposal/conflict models, review
  decisions, and dry-run reporting. It does not apply source, execute verification, or perform Git orchestration.
- Added the internal Migration Assistant foundation for read-only Git preflight, bounded dirty source-state
  fingerprints, persistent deterministic checkpoints, resume validation, and pure workspace-isolation plans. It
  does not create branches or worktrees, stash changes, run tests, propose or apply source changes, or contact Git
  remotes.
- Added explicit offline static compatibility risk analysis with symbol-aware native desktop, screen/headless,
  browser JavaScript, viewport, window-handle, and profile evidence plus deterministic sanitized JSON/HTML reports.
  Source findings remain hypotheses and do not prove incompatibility or propose automatic fixes.
- Added the offline compatibility compare engine for explicit headed/headless and observability-axis analysis, with
  sanitized deterministic JSON and standalone HTML reports. It does not add static source heuristics or automatic fixes.
- Added an internal, non-published compatibility run-manifest foundation with explicit headed/headless metadata
  capture, logical-invocation retry attempts, bounded behavior summaries, and deterministic sanitized local JSON
  artifacts. It does not yet compare runs, issue compatibility verdicts, or perform static source analysis.
- Added the internal Selector Lab policy-feedback and draft foundation with session-only Use once, whole-workspace
  optimistic checks, typed host acknowledgements, and a separate trusted host-side atomic policy applier. Browser
  commands can prepare/preview/transfer a pending change but cannot write policy files or modify source.
- Added an internal, non-published read-only Selector Lab foundation with an element picker, synchronous live
  candidate-analysis presentation, diagnostic match highlighting, Find Similar, and pattern preview. It does not
  edit policies or source, execute application actions, or expose a public Lab API.
- Added an internal offline Selector Audit foundation with declaration-level findings, explicit coverage, and
  deterministic sanitized JSON and standalone HTML reports. It does not invoke a browser, change source, save
  policy, or provide an automatic fix or CI failure gate.
- Added an internal Find Similar and compact selector-history tooling foundation with deterministic structural
  relations, detector-backed pattern preview, explicit cross-run comparability, redacted-report limitations, and
  bounded local evidence aggregation. It performs no runtime collection, automatic policy save, or source change.
- Added an internal, non-published selector live-analysis foundation with bounded passive candidate generation,
  one Selenium `findElements` validation per candidate, same-target verification, stability-policy integration,
  deterministic score-free ranking, and advisory recommendations. It is invoked explicitly and adds no work to
  normal or FAST runtime execution.
- Added a lightweight, offline selector stability engine with explainable generated-looking appearance signals,
  supplied observation evidence, deterministic project stability policies, explicit policy/evidence conflicts, and
  a strict local policy-file codec. Classification and policies remain outside the Selenium runtime and do not
  perform ranking, selector generation, validation, or automatic fixes.
- Added an offline, Java-only locator declaration discovery foundation that builds a deterministic local source
  index for standard Selenium `By`, constants, dynamic templates, and PageFactory annotations. The non-published
  tooling module never executes project code or modifies sources, remains outside runtime dependencies, and reports
  explicit coverage and incomplete-resolution states rather than claiming a full selector audit.
- Action rows now combine an explicit or best-effort accessible target label with a compact locator, for example
  `Click :: Save :: #save`. The initial locator-only RUNNING row and its enriched/terminal revisions share one
  operation ID; explicit labels win, FAST performs no automatic lookup, and native Selenium actions still execute
  exactly once.
- Added versioned structured runtime locator observations to existing native Selenium and `UiLocator` trace events.
  Standard Selenium `By` values use official remote parameters, custom and relative locators remain explicitly
  opaque/complex, and parent, shadow, frame, and window context is bounded without additional WebDriver commands.
  JSON exposes the additive `locatorObservation` object while retaining legacy locator fields and redaction.
- Added opt-in `ObservabilityMode.FAST`, independently configurable through Java, `testLens.observability`, or
  `TEST_LENS_OBSERVABILITY`. The successful-test path keeps Selenium/Smart Click/wait/retry semantics and bounded
  trace correlation while skipping default live HUD, automatic highlight, Source Navigation presentation, and
  retaining only the passed summary. Explicit presentation/retention overrides and full visually redacted failure
  evidence remain available.

### Fixed

- Added immutable pre-session headed/headless execution intent with Java API, `testLens.headless` system-property,
  and `TEST_LENS_HEADLESS` environment resolution. Adapted TestNG/JUnit factories receive it before driver creation;
  legacy factories remain unchanged for `UNSET`, and attaching an existing driver never recreates its session.
- Added opt-in observation of native Selenium operations through `TestLens.observeDriver()` and selective `observe(WebElement[, label])` views. Existing Page Objects can contribute correlated semantic HUD, trace/report, source-navigation, redacted metadata, durations, and automatic highlights while retaining exactly-once native Selenium execution and original exceptions; no Smart Click, wait, retry, re-resolution, or JavaScript fallback is introduced.

- Reduced semantic HUD transport overhead without dropping diagnostics: warm event updates use a self-validating browser dispatch, and ready operation diagnostics share the terminal flush while RUNNING, warnings, retries, failures, and user messages retain immediate delivery. Document navigation still triggers lazy reinjection, active alerts are detected and deferred in a bounded queue without changing prompt state, and the renderer preserves every semantic event while doing layout/auto-scroll once per batch. An opt-in Chrome/Firefox benchmark records reproducible CSV/JSON command counts and timings.

- Added opt-in TestNG `PER_CLASS` WebDriver ownership for sequential methods of one concrete class instance. Each DataProvider row and retry remains an independent Test Lens invocation/report, method hooks receive the correct callback-local context, class teardown is honored for both TestNG 7.9 listener orders, conflicting method parallelism fails before driver creation, and adapter-owned drivers are quit once.

- Hardened WebDriver BiDi startup for remote Selenium providers. Test Lens now initializes lazy `HasBiDi` connections with Selenium 4.39's `getBiDi()` contract, creates one temporary augmented view for capability-backed `RemoteWebDriver` sessions, bounds pre-listener initialization retry, and reports structured unsupported, endpoint, session, protocol, and capture-start diagnostics. This improves compatibility with remote providers, including BrowserStack configurations that expose Selenium BiDi.
- HUD rows now present structured semantic category and lifecycle phase independently from logging severity. Public actions/assertions update one operation-correlated row from RUNNING/RETRYING to PASSED/FAILED, STANDARD suppresses successful locator/actionability/highlight diagnostics, DEBUG exposes them as muted technical entries, and reports retain the semantic fields and Unicode through explicit UTF-8 output.
- Highlight feedback now follows one operation-owned visual lifecycle: internal resolve/actionability/Smart Click probes stay diagnostic-only, transitional states keep their full configured presentation time, terminal SUCCESS/FAILURE cannot be repainted by late callbacks, and rapid operations are ordered per target without blocking WebDriver execution. `HighlightOptions` adds explicit per-state duration overrides with inheritance and zero-state suppression, also supported by HUD Studio.
- Standard `UiLocator.click()` now uses one bounded `NATIVE → ACTIONS → POINT → JS` cascade. Physical fallbacks require a target-owned browser hit-test, covered but logically enabled targets reach one `HTMLElement.click()` dispatch, stale targets are re-resolved by the locator retry path, and `UiLocatorOptions.javascriptClickFallback(false)` keeps physical-only behavior.
- Source Navigation now defaults to an F8/Escape toggle while preserving explicitly configured `CTRL_ALT` as deprecated legacy hold behavior. The HUD remains normally scrollable and interactive, source targets use direct links, and IntelliJ navigation validates an exact project mapping before generating an encoded JetBrains Toolbox URI.
- Source Navigation now preflights IntelliJ version metadata, `jetbrains://` registration, `jetbrainsd`, and project/source mapping. Known incompatibilities disable misleading links and produce one actionable HUD/log diagnostic, while unverified environments remain usable with an explicit warning and an in-HUD retry.
- Full-page screenshot stitching now treats document height as a bounded dynamic capture extent, extending or cropping the tile plan as scrolling changes page height while retaining strict viewport, document-width, DPR, browsing-context, pixel, tile, and stabilization safeguards.

## [0.3.1] - 2026-09-16

### Added

- Added bounded, failure-aware trace retention with count, estimated-byte, and single-event limits; immutable final snapshots shared by JSON/HTML/failure bundles; explicit completeness telemetry; optional passed-session summary-only retention; pre-retention network redaction; and bounded failure context that reuses existing visually redacted screenshot evidence.

- Added opt-in Ctrl+Alt HUD source navigation for user-facing locator actions, waits, assertions, and manual highlights, with logical call-site metadata, lazy cached Maven/Gradle source resolution, IntelliJ/VS Code/custom protocol providers, remote-session safeguards, and HUD Studio generation. Absolute local paths remain local-only and are not exported.
- Added independent HUD timestamp presentation options: `HudTimestampFormat.ISO_UTC`, `TIME_ONLY`, and `DATE_TIME`, plus either the test JVM system zone or an explicit `ZoneId`. HUD Studio previews and generates the same configuration without freezing the author's local zone when SYSTEM is selected.
- Added immutable `HighlightOptions`, typed `HighlightState` values, and facade/locator entry points (`TestLens.highlight(...)`, `UiLocator.highlight(...)`) for interaction-free manual decoration. HUD Studio now previews and exports all five state colors, duration, border width, labels, enablement, and automatic feedback.

### Fixed

- HTML session, suite, log, and bundle reports now use a fluid viewport-width layout, readable failure diagnostics in every theme, full-row event attributes, sticky timeline headers, and a synchronized horizontal scrollbar for the currently visible overflowing timeline. AUTO now reacts correctly to system light/dark changes, and the standalone report remains usable offline with a no-JavaScript fallback.
- Every visible HUD event row now receives exactly one normalized timestamp through the shared runtime renderer, including steps, actions, highlights, waits, retries, assertions, network/control, auth-state, screenshot, warning, error, manual `hudLog`, and direct JavaScript paths.
- Invalid, missing, local/ambiguous, and placeholder timestamp values now receive one canonical instant when accepted instead of displaying empty brackets, `null`, `undefined`, `Invalid Date`, or labels such as `ui-test-lens`.
- Wait and structured-log paths now preserve the event instant; entries deferred while a browser alert is open retain their original time. Trace and JSON timestamps remain canonical UTC and duration/ordering behavior is unchanged.
- Element actions, waits, `UiExpect`, and legacy element assertions now share one state renderer driven by operation outcomes rather than log text. Ordinary polling uses WAITING, only a genuine subsequent operation/recovery attempt uses RETRY, and only terminal failures use FAILURE; negative assertions may succeed without inventing an element decoration.
- Highlight cleanup is operation-scoped: replacing a decoration cancels its old timer/listeners, stale timers cannot remove newer state, detached and Shadow DOM targets are handled safely, and decoration failures never replace the operation exception.
- Full-page diagnostic evidence keeps fixed and sticky Test Lens artifacts visible exactly once in the stitched image while refreshing geometry and visual-redaction masks for each tile.

## [0.3.0] - 2026-09-15

### Added

- Added Managed Test State & Resources with typed state isolated to one physical invocation, intentionally shared suite/run state with atomic initialization, retry and parallel isolation, and exactly-once LIFO scenario-resource cleanup integrated with JUnit 5, TestNG, and manual sessions. Cleanup failures are aggregated without replacing an existing primary test failure.
- Added Managed Auth State with restore/validate/recreate lifecycle, fail-safe tri-state validation, one-login maximum, process-local refresh/invalidate registration, canonical-path JVM and filesystem locking, and atomic old-file-preserving replacement.
- Added immutable `HudOptions` with Minimal, Compact, Standard, and Debug presets, semantic HUD row filtering, responsive atomic AUTO/INLINE/STACKED header layouts, validated semantic colors and opacity, anchored offsets, bounded sizing, global and section-specific local font presets, configurable native/subtle/standard event-log scrollbars, and bounded PNG branding. The shared runtime renderer now powers the runtime, homepage preview, and WYSIWYG HUD Studio.
- Added browser-side visual redaction for every Test Lens screenshot path, with explicit SOLID/BLUR locator rules, per-tile full-page refresh, and diagnostic/clean parity.
- Stabilized full-page screenshots with a temporary CSS guard, a frozen whole-overlay snapshot rendered exactly once at its initial document position, two-frame settling, one bounded whole-capture retry for changing document dimensions, and idempotent state restoration.

### Changed

- The runtime HUD now defaults to the compact product preset: pipeline and timestamps are hidden, TEST/STEP context is compact, and the event log receives the available panel space. Existing trace and session metadata are unchanged.
- React support is documented as React & SPA resilience rather than a runner integration; its DOM-convention behavior and optional artifact are unchanged.

### Security

- Screenshot capture now masks password inputs with SOLID by default and uses a STRICT fail-closed publication policy. BLUR is documented as obfuscation and falls back safely to SOLID when unavailable.
- Visual-mask installation verifies target geometry, recovers from React/SPA rerenders and replacements with a bounded whole-batch retry, and refreshes masks for every full-page tile.

### Integrations

- Added the optional `selenium-test-lens-allure` module for streaming finalized, redacted Test Lens screenshots, HTML, trace, and failure ZIP evidence into the active Allure test/step without replacing Allure reporting, capturing another screenshot, or using `ReportUploader`.

### Reliability

- Normalized insecure `SameSite=None` cookie representations during restore so persisted Firefox/WebDriver state remains replayable without forcing `Secure`, `Lax`, or `Strict`.
- Made browser-test Chrome process cleanup session-owned through exact profile arguments and process identity, preventing one concurrent harness from terminating another session.
- Updated failure-bundle browser contracts to honor best-effort page-source collection while retaining strong captured-source coverage and verifying that the driver remains active.
- Added viewport-safe runtime HUD clamping and deterministic panel/log height normalization across all four anchors.

### Documentation

- Added a user-facing 0.3.0 overview, a 0.2.x migration guide, consolidated configuration guidance, and prominent paths to HUD Studio and every new 0.3.0 capability.
- Added automated verification that public types introduced after the 0.2.0 API baseline declare `@since 0.3.0`.

### Compatibility

- Java 17 remains the minimum runtime and bytecode level. Clean-room Maven and Gradle consumers validate all seven library artifacts on JDK 17 and JDK 21, including the optional Allure module and its dependency isolation.
- Existing 0.2.x auth-state JSON remains readable; managed lifecycle and visual redaction are additive APIs.
- The previous development React documentation URL remains a noindex, version-local compatibility redirect.

## [0.2.0] - 2026-09-11

- Added explicit, synchronous upload of completed report ZIPs through the JDK HTTP client, with deterministic idempotency keys, bounded retries and response diagnostics, direct/system/explicit proxy selection, literal no-proxy rules, and no changes to session finalization or WebDriver ownership. Response preview consumption remains inside the request-timeout boundary, so a receiver cannot keep an upload blocked after sending only response headers.
- Added portable, opt-in full-page screenshots that preserve the current responsive viewport and stitch standard Selenium PNG tiles without CDP. Capture now reports mode, dimensions, and tile count, enforces pixel/tile limits, restores scroll and temporary styles, and can supply both diagnostic and clean failure-bundle images.
- Standardized published API Javadocs in English, clarified interaction, polling, lifecycle, network, evidence, and redaction contracts, and added a CI validator for Polish Javadoc text (including common words written without diacritics).
- Reorganized README and development documentation around Test Lens's observable interaction, scoped-query, recovery, trace/evidence, and diagnostic-redaction capabilities; clarified native click/recovery behavior and corrected local 0.1.0 versus 0.2.0 feature boundaries.
- Fixed central throwable redaction so trace, log exporters, retry summaries, network diagnostics, and failure reports retain the original exception class as structured `exceptionType` provenance while external sinks continue to receive only the redacted diagnostic copy.
- Fixed suite report aggregation so unfinished `STARTED` sessions can no longer be presented as a passed suite. JSON now records `summary.started`, HTML identifies incomplete sessions, and HTML/JSON/ZIP export remains a non-mutating diagnostic snapshot.
- Fixed session and facade finalization to be first-writer-wins and exactly-once per session. Repeated or concurrent finalizers now share one completed result (or the same retry-policy violation), preserve the first terminal outcome, and never repeat screenshots, network shutdown, exports, HUD cleanup, or failure-bundle creation.
- Fixed page/JavaScript waits so the main `TestLens` facade exposes document readiness and observed XHR/fetch idle waits using the configured locator timeout and polling interval. Network-idle timeout now throws, terminal JavaScript failures are preserved, React/SPA combinations share one deadline, and wait diagnostics emit one start plus one terminal event without creating recovery retries.
- Fixed Firefox compatibility in the XHR/fetch network-idle tracker by preserving the native `Window` receiver when delegating to `window.fetch`, preventing Gecko from raising `TypeError` before HTTP dispatch. The resulting contract is covered by the required Chrome and Firefox browser gates.
- Versioned published documentation with `mike`: immutable stable 0.1.0, an explicitly unreleased `/dev/`, a stable `latest` alias, and serialized full-branch GitHub Pages deployment.
- Fixed a capture lifecycle race where `stop()` during an in-progress BiDi initialization could be undone by the late completion of that initialization. Stopping now invalidates the generation before returning; stale sources are closed once and cannot publish state or events.
- Fixed semantic `getBy*` factories ignoring the `UiLocatorOptions` configured on their owning `TestLens`. Ordinary, semantic, and subsequently chained locators now share the same instance-scoped options; explicit locator options still take precedence.
- Fixed `NetworkDiagnostics.assertNoFailedRequests()` falsely passing when the current capture generation was never activated. Never-started, `OFF`, unsupported, and failed/in-progress starts now produce `NetworkAssertionError`; a successfully activated generation remains assertable after `stop()`.
- Fixed composed locator containment so descendant and `filterHas` queries cannot escape a parent subtree, including semantic locators and user XPath expressions beginning with `//`.

- Fixed a network confidentiality gap where the internal raw event buffer was correctly redacted by `events()` but `NetworkSummary.firstFailure()`, wait diagnostics, and `NetworkAssertionError` could still expose credentials, sensitive query values, fragments, headers, or throwable messages. Matching and correlation continue on raw session-local data; every public diagnostic result now receives an immutable snapshot protected by the effective central redaction policy.
- Fixed a structured-JSON redaction bypass where legal apostrophes or escaped quotes/backslashes inside a sensitive value could prevent the old quoted-pair matcher from recognizing the field. Valid JSON is now scanned structurally with bounded depth, whole sensitive values of every JSON type are replaced safely, and malformed fragments use a fail-closed tolerant fallback.
- Fixed auth-state origin isolation during restore. With origin validation enabled, Lens now preflights every storage entry, validates the browser origin after optional navigation and again before cookie mutation, and uses in-page atomic origin guards for storage clearing/writes. Redirects to SSO or another scheme/host/port are rejected before foreign-origin state is changed.
- Added an independent Gradle Wrapper consumer gate. It resolves release-transformed `0.2.0` artifacts only from an isolated Maven repository, exercises the main, React, JUnit 5 and TestNG public APIs, validates the resolved graph and Java 17 bytecode, and runs alongside the Maven clean-room consumer on JDK 17 and 21. Java 17 remains the minimum; Java 11 is not supported.
- Added an immutable, enabled-by-default `RedactionPolicy` shared by the logger, every sink, direct trace events, network diagnostics, the API overlay, reports, and failure-bundle text artifacts. Common structured credentials, sensitive URL parameters, JWT-shaped values, and caller-supplied literal secrets are masked before diagnostic fan-out; screenshots/video and replayable auth state remain outside the redaction boundary.
- Added runner-neutral polling page assertions through `expectPage()`: exact/contains URL and title checks use the assertion trace/HUD pipeline, observe the active window once per poll, keep URL matching raw and case-sensitive, and sanitize URL diagnostics.
- Added polling `UiExpect` assertions for collection count, DOM attributes, class tokens, computed CSS, selected/checked state, and DOM attachment. Every poll observes one fresh locator snapshot; assertion polling remains separate from recovery retry and does not mark a session flaky.
- Added lazy locator composition: scoped descendant lookup, visible-text/DOM-attribute/descendant filters, order-preserving collection stages, and count waits. Count polling observes fresh snapshots without being classified as recovery retry or flakiness.
- Added lazy semantic accessibility locators on the main `TestLens` facade for labels, placeholders, and alt text, plus browser-computed `UiLocator.accessibleName()`. Named role matching now uses WebDriver `getAccessibleName()` and `getAriaRole()` without falling back to element text or a partial in-library accessible-name algorithm.

- Added semantic `UiLocator` form and element actions: idempotent `check()`/`uncheck()` and `isChecked()` for native and ARIA controls, single-operation safe file upload, and explicit focus/scroll operations. Styled native controls activate only through their standard associated label; asynchronous state confirmation never repeats a click, and upload diagnostics do not expose local paths or file names.

### Added
- Added immutable `NetworkHudFilter` presets and URL rules for reducing raw network traffic in the HUD without changing capture, waits, summaries, trace, JSON, external log sinks, or failure evidence. Raw HUD entries now carry safe structured metadata and compact query-free messages.
- Added passive browser-network capture through Selenium 4.39 WebDriver BiDi. `BIDI` subscribes to request, completed-response, and fetch-error events; `AUTO` selects BiDi only when an active connection can be subscribed, while `MANUAL` remains the default and `PERFORMANCE_LOGS` remains unsupported. Capture now exposes requested/active modes, bounded event storage, dropped-event counts, redirect correlation, asynchronous waits, trace events, and failure-bundle summaries.
- Added automatic best-effort failure bundles for final `FAILED` sessions, including diagnostic/clean screenshots, context, trace diagnostics, safe runtime/configuration snapshots, network summary, optional page source/console, a versioned manifest, and deterministic ZIP packaging.
- Added runner-neutral recovery-retry observability with immutable per-session summaries, deterministic action/locator/exception grouping, lost-time accounting, configurable passed-outcome policies, JSON/HTML Flakiness sections, and propagation through the JUnit 5 and TestNG adapters.
- Added the published optional `selenium-test-lens-testng` module with an explicit per-invocation listener, factory configuration, current-invocation context, TestNG status mapping, and isolated retry/DataProvider/parallel lifecycle ownership.
- Added the published optional `selenium-test-lens-junit5` module with `TestLensExtension`, per-invocation WebDriver/Lens injection, passed/failed/aborted mapping, parallel-safe JUnit store isolation, and cleanup-safe driver ownership.
- Added `TestLens.finishSkipped(String)` so runner integrations can finalize aborted, assumed, or skipped tests as `SKIPPED` while retaining the common JSON/HTML and HUD-cleanup pipeline.

### Changed
- Reduced the accidental pre-1.0 binary surface from 230 types/1719 callables to 214 types/1653 callables. Recommended user APIs are unchanged; local reporters, locator result plumbing, unused plans/helpers, and the HTML escaper are now implementation-private. `BrowserScriptExecutor` is now explicitly classified as a supported low-level SPI, and the two previously deprecated no-op network-options callables were removed for the 0.2.0 line.
- Made facade finalization outcome explicit: `finishFailed(null)` now remains `FAILED`, and only failed finalization can request an automatic failure screenshot.
- Fixed `UiAssertionOptions.failFastOnMissingElement(true)` for the normal `UiLocator.expect(options)` path: genuinely missing required elements now fail on the first observation, while the default remains retryable. Missing elements still satisfy `toBeHidden`, and stale elements remain a distinct retryable state.
- Kept `MANUAL` as the default network mode. `BIDI` and `AUTO` now use an explicitly enabled WebDriver BiDi session without fallback; `PERFORMANCE_LOGS` remains `UNSUPPORTED`.
- Removed the previously deprecated, no-op `NetworkDiagnosticsOptions.attachToSession` accessor and builder method in 0.2.0. Network diagnostics are attached only through explicit `NetworkDiagnostics.attachToSession(...)` calls; failure-bundle finalization still snapshots the active network summary automatically.

### Removed
- Removed the three implementation-injection constructors of `JsOverlayDebug`; migrate to `JsOverlayDebug(WebDriver)` or `JsOverlayDebug(WebDriver, OverlayConfig)`. Removed the implementation-only `ApiCallActions` type and hid local assertion, business, locator, step, plan, script, and exporter plumbing. This intentional pre-1.0 break is part of 0.2.0.

## [0.1.0]

### Added
- Multi-module Maven structure.
- `selenium-test-lens-core` with the logging/event model, log sinks, log exporters, `BrowserScriptExecutor`, and `JsResources`.
- `selenium-test-lens-overlay` with browser runtime JavaScript resources and overlay bridge classes.
- `selenium-test-lens` runtime JAR with the public Selenium facade/actions, waits, guards, popup/blocking overlay helpers, target resolver, and Selenium factories/adapters.
- `selenium-test-lens-react` with React-safe helpers and the `ReactSupport` entrypoint.
- `selenium-test-lens-examples` with compile-checked examples.
- Runtime JavaScript resources for API overlay, Wait HUD, Highlight, Type hint, Scroll arrow, HUD panel, and Assertion badges.
- `TestLens.attach(existingDriver)` with native HUD/trace actions, waits, retryable assertions, collections, frames/windows, HTML Select, common pointer actions, and browser alerts.
- Failure-safe session finalization with reports, screenshots and evidence that coexist with JUnit, TestNG and Allure.

### Changed
- Migrated project naming from the historical helper codebase to Selenium Test Lens.
- Moved Java packages to `io.github.testlens`.
- Prepared the first public `0.1.0` API and Maven Central artifact set.
- Split core, overlay, main Selenium runtime, React extension, and examples responsibilities.
- Introduced `window.__uiTestLens` as the primary browser runtime namespace while preserving legacy aliases.

### Removed
- Removed direct dependencies on legacy utility classes.
- Removed RestAssured from the main artifact path.
- Removed Selenium dependency from the overlay module.
- Removed React dependency from the Selenium module.

### Notes
- Project is still pre-1.0.
- Public APIs may still change between 0.x releases.
- Central Publisher Portal publication remains a manual, reviewed operation.
- Legacy browser runtime aliases are still maintained for compatibility.

[Unreleased]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.7.1...HEAD
[0.7.1]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.7.0...v0.7.1
[0.7.0]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.6.0...v0.7.0
[0.6.0]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.5.2...v0.6.0
[0.5.2]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.5.1...v0.5.2
[0.5.1]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.5.0...v0.5.1
[0.5.0]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.4.0...v0.5.0
[0.4.0]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.3.1...v0.4.0
[0.3.1]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.3.0...v0.3.1
[0.3.0]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.2.0...v0.3.0
[0.2.0]: https://github.com/Test-Lens/selenium-test-lens/compare/v0.1.0...v0.2.0
[0.1.0]: https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.1.0

