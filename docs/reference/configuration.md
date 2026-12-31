# Configuration builders

All option objects are immutable after `build()` unless their API explicitly exposes a mutable collaborator. Durations described as positive reject null/zero/negative values. Defaults below come from the current Java field initializers and constructors.

## Browser execution configuration

`BrowserExecutionConfig` is resolved before an adapted factory creates a browser. `HeadlessMode` is `TRUE`
(headless), `FALSE` (headed), or `UNSET` (keep the factory's existing decision). Precedence is explicit Java API,
JVM property `-DtestLens.headless=true|false`, environment `TEST_LENS_HEADLESS=true|false`, then `UNSET`.
Only trimmed, case-insensitive `true` and `false` are valid; invalid or blank values fail before factory invocation.
A higher-precedence source prevents lower sources from being parsed.

Manual integration resolves once at the driver-creation boundary:

```java
BrowserExecutionConfig execution = BrowserExecutionConfig.resolve();
WebDriver driver = myBrowserFactory.create(execution);
TestLens lens = TestLens.attach(driver, options);
```

The config carries browser-neutral intent. An adapted factory applies it to its existing `ChromeOptions`,
`FirefoxOptions`, or provider capabilities, retaining profiles, preferences, proxy, BiDi, and custom settings.
`FALSE` is an explicit headed request; `UNSET` preserves the factory default. Headless and HUD presets are
independent.

`TestLens.attach(existingDriver, ...)` receives an already-created Selenium session. It never creates another
driver, quits/recreates the session, changes capabilities, or retroactively changes headed/headless mode.

## TestLensOptions

### FAST observability (0.4.0)

`ObservabilityMode.FAST` is an opt-in observability policy for a cheap successful-test path. It does not change
Selenium commands, waits, assertions, locator resolution, Smart Click strategy, retries, browser arguments, or
headed/headless execution. Without explicit component overrides it keeps structured semantic events and the
bounded recorder, but does not initialize or update the live HUD, does not show automatic highlights, does not
probe live Source Navigation, and retains only the passed-session summary. A terminal failure still preserves
the bounded failure-aware trace, source context, visually redacted screenshot, and enabled failure-bundle
components.

```java
TestLensOptions options = TestLensOptions.builder()
        .observabilityMode(ObservabilityMode.FAST)
        .build();
```

Configuration is resolved once when immutable options are built. Precedence is an explicit Java call,
`-DtestLens.observability=fast|default`, `TEST_LENS_OBSERVABILITY=FAST|DEFAULT`, then `DEFAULT`. Values are
trimmed and case-insensitive; a blank or unknown effective value fails with `IllegalArgumentException`. An
explicit Java `DEFAULT` suppresses property/environment parsing. FAST and `HeadlessMode` are independent, so
headed or headless browsers can use either observability mode. `HudPreset.DEBUG` remains a presentation preset:
FAST + DEBUG does not open a live HUD unless presentation is also explicitly enabled.

Existing component settings override FAST defaults. For example:

```java
TestLensOptions fastWithLiveDebug = TestLensOptions.builder()
        .observabilityMode(ObservabilityMode.FAST)
        .overlayConfig(OverlayConfig.builder()
                .showHudPanel(true)
                .hudOptions(HudOptions.builder().preset(HudPreset.DEBUG).build())
                .highlightOptions(HighlightOptions.builder()
                        .automaticFeedback(true)
                        .build())
                .build())
        .traceRetention(TraceRetentionOptions.builder()
                .passedSessionRetention(PassedTraceRetention.RETAIN_TRACE)
                .build())
        .build();
```

Explicit manual highlights and screenshots still execute in FAST. User log events remain in trace/report; they
reach the browser only when live HUD presentation was explicitly enabled. Explicit network capture remains lazy
and fully functional. These overrides deliberately reduce FAST's performance benefit.

`TestLensOptions.defaults()` or `builder()`; API level **Recommended**.

| Builder method | Type | Default | Effect / validation |
| --- | --- | --- | --- |
| `overlayConfig(value)` | `OverlayConfig` | `OverlayConfig.builder().build()` | Visual runtime behavior; null is rejected when options are built/used. |
| `observabilityMode(value)` | `ObservabilityMode` | resolved `DEFAULT` | `FAST` suppresses default live presentation. Since 0.8.0 it no longer changes the retention of passed sessions. Null clears the Java override and restores property/environment resolution. Added in `0.4.0`. |
| `hud(value)` | `HudOptions` | `HudOptions.defaults()` | Product-level HUD content, layout, palette, opacity, and branding. Added in `0.3.0`. |
| `highlights(value)` | `HighlightOptions` | `HighlightOptions.defaults()` | Manual and automatic ACTION/WAITING/RETRY/SUCCESS/FAILURE element decoration. The deprecated singular `highlight(value)` alias exists only for 0.3.1 preview compatibility. |
| `locatorOptions(value)` | `UiLocatorOptions` | `UiLocatorOptions.defaults()` | Locator wait, retry, actionability, and the default timeout/poll interval for `TestLens` page waits. The nested retained `highlightBeforeAction` value is currently not consulted by `UiLocator`. |
| `outputRoot(value)` | `Path` | `target/ui-test-lens` | Root for per-session artifacts; must be usable/non-null. Do not point at a tracked or public directory. |
| `screenshotOnFailure(value)` | `boolean` | `true` | Enables best-effort automatic screenshot for a final `FAILED` result, including policy-induced failure; final passed/skipped results never request it. |
| `failureBundleOptions(value)` | `FailureBundleOptions` | safe defaults | Configures automatic bundle collectors and limits for final `FAILED`; raw page source and browser console default to disabled. |
| `visualRedaction(value)` | `VisualRedactionOptions` | password-safe defaults | Configures temporary browser-side masks for screenshot pixels. |
| `maskProvider(value)` | `VisualMaskProvider` | none | Since 0.7.2. Adds masks that are determined when a screenshot is taken, independently of `visualRedaction`; providers accumulate and are read with `maskProviders()`. |
| `redactionPolicy(value)` | `RedactionPolicy` | `RedactionPolicy.defaults()` | Central diagnostic redaction used by logger fan-out, trace, network/API overlays, reports, and failure-bundle text; null restores the safe default. |
| `traceRetention(value)` | `TraceRetentionOptions` | 4,096 events / 8 MiB / 256 KiB per event, `RETAIN_TRACE` | Hard per-session count and estimated-byte bounds. Null restores defaults. `SUMMARY_ONLY` releases passed detail after terminal summary creation. Added in `0.4.0`. |
| `commandHistory(value)` | `CommandHistoryOptions` | resolved: `SESSION`, 20,000 entries / 16 MiB, `RETAIN_TRACE` | Since 0.8.0. Capture and retention of the [WebDriver command history](../observability/command-history.md), independent of `observabilityMode` and `traceRetention`. Null clears the Java override and restores property/environment resolution. |
| `cleanupHudOnFinish(value)` | `boolean` | `true` | Best-effort removal of injected visual artifacts. |
| `retryOutcomePolicy(value)` | `RetryOutcomePolicy` | `REPORT_ONLY` | Policy evaluated only by `finishPassed()` when the session contains recovery retries. |
| `allowedRetries(value)` | `int` | `0` | Non-negative number allowed by `FAIL_AFTER_N`; failure occurs when `totalRetries > allowedRetries`. |

Accessor methods have the same names without arguments; `build()` returns options.

`FailureBundleOptions.defaults()` enables the bundle, diagnostic/clean screenshots, context, trace diagnostics, current network summary, runtime/configuration allowlists, and ZIP. It disables page source and browser console. `complete()` explicitly enables both sensitive collectors. Defaults are 5 MiB per text artifact and 1000 console entries. `screenshotOnFailure(false)` disables both screenshots only; `FailureBundleOptions.enabled(false)` disables the additional bundle while preserving the historical screenshot setting.

Runner adapters consume the same immutable options per invocation. JUnit 5 configures them with `TestLensExtension.Builder.lensOptions(...)`. TestNG factories override `TestLensTestNgFactory.lensOptions()` and may override `sessionName(ITestResult)`; the factory type must have a public no-argument constructor and is instantiated afresh for each physical invocation. See [TestNG integration](../integrations/testng.md).

## PageHealthOptions

Set with `TestLensOptions.builder().pageHealth(...)`. Available since 0.6.0. The guard is enabled by default.

| Option | Default |
| --- | --- |
| `mode` | `FAIL_FAST` (`REPORT_ONLY`, `DISABLED`) |
| `policy(category, policy)` | Category default; 4xx and 429 are `REPORT_ONLY` |
| `httpStatusPolicy(status, policy)` | None (400-599) |
| `failFastConfidence` | `HIGH` |
| `probeInterval` | 1 second (minimum 50 ms) |
| `maxProbesPerOperation` | 8 |
| `ignoreUrl`, `signature`, `detector`, `disableDetector` | None |
| `applicationErrorSignatures` | `false` |

`PageHealthOptions.disabled()` turns the guard off. See [Automatic Page Health Guard](../features/page-health-guard.md).

## UiLocatorOptions

| Builder method | Type | Default | Effect / validation |
| --- | --- | --- | --- |
| `actionabilityOptions(value)` | `ActionabilityOptions` | defaults | Pre-action readiness checks. |
| `timeout(value)` | `Duration` | 3 s | Explicit wait deadline; positive. |
| `pollInterval(value)` | `Duration` | 100 ms | Explicit wait/retry polling; positive. |
| `maxRetries(value)` | `int` | 3 | Operation attempts; at least 1. |
| `retryOnStaleElement(value)` | `boolean` | `true` | Retry stale element with fresh resolution. |
| `retryOnClickIntercepted(value)` | `boolean` | `true` | Retry intercepted action. |
| `retryOnNotInteractable(value)` | `boolean` | `true` | Retry not-interactable action. |
| `highlightBeforeAction(value)` | `boolean` | `true` | Retained public option, but the current `UiLocator` implementation does not consult it. Click decoration is controlled by `OverlayConfig.enabled`; other locator actions currently do not highlight. No effect on waits. |
| `javascriptClickFallback(value)` | `boolean` | `true` | Enables the final `HTMLElement.click()` stage after bounded `NATIVE`, `ACTIONS`, and `POINT` strategies prove they did not dispatch. Set false for physical-only clicks. |
| `postTimeoutSampleDelay(value)` | `Duration` | `Duration.ZERO` (disabled) | Since 0.8.0. After a `waitUntil...` call times out, waits this long, checks the same condition exactly once more and records the result in the trace; not `null` and not negative. Diagnostics only: the wait fails in any case. |

`postTimeoutSampleDelay` has costs and limits:

- It makes **every** wait that times out longer by the delay, including a timeout the test handles on purpose, for example for an optional banner. It is therefore disabled by default.
- It detects only elements that are late by at most the delay. `postTimeoutState=NOT_FOUND` means that the element was not there at that moment, not that it never appears.
- A failure screenshot is taken after the check, so it can already show the late element although the wait reports `lastState=NOT_FOUND`.

It applies to the `waitUntil...` methods of `UiLocator`, not to assertions or actions. The fields are described under [Wait events](../observability/trace.md).

## UiAssertionOptions

| Builder method | Type | Default | Effect / validation |
| --- | --- | --- | --- |
| `timeout(value)` | `Duration` | 3 s | Assertion deadline; positive. |
| `pollInterval(value)` | `Duration` | 100 ms | Assertion polling; positive. |
| `normalizeWhitespace(value)` | `boolean` | `true` | Collapse whitespace before text/value comparison. |
| `caseSensitive(value)` | `boolean` | `true` | Case-sensitive comparison. |
| `actualTextPreviewLimit(value)` | `int` | 300 | Diagnostic preview length; non-negative. |
| `trimText(value)` | `boolean` | `true` | Trim before comparison. |
| `failFastOnMissingElement(value)` | `boolean` | `false` | For assertions requiring presence, `false` retries a missing element until pass/`TIMED_OUT`; `true` ends the first missing observation as `FAILED`. This includes `toBeAttached` and `toHaveCount(expected > 0)` when the count is zero. `toBeHidden`, `toBeDetached`, and `toHaveCount(0)` still pass when absent. A nonzero count mismatch keeps polling. Stale elements remain separately retryable and time out as `STALE_ELEMENT`. |

Comparison settings affect retry success; preview length affects diagnostics/reports/HUD, not matching input itself.

For `expectPage()`, timeout and poll interval govern both URL and title checks. Text comparison settings and preview length apply to titles. URL equality/containment always remains raw and case-sensitive; only its diagnostic preview is sanitized. `failFastOnMissingElement` has no page-level effect.

## ActionabilityOptions

| Builder method | Type | Default | Notes |
| --- | --- | --- | --- |
| `timeout`, `pollInterval` | `Duration` | 3 s / 100 ms | Positive; readiness polling. |
| `checkAttached` | `boolean` | true | Require DOM attachment. |
| `checkVisible` | `boolean` | true | Require displayed target. |
| `checkEnabled` | `boolean` | true | Require enabled target. |
| `checkStableBounds` | `boolean` | true | Sample element bounds. |
| `scrollIntoView` | `boolean` | true | May scroll the page before action. |
| `checkReceivesClickPoint` | `boolean` | true | Hit-test click point. |
| `checkOverlayPolicy` | `boolean` | true | Include configured blocker policy. |
| `stableBoundsSamples` | `int` | 2 | At least 2. |
| `stableBoundsSampleDelay` | `Duration` | 100 ms | Non-negative. |

## OverlayConfig

| Builder method | Type | Default | Effect / validation |
| --- | --- | --- | --- |
| `enabled(value)` | boolean | true | Master visual overlay switch. |
| `showHudPanel(value)` | boolean | true | Show runtime HUD. |
| `decorationDurationMs(ms)` | long | 1500 | Highlight/decoration duration; `>= 0`. |
| `globalOverlayCloseButtonSelector(selector)` | String | null | Optional global blocker close selector; trusted CSS. |
| `hudPosition(position)` | `HudPosition` | `BOTTOM_RIGHT` | HUD anchor; non-null. |
| `hudOffset(x,y)` | int,int | 10,10 | CSS pixel offsets. |
| `hudMaxWidthPx(value)` | int | 420 | Positive maximum width; the product-level default comes from `HudPreset.COMPACT`. |
| `hudTheme(theme)` | `HudTheme` | default theme | Custom immutable theme; non-null. |
| `hudTheme(preset)` | `HudThemePreset` | `DEFAULT` | Select preset and derived theme; non-null. |
| `highlightColor(value)` | String | `#ffeb3b` | Non-blank trusted CSS color. |

Accessors use JavaBean `is...`/`get...` names shown in the [catalog](public-api-catalog.md).

## HudOptions

`HudOptions.defaults()` selects `HudPreset.COMPACT`; the fuller timestamped preset is `STANDARD`. Presets provide base values and explicit builder overrides win independently of call order. The builder exposes the corner anchor and bounded offsets, `HudHeaderLayout`, panel width and maximum height, internal log maximum height, controlled font presets and sizes, semantic visibility switches, timestamp format and zone, branding placement and rail width, the validated palette, background opacity, and `customLogo(Path)`. Offsets are 0–500 px, width 240–960 px, panel height 120–1000 px, log height 80–720 px, rail width 16–80 px, opacity 0–1, and colors are six-digit hexadecimal values. Runtime rendering clamps effective dimensions and offsets to the current viewport.

`timestampFormat(...)` accepts the compatibility shortcuts `ISO_UTC` (default), `TIME_ONLY`, or
`DATE_TIME`. `timestampPattern(String)` accepts and eagerly validates a Java `DateTimeFormatter`
pattern; an explicit pattern wins over the shortcut independently of setter order. The default
effective pattern is `yyyy-MM-dd'T'HH:mm:ss.SSSXXX`. Fraction width follows the number of `S`
letters from 1 through 9, matching the nanosecond capacity of the stored event `Instant`.
`timestampZone(ZoneId)` selects any standard region or fixed-offset zone;
`systemTimestampZone()` restores test-runner JVM system-zone behavior. `timestampZone()` returns
the optional explicit value, `usesSystemTimestampZone()` identifies system mode, and
`effectiveTimestampZone()` resolves it in the JVM. An explicit zone overrides the zone implied by
every format preset, including `ISO_UTC`. Region zones apply DST; fixed `ZoneOffset`
values do not. These settings affect only HUD presentation, never trace/report data, ordering, or
durations.

`sourceNavigation(...)` installs disabled-by-default `SourceNavigationOptions`. `F8` is the default toggle and Escape disables it. Deprecated `CTRL_ALT` remains available with its original hold semantics for explicitly configured compatibility. Providers are `INTELLIJ`, `VSCODE`, and `CUSTOM`. IntelliJ navigation uses `intellijProject(String, Path)` or reliably infers identity from `.idea/.name`; it does not guess from the worktree directory. Additional `sourceRoots(Path...)` supplement lazy standard Maven/Gradle Java/Kotlin discovery, and `customUriTemplate(...)` accepts `{file}`, `{line}`, and `{column}` placeholders. Logical source metadata never contains the resolved absolute path. See [local source navigation](../observability/visual-diagnostics.md#local-source-navigation) for local/remote behavior and protocol diagnostics.

`HighlightOptions` defaults are: enabled and automatic feedback on; ACTION `#ffeb3b`, WAITING `#2196f3`, RETRY `#ff9800`, SUCCESS `#4caf50`, FAILURE `#f44336`; common duration 1500 ms; no state duration overrides; 2 px border; labels on. `actionDurationMs`, `waitingDurationMs`, `retryDurationMs`, `successDurationMs`, and `failureDurationMs` set explicit overrides. `durationOverrideMs(state)` returns empty for inheritance, `effectiveDurationMs(state)` resolves override then common/legacy default, and `clearDurationOverride(state)` restores inheritance. An explicit state override of zero suppresses that visual state; inherited common `durationMs(0)` retains its historical zero-delay render/removal behavior. Negative durations are rejected and border width accepts 1-16 px. `TestLensOptions.Builder.highlights(...)` installs the typed options; the singular 0.3.1 preview alias remains deprecated for source compatibility. `OverlayConfig.highlightColor(...)` and `decorationDurationMs(...)` remain compatibility inputs only when the corresponding typed field is unset. Explicit typed fields are authoritative in either call order, and the legacy duration continues to configure other decorations.

`HudHeaderLayout.AUTO` is the preset default. It places the atomic TEST and STEP label/value items on one row when their natural widths fit and moves the complete STEP item to row two otherwise. `INLINE` always uses one row with ellipsis as needed; `STACKED` always uses two. Values never wrap and retain their full tooltip. PIPE, when enabled, is rendered as a separate metadata row and does not participate in the TEST/STEP layout decision.

The global `fontPreset(...)` is the baseline for every section. `typography(HudTypography)` can override the local font stack for the header, current step, event log, or metadata; omitted section values inherit the global preset. `HudTypography.timestampFontSizePx(...)` independently configures timestamp text from 8 through 18 px and defaults to 9 px without changing message size. These typed presets use local font stacks only. Arbitrary CSS, remote fonts, and font URLs are not accepted.

`scrollbarStyle(...)` selects `SUBTLE`, `STANDARD`, or `NATIVE` for the event log. `SUBTLE` is the default except that `DEBUG` selects `STANDARD`. The custom styles accept a bounded 4–14 px Chromium width plus validated `#RRGGBB` track, thumb, and hover colors. Firefox applies the same colors but maps the styles to the engine's supported `thin` or native width rather than an exact pixel width. `NATIVE` leaves scrollbar rendering to the browser and operating system.

See [HUD Studio](../observability/hud-studio.md) for preset defaults, examples, and the PNG branding security boundary.

## HudTheme

Factories: `defaultTheme`, `dark`, `light`, `glass`, `compact`, `highContrast`, `blackAndColors`, `minimal`, `fromPreset`, and `builder`.

<!-- API SIGNATURES: io.github.testlens.hud.HudTheme -->
```java
static HudTheme.Builder builder()
static HudTheme defaultTheme()
static HudTheme dark()
static HudTheme light()
static HudTheme glass()
static HudTheme compact()
static HudTheme highContrast()
static HudTheme blackAndColors()
static HudTheme minimal()
static HudTheme fromPreset(HudThemePreset preset)
Map<String, Object> toMap()
```

The builder exposes **all** of: `background`, `foreground`, `mutedForeground`, `accent`, `success`, `warning`, `danger`, `borderColor`, `fontFamily`, `boxShadow`, `backdropFilter` (`String`); `borderRadiusPx`, `fontSizePx`, `zIndex`, `paddingPx`, `gapPx`, `maxHeightPx` (`Integer`); and `opacity(Double)`. Blank strings normalize to null/inherited values. Sizes are validated non-negative/positive according to property; opacity is 0..1. `toMap()` is consumed by overlay JavaScript. Theme strings are trusted CSS, not untrusted user input.

## UiStepOptions

| Method | Type | Default | Effect |
| --- | --- | --- | --- |
| `failFast` | boolean | true | Rethrow the exception of the body unchanged after the step was recorded. |
| `logToHud` | boolean | true | Runtime visual feedback. |
| `captureNestedEvents` | boolean | true | Associate nested operations. |
| `includeStackTrace` | boolean | false | Persist stack frames; may disclose code/environment. Since 0.7.1 it also governs the exception attached to the failed step event, its causes and suppressed exceptions. |
| `captureScreenshotOnFailure` | boolean | false | Best-effort artifact. |
| `screenshotCaptureOptions` | options | defaults | Screenshot path/naming/attachment. |
| `messagePreviewLimit` | int | 500 | Non-negative bound for every recorded exception message of a failed step, applied after redaction. See [What a failed step records](../advanced/steps-business-assertions.md#what-a-failed-step-records-071). |

## BusinessAssertionOptions

`collectFailures(boolean)=true`, `failFast(boolean)=false`, `includeStackTrace(boolean)=false`, and `messagePreviewLimit(int)=500` (non-negative). Collection/fail-fast controls whether failures accumulate or throw; stack/message settings affect stored artifacts.

## ScreenshotCaptureOptions

| Method | Default | Effect |
| --- | --- | --- |
| `outputDirectory(Path)` | `target/ui-test-lens/screenshots` | Destination; protect from source control/public access. |
| `fileNamePrefix(String)` | `screenshot` | Sanitized/validated filename prefix. |
| `includeTimestamp(boolean)` | true | Unique timestamp suffix. |
| `overwriteExisting(boolean)` | false | Whether an existing path may be replaced. |
| `attachToSession(boolean)` | true | Adds trace evidence when a session exists. |
| `captureMode(ScreenshotCaptureMode)` | `VIEWPORT` | Selects compatible viewport capture or opt-in portable `FULL_PAGE` stitching. |
| `maxPixelCount(long)` | 40,000,000 | Rejects a full-page image before allocating beyond this pixel count. |
| `maxTileCount(int)` | 200 | Rejects a full-page grid requiring too many screenshots. |
| `purpose(String)` | empty | Since 0.7.1. Label of what the screenshot is for, shown in reports and the manifest. |
| `operationId(String)` | empty | Since 0.7.1. Step or operation the screenshot belongs to; reports show it there. |
| `maskProvider(VisualMaskProvider)` | none | Since 0.7.2. Adds masks for this screenshot to those of the Lens; providers accumulate. |
| `viewportFallback(boolean)` | false | Since 0.7.2. Allows a viewport image of the same document when `FULL_PAGE` fails. Failure bundles always allow it. |

`FailureBundleOptions.screenshotCaptureMode(...)` selects the same mode for diagnostic and clean failure screenshots; its default is also `VIEWPORT`.

## VisualRedactionOptions

`VisualRedactionOptions.defaults()` automatically applies an opaque SOLID mask to `input[type=password]` and uses fail-closed `STRICT`. Add explicit Selenium locators with `mask(By, VisualMaskMode)`, opt into `BEST_EFFORT` when incomplete masking is acceptable, and optionally configure one safe `#RRGGBB` color, a bounded blur radius, padding, and a plain-text label. This object protects screenshot pixels and is separate from text-oriented `RedactionPolicy`.

See [visual redaction and its security boundary](../security/visual-redaction.md) for the complete lifecycle, BLUR warning, full-page behavior, and iframe/shadow limitations.

## ReportUploadOptions

Report upload is configured independently of `TestLensOptions` because configuration alone must never trigger network I/O. `ReportUploadOptions.builder()` requires an absolute HTTP(S) endpoint without userinfo or fragment. Query is accepted but omitted from diagnostics.

| Builder method | Default | Effect |
| --- | --- | --- |
| `endpoint(URI)` | required | Explicit receiver; only HTTP/HTTPS with a host. |
| `bearerToken(String)` | none | Optional credential; blank removes it and values never appear in `toString()`. |
| `header(String, String)` | none | Adds a validated custom header; managed transport headers cannot be replaced. |
| `connectTimeout(Duration)` | 10 s | Positive JDK HTTP connect timeout. |
| `requestTimeout(Duration)` | 30 s | Positive per-attempt timeout covering the response headers and bounded response-preview consumption. |
| `maxPayloadBytes(long)` | 100 MiB | Positive preflight file-size limit. |
| `maxAttempts(int)` | 1 | Total attempts; retries only transport I/O, 408, 429, 502, 503, and 504. |
| `maxRetryAfter(Duration)` | 30 s | Non-negative cap for integer-seconds `Retry-After`. |
| `maxResponsePreviewBytes(int)` | 16 KiB | Non-negative bounded response preview. |
| `proxy(ReportProxyOptions)` | `SYSTEM` | Direct, JVM/system selector, or explicit HTTP proxy plus literal bypass rules. |
| `redactionPolicy(RedactionPolicy)` | defaults | Protects endpoint-independent messages, server ID, and response preview. |

`ReportProxyOptions` accepts exact-host, domain-suffix, optional-port, localhost, IPv4, IPv6, and `*` no-proxy rules. It does not interpret regex or CIDR. See [Report upload](../observability/report-upload.md) for protocol and security details.

## VideoEvidenceOptions

`source(VideoEvidenceSource)=CUSTOM`, `mediaType(String)="video/mp4"`, `validateLocalFileExists(boolean)=false`, `attachToSession(boolean)=true`, and `metadata(key,value)`/`metadata(Map)`. Validation applies to local paths; it does not fetch/validate remote URLs. Blank media type falls back to `video/mp4`; null/blank metadata keys and null values are ignored. Metadata may be persisted and must not contain secrets.

## Authentication options

Managed Auth State is configured per operation with `AuthStateRequest.builder()`: `key(String)`, `path(Path)`, `login(AuthStateLogin)`, and `validate(AuthStateValidator)` are required. The request has no hidden retry count: one `ensure` or `refresh` performs at most one login. Validation is tri-state; `INCONCLUSIVE` and validator exceptions fail without login and without replacing persisted state. The owning manager retains the request registration for `refresh(key)` and `invalidate(key)`.

The key and canonical path coordinate lifecycle and locks but are not emitted to diagnostics. The persisted JSON is replayable authentication material and must be protected outside Test Lens reports and redaction.

`AuthStateOptions`: `label`, `role`, `origin`, `expiresAt` default null; `includeCookies`, `includeLocalStorage`, `includeSessionStorage` default true; repeatable `labelEntry` and `note` maps default empty. Origin/expiry affect capture metadata and later validation. Every included store can contain credentials.

`AuthRestoreOptions`: `navigateToOrigin`, `clearExistingCookies`, `clearExistingStorage`, `restoreCookies`, `restoreLocalStorage`, `restoreSessionStorage`, `validateOrigin`, and `failIfExpired` all default true. With validation enabled, restore preflights saved entry origins, optionally navigates, validates the resulting origin before any mutation, rechecks before cookies, and atomically guards storage operations. `validateOrigin(false)` is an explicit opt-out that can mutate the currently active origin; use it only with an independently controlled navigation lifecycle.

## Managed test state and resources

`ScenarioStateManager`, `SuiteStateManager`, and `ScenarioResourceManager` are lifecycle-bound services rather than option builders. `TestLens.scenarioState()` and `resources()` require an active session. `suiteState()` additionally requires a runner-owned suite scope or a Lens attached through `TestRunScope`.

Keys and values are non-null; `get` returns empty for a missing key, while `require` throws for missing or incompatible data. `computeIfAbsent` publishes at most one successful value in the owning scope and does not cache supplier failures. Scenario finalization clears invocation state and runs every registered cleanup exactly once in LIFO order. No option enables persistence, cross-JVM sharing, resource retries, or automatic evidence serialization.

See [Managed Test State & Resources](../features/managed-test-state.md) for runner boundaries and failure ordering.

## Allure attachment options

`AllureTestLensOptions.defaults()` selects diagnostic and clean screenshots, HTML report, and failure ZIP for failed sessions. `attachTrace(false)` and `attachNonFailedSessions(false)` are the defaults. Attachment options are passed to `AllureTestLens.attach(...)` after Test Lens finalization; they do not change capture or report generation and cannot make Allure transitive from the umbrella artifact.

## Network options

`NetworkDiagnosticsOptions`: `captureMode(MANUAL)`, `includeHeaders(false)`, `maskSensitiveHeaders(true)`, `failedStatusThreshold(400)` (values `<= 0` normalize to 400), `maxCapturedEvents(10_000)` (positive), repeatable capture-level `ignoreUrlPattern(regex)`, and `hudFilter(NetworkHudFilter.defaults())`. A null HUD filter restores defaults. The HUD default hides raw requests and shows responses, fetch failures, and failed HTTP responses; `all()` and `none()` affect raw traffic but never control events. Include URL patterns restrict ordinary traffic, enabled failures bypass includes, and excludes always win. HUD patterns never change events, counts, waits, trace, JSON, or failure bundles. `OFF` is inactive. `BIDI` requires an already BiDi-enabled WebDriver session; `AUTO` selects only a successfully subscribed BiDi source. Neither falls back, and `PERFORMANCE_LOGS` remains unsupported. `assertNoFailedRequests()` rejects never-started, `OFF`, unsupported, failed, and initializing capture generations; a generation successfully activated before `stop()` retains an assertable snapshot. Attach network JSON evidence only through an explicit `NetworkDiagnostics.attachToSession(...)` call. Headers default off, sensitive-header masking defaults on, and full captured URLs/query strings plus unmasked custom headers can contain secrets; HUD URL metadata is sanitized.

`NetworkWaitCondition`: URL substring/regex/exact URL, method, exact/min/max/range status are unset by default; timeout 5 s; poll interval 100 ms; `includeFailedResponses=true`; `matchRequestOnly=false`. Regex is compiled/validated; durations must be positive and status bounds must be coherent.

Since 0.8.0 `NetworkDiagnosticsOptions` also has `bodyCapture(NetworkBodyCaptureOptions.disabled())` and `includeQueryParameters(false)`. `NetworkBodyCaptureOptions`: `captureRequestBodies(false)`, `captureResponseBodies(false)`, `observedRequestsOnly(false)`, `exportBodies(true)`, no URL or method filter, content types JSON, `+json`, `text/plain` and form-urlencoded, all browsing contexts, `maxBodyBytes(262_144)` (1 to 200 000 000), `maxExportedBodyChars(65_536)`, `maxTotalExportedChars(8_388_608)`, `redaction(PayloadRedactionRules.defaults())`. See [Network bodies and response assertions](../advanced/network-bodies.md).

## Trace and report options

- `TraceJsonExportOptions`: stack traces, artifact metadata, and missing artifacts default true; optional artifact base directory. Since 0.8.0 `includeCommandHistory` and `includeNetworkBodies` default true.
- `TraceHtmlExportOptions`: title `Test Lens Trace`; JSON/artifacts/attributes/grouping/type summary/failure summary/artifact preview/duration summary true; stack traces/collapse-passed/compact false; theme `AUTO`; message max 1000 (non-negative). Since 0.7.1: `packageArtifacts` true, `embedArtifacts` false, `maxPackagedArtifactBytes` 64 MiB (non-negative); see [Report package and artifact integrity](../observability/reports.md#report-package-and-artifact-integrity-071).
- `TraceBundleExportOptions`: stack traces/artifact metadata/missing artifacts/copy artifacts true; name `Test Lens Report`; output `target/ui-test-lens-report`; theme `AUTO`.
- `LogExportOptions`: record fields are `includeMetadata`, `includeThrowable`, `prettyPrint`, and `maxFieldLength`. `defaults()` is true/true/true/500; `compact()` is false/false/false/500; non-positive maximum length normalizes to 500.

## ReactActionabilityOptions

Base options default to `ActionabilityOptions.defaults()`. Checks for ARIA disabled/busy, data loading/pending, progressbar, spinner, skeleton, focus lock, and dialog/modal all default true. Timeout is 3 s and polling 100 ms (positive). `customBusyIndicator(By)` and `customBlockingOverlay(By)` append non-null locators. These checks affect React readiness only, not standard locator retry configuration.
