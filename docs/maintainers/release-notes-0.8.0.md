# Selenium Test Lens 0.8.0 — The whole test in one report

The [production release record](production-release-0.8.0.md) contains the certification evidence.

## Overview

0.8.0 records every WebDriver command of a session once, whichever API sent it, and shows the complete run of a test in
one report. It follows 0.7.2 directly. The public API changed by additions only.

## Command history

- Native Selenium, `PageFactory`, `WebDriverWait`, `Actions`, scripts, Shadow DOM, decorated drivers, Selenium Grid, Lens
  operations and Managed Auth State, without changes to Page Objects and without additional WebDriver commands.
- Every command has a target, start, duration, outcome, origin, the API call, the calling code and its step.
- The polls of a Selenium wait are one entry that opens to its commands.
- If a driver cannot be observed completely, the report states the reason and what is missing.

## Reports

- Set-up, test and tear-down phases with JUnit 5 and TestNG, native actions between Lens operations, and a time axis of
  all commands with filters and a search.
- The page stores each command once and builds lists when they are opened.

## Network bodies and response assertions

- `NetworkDiagnostics.observeResponse(...)` waits for the response to the request a UI action sends. The test asserts
  the HTTP status and, separately, the JSON content, so a business error inside an HTTP 200 fails the test.
- Request and response bodies are read through WebDriver BiDi data collectors on the existing connection. No CDP,
  proxy or script injection, and no request is sent again. Body capture is off by default.
- Reports, trace JSON, logs and Failure Bundles hold only a redacted form (`RedactionPolicy.redactPayload` with
  `PayloadRedactionRules`). Content that cannot be made safe is withheld with a reason. The content assertions use
  stays in memory.
- The report shows headers, query parameters, bodies, timing and the capture status for each request.

## Other changes

- `ObservabilityMode.FAST` saves the live presentation and keeps the data.
- `UiLocatorOptions.Builder.postTimeoutSampleDelay(Duration)` checks a timed-out wait once more. Disabled by default.
- Session ids, access keys and command parameters are removed from the exception messages of Selenium. Earlier versions stored them.
- E-mail addresses and long numbers are removed from selectors; `maskSelectorLiterals(true)` removes all literals.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed. The newest
  verified Selenium version is 4.55.0.
- The new API is marked `@since 0.8.0`.
- During a session `getCommandExecutor()` returns a forwarding executor. Casts to `HttpCommandExecutor` keep working. See
  [Migrating from 0.7.2 to 0.8.0](https://test-lens.github.io/selenium-test-lens/0.8.0/migrating-0.7.2-to-0.8.0/).

## Known limitations

- Commands before `startSession` and after the end of the session are not recorded.
- The Appium client and drivers without a common command executor are observed through `observeDriver()` only.
- A driver that another tool redirects to a different driver, as the BrowserStack SDK does with a driver in a static
  field, cannot be observed. The report says so.
- WebDriver BiDi has no URL filter for data collectors. With body capture on, the browser holds every body of the
  selected browsing contexts up to the size limit until Test Lens releases it. Only the final response of a redirect
  chain has a body. Body capture was verified with local Chrome 159 and Firefox 162 and with Chrome through Selenium
  Grid 4.53.0; a remote end without data collectors was simulated in unit tests only.
- No run against BrowserStack was made. See the
  [qualification scenario](browserstack-qualification-0.8.0.md).
