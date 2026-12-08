# Real-browser integration tests

The ordinary Maven test lifecycle is intentionally fast and browser-free. It exercises logic with unit tests, fakes, and WebDriver mocks:

Published-artifact compatibility is a separate boundary. The JDK 17/21
consumer gate runs Maven and Gradle clean-room smoke tests without a browser;
it verifies dependency metadata, linkage, and bytecode. It does not replace
this real-browser matrix. See [Consumer compatibility](consumer-compatibility.md).

The Chrome/Firefox contract suite additionally checks scoped semantic descendants, visible-text/DOM-attribute/has filters, exact per-button activation in the presence of global and sibling decoys, containment of user XPath beginning with `//`, and dynamic count waits across rerenders. These scenarios complement unit tests of query ordering, stale snapshots, and terminal errors.

Portable screenshot coverage uses a local, CSP-restricted document that is both taller and wider than the viewport. Both browser gates verify viewport compatibility, two-dimensional stitching, image scale, seam coverage, content markers, fixed/sticky handling, animation/transition/caret stabilization, whole-capture retry after a first-attempt height change, exactly one frozen whole-overlay snapshot containing the HUD/highlight/label, highlight timeout isolation, guard cleanup, scroll restoration, iframe rejection without a context switch, bounded-limit failure, full-page failure-bundle images, and continued driver ownership.

The gate also exercises polling collection/state assertions against dynamic local pages: composed counts, changing DOM attributes and class tokens, computed CSS, native and ARIA selected/checked state, attachment, detachment, and same-locator replacement. Both HUD modes are covered, and click/change counters prove that assertions remain read-only.

Active-window page contracts cover delayed `history.pushState`, delayed `document.title`, and URL/title checks after an explicit popup switch. Matching sees query and fragment data, while trace and generated reports are checked to ensure those sensitive URL components are not disclosed.

```powershell
mvn test -Dheaded=false
```

The `browser-it` profile adds a separate, unpublished consumer module. Maven Failsafe runs its `*IT` tests during `verify` against a real locally installed browser:

```powershell
mvn -Pbrowser-it -Dbrowser=chrome -Dheaded=false verify
mvn -Pbrowser-it -Dbrowser=firefox -Dheaded=false verify
```

Set `-Dheaded=true` to watch the same tests locally. A missing browser or unusable driver fails the build; the suite does not silently skip. Selenium Manager may locate a compatible local driver according to Selenium's normal behavior.

## Fixture and isolation

The suite starts a JDK `HttpServer` on a random loopback port and serves all HTML, JavaScript, CSS, and API traffic locally. There are no external pages, CDNs, or fixed ports. The fixture includes click counters, navigation, an iframe, a popup, a native alert, a deterministic blocking overlay, a strict CSP page, redirects, failed responses, and a deterministic truncated response that produces a fetch error.

Each test invocation creates its own `WebDriver` and closes it in teardown. Conditions use `WebDriverWait`; the tests contain no timing sleeps. Page state and driver state are not shared, so Maven/JUnit may schedule tests in parallel safely. The server is always stopped after the suite.

## Page Health Guard suites (0.6.0)

`PageHealthGuardBrowserIT` runs the [Automatic Page Health Guard](features/page-health-guard.md) scenarios against
`PageHealthFixtureServer`, a local fixture that serves HTTP status pages, redirects, refused and silent ports, an
untrusted self-signed HTTPS endpoint and false-positive pages. It also uses the reserved `.invalid` domain for DNS
failures, so no public host is contacted. Each run writes a scenario table to
`target/page-health-guard/scenarios-<browser>.tsv`.

`PageHealthPerformanceIT` checks the acceptance criteria of the
[performance campaign](maintainers/page-health-guard-performance-0.6.0.md). `PageHealthMediaCaptureIT` captures
documentation screenshots from a real run.

```powershell
mvn -Pbrowser-it -pl selenium-test-lens-browser-tests -am verify -Dit.test=PageHealthGuardBrowserIT -Dbrowser=chrome
```

`PageHealthGridIT` repeats the key scenarios through `RemoteWebDriver` on a Selenium Grid whose browser can reach the
local fixture. It runs only when `-Dtest.grid.url` is set:

- browser error page and HTTP 503, with and without BiDi;
- WebDriver command parity on a healthy page;
- a missing element on a healthy page;
- an expected 404;
- parallel session isolation;
- a session deleted on the Grid.

Results go to `target/page-health-guard/grid-<browser>.tsv`.

```powershell
java -jar selenium-server-4.53.0.jar standalone --host 127.0.0.1 --port 4444
mvn -Pbrowser-it -pl selenium-test-lens-browser-tests -am verify -Dit.test=PageHealthGridIT -Dbrowser=chrome -Dtest.grid.url=http://127.0.0.1:4444
```

## Contract coverage

The browser gate verifies:

- decorative `highlightClick()` and `highlightElement()` never dispatch an application click with the overlay enabled or disabled;
- `highlightThenClick()` and an unobstructed `UiLocator.click()` dispatch exactly one trusted application click in both overlay modes;
- Smart Click fixtures cover both reported accordion targets, a separate full covering overlay, physical-only opt-out, and a partially exposed POINT target in Chrome and Firefox; successful fallback dispatches exactly one click and leaves application blockers intact;
- highlight markup lives in the Test Lens shadow root and both its host and marker ignore pointer events;
- ACTION and terminal states retain their complete independent durations in Chrome and Firefox; stale transitional callbacks cannot repaint SUCCESS, geometry refresh preserves the active revision/deadline, and timing never adds another click;
- the HUD initializes, is injected again after navigation, and is retained or cleaned for `finishPassed()`, `finishFailed(...)`, and `finishSkipped(...)` according to `cleanupHudOnFinish`; skipped finalization retains `SKIPPED` metadata and never creates a failure screenshot;
- a prepared blocking overlay is closed deterministically before exactly one target click;
- frame switching, new-window waiting/switching, and `TestLensAlert` work through a real browser;
- strict page CSP does not allow a diagnostic decoration failure to change the intended Selenium click outcome.
- the JUnit 5 extension and TestNG listener each create, expose, finalize, report, and close a real browser invocation through their public adapter APIs.
- failed finalization captures diagnostic and clean screenshots, restores HUD for `cleanupHudOnFinish=false`, collects explicitly enabled page source plus context/runtime, writes manifest/reports/ZIP, remains CSP-safe, and leaves the driver alive until test or adapter cleanup.
- a real stale element causes exactly one recovery retry and one successful physical click; report-only and fail-on-any-retry paths verify Flakiness JSON/HTML.
- dedicated Chrome and Firefox drivers created with `enableBiDi()` validate real `BIDI` and `AUTO` startup, request/response/fetch-error capture, 503 accounting, redirect correlation, event-driven waits, sensitive-header masking, ignored URLs, restart/stop isolation, JSON, failure-bundle network snapshots, HUD-only URL filtering, and fail-closed failure assertions for never-started/`OFF` capture while preserving valid stopped snapshots. Remote-style unit contracts additionally exercise Selenium 4.39 lazy `HasBiDi` initialization, raw `RemoteWebDriver` augmentation, decorated drivers, bounded pre-listener retry, failure classification, and session isolation without external credentials. Existing browser contracts are not globally switched to BiDi. These tests do not assert fetch/XHR/beacon resource classification because Selenium Java 4.39.0 does not expose it through typed `RequestData`.
- apostrophe-bearing, escaped-quote, and failed-network-summary canaries cross a BiDi query/header, API-overlay request/response preview, step/trace metadata, network assertion error, failure throwable, page source, HUD, trace, reports, and unpacked bundle; Chrome and Firefox must retain `[REDACTED]` while no text artifact or public network failure snapshot contains either full canary or its identifying fragment. The canaries are never rendered as visible page content, because screenshots are intentionally outside text redaction.
- auth restore uses two dynamic loopback origins to prove that an application-to-SSO redirect returns `ORIGIN_MISMATCH` without clearing or writing the SSO cookie/local/session storage, while a same-origin redirect completes as `RESTORED`.
- semantic checkbox/radio and ARIA control actions verify direct and label activation, idempotence, mixed/disabled/unsupported behavior, asynchronous rerender confirmation, and foreign-overlay failure in both overlay modes;
- semantic accessibility locators verify browser-computed names from native labels, `aria-labelledby` (including multiple references), descendant image alt text, label/placeholder separation, alt-only matching, lazy dynamic lookup, and collection order;
- hidden single/multiple file inputs, focus, and centered scrolling verify one physical operation, safe upload diagnostics, and a live driver after every action.
- page-wait facade contracts cover `PageLoadStrategy.NONE` readiness, delayed observed fetch completion plus a full idle window, timeout for a still-active fetch, and tracker reinjection after navigation.

## CI

The required `browser-integration` job runs a matrix of Chrome and Firefox on `ubuntu-latest` with:

```text
mvn -Pbrowser-it -Dbrowser=<browser> -Dheaded=false verify
```

A workflow-dispatch-only Chrome job runs the suite headed under `xvfb-run` and is non-blocking. On failure, both jobs upload Surefire/Failsafe reports and any `target/ui-test-lens` diagnostics. The separate `selenium-bidi-binary` job builds Lens once, freezes and hashes the JARs, and runs an independent consumer across the [Selenium matrix](selenium-compatibility.md), including local Chrome and a temporary loopback Selenium Grid with raw `RemoteWebDriver`. BrowserStack is not run by this credential-free job.

For the richer network suite against an existing Grid whose browser can reach this machine's fixture:

```text
mvn -Pbrowser-it -pl selenium-test-lens-browser-tests -am verify -Dit.test=NetworkBiDiBrowserIT -Dbrowser=chrome -Dheaded=false -Dtest.grid.url=http://127.0.0.1:4444
```

For a Grid on another host, set `-Dtest.network.bind=0.0.0.0 -Dtest.network.host=<test-runner-address-reachable-by-node>` in an isolated test network. The dedicated raw-remote test starts Lens before any external BiDi initialization. Foreign-listener tests also verify that stopping and restarting Lens preserves application subscriptions. No credentials should be placed in command-line URLs or diagnostic logs.

The required job prints the selected browser and driver paths/versions and notes that BiDi is enabled for the dedicated network contracts. The remote-style regression does not contact a provider. The prepared 0.5.2 audit executed local Chrome 157 and loopback Grid 4.53.0 scenarios for the nine-version matrix. BrowserStack execution is NOT RUN; any external provider smoke test is reported separately rather than inferred from local or loopback contracts.
