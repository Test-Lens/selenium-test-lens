<p align="center">
  <img src="docs/assets/brand/test-lens-logo-horizontal.png" alt="Test Lens" width="720">
</p>

# Test Lens

**Test Lens for Selenium is an observability and failure-evidence layer for Selenium WebDriver.** It works with the driver your test framework already owns: it makes interactions visible, records structured diagnostics, exposes recovery retries, and preserves useful evidence when a test fails.

| Version | Status | Maven Central | Documentation | GitHub Release |
|---|---|---|---|---|
| `0.8.0` | Current release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.8.0) | [Documentation - 0.8.0](https://test-lens.github.io/selenium-test-lens/0.8.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.8.0) |
| `0.7.2` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.7.2) | [Documentation - 0.7.2](https://test-lens.github.io/selenium-test-lens/0.7.2/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.7.2) |
| `0.7.1` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.7.1) | [Documentation - 0.7.1](https://test-lens.github.io/selenium-test-lens/0.7.1/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.7.1) |
| `0.7.0` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.7.0) | [Documentation - 0.7.0](https://test-lens.github.io/selenium-test-lens/0.7.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.7.0) |
| `0.6.0` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.6.0) | [Documentation - 0.6.0](https://test-lens.github.io/selenium-test-lens/0.6.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.6.0) |
| `0.5.2` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.5.2) | [Documentation - 0.5.2](https://test-lens.github.io/selenium-test-lens/0.5.2/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.5.2) |
| `0.5.1` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.5.1) | [Documentation — 0.5.1](https://test-lens.github.io/selenium-test-lens/0.5.1/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.5.1) |
| `0.5.0` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.5.0) | [Documentation — 0.5.0](https://test-lens.github.io/selenium-test-lens/0.5.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.5.0) |
| `0.4.0` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.4.0) | [Documentation — 0.4.0](https://test-lens.github.io/selenium-test-lens/0.4.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.4.0) |
| `0.3.1` | Previous release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.3.1) | [Documentation — 0.3.1](https://test-lens.github.io/selenium-test-lens/0.3.1/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.3.1) |
| `0.3.0` | Historical release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.3.0) | [Documentation — 0.3.0](https://test-lens.github.io/selenium-test-lens/0.3.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.3.0) |
| `0.2.0` | Historical release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.2.0) | [Documentation — 0.2.0](https://test-lens.github.io/selenium-test-lens/0.2.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.2.0) |
| `0.1.0` | Historical release | [Artifact](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.1.0) | [Documentation — 0.1.0](https://test-lens.github.io/selenium-test-lens/0.1.0/) | [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.1.0) |

**Test Lens 0.8.0 shows the whole test, whichever API it uses.** Every WebDriver command of a session is recorded once, whether it comes from native Selenium, `PageFactory`, `WebDriverWait`, `Actions` or Test Lens, and appears in the step that sent it and on one time axis. No Page Object has to change. [What is new in 0.8.0](docs/whats-new-0.8.0.md).

Install release 0.8.0 (Java 17 or newer):

```xml
<dependency>
    <groupId>io.github.test-lens</groupId>
    <artifactId>selenium-test-lens</artifactId>
    <version>0.8.0</version>
</dependency>
```

Keep Selenium as an explicit, consumer-owned dependency.

```java
WebDriver driver = createExistingFrameworkDriver();
TestLens lens = TestLens.attach(driver);
try {
    lens.startSession("save profile");
    driver.get(applicationUrl);
    lens.locator(By.id("save"), "Save profile").click();
    lens.locator(By.id("status"), "Save status").expect().toBeVisible();
    lens.finishPassed();
} catch (RuntimeException | Error failure) {
    lens.finishFailed(failure);
    throw failure;
} finally {
    driver.quit();
}
```

[Product overview](https://test-lens.github.io/selenium-test-lens/0.8.0/) · [Getting started](https://test-lens.github.io/selenium-test-lens/0.8.0/getting-started/) · [What's new in 0.8.0](https://test-lens.github.io/selenium-test-lens/0.8.0/whats-new-0.8.0/) · [Reports](https://test-lens.github.io/selenium-test-lens/0.8.0/observability/reports/) · [Release notes](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.8.0) · [Development documentation](https://test-lens.github.io/selenium-test-lens/dev/)

![Test Lens 0.4.0 semantic action and assertion lifecycle](docs/assets/media/hud-action-assertion-lifecycle.webp)

## Why Test Lens

Release `0.5.1` preserves existing runtime contracts and adds structured redaction findings. Test Engineering Studio remains experimental and has been temporarily withdrawn from publicly recommended features pending stabilization and end-to-end certification. See the [0.5.1 overview](https://test-lens.github.io/selenium-test-lens/0.5.1/whats-new-0.5.1/).

### Native interactions with visible recovery

The recommended click path is the ordinary locator API:

```java
lens.getByRole("button", "Save").click();
```

The HUD and trace correlate the operation while an optional highlight marks the target. Highlighting is visual decoration only: it does not intercept pointer events or activate the element. Within one shared deadline, Smart Click tries `NATIVE`, `ACTIONS`, and a hit-tested `POINT`, then one JavaScript dispatch only when `javascriptClickFallback` permits it. Physical fallbacks require a target-owned hit test; hidden and disabled targets still fail, and an ambiguous native delivery is never followed by a blind second click.

Stale targets return to the locator retry path rather than being reused. This does not mean “click anything”: actionability and hit testing remain bounded safety checks. See [element actions](docs/elements/actions.md) and [visual diagnostics](docs/observability/visual-diagnostics.md).

### Semantic and scoped queries

Release `0.2.0` extends the original test-id, text, and role-oriented locator entry points with browser-computed accessibility semantics and an immutable query pipeline:

```java
UiLocator availableCards = lens.locator(By.cssSelector(".product-card"))
        .filterByAttribute("data-status", "available")
        .filterHas(lens.getByRole("button", "Buy"));

availableCards.first()
        .locator(lens.getByRole("button", "Buy"))
        .click();
```

The browser/WebDriver computes role and accessible name; Lens does not approximate them from visible text alone. `locator(...)` searches only true descendants of the current parents, even for user XPath beginning with `//`, while `filterHas(...)` retains the parent. This avoids global selector concatenation without allowing a nested query to escape its container. See [semantic and scoped locators](docs/elements/locators.md) and [collections](docs/elements/collections.md).

### Measurable recovery instead of silent flaky passes

> A passed test can still tell you it was flaky.

Recovery retry records failed action or resolution attempts that were followed by another attempt. It is distinct from condition polling in waits and assertions, and from retrying an entire test in JUnit or TestNG. `RetrySummary` makes recovery visible; `RetryOutcomePolicy` can report it, warn, or reject an otherwise passed test after evidence has been written. See [flakiness and retry outcomes](docs/observability/flakiness.md).

### Trace, reports, and automatic failure evidence

Trace and HTML/JSON reports have been available since `0.1.0`. They form one observable lifecycle:

```text
action / wait / assertion
→ session trace
→ finalization
→ HTML and JSON report
→ failure evidence bundle
```

A failed HTML report opens with **Why it failed**: what the test tried, on which element, what it expected, what was observed, the last passed action, the exception with its causes and the failure screenshot with a With HUD / Clean switch. The test flow below it lists stages, steps and operations in execution order with their durations, screenshots and the network requests each step issued. A failed request is shown as a potential cause only, never as the confirmed one. Earlier detail sections stay under **Technical details**. A report written to a file is a portable package: the HTML makes no network request and links the artifacts it shows from `assets/` next to it, in LIGHT, DARK or AUTO theme. See [Reports](docs/observability/reports.md#reading-the-html-report).

![Failed Test Lens report with the Why it failed panel and the test flow](docs/assets/media/reports-0.7.1/failed-light.png)

For a final `FAILED` outcome, the bundle can collect diagnostic and clean screenshots, trace, report, context, runtime/configuration allowlists, and a network summary. Collectors are best-effort, and finalization never closes the WebDriver. Optional page source and browser console have separate security limits. Screenshot pixels can be protected with browser-side [visual redaction](docs/security/visual-redaction.md); video is a caller-supplied attachment and is not modified. See [trace](docs/observability/trace.md), [reports](docs/observability/reports.md), and [failure bundles](docs/observability/failure-bundles.md).

```java
ScreenshotCaptureOptions fullPage = ScreenshotCaptureOptions.builder()
        .captureMode(ScreenshotCaptureMode.FULL_PAGE)
        .build();

lens.captureScreenshot("checkout-page", fullPage);
```

`VIEWPORT` remains the default. `FULL_PAGE` scrolls and stitches the current responsive layout with standard WebDriver APIs; it does not use CDP or resize the window. See [screenshots and evidence](docs/observability/screenshots-evidence.md).

After local finalization succeeds, `ReportUploader` can stream the completed failure bundle, or a temporary ZIP containing `trace.json` and `report.html`, to an authenticated HTTP endpoint. Upload is an explicit `finish -> upload -> quit` step; it never runs automatically, repeats finalization, or owns the driver. The JDK client supports direct, system-proxy, and explicit-proxy modes with literal no-proxy rules. See the [receiver contract and upload guide](docs/observability/report-upload.md).

### Safe diagnostics through central redaction

One immutable policy protects diagnostic copies before fan-out to the HUD, trace, built-in and external log sinks, reports, network diagnostics, API previews, and text files in failure bundles. Reported exception types retain the original class while messages, causes, suppressed exceptions, and stack diagnostics are redacted; the original exception still controls the test outcome.

Text redaction is not pixel processing. `VisualRedactionOptions` separately masks screenshot pixels (password inputs default to SOLID), while video, replayable auth-state files, and unknown secret formats remain outside that guarantee; page-source and console handling is best-effort. `RedactionPolicy.disabled()` is an explicit opt-out that can expose secrets. See [sensitive-data redaction](docs/security/redaction.md) and [visual redaction](docs/security/visual-redaction.md).

## Advanced capabilities

- **Complete command history (0.8.0):** native Selenium, waits, Page Objects and Lens operations in one report, with the calling code, collapsed polls, set-up, test and tear-down phases, and a stated reason when something was not observed. See [WebDriver command history](docs/observability/command-history.md).
- **Failure screenshots of the page that failed (0.7.2):** `captureFailureEvidence()` captures before teardown, every image is confirmed to belong to the original document, and a `VisualMaskProvider` supplies masks at capture time. [Screenshots](docs/observability/screenshots-evidence.md), [dynamic masks](docs/security/visual-redaction.md#masks-supplied-at-capture-time-072), [TestNG without the adapter](docs/integrations/testng-manual.md).
- **Observable waits and a network capture policy (0.7.1):** failed waits report the last observed state and its history, every locator wait has a per-call timeout, and `NetworkCaptureAvailability` with `captureState()` says whether and why a BiDi capture is missing. [Failed waits](docs/elements/waiting.md#what-a-failed-wait-reports-071), [capture availability](docs/advanced/network.md#capture-availability-policy-071), [observability limitations](docs/observability/limitations.md).
- **Reports that explain the failure (0.7.0, step-centric since 0.7.1):** a "Why it failed" panel with the failure screenshot, a test flow of stages, steps and operations with their requests, Flakiness and Evidence cards, and failed, flaky and slowest tests in suite reports. [Reports](docs/observability/reports.md#reading-the-html-report)
- **Automatic Page Health Guard (0.6.0):** when a lookup, wait or assertion misses on a page that never loaded (DNS, connection, TLS or certificate error, HTTP 5xx, lost session, custom signature), the operation ends early with `PageHealthException` and the real cause. Enabled by default, report-only for 4xx, no extra WebDriver command on the success path. [Automatic Page Health Guard](docs/features/page-health-guard.md).
- **Selector Intelligence (0.5.1 tooling):** browser-free declaration discovery, evidence-first stability policy, Find Similar, offline Audit, and live candidate analysis back mapping and controlled repair. Published tooling artifacts remain outside the stable Java compatibility promise. [Capability and availability guide](docs/features/selector-intelligence.md)
- **WebDriver BiDi network diagnostics (0.2.0):** passive observation, correlation, waits, assertions, safe snapshots, and HUD filtering. It is not interception, mocking, or CDP. The manual event/wait/assertion path existed in `0.1.0`. [Network diagnostics](docs/advanced/network.md). Release 0.5.2 adds a [tested Selenium compatibility policy and same-JAR regression gate](docs/selenium-compatibility.md); released 0.5.1 still has the BiDi size-getter incompatibility on Selenium 4.41.0+.
- **Managed Auth State (0.3.0):** restore/validate/recreate cookies and web storage with tri-state validation, one-login maximum, canonical-path locking and atomic replacement; low-level origin-isolated capture/restore remains available. [Authentication state](docs/advanced/auth-state.md)
- **Managed Test State & Resources (0.3.0):** typed state isolated to one physical invocation, explicitly shared suite/run state, and exactly-once LIFO cleanup for temporary resources across pass, failure, skip, retry, and parallel runner execution. [Managed test state](docs/features/managed-test-state.md)
- **Page and SPA waits:** document readiness plus an intentionally limited XHR/fetch-idle heuristic. It sees only XHR/fetch started after tracker installation—not images, CSS, scripts, WebSocket, EventSource, or beacon traffic. [Waiting](docs/elements/waiting.md)
- **JUnit 5 and TestNG lifecycle adapters:** optional `0.2.0` artifacts that map runner outcomes and own drivers created by their factories. [Framework integrations](docs/framework-integration.md)
- **React & SPA resilience:** an optional helpers module re-resolves elements across rerenders, observes common busy/loading DOM conventions, and supports known React Select markup. Its legacy `smartClick` helper is not the contract of `UiLocator.click()`. [React/SPA helpers](docs/features/react-spa.md)
- **[INTEGRATION] Allure:** keep Allure reports and attach Test Lens diagnostic/clean screenshots, HTML, and failure evidence through the native Allure lifecycle. [Allure integration](docs/integrations/allure.md)
- **API overlay:** `apiCallWithModal()` visualizes caller-supplied request/response previews; it does not intercept network traffic. [API overlay and visual helpers](docs/advanced/visual-helpers.md)

Test Lens also covers routine element operations—fill, clear, key presses, checkboxes, radio buttons, selects, uploads, frames, windows, and alerts. These make the API usable without claiming to replace Selenium; use raw WebDriver whenever lower-level control is the clearer choice. See the [capability map](docs/capabilities.md).

## Installation alternatives

Gradle Kotlin DSL:

```kotlin
dependencies {
    testImplementation("io.github.test-lens:selenium-test-lens:0.8.0")
}
```

Gradle Groovy DSL:

```groovy
dependencies {
    testImplementation 'io.github.test-lens:selenium-test-lens:0.8.0'
}
```

Selenium is consumer-owned and must be declared at the version managed by your project. Java 11 is not supported. Clean-room Maven and Gradle consumers are verified on JDK 17 and 21.

## Build

```powershell
mvn clean verify
```

Real-browser integration tests are isolated in an unpublished consumer module:

```powershell
mvn -Pbrowser-it -Dbrowser=chrome -Dheaded=false verify
mvn -Pbrowser-it -Dbrowser=firefox -Dheaded=false verify
```

See [browser integration tests](docs/browser-integration-tests.md), the [changelog](CHANGELOG.md), [Maven Central 0.8.0](https://central.sonatype.com/artifact/io.github.test-lens/selenium-test-lens/0.8.0), [GitHub Releases](https://github.com/Test-Lens/selenium-test-lens/releases), and the [published Javadoc for 0.8.0](https://javadoc.io/doc/io.github.test-lens/selenium-test-lens/0.8.0/).

## License

Licensed under the [Apache License 2.0](LICENSE).
