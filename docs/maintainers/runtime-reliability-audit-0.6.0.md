# Runtime reliability audit for 0.6.0

This page records the verification of the runtime findings reported against Test Lens 0.5.2 and the analogous
defects found while auditing the rest of the repository. The audited source is tag `v0.5.2`
(`4ad79ccc`). Every confirmed defect has a regression test that fails on `v0.5.2` and passes after the fix.

## Findings

| ID | Finding | Status | Root cause | Fix | Regression coverage |
| --- | --- | --- | --- | --- | --- |
| A1 | Failed `OverlayWait` reported as PASSED | Confirmed | `JsOverlayDebug.waitHudStop(String, long)` always emitted a `WAIT` event with status `PASSED`. A timeout therefore produced a PASSED stop event next to the WARN/FAILED events, and a success produced two PASSED events (stop event plus the separate HUD log line). | `OverlayWait` uses a package-private outcome-aware stop path (`DONE` → PASSED/INFO, `TIMEOUT` → FAILED/WARN, `ERROR` → FAILED/ERROR). The formatted `[WAIT][...]` message moved into that single terminal event, so the separate HUD log entry is no longer emitted. The public `waitHudStop(String, long)` keeps its historical behavior. | `OverlayWaitOutcomeRegressionTest` |
| A1b | Wait and step durations shown as 0 ms | Confirmed | `TraceLogSink` records a duration only for entries that carry `operationId` plus `durationMs`/`durationNanos`. Neither `OverlayWait` nor `UiStepReporter` provided them. | Terminal wait events carry `durationNanos`; `TraceLogSink` accepts measured `WAIT` terminal events. Steps carry an `operationId` and their measured duration. | `OverlayWaitOutcomeRegressionTest`, `StepDurationTimelineRegressionTest` |
| A2 | `ReactSelectHelper` ignores interruption | Confirmed | Two polling loops used `catch (InterruptedException ignored) {}` and continued until their deadlines. | Interruption restores the flag and throws `WebDriverException` with an `InterruptedException` cause, the same cancellation semantics as `ReactSafeExecutor`. The exception is not one that `ReactSafeExecutor` retries, so no recovery attempt follows. The confirmation phase uses the shared `timeoutMs` deadline instead of a fresh 8-second window per attempt and still evaluates the value at least once. | `ReactSelectHelperCancellationTest` |
| A2b | Interrupted assertions spin until their deadline | Confirmed (analogous) | `UiExpect` and `UiPageExpect` pause with `LockSupport.parkNanos`, which returns immediately while the interrupt flag is set. An interrupted assertion kept reading the browser in a tight loop until the timeout. | A cancellation checkpoint before every evaluation reports one failed assertion and throws `WebDriverException` with an `InterruptedException` cause; the flag is preserved. | `AssertionCancellationRegressionTest` |
| A2c | Presentation commands after cancellation | Confirmed (analogous) | A canceled `OverlayWait` still started, stopped and hid the HUD in the browser, and `HudLogSink` rendered events through JavaScript from interrupted threads. | A canceled wait issues no HUD browser command; `HudLogSink` skips browser rendering on interrupted threads. Trace recording is unchanged. | `OverlayWaitOutcomeRegressionTest` |
| A3 | Wall clock used for durations and deadlines | Confirmed | `System.currentTimeMillis()` in `OverlayWait`, `ReactSelectHelper` and `JsOverlayDebug.apiCallWithModal`; `Instant.now()` deadlines in `UiExpect`, `UiPageExpect`; wall-clock durations in `UiLocator` waits and `UiStepScope`. | `System.nanoTime()` for durations and deadlines. `UiStepScope` keeps the wall-clock start timestamp and derives the end from monotonic elapsed time. | Covered by the tests above |
| A4 | Locale-dependent case conversion | Confirmed | `toLowerCase()` without a locale for technical identifiers. | `Locale.ROOT` in `TraceHtmlExporter`, `JsOverlayDebug`, `HudOptions`, `ReactSupport`, `AssertActions`, `TargetResolverActions`, `PageWaits` and migration tooling. | `TraceHtmlTurkishLocaleTest`, `HudLevelTurkishLocaleTest` |
| A5 | Polish source comments | Confirmed | Comments in runtime classes were written in Polish. | Translated without changing meaning. | Source scan |
| A6 | Google Search Console verification file | Not a defect | See below. | Left unchanged. | Inspection of `gh-pages` |

## Classified wall-clock uses that remain

The following `System.currentTimeMillis()` and `Instant.now()` uses are timestamps, not durations or deadlines, and
are intentionally unchanged: `AssertActions` assertion result timestamps, TestNG `InvocationResultView.getStartMillis()`,
trace/event/artifact timestamps, and `UiStepScope` start timestamps.

Remaining wall-clock durations that do not drive a deadline and were not changed in this campaign:
`ActionabilityChecker`, `ReactActionabilityChecker`, `OverlayPolicyExecutor`, `BusinessAssertions`,
`AuthStateLifecycle` and `NetworkDiagnostics` attach timing. They only affect reported elapsed values.

## Locale-sensitive conversions kept on purpose

`UiAssertionText` lower-cases page text for case-insensitive assertions. This compares user-language content, so it
is not a technical identifier and was not changed. Case conversions inside embedded JavaScript strings run in the
browser and are out of scope.

## User-visible Polish text

No Polish user-visible messages were found in HUD output, logs, exceptions or reports. The only Polish literals in
runtime code are cookie-banner detection keywords in embedded JavaScript:

| Location | Literal | Purpose |
| --- | --- | --- |
| `core/BlockingOverlayHelper.java` | `'akceptuj'`, `'akceptuję'`, `'zamknij'` | Match Polish accept/close buttons when dismissing overlays |
| `core/PopupDetector.java` | `'akceptuj'`, `'akceptuję'`, `'zamknij'` | Match Polish accept/close buttons when detecting popups |

These are matching keywords, not messages, and must stay as they are.

## Google Search Console verification file

`googlef213db868d187c08.html` in the repository root is not used by the documentation build. MkDocs builds only
`docs/`, and Mike deploys each version under `/<version>/` and copies `latest`. The verification file is already
published at the root of the `gh-pages` branch (commit `613717a3`), which is served as
`https://test-lens.github.io/selenium-test-lens/googlef213db868d187c08.html`, the location Google requires for the
URL-prefix property. Moving the file to `docs/` would publish it under every version directory instead of the root,
so the file was left unchanged. Removing the root copy from `main` is an owner decision.
