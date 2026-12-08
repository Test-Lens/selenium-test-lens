# What's new in 0.6.0: Runtime Reliability & Automatic Page Health Guard

**Test Lens 0.6.0 stops tests from waiting for elements on pages that never loaded, and it reports waits, steps and
cancellations as they really happened.** It follows 0.5.2 directly. Java 17 and Selenium 4.39.0 remain the baseline.
Existing public signatures are unchanged.

## Automatic Page Health Guard

Selenium tests often fail with "element not found" after a full timeout when the real problem is the page itself:

- "This site can't be reached";
- a refused connection;
- an expired certificate;
- an HTTP 503 from a gateway;
- a crashed browser tab.

The new [Automatic Page Health Guard](features/page-health-guard.md) recognizes these cases while Test Lens is already
waiting. It ends the operation within milliseconds with a `PageHealthException` that names the cause:

```text
Unhealthy page detected: ERR_CONNECTION_REFUSED (CONNECTION_ERROR)
State: UNHEALTHY
Category: CONNECTION_ERROR
Confidence: CONFIRMED
Browser error code: ERR_CONNECTION_REFUSED
Detected signature: chrome-error://chromewebdata/ ERR_CONNECTION_REFUSED
Detection source: BROWSER_ERROR_CODE
URL: http://127.0.0.1:52453/checkout
Page title: 127.0.0.1
Summary: The browser displays its internal error page (ERR_CONNECTION_REFUSED)
Operation: locator.resolve
Locator: Submit button (By.id: submit)
Elapsed time: 48 ms
```

- **Enabled by default with no configuration.** Network, DNS, TLS, certificate, proxy, gateway and HTTP 5xx failures
  stop the operation. HTTP 4xx and 429 pages are reported without stopping the test, because tests often open them on
  purpose.
- **Works where you already wait.** It covers locator lookups and actions, `waitUntil...`, `expect()` and
  `expectPage()` assertions, `OverlayWait` and page waits.
- **Costs nothing when the page is fine.** A lookup that succeeds issues exactly the same WebDriver commands as in
  0.5.2. Probes run only while Test Lens is already polling. They are throttled and bounded, never refresh or retry,
  and work without BiDi or CDP.
- **Configurable per suite, category, HTTP status and scope:**

  ```java
  TestLensOptions.builder().pageHealth(PageHealthOptions.builder()
          .mode(PageHealthMode.REPORT_ONLY)             // or FAIL_FAST (default) / DISABLED
          .httpStatusPolicy(404, PageHealthPolicy.FAIL_FAST)
          .signature(PageHealthSignature.builder("maintenance")
                  .visibleSelector("#maintenance-banner").build())
          .build());

  try (PageHealthScope expected = lens.pageHealth().expectHttpStatus(503)) {
      // a test that verifies the maintenance page
  }
  lens.pageHealth().assertHttpStatus(404);
  ```

- **Visible in every report.** `PAGE HEALTH FAILURE`, `WARNING` and `EXPECTED` events appear in the trace, HUD, HTML
  and JSON reports with category, confidence, detection source, HTTP status, browser error code and a sanitized URL.
  Query strings, fragments, user information and visible page text are never written to reports.

## Runtime Reliability

- **Cancellation is honored.** An interrupted thread now stops before the next browser command in these places:
  - `expect(...)` and `expectPage()` assertions;
  - `OverlayWait`;
  - `ReactSelectHelper.pickByLabel(...)`.

  Each of them preserves the interrupt flag and reports one failed result instead of polling until its deadline.
- **Monotonic clock.** Durations and deadlines of these operations use a monotonic clock:
  - waits, assertions, locator waits and steps;
  - `ReactSelectHelper`;
  - the API modal timing.

  System clock adjustments can no longer shorten or extend a timeout or produce negative durations. Event timestamps
  still use the wall clock.
- **Locale independence.** Under a Turkish or any other default locale, report CSS classes, HUD level names, image
  type detection, React locator prefixes and tooling checks behave the same as under English.

## Reporting Accuracy

- A timed-out or failing `OverlayWait.until(...)` is no longer reported as passed. Its single terminal event carries
  the real outcome, so traces, HTML and JSON reports no longer show the same wait as both failed and passed.
- `lens.step(...)` and `OverlayWait` record their real duration instead of 0 ms.
- An assertion ended by an unhealthy page records exactly one failed result and no passed event.

## React Integration

`ReactSelectHelper.pickByLabel(...)` now confirms the selection within the remaining `timeoutMs` budget. Previously it
used an additional fixed 8-second window per attempt. It stops immediately when the test thread is interrupted. The
hidden value is still evaluated at least once.

## Compatibility

- **Baselines.** Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- **API.** The public API manifest shows additions only. 18 public types and 134 public callables were added, all marked
  `@since 0.6.0`, and no existing public signature changed or was removed. See the
  [public API catalog](reference/public-api-catalog.md).
- **Default behavior change.** The Page Health Guard is enabled by default. A test that opens a broken page, for
  example a DNS failure or an HTTP 503, now fails earlier with `PageHealthException` (a `RuntimeException`). In 0.5.2
  it failed later with a locator timeout. To keep the 0.5.2 behavior for a suite, use
  `PageHealthOptions.builder().mode(PageHealthMode.REPORT_ONLY)` or `PageHealthOptions.disabled()`. See the
  [upgrade guide](#upgrade-guide).
- **Exception propagation.** A detected failure ends the operation with `PageHealthException`. Its cause is the
  original timeout or lookup miss. A WebDriver exception that already identifies the problem, such as a lost
  session, is never replaced: the classification is recorded in reports and attached as a suppressed exception. A
  cancellation is never classified. See [Exception propagation](features/page-health-guard.md#exception-propagation).
- **Verified browsers.** The Page Health browser suite passed in headless Chrome 158 and Firefox 161 on Windows with
  Java 21. For release-specific verification results, see the
  [0.6.0 release evidence](maintainers/production-release-0.6.0.md). See also the
  [Selenium compatibility policy](selenium-compatibility.md).

## Performance

The acceptance criteria were written down before measurement. See the
[performance campaign](maintainers/page-health-guard-performance-0.6.0.md).

- **Success path.** A successful lookup and click issues 15 WebDriver commands in 0.5.2, with the guard disabled and
  with the guard enabled, in Chrome and Firefox. The guard adds no command.
- **Wall time.** Differences in median and p95 time per operation are within measurement noise.
- **Detection.** A "This site can't be reached" page is detected in about 45 ms (median), instead of after the
  10-second locator timeout.
- **Healthy-page misses.** While an element is missing on a healthy page, the guard runs at most one probe per second.
  Each probe takes about 10 to 12 ms.

## Code Quality & Maintainability

- **Formatting.** 105 production source files with lines longer than 400 characters were reformatted with
  google-java-format (AOSP style) in a separate formatting-only commit. Three independent checks prove that the change
  is behavior-neutral:
  - a token-level verifier;
  - a bytecode comparison of 1215 classes;
  - the full test suite.

  See [source formatting](maintainers/code-formatting-0.6.0.md).
- **Comments.** Remaining Polish source comments were translated to English. User-visible strings, such as cookie
  banner keywords, are unchanged on purpose.
- **Audit.** Each reliability defect found in the [runtime reliability audit](maintainers/runtime-reliability-audit-0.6.0.md)
  is covered by a regression test that fails on 0.5.2.

## Upgrade guide

1. Update all Test Lens artifacts together to `0.6.0`:

   ```xml
   <dependency>
       <groupId>io.github.test-lens</groupId>
       <artifactId>selenium-test-lens</artifactId>
       <version>0.6.0</version>
       <scope>test</scope>
   </dependency>
   ```

   Use the same version for `selenium-test-lens-junit5`, `selenium-test-lens-testng`, `selenium-test-lens-allure` and
   `selenium-test-lens-react`.

2. Run the suite. Tests that previously timed out on broken pages now fail earlier with `PageHealthException`. The
   message names the cause.
3. Review tests that open error pages on purpose. HTTP 4xx and 429 pages are report-only by default and need no
   change. For an expected 5xx or network error, wrap the steps in
   `lens.pageHealth().expectHttpStatus(...)` or `expect(category)`, and assert it with `assertHttpStatus(...)` or
   `assertUnhealthy(...)`.
4. If code catches `UiLocatorException` or `TimeoutException` to handle an unavailable page, either catch
   `PageHealthException` as well or configure `REPORT_ONLY` for that suite.
5. To adopt the guard gradually, start with `PageHealthMode.REPORT_ONLY` and review the `PAGE HEALTH WARNING` events in
   the reports.

No test-source migration is required for code that does not rely on broken pages.

## Known limitations

- The guard checks the main document only. Failed images, scripts, XHR or fetch calls and iframes are not diagnosed.
  Use [network diagnostics](advanced/network.md) for those.
- The HTTP status of the main document comes from the Navigation Timing `responseStatus` attribute. Browsers without
  it still detect browser error pages and signatures.
- The probe inspects the current browsing context and never switches windows or frames.
- Renderer and tab crash detection was verified in Chrome only.
- Selenium's `FirefoxOptions` accepts insecure certificates by default, so certificate errors appear in Firefox only
  with `acceptInsecureCerts=false`.
- A plain `driver.get(...)` is not intercepted. The guard diagnoses the page at the next Test Lens operation that
  misses.
- Generic application error heuristics, such as "Whitelabel Error Page", are opt-in and report-only.

## Links

- [Automatic Page Health Guard](features/page-health-guard.md)
- [Changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md)
- [Getting started](getting-started.md)
- [Configuration reference](reference/configuration.md#pagehealthoptions)
- [Public API catalog](reference/public-api-catalog.md)
- [Maven Central](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.6.0)
- [What's new in 0.5.2](whats-new-0.5.2.md)
