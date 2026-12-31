# What's new in 0.8.0: The whole test in one report

**Test Lens 0.8.0 shows the complete, chronological run of a test, whether its code uses Selenium, Test Lens or both.**
It follows 0.7.2 directly. Java 17 and Selenium 4.39.0 remain the baseline, and the public API changed by additions only.

Upgrading from 0.7.2? Read [Migrating from 0.7.2 to 0.8.0](migrating-0.7.2-to-0.8.0.md).

## Every WebDriver command, once

After `startSession` Test Lens records every WebDriver command of the attached driver: native Selenium, `PageFactory`,
`WebDriverWait` and `ExpectedConditions`, `Actions`, scripts, nested elements, Shadow DOM, decorated drivers, Lens
operations and Managed Auth State. No Page Object has to change, and recording sends no command of its own.

Each command has its target, start, duration and outcome, the API call and the code of the test it came from, and the
step that was open on the same thread. A command without a step stays without one. See
[WebDriver command history](observability/command-history.md).

## A report that follows the test

- Steps contain native Selenium actions and Lens operations in the order in which they started.
- A Selenium wait is one entry with its number of polls, and opens to the single commands. A lookup that found nothing
  while the wait went on is not shown as a failure.
- Commands of the HUD, of page health probes and of failure evidence are marked as Lens diagnostics.
- A time axis lists every command and browser event, with a search and filters for the origin, polls, errors and
  commands outside steps.
- With JUnit 5 and TestNG the report separates set-up, test body and tear-down, and shows the creation of the browser.

## FAST keeps the data

`ObservabilityMode.FAST` saves the live HUD, highlights and rendering. It no longer reduces a passed test to a summary.
`commandHistory(...)` and `traceRetention(...)` configure how much is kept, and the report counts what was dropped.

## Business assertions on HTTP responses

A click can end in HTTP 200 and still fail: the response carries a business error. A test can now wait for the
response to the request an action sends and assert on its status and its JSON content:

```java
try (NetworkResponseObservation observation = lens.network().observeResponse(
        NetworkRequestCriteria.of("POST", "/api/orders"))) {
    lens.locator(submitButton).click();
    NetworkObservedResponse response = observation.await(Duration.ofSeconds(10));
    response.assertStatus(200);
    response.json().assertValue("result", "OK").assertEmpty("validationErrors");
}
```

Request and response bodies are read through WebDriver BiDi data collectors on the connection the driver already has.
No CDP, proxy or script injection is involved, and no request is sent twice. Body capture is off by default. The
report shows bodies in a redacted form only, next to headers, query parameters and timing of each request; the
content an assertion works on stays in memory. A body that is missing, too large or unreadable never passes for an
empty one. See [Network bodies and response assertions](advanced/network-bodies.md).

## One more look after a timeout

`UiLocatorOptions.Builder.postTimeoutSampleDelay(Duration)` checks a timed-out Lens wait once more after a delay. The
report can then tell a wrong locator from an element that was slightly late. The wait fails exactly as before. The option
is disabled by default.

## Personal data in selectors

Tests often select elements by the data they look for. E-mail addresses and numbers with nine or more digits are now
removed from every selector, also inside exception messages. `RedactionPolicy.Builder.maskSelectorLiterals(true)`
removes all quoted literals and link texts. See [Redaction](observability/command-history.md#redaction).
