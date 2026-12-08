# Automatic Page Health Guard

Module: `selenium-test-lens-selenium`<br>
Package: `io.github.testlens.selenium.health`<br>
API level: **User API** (custom detectors and snapshots: **Advanced**)<br>
Since: **0.6.0**

When a page never loaded, a Selenium test usually waits for the full element timeout and then reports a missing
element. A DNS failure, a refused connection, an expired certificate or an HTTP 503 looks exactly like a broken
locator.

The Page Health Guard recognizes these situations while Test Lens is already waiting. It stops the operation with a
`PageHealthException` that names the real cause. It is enabled by default and needs no configuration.

## The problem it solves

A test opens the checkout page while the application server is down. Chrome shows its own error page:

```text
This site can't be reached
127.0.0.1 refused to connect.
ERR_CONNECTION_REFUSED
```

Without the guard, `lens.locator(By.id("submit")).click()` polls for the full locator timeout, for example 10 seconds,
and then fails with a timeout that mentions only the selector. With the guard, the same call fails within
milliseconds of the first missed lookup:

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

![Chrome showing "This site can't be reached" with ERR_CONNECTION_REFUSED](../assets/media/page-health-guard/chrome-site-cannot-be-reached.png)

The HTML report of the same session records one `PAGE HEALTH FAILURE` event, followed by the terminal failure that
carries the exception message:

![HTML report with the PAGE HEALTH FAILURE event and the terminal failure](../assets/media/page-health-guard/html-report-page-health-failure.png)

The screenshots and the exception message above come from a real headless Chrome 158 run of
`PageHealthMediaCaptureIT` against a closed local port. They are not mock-ups.

Since 0.7.0 the report explains a page-health failure at the top, in **Why it failed**: the unhealthy page, the
operation that was stopped early, the category, confidence, detection source and page URL. The events above remain in
the timeline under **Technical details**. This screenshot comes from a real Chrome 158 run against a local HTTP 503
page:

![0.7.0 HTML report explaining an HTTP 503 page-health failure](../assets/media/reports-0.7.0/page-health-light.png)

The browser integration test suite verifies this scenario in Chrome and Firefox against a local server. The measured
detection times are listed in [Verified scenarios](#verified-scenarios).

## How it works

- **No cost when the page is fine.** The guard does nothing while operations succeed. A locator found on the first
  attempt issues exactly the same WebDriver commands as with the guard disabled.
- **Checks only on misses.** When a lookup, wait or assertion misses and is about to poll again, the guard may run one
  JavaScript probe in the current browsing context. It also checks once before an operation reports a timeout.
- **Bounded.** Probes are throttled to one per `probeInterval` (default 1 second) for each Test Lens instance, and an
  operation runs at most `maxProbesPerOperation` probes (default 8). Probes respect the operation deadline and are
  skipped when the thread is interrupted or the Test Lens session has finished.
- **Read-only.** The probe never switches windows or frames. It never refreshes, retries, navigates or resubmits
  anything. A detected problem ends the operation and does not change what the browser shows.
- **Works without BiDi or CDP.** Detection uses standard WebDriver JavaScript execution, the browser's own error page
  markers and the Navigation Timing `responseStatus` of the main document. A BiDi-enabled driver gives the same
  results.
- **Isolated.** Each `TestLens` instance has its own guard, options, scopes and history. Nothing is stored in static
  state. Parallel sessions and several lenses sharing one driver do not affect each other.

## Detection sources and confidence

| Source | Example | Confidence |
| --- | --- | --- |
| `BROWSER_ERROR_CODE` | Chrome `ERR_NAME_NOT_RESOLVED`, Firefox `dnsNotFound` | `CONFIRMED` |
| `BROWSER_INTERNAL_URL` | `chrome-error://chromewebdata/`, `about:neterror`, `about:certerror` | `CONFIRMED` or `HIGH` |
| `MAIN_DOCUMENT_HTTP_STATUS` | The main document was served with HTTP 503 | `CONFIRMED` |
| `WEBDRIVER_EXCEPTION` | Session lost, renderer crashed, Firefox "Reached error page" | `CONFIRMED` |
| `DOM_SIGNATURE` | A visible element matched a configured `PageHealthSignature` | `HIGH` by default |
| `CUSTOM_DETECTOR` | Your `PageHealthDetector` returned a diagnosis | Set by the detector |
| `PAGE_TITLE`, `VISIBLE_TEXT` | A short page whose title or first line reads "502 Bad Gateway" | `SUSPECTED` |

By default only `CONFIRMED` and `HIGH` evidence can stop a test (`failFastConfidence(HIGH)`). `SUSPECTED` evidence is
recorded as a warning.

Text heuristics apply only when the text dominates the page: it must be the title or begin a short page. A
documentation page that discusses "502 Bad Gateway", a hidden element, a validation message or a sample of browser
error markup does not trigger the guard.

## Categories and default policies

| Default policy | Categories |
| --- | --- |
| `FAIL_FAST` | `DNS_ERROR`, `NETWORK_ERROR`, `CONNECTION_ERROR`, `CONNECTION_TIMEOUT`, `TLS_ERROR`, `CERTIFICATE_ERROR`, `PROXY_ERROR`, `GATEWAY_ERROR` (502, 504), `HTTP_SERVER_ERROR` (500 and other 5xx), `SERVICE_UNAVAILABLE` (503), `BROWSER_ERROR`, `BROWSER_CRASH`, `SESSION_LOST`, `CUSTOM_ERROR`, `UNKNOWN_PAGE_ERROR` |
| `REPORT_ONLY` | `HTTP_CLIENT_ERROR` (4xx such as 403 and 404), `RATE_LIMITED` (429), `APPLICATION_ERROR` |

Client errors are report-only by default, because many tests open a 404 or 403 page on purpose. Policies apply in this
order:

1. An HTTP status policy.
2. A category policy.
3. The category default.

`IGNORE` suppresses both the failure and the report.

## Modes

| Mode | Behavior |
| --- | --- |
| `FAIL_FAST` (default) | Diagnoses with a `FAIL_FAST` policy and sufficient confidence end the operation with `PageHealthException`. Everything else is reported. |
| `REPORT_ONLY` | Nothing is stopped. Operations keep their usual timeout behavior and the diagnosis appears in the trace and reports. |
| `DISABLED` | No probes and no events. Explicit calls such as `lens.pageHealth().inspect()` still work. |

## Configuration

```java
TestLens lens = TestLens.attach(driver, TestLensOptions.builder()
        .pageHealth(PageHealthOptions.builder()
                .mode(PageHealthMode.FAIL_FAST)
                .httpStatusPolicy(404, PageHealthPolicy.FAIL_FAST)
                .policy(PageHealthCategory.RATE_LIMITED, PageHealthPolicy.IGNORE)
                .ignoreUrl("/error-tests/")
                .probeInterval(Duration.ofMillis(500))
                .build())
        .build());
```

Turn the guard off for a suite with `.pageHealth(PageHealthOptions.disabled())`. To migrate gradually, use
`.mode(PageHealthMode.REPORT_ONLY)` first and review the reports.

| Option | Default | Meaning |
| --- | --- | --- |
| `mode` | `FAIL_FAST` | Global mode. |
| `policy(category, policy)` | Category default | Per-category policy. |
| `httpStatusPolicy(status, policy)` | None | Policy for one HTTP status from 400 to 599. Takes precedence over category policies. |
| `failFastConfidence` | `HIGH` | Minimum confidence that can stop a test. |
| `probeInterval` | 1 second | Minimum time between probes of one Test Lens instance. The minimum allowed value is 50 ms. |
| `maxProbesPerOperation` | 8 | Upper bound on probes during one operation. |
| `ignoreUrl(fragment)` | None | Pages whose URL contains the fragment are never diagnosed. |
| `signature(PageHealthSignature)` | None | Project-specific error page signature. |
| `detector(PageHealthDetector)` | None | Custom detector. |
| `disableDetector(name)` | None | Turns off a built-in or custom detector by name. |
| `applicationErrorSignatures(boolean)` | `false` | Enables generic application error heuristics such as "Whitelabel Error Page". These diagnoses are `SUSPECTED` and report-only. |

## Expected errors and temporary overrides

Tests that verify error pages declare the expected state. Scopes are `AutoCloseable` and restore the previous
configuration when closed, also after an exception, out of order or when closed twice.

```java
driver.get(baseUrl + "/missing-page");
lens.pageHealth().assertHttpStatus(404);

driver.get(baseUrl + "/maintenance");
try (PageHealthScope expected = lens.pageHealth().expectHttpStatus(503)) {
    lens.locator(By.id("retry-later")).waitUntilVisible();
}

try (PageHealthScope relaxed = lens.pageHealth().withMode(PageHealthMode.REPORT_ONLY)) {
    // exploratory steps
}
```

An expectation never proves anything by itself. Use `assertUnhealthy(category)` or `assertHttpStatus(status)` to check
the real state. An expected HTTP status does not hide a different problem, such as a lost session.

Other scopes include `expect(category, ...)`, `withPolicy(category, policy)` and `withoutDetector(name)`.

## Explicit checks

| Method | Result |
| --- | --- |
| `inspect()` | Runs one probe and returns the diagnosis. Never throws. Works in every mode. |
| `check()` | Like `inspect()`, but throws `PageHealthException` when the configured policy says `FAIL_FAST`, regardless of the global mode. |
| `isHealthy()` | `true` only for `HEALTHY`. `UNKNOWN` is not healthy. |
| `assertHealthy()` | Throws `PageHealthException` for `UNHEALTHY` and `AssertionError` for `UNKNOWN`. |
| `assertUnhealthy(category)` | Throws `AssertionError` unless the page is unhealthy with that category. |
| `assertHttpStatus(status)` | Throws `AssertionError` unless the browser reports that main-document status. |
| `lastDiagnosis()` | The most recent diagnosis of this Test Lens instance, if any. |

A diagnosis has three states:

- `HEALTHY`;
- `UNHEALTHY`;
- `UNKNOWN`, which means the probe could not run, for example because JavaScript execution failed. `UNKNOWN` never
  stops a test, and the original timeout is kept.

## Custom signatures and detectors

```java
PageHealthOptions options = PageHealthOptions.builder()
        .signature(PageHealthSignature.builder("maintenance")
                .category(PageHealthCategory.SERVICE_UNAVAILABLE)
                .visibleSelector("#maintenance-banner")
                .titleContains("maintenance")
                .build())
        .detector(snapshot -> snapshot.title().startsWith("Login required")
                ? Optional.of(PageHealthDiagnosis.unhealthy(PageHealthCategory.CUSTOM_ERROR,
                        PageHealthConfidence.HIGH, PageHealthSource.CUSTOM_DETECTOR)
                        .summary("Session expired").build())
                : Optional.empty())
        .build();
```

All conditions of a signature must match. Visible-selector checks run inside the same probe script. Detectors receive
an immutable `PageHealthSnapshot` and must not call WebDriver. An exception thrown by a detector is ignored.

The built-in detector names are available as constants in `PageHealthOptions`:

- `BROWSER_ERROR_PAGE_DETECTOR`;
- `MAIN_DOCUMENT_STATUS_DETECTOR`;
- `INFRASTRUCTURE_SIGNATURES_DETECTOR`;
- `APPLICATION_SIGNATURES_DETECTOR`.

## Reports, trace and exceptions

- **Fail-fast.** A fail-fast diagnosis produces one `PAGE HEALTH FAILURE` event and the operation fails with
  `PageHealthException`. Assertions record one failed result, "Assertion ended by Page Health Guard", and never a
  passed one.
- **Report-only.** A report-only diagnosis produces one `PAGE HEALTH WARNING` event per document.
- **Expected.** Expected diagnoses produce a `PAGE HEALTH EXPECTED` event.
- **Event details.** Events appear in the trace, the HUD and the HTML and JSON reports. Their `pageHealth*` metadata
  includes the decision, category, confidence, source, HTTP status, browser error code, sanitized URL, title,
  operation and locator.
- **WebDriver exceptions.** See [Exception propagation](#exception-propagation).

Reports are sanitized:

- query strings, fragments and user information are removed from URLs, and the configured `RedactionPolicy` is
  applied;
- titles are shortened to 120 characters;
- visible page text is used only for classification and is never written to reports.

## Exception propagation

The guard ends an operation early only with a fail-fast diagnosis. In every other case the operation fails or
succeeds exactly as it did in 0.5.2. The table lists what the test receives in each situation.

| Situation | Exception thrown to the test | Original exception |
| --- | --- | --- |
| A locator lookup misses on an unhealthy page, including inside `waitUntil` | `PageHealthException` | The last lookup miss, for example `NoSuchElementException`, is the `cause` |
| A lookup, assertion or page wait reaches its final failure on an unhealthy page | `PageHealthException` | The timeout or other failure that would have been thrown is the `cause` |
| An assertion or `waitUntil` condition does not hold on an unhealthy page | `PageHealthException`; an assertion records one failed result | None exists; the `cause` is `null` |
| Report-only, expected or ignored diagnosis | The original exception, unchanged | Unchanged |
| A WebDriver exception already identifies the problem, such as a lost session or a crashed renderer | The original WebDriver exception, unchanged (wrapped in `UiLocatorException` by locator actions, as in 0.5.2) | Kept. The diagnosis is reported as `CLASSIFIED` and attached as a suppressed `PageHealthException`. No extra probe runs. |
| `driver.get(...)` fails, for example with a Firefox certificate error | The WebDriver exception, unchanged; navigation is not intercepted | Unchanged; the next Test Lens operation that misses diagnoses the page |
| The thread is interrupted, or the failure is caused by `InterruptedException` | The original failure, unchanged; the interrupt flag is kept | Unchanged; no probe, classification or event |
| The probe itself fails | The original exception, unchanged | Unchanged; the diagnosis is `UNKNOWN` |

- **Retries.** A `PageHealthException` is final for the operation. Locator recovery retries, assertion polling and
  wait polling stop at once. A retry of the whole test by the test runner is not affected.
- **Locator actions.** A `PageHealthException` from a locator action is thrown as is, not wrapped in
  `UiLocatorException`.
- **Catching it.** `PageHealthException` is a `RuntimeException`. Use `diagnosis()`, `category()`, `operation()`,
  `target()` and `elapsed()` to inspect it. Only Test Lens creates it.

## Where the guard runs

The guard runs inside the operations Test Lens already performs:

- `UiLocator` lookups and actions;
- `waitUntil` and `waitUntilCount`;
- `expect()` and `expectPage()` assertions;
- `OverlayWait`;
- page waits.

Page waits classify the page once before they time out. A plain `driver.get(...)` is not intercepted. The guard
diagnoses the page at the next Test Lens operation that misses.

## Browser behavior

- **Chrome** loads its internal error page at `chrome-error://chromewebdata/`. Navigation to an unreachable host may
  throw `WebDriverException: unknown error: net::ERR_...` from `driver.get`. The next Test Lens operation then
  identifies the cause.
- **Firefox** throws `Reached error page: about:neterror?...` from `driver.get` for network errors and shows
  `about:neterror` or `about:certerror`.
- **Certificate errors and `acceptInsecureCerts`.** Selenium's `FirefoxOptions` accepts insecure certificates by
  default. With that setting the page loads normally and is healthy. Certificate errors appear only when
  `acceptInsecureCerts` is `false`.

## Verified scenarios

`PageHealthGuardBrowserIT` runs these scenarios in headless Chrome and Firefox against a local HTTP and HTTPS fixture.
No public internet access is involved.

| Scenario | Chrome | Firefox |
| --- | --- | --- |
| DNS failure (`.invalid` host) | `DNS_ERROR`, 42 ms | `DNS_ERROR`, 33 ms |
| Connection refused | `CONNECTION_ERROR`, 44 ms | `CONNECTION_ERROR`, 22 ms |
| Empty response | `CONNECTION_ERROR`, 38 ms | `CONNECTION_ERROR`, 24 ms |
| TLS handshake never answered | `CONNECTION_TIMEOUT`, 43 ms | `CONNECTION_TIMEOUT`, 34 ms |
| Untrusted certificate | `CERTIFICATE_ERROR`, 53 ms | `CERTIFICATE_ERROR`, 39 ms (`acceptInsecureCerts=false`) |
| TLS protocol error | `TLS_ERROR`, 68 ms | `TLS_ERROR`, 84 ms |
| HTTP 500, 502, 503, 504 | Fail-fast, under 40 ms | Fail-fast, under 30 ms |
| HTTP 403, 404, 429 | Report-only, original timeout | Report-only, original timeout |
| Lost session | Original exception kept, `SESSION_LOST` recorded | Same |
| Renderer crash (`chrome://crash`) | `BROWSER_CRASH` recorded | Not verified (no deterministic trigger) |
| Custom signature, SPA error after load | Fail-fast | Fail-fast |
| Documentation page about errors, sample error markup, hidden error text, broken image, failed API call, iframe 404 | No diagnosis, ordinary timeout | Same |
| Redirect to a healthy page, redirect to a 503 page | Healthy, fail-fast | Same |
| Transient 503 | Fail-fast after exactly one request, no refresh | Same |
| Shared driver, parallel sessions, another tab with an error | Isolated | Isolated |

All timings were measured from the start of the Test Lens operation, with a 10-second locator timeout.

### Selenium Grid

`PageHealthGridIT` runs the guard through `RemoteWebDriver` against a local Selenium Grid 4.53.0 standalone server.
Each scenario passed in both Chrome 158 and Firefox 161.

| Scenario | Result |
| --- | --- |
| `RemoteWebDriver` without BiDi or CDP, real browser error page | `CONNECTION_ERROR` (`CONFIRMED`, `BROWSER_ERROR_CODE`), Chrome 92 ms, Firefox 63 ms |
| `RemoteWebDriver` with BiDi, HTTP 503 | `SERVICE_UNAVAILABLE` from `MAIN_DOCUMENT_HTTP_STATUS`, Chrome 97 ms, Firefox 95 ms |
| Healthy page, 10 clicks | The same 150 WebDriver commands with the guard enabled and disabled |
| Missing element on a healthy page | Original `TimeoutException` after the full timeout, no page health event |
| Expected HTTP 404 in a scope | `assertHttpStatus(404)` passes, no fail-fast |
| Two parallel Grid sessions | The broken session fails with `CONNECTION_ERROR`; the healthy one records no event |
| Session deleted on the Grid | `NoSuchSessionException` kept, `SESSION_LOST` attached and reported |

BrowserStack was not run.

## Known limitations

- Resources other than the main document are not diagnosed: failed images, scripts, XHR or fetch calls, and iframes
  are ignored on purpose. Use [network diagnostics](../advanced/network.md) for those.
- The main-document HTTP status relies on the Navigation Timing `responseStatus` attribute. Browsers without it can
  still detect browser error pages and signatures.
- The probe inspects the current browsing context only. If the test switched into a frame, the frame is inspected and
  the diagnosis is marked `Scope: current frame`.
- Renderer and tab crash detection depends on the exception message the driver returns. It was verified in Chrome
  only.
- Generic application error heuristics are opt-in and never stop a test without an explicit confidence override.

## Related pages

- [Waiting](../elements/waiting.md)
- [Assertions](../elements/assertions.md)
- [Configuration reference](../reference/configuration.md)
- [Network diagnostics](../advanced/network.md)
- [Trace](../observability/trace.md)
