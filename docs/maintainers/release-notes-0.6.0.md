# Selenium Test Lens 0.6.0 — Runtime Reliability & Automatic Page Health Guard

The [production release record](production-release-0.6.0.md) contains the pre-publication evidence. Release-specific
publication receipts are added only after actual publication.

## Overview

Selenium tests often wait for an element for the full timeout when the page never loaded, and then report a missing
element. 0.6.0 adds the **Automatic Page Health Guard**. When a lookup, wait or assertion misses, Test Lens checks
whether the page itself failed and ends the operation within milliseconds with a `PageHealthException` that names the
cause.

The release also makes reports accurate for failed waits, step durations and cancellations. It uses a monotonic clock
for timeouts and removes locale dependencies. 0.6.0 follows 0.5.2 directly.

## Automatic Page Health Guard

- Detects these failures:
  - browser error pages, such as "This site can't be reached" (`ERR_NAME_NOT_RESOLVED`, `ERR_CONNECTION_REFUSED`,
    `ERR_CERT_AUTHORITY_INVALID` and their Firefox equivalents);
  - HTTP 5xx main documents (500, 502, 503, 504);
  - TLS and proxy errors;
  - lost sessions and renderer crashes;
  - project-specific error signatures.
- Enabled by default. HTTP 4xx and 429 pages are report-only, because tests often open them on purpose.
- No extra WebDriver command when the page is fine. Probes run only while Test Lens is already polling, at most once
  per second and eight times per operation. They never refresh, retry or resubmit, and they need neither BiDi nor CDP.
- `PageHealthOptions` provides:
  - the modes `FAIL_FAST`, `REPORT_ONLY` and `DISABLED`;
  - per-category and per-HTTP-status policies;
  - a confidence threshold;
  - ignored URLs;
  - custom signatures and detectors.
- `lens.pageHealth()` provides:
  - `inspect()`, `check()` and `isHealthy()`;
  - `assertHealthy()`, `assertUnhealthy(category)` and `assertHttpStatus(status)`;
  - `AutoCloseable` scopes for expected errors.
- `PAGE HEALTH` events appear in the trace, HUD, HTML and JSON reports. URLs are sanitized, and visible page text is
  never reported.
- `PageHealthException` keeps the original timeout or lookup miss as its cause. WebDriver exceptions that already
  identify the problem, such as a lost session, are never replaced: the classification is attached as a suppressed
  exception. Cancellations are never classified.

## Bug fixes

- A timed-out or failing `OverlayWait` is no longer reported as passed, and it no longer appears twice in reports.
- `lens.step(...)` and `OverlayWait` durations are recorded instead of 0 ms.
- `ReactSelectHelper.pickByLabel(...)` honors interruption and its `timeoutMs` budget, instead of an extra fixed
  8-second window.
- Canceled `expect(...)` and `expectPage()` assertions stop before the next browser read. A canceled `OverlayWait`
  sends no further HUD commands.
- Durations and deadlines use a monotonic clock.
- Report CSS classes, HUD levels, image detection and locator prefixes no longer depend on the JVM locale.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the baselines. No dependency versions changed.
- The public API changed by additions only: 18 types and 134 callables, all `@since 0.6.0`.
- The same 0.6.0 JAR passed the binary compatibility matrix on Selenium **4.39.0, 4.40.0, 4.41.0, 4.45.0, 4.46.0,
  4.47.0, 4.51.0, 4.52.0 and 4.53.0**. The network code is unchanged since 0.5.2.
- **Behavior change.** Tests that open a broken page now fail earlier with `PageHealthException` instead of a locator
  timeout. Use `PageHealthMode.REPORT_ONLY` or `PageHealthOptions.disabled()` to keep the previous timing.

## Performance

- A successful lookup and click issues the same 15 WebDriver commands as in 0.5.2.
- A "This site can't be reached" page is detected in about 45 ms instead of after the 10-second timeout.

## Upgrade instructions

1. Update all Test Lens artifacts together to `0.6.0`.
2. Review tests that open error pages on purpose. For expected 5xx or network errors, use
   `lens.pageHealth().expectHttpStatus(...)` or `expect(category)`.

See [What's new in 0.6.0](https://test-lens.github.io/selenium-test-lens/0.6.0/whats-new-0.6.0/).

## Known limitations

- Only the main document is diagnosed. Failed images, XHR or fetch calls and iframes are not.
- Renderer crash detection was verified in Chrome only.
- In Firefox, certificate errors appear only with `acceptInsecureCerts=false`, because Selenium's `FirefoxOptions`
  accepts insecure certificates by default.
- A plain `driver.get(...)` is not intercepted. The guard diagnoses the page at the next Test Lens operation that
  misses.

## Links

- [Automatic Page Health Guard](https://test-lens.github.io/selenium-test-lens/0.6.0/features/page-health-guard/)
- [What's new in 0.6.0](https://test-lens.github.io/selenium-test-lens/0.6.0/whats-new-0.6.0/)
- [Changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md)
- [Maven Central](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.6.0)
