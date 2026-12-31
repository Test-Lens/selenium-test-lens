# Runtime performance audit

The runtime audit is an opt-in real-browser harness. It is intentionally excluded from ordinary CI because wall-clock budgets are unreliable on shared runners. It records UTF-8 CSV and JSON rather than deciding pass/fail from elapsed time.

## Stage 5 — FAST observability mode

FAST is an observability policy, not a faster Selenium algorithm. The fixture performs the same click, clear,
fill, assertion, controlled wait, and covered Smart Click in every Lens profile. FAST leaves action, wait,
retry, fallback, redaction, and failure-evidence semantics intact while omitting default live HUD delivery,
automatic highlights, and live Source Navigation. Its successful-session default was `SUMMARY_ONLY` until 0.8.0 (see the note below); an explicit
`RETAIN_TRACE` remains authoritative. RAW Selenium is shown only as a lower bound without equivalent diagnostics.

> Since 0.8.0 FAST keeps the trace and the [command history](observability/command-history.md) of passed sessions. The
> report sizes below were measured before that change and are larger now. The commands and times do not depend on it.

The local run used source `bc5eca42+working-tree`, Microsoft OpenJDK 21.0.10, Maven 3.9.13, Selenium 4.39.0,
Windows, headless Chrome 152.0.7977.83 / ChromeDriver 152.0.7977.82 and Firefox 156.0.1 / geckodriver 0.37.1.
Two warmups preceded five interleaved measured repetitions. Raw CSV/JSON and reports are under
`target/performance-audit/fast-s04b-final` (ignored build output).

| Browser | Profile | Six-operation median (range) | Executor commands | `executeScript` | HUD batches | Trace events |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Chrome | DEFAULT | 2.859 s (2.694–2.873) | 138 | 80 | 14 | 46 |
| Chrome | FAST | 2.372 s (2.323–2.372) | 77 | 33 | 0 | 35 |
| Chrome | live STANDARD | 2.858 s (2.684–2.882) | 138 | 80 | 14 | 46 |
| Chrome | live DEBUG | 2.939 s (2.791–3.000) | 150 | 86 | 20 | 46 |
| Firefox | DEFAULT | 1.452 s (1.411–1.671) | 138 | 80 | 14 | 46 |
| Firefox | FAST | 1.072 s (1.061–1.134) | 77 | 33 | 0 | 35 |
| Firefox | live STANDARD | 1.486 s (1.409–1.605) | 138 | 80 | 14 | 46 |
| Firefox | live DEBUG | 1.589 s (1.495–1.639) | 150 | 86 | 20 | 46 |

FAST reduced this complete successful workload by 17.0% in Chrome and 26.1% in Firefox versus DEFAULT,
while removing 61 logical executor commands (44.2%) and 47 JavaScript commands (58.8%). The command counter
records calls accepted by `RemoteWebDriver.execute(CommandPayload)`, not physical HTTP retries. The lower event
count is the absence of automatic presentation/highlight events; action, assertion, wait, retry/fallback, and
terminal trace events remain. Successful FAST trace JSON had a 5,122-byte median (5,089–5,128) and HTML had a
32,493-byte median (32,442–32,505), versus 104,859 and 284,430 bytes for DEFAULT, because PASS uses the approved
bounded `SUMMARY_ONLY` retention policy.

For the equivalent native-observation workload, FAST preserved exactly one business click. Chrome total time was
137.50 ms RAW, 516.50 ms observed DEFAULT, 153.73 ms observed FAST, and 551.10 ms observed DEBUG; Firefox was
91.29, 360.18, 116.44, and 427.75 ms respectively. FAST used 7 logical commands and one functional harness
`executeScript`, matching RAW command counts for this fixture, with zero HUD batches; it still retained 11
semantic events. Its total overhead over the non-equivalent RAW lower bound was 11.8% in Chrome and 27.5% in
Firefox.

Controlled failure remained deliberately more expensive than PASS and retained screenshot/evidence, bounded
failure trace, and failure bundle. Chrome FAST finalization was 248 ms versus 374 ms DEFAULT; Firefox was 140 ms
versus 275 ms. These are single controlled-failure observations, not distribution-based speed rankings. FAST
failure JSON/HTML/ZIP sizes were 90.1/245.2/34.5 KiB in Chrome and 92.6/251.3/35.4 KiB in Firefox; DEFAULT was
141.6/369.6/51.3 KiB and 141.6/369.6/53.4 KiB. Visual masking uses the existing evidence path.

The real TestNG lifecycle retained two independent sessions/reports per cell. Chrome `PER_METHOD` created/quit
2/2 drivers and took 4.944 s DEFAULT versus 4.006 s FAST; `PER_CLASS` created/quit 1/1 and took 3.371 s versus
2.492 s. Firefox measured 6.574 s versus 5.623 s for `PER_METHOD` and 4.008 s versus 3.275 s for `PER_CLASS`.
Each cell is one short lifecycle observation; driver-reuse savings are separate from FAST observability savings.

A headed Chrome smoke using the same harness (`0` warmups, `1` measured repetition, `10` micro entries) passed
all four integration tests. BrowserStack/Grid were **NOT RUN** because no authorized configuration was available.

## Reproduce the runtime audit

From PowerShell:

```powershell
./scripts/run-runtime-performance-audit.ps1 `
  -Browser both `
  -Warmups 2 `
  -Repetitions 5 `
  -Operations 100
```

The script first compiles the reactor, then runs the measured browser process separately. It resolves paths from `$PSScriptRoot`, records the source SHA, and writes one directory per browser under `target/performance-audit/`. Dependencies and browser drivers should be prepared before interpreting the measured interval.

The script runs three deliberately separate workloads:

- `RuntimePerformanceAuditIT`: stage 1 micro-workload for prepared HUD entry updates;
- `RuntimeWorkloadPerformanceIT`: equivalent public click, clear/fill, assertion, controlled wait, Smart Click recovery, and failure-evidence workloads in DEFAULT, FAST, live STANDARD, and live DEBUG;
- `RuntimeTestNgLifecyclePerformanceIT`: the real TestNG adapter matrix for `PER_METHOD`/`PER_CLASS` and STANDARD/DEBUG.

The four stage 1 labels are not new product presets:

- `RAW_SELENIUM` is a lower bound: one direct JavaScript command per event and no Test Lens diagnostics.
- `LENS_LOW_DIAGNOSTICS` uses the normal Test Lens log path with the visual HUD disabled. Trace logging still exists outside this focused renderer measurement.
- `LENS_STANDARD` and `LENS_DEBUG` use the actual corresponding `HudPreset` and the same 100 user-authored semantic events.

This workload isolates HUD dispatch/render cost. It does **not** claim that a raw JavaScript assignment is functionally equivalent to Test Lens actions, Smart Click recovery, evidence, waits, or finalization. Those mechanisms need separate scenario measurements. Likewise, HUD DEBUG is unrelated to IntelliJ/JDWP debugging, browser DevTools, breakpoints, or slow motion.

## Stage 1 — HUD entry update cost

Environment: Windows 11 10.0 amd64, Microsoft OpenJDK 21.0.10, Maven 3.9.13, Selenium 4.39.0, headless Chrome 152.0.7977.83. Two warmups preceded five measured repetitions of 100 events. Times below are medians per event; ranges are min–max across repetitions.

| Profile | Before | After | Client calls per 100 events, before → after |
| --- | ---: | ---: | ---: |
| RAW_SELENIUM | 8.245 ms (7.496–8.783) | 8.382 ms (7.645–8.459) | 100 → 100 |
| LENS_LOW_DIAGNOSTICS | 4.100 ms (3.875–4.758) | 0.034 ms (0.023–0.058) | 201 → 1 |
| LENS_STANDARD | 46.486 ms (45.617–46.674) | 16.889 ms (15.342–18.154) | 706 → 306 |
| LENS_DEBUG | 45.100 ms (44.105–50.635) | 16.349 ms (15.238–17.390) | 706 → 306 |

For this controlled stream the STANDARD and DEBUG HUD-entry update path was reduced by about 64% in the original run and by 65–66% in the final interleaved confirmation. This percentage applies only to dispatching already prepared semantic HUD entries. It is not a reduction for a whole suite, all of Test Lens, or the DEBUG preset as a whole. Both profiles retain all 100 semantic rows. The measured difference between STANDARD and DEBUG in this micro-workload is expected to be small because it manually supplies the same USER entries; the real-action workload above measures how many technical events each preset actually produces.

The confirmed cause was not full-history serialization: the browser renderer already appends or operation-correlates one row and bounds the DOM at 250 rows. The cost came from five repeated JavaScript initialization calls plus one alert probe for every visible event. The runtime now uses one warm self-validating HUD dispatch and reinstalls after document navigation only. It deliberately retains the alert probe: attempting JavaScript while a modal prompt is open can invoke WebDriver's unhandled-prompt policy and dismiss the application's alert. With the panel disabled, the HUD sink now performs no browser probe.

The Firefox post-change contract used the same repetitions and retained every row: STANDARD median 12.999 ms/event and DEBUG 12.816 ms/event, with 306 decorated client calls per 100 events. A Firefox baseline from the old implementation was not captured in this worktree, so no Firefox before/after percentage is claimed.

## Interpretation and limits

Every extra WebDriver command is especially expensive on a remote/Grid topology. Stage 1's `totalClientCalls` is explicitly a count of decorated Java client method calls; it is not a count of HTTP requests or wire round trips. Stage 2 separately instruments `RemoteWebDriver.execute(CommandPayload)` and reports `executorCommands` and `executeScript`. The two metrics must not be substituted for each other. Browser BiDi/WebSocket events remain outside both counts.

`RAW_SELENIUM` and `LENS_LOW_DIAGNOSTICS` are diagnostic lower bounds, not functionally equivalent user-action benchmarks: they perform different work. Only STANDARD versus DEBUG rows from `workload-operations.csv` execute the same public Test Lens operations against the same reset fixture and action policies.

## Stage 2 output and interpretation

`workload-operations.csv` records consumer-visible duration, trace-event delta, browser subtree mutations, logical commands accepted by `RemoteWebDriver.execute(CommandPayload)`, `executeScript` commands, HUD batch/event/payload-byte counts, outcome, business click count, and cumulative trace JSON size for every public operation. `workload-commands.csv` attributes command count and inclusive command duration to the measured public-operation interval without retaining arguments. These executor counts are not a claim about physical HTTP attempts. `workload-lifecycle.csv` separates direct attach, start-session, finish/export/evidence, new-session, and quit observations. `testng-lifecycle.csv` records the real adapter's suite wall time, driver creation time, action time, residual adapter setup/finalization/quit time, and create/quit/session/report counts.

The same `RuntimeWorkloadPerformanceIT` also writes `native-observation-operations.csv` for an equivalent three-command native workload (`find+click`, `find+clear`, `find+sendKeys`) in `RAW`, `OBSERVED_DEFAULT`, `OBSERVED_FAST`, and `OBSERVED_DEBUG` profiles. It records consumer-visible action time, total time including Lens finalization, logical executor commands, `executeScript`, semantic events, HUD batches/events/bytes, and the business click count. RAW is a lower bound without diagnostics; observed rows retain native Selenium dispatch and do not use Smart Click. FAST retains semantic recording but removes default live presentation. This opt-in comparison measures observation overhead without creating a second benchmark framework or treating decorated calls as physical HTTP retry counts.

### Native observation local sample

Source `48ada87+native-observation-working-tree`, reactor test classes, headless Chrome 152.0.7977.83 / ChromeDriver 152.0.7977.82 and Firefox 156.0.1 / geckodriver 0.37.1 on Windows. Two warmups preceded five interleaved measured repetitions. `Action median` covers the three equivalent native operations; `total` also includes attach/start (for observed profiles) and synchronous Lens finalization. Command counts cover the measured profile through finalization and the one business-counter read. They are logical calls accepted by Selenium's command executor, not guaranteed physical HTTP attempts.

| Browser | Profile | Action median (min-max) | Total median | Executor commands | `executeScript` | Lens events | HUD batches/events | Mean HUD bytes | Business clicks |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Chrome | RAW | 126.419 ms (117.641-137.784) | 133.212 ms | 7 | 1 | 0 | 0 / 0 | 0 | 1 |
| Chrome | OBSERVED_STANDARD | 408.844 ms (337.967-457.022) | 495.508 ms | 40 | 28 | 16 | 6 / 6 | 3,646 | 1 |
| Chrome | OBSERVED_DEBUG | 488.969 ms (468.159-585.712) | 571.033 ms | 52 | 34 | 16 | 12 / 15 | 8,333 | 1 |
| Firefox | RAW | 94.374 ms (87.793-108.467) | 100.185 ms | 7 | 1 | 0 | 0 / 0 | 0 | 1 |
| Firefox | OBSERVED_STANDARD | 347.071 ms (297.809-374.742) | 413.127 ms | 40 | 28 | 16 | 6 / 6 | 3,646 | 1 |
| Firefox | OBSERVED_DEBUG | 421.941 ms (408.747-499.329) | 497.608 ms | 52 | 34 | 16 | 12 / 15 | 8,334 | 1 |

The raw profile is not diagnostically equivalent; it is the native lower bound. Observation keeps exactly one business click in every repetition. DEBUG retains the same 16 trace events as STANDARD but presents additional technical locator/read diagnostics, explaining its extra six HUD batches and six JavaScript commands in this workload. The remaining observed overhead includes synchronous semantic HUD delivery and automatic ACTION/SUCCESS highlights; highlight presentation timers do not block the operation. No Smart Click, actionability wait, retry, or extra element lookup is part of these observed native actions.

The TestNG residual is intentionally labelled as a combined value. The public adapter does not expose internal attach/start/finish callbacks, and the audit does not add product API merely to manufacture precision. Direct lifecycle rows provide the separately measured attach/start/finish values. Likewise, HUD transport plus browser runtime remains one WebDriver command duration where Selenium does not expose a safe split.

The successful public workload and the controlled failure/evidence workload are separate rows. Smart Click recovery asserts one business click and keeps the covering element in place. Presentation timing is asynchronous and is not added to action latency.

### 2026-09-24/25 local Stage 2 sample

Source `c0f259087b2fe4f1f97f127b92b393bfdb432ede`, reactor test classes, headless Chrome 152.0.7977.83 / ChromeDriver 152.0.7977.82 and Firefox 156.0.1 / geckodriver 0.37.1 on Windows. One warmup preceded three interleaved measured repetitions. The six-operation median is the sum of click, clear, fill, assertion, controlled wait, and covered Smart Click for one repetition.

| Browser | Preset | Six-operation median | Executor commands | `executeScript` | HUD mutation adds / updates |
| --- | --- | ---: | ---: | ---: | ---: |
| Chrome | STANDARD | 3.932 s | 148 | 85 | 55 / 238 |
| Chrome | DEBUG | 4.352 s | 200 | 111 | 131 / 578 |
| Firefox | STANDARD | 2.995 s | 148 | 85 | 55 / 238 |
| Firefox | DEBUG | 3.607 s | 200 | 111 | 131 / 578 |

Thus DEBUG added 52 logical executor commands (+35.1%) and 26 JavaScript commands (+30.6%) for this exact workload. Its measured wall-time overhead versus STANDARD was 10.7% in Chrome and 20.4% in Firefox. Trace event counts for the successful sessions were effectively equal (49); the difference was presentation visibility: DEBUG sent technical events that STANDARD retained diagnostically but did not render. This identifies browser transport and HUD DOM work as the dominant measured difference, not larger exported traces. The executor count does not prove an equal number of physical HTTP attempts.

The real TestNG adapter used two invocations per cell. Chrome `PER_METHOD` created/quit 2/2 drivers and took 7.88 s STANDARD and 7.84 s DEBUG; `PER_CLASS` created/quit 1/1, produced two independent Lens sessions/reports, and took 4.92 s STANDARD and 5.65 s DEBUG. Firefox measured 14.13/10.11 s for `PER_METHOD` and 6.00/6.76 s for `PER_CLASS`; the three-sample action workload, rather than this single lifecycle observation, is the reliable STANDARD/DEBUG comparison. Driver reuse removes new-session/quit cost but does not remove per-invocation Lens reports.

Controlled failure finalization with screenshot/evidence took 533 ms STANDARD / 453 ms DEBUG in Chrome and 617 ms / 408 ms in Firefox in this sample. These single observations establish the order of magnitude, not a preset speed ranking. A 40-second JFR of the Chrome workload contained 29 execution samples, 2,857 allocation samples and 3,939 thread parks; it supports an I/O/wait-heavy workload but is still too sparse for a method-level CPU hotspot claim. A headed Chrome Performance trace, Grid and BrowserStack were not run and must not be inferred from local numbers.

Presentation duration remains asynchronous and is not included as action execution time. This change does not shorten highlight durations, discard DEBUG events, reduce the 250-row HUD bound, alter trace retention, or change finish/evidence behavior. A missing HUD runtime after navigation takes the cold reinstall path; later events return to one HUD dispatch plus the required non-mutating alert check.

## Stage 3 — operation-scoped semantic HUD transport

Stage 3 keeps the same semantic events and synchronous delivery contract while combining entries that are already ready at a safe operation boundary. A public `RUNNING` row is still dispatched before the operation. Technical diagnostics emitted synchronously inside that operation are retained in DEBUG and sent with the terminal result. `WARNING`, `RETRYING`, `FAILED`, and user-authored HUD messages force an immediate flush; a terminal result never waits for another test action. There is no background WebDriver thread or time-window scheduler.

The alert probe remains mandatory. One ready batch uses one alert probe and one self-validating JavaScript dispatch. An open alert/confirm/prompt defers only HUD presentation into a bounded 250-entry/256-KiB UTF-8 queue; trace/report retention is unchanged. Once a later safe HUD delivery observes that the prompt is gone, it drains one bounded snapshot. A missing runtime returns `false` before applying the batch and permits one cold reinjection. An exception or lost response is ambiguous and is not replayed blindly.

The browser renderer applies every event in order, preserves operation correlation, Unicode, custom icons, safe `textContent`, and the 250-row DOM limit, then performs layout normalization and auto-scroll once per batch rather than once per entry. The `hudMutationAddedNodes` and `hudMutationUpdates` columns count `MutationObserver` subtree mutations, not semantic rows or transport requests.

### Local before/after result

Environment: Windows, Microsoft OpenJDK 21.0.10, Maven 3.9.13, Selenium 4.39.0, headless Chrome 152.0.7977.83 / ChromeDriver 152.0.7977.82 and Firefox 156.0.1 / geckodriver 0.37.1. Both variants used two warmups and five interleaved measured repetitions of the same click, clear, fill, assertion, controlled wait, and covered Smart Click workload. Baseline is `ba8d973` plus measurement-only command timing; optimized is the working tree based on `ba8d973`. Raw artifacts are under `target/performance-audit/hud-batching-baseline` and `target/performance-audit/hud-batching-final`.

| Browser | Preset | Six operations, before → after | Executor commands | Alert probes | `executeScript` | HUD deliveries/batches | Events delivered | Optimized payload bytes | DOM added/update mutations |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Chrome | STANDARD | 3.017 s → 2.989 s (-0.9%) | 148 → 138 | 19 → 14 | 85 → 80 | 19 → 14 | 19 → 19 | 10,483 | 55 / 238 → 55 / 238 |
| Chrome | DEBUG | 3.604 s → 3.085 s (-14.4%) | 200 → 150 | 45 → 20 | 111 → 86 | 45 → 20 | 45 → 45 | 24,452 | 131 / 578 → 131 / 578 |
| Firefox | STANDARD | 1.548 s → 1.535 s (-0.8%) | 148 → 138 | 19 → 14 | 85 → 80 | 19 → 14 | 19 → 19 | 10,479 | 55 / 238 → 55 / 238 |
| Firefox | DEBUG | 1.867 s → 1.612 s (-13.7%) | 200 → 150 | 45 → 20 | 111 → 86 | 45 → 20 | 45 → 45 | 24,451 | 131 / 578 → 131 / 578 |

The baseline transport sent one visible event per dispatch, so baseline deliveries equal alert probes. The enhanced payload-byte counter was added after that preserved baseline; baseline byte values are therefore unavailable and are not reconstructed from trace JSON. `executorCommands` counts calls accepted by `RemoteWebDriver.execute(CommandPayload)`, not decorated Java methods, physical HTTP retries, or BiDi frames. Command elapsed time includes transport plus browser execution because Selenium does not expose a reliable split.

The command reduction is deterministic: STANDARD removes 10 executor commands (6.8%) and DEBUG removes 50 (25.0%) per six-operation run. STANDARD wall-time differences are smaller than normal run-to-run spread and are therefore inconclusive; DEBUG recovered 14.4% on Chrome and 13.7% on Firefox in this local workload. Native click interception, browser work, and application delay remain unchanged. DEBUG retains all 45 visible events and the same DOM mutation totals; it now uses 20 batches rather than 45 individual deliveries. DOM state is applied synchronously before the WebDriver script returns, but browser paint latency was not measured and no paint-time claim is made.

The separate 300-entry USER-message burst intentionally remains synchronous rather than waiting for a batch window: both presets retained the newest 250 rows and reported 50 UI evictions. Median per-entry time was 14.628 ms STANDARD / 15.347 ms DEBUG in Chrome and 11.752 ms / 12.115 ms in Firefox (two warmups, five measured repetitions). Each run made 906 decorated client calls because a public USER message is an immediate flush; these are not protocol-command counts. The raw burst files are under `selenium-test-lens-browser-tests/target/performance-audit/hud-batching-final-burst300`.

No BrowserStack credentials or Grid endpoint were available for this audit. BrowserStack and WAN performance are therefore **NOT RUN**, not inferred from localhost. To measure a remote consumer, use the same source SHA/artifact, expose a reachable fixture, retain the same operation count, and record provider new-session/quit separately from Test Lens event dispatch.

## Stage 4 — bounded trace recorder

The bounded-recorder baseline was captured from `22d3fe7` before changing runtime retention. The optimized run
used the same harness and fixture from `22d3fe7+working-tree`: two warmups, five interleaved measured repetitions,
100 prepared HUD entries, and the same six-action, native-observation, failure-evidence, and TestNG lifecycle
workloads. Raw files are under `target/performance-audit/bounded-recorder-baseline` and
`target/performance-audit/bounded-recorder-optimized`.

Baseline reports contained 18 events / 42.7–42.8 KiB JSON for native observation, 23 events / 47.2–47.3 KiB
for the TestNG lifecycle, 49 events / 101.8–101.9 KiB for successful six-action sessions, and 59–65 events /
125.6–140.7 KiB for controlled failures. The largest serialized event was approximately 1.8 KiB. Those
distributions support defaults of 4,096 event/artifact references, 8 MiB estimated retained safe data, and
256 KiB per event: ordinary fixtures remain well below every bound while pathological sessions have a real cap.

| Browser | Workload | Baseline median (range) | Bounded median (range) | Interpretation |
| --- | --- | ---: | ---: | --- |
| Chrome | 100 prepared STANDARD entries | 15.623 ms/entry (14.008–16.004) | 16.122 ms (15.093–16.863) | overlap |
| Chrome | 100 prepared DEBUG entries | 15.546 ms/entry (14.349–19.437) | 16.414 ms (15.444–19.835) | overlap |
| Firefox | 100 prepared STANDARD entries | 12.863 ms/entry (12.524–13.659) | 13.092 ms (13.037–14.252) | overlap |
| Firefox | 100 prepared DEBUG entries | 12.424 ms/entry (12.069–12.588) | 13.344 ms (12.100–13.352) | overlap |
| Chrome | six real STANDARD actions | 2.864 s (2.764–2.951) | 2.849 s (2.834–2.934) | no measured regression |
| Chrome | six real DEBUG actions | 2.942 s (2.893–3.060) | 2.988 s (2.937–3.016) | overlap |
| Firefox | six real STANDARD actions | 1.498 s (1.415–1.576) | 1.469 s (1.452–1.514) | no measured regression |
| Firefox | six real DEBUG actions | 1.598 s (1.497–1.668) | 1.593 s (1.499–1.654) | no measured regression |

The optimized successful sessions retained 49 events and about 36.2 KiB by the deterministic in-memory
estimator. Controlled failures retained 61 Chrome events (about 46.5 KiB) and 63–65 Firefox events
(48.2–50.0 KiB). No normal fixture evicted or truncated an event. Finalization medians stayed in the existing
noise band (Chrome 11.4–14.3 ms; Firefox 10.6–11.2 ms depending on preset). Native-observation total medians
and the one-sample TestNG lifecycle cells also overlapped their baseline variability; they are not evidence of
a speedup or a demonstrated regression.

The structural cost is one redacted-data UTF-8 estimate per append and bookkeeping proportional to the event
payload, with no JSON serialization, filesystem access, WebDriver command, or global lock. Eviction work only
starts at a configured bound. `workload-lifecycle.csv` and `native-observation-operations.csv` now include
`retainedEvents`, `retainedEstimatedBytes`, `evictedEvents`, and `truncatedEvents` so future measurements do not
infer in-memory retention from exported JSON size.

## Stage 5 — structured runtime locator observations

The locator-observation baseline is source `68c303f0807ab3eb4cedc3af224c54c3905d4be4`; the structured run is
`68c303f+working-tree`. Both used headless Chrome 152 and Firefox 156, two warmups, and five interleaved measured
repetitions of the same native `find+click`, `find+clear`, and `find+sendKeys` workload. Raw full-matrix files are
under `target/performance-audit/selector-a1b-baseline` and `target/performance-audit/selector-a1b-structured`;
the corrected focused locator/source counters are under
`selenium-test-lens-browser-tests/target/performance-audit/selector-a1b-native-focused`.

| Browser | Profile | Structured action median (range) | Logical commands / `executeScript` | Events | Locator/source observations | Retained estimated bytes | JSON bytes |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Chrome | RAW | 119.103 ms (114.886–122.256) | 7 / 1 | 0 | 0 / 0 | 0 | 0 |
| Chrome | OBSERVED_DEFAULT | 426.423 ms (391.786–454.223) | 40 / 28 | 17 | 3 / 3 | 18,769 | 52,752 |
| Chrome | OBSERVED_FAST | 131.247 ms (116.211–159.308) | 7 / 1 | 11 | 3 / 3 | 862 | 5,186 |
| Chrome | OBSERVED_DEBUG | 491.074 ms (442.011–517.985) | 52 / 34 | 17 | 3 / 3 | 18,764 | 52,728 |
| Firefox | RAW | 95.885 ms (88.686–105.022) | 7 / 1 | 0 | 0 / 0 | 0 | 0 |
| Firefox | OBSERVED_DEFAULT | 333.580 ms (301.224–342.475) | 40 / 28 | 17 | 3 / 3 | 18,768 | 52,744 |
| Firefox | OBSERVED_FAST | 101.115 ms (98.425–109.433) | 7 / 1 | 11 | 3 / 3 | 862 | 5,186 |
| Firefox | OBSERVED_DEBUG | 402.047 ms (390.402–467.608) | 52 / 34 | 17 | 3 / 3 | 18,763 | 52,732 |

The structural result is the acceptance signal: every profile retained exactly the baseline logical-command and
`executeScript` counts, one business click, and the same event count. Three existing find events gained three
locator observations and three reused call sites; no second find, geometry read, DOM query, or JavaScript command
was introduced. In DEFAULT/DEBUG, deterministic retained size rose from about 14,970 to 18,768 bytes and median
JSON from about 45,812 to 52,744 bytes. FAST still records the observations while running, then its accepted
`SUMMARY_ONLY` PASS policy releases them: retained summary (862 bytes) and final JSON (5,186 bytes) are unchanged.

Wall time is not a speedup claim. The separated Chrome baseline was unusually noisy and slower across RAW and all
observed profiles; Firefox DEFAULT moved from 304.226 to 333.580 ms while DEBUG moved from 426.363 to 402.047 ms
and FAST remained approximately 102 ms. These mixed directions show run-to-run/environment variance rather than
a consistent locator-model latency effect. Source capture is performed once per eligible find occurrence and was
not added to ordinary technical reads.

JFR/browser traces are useful for CPU and allocation attribution but change the measured system. A separate 20-event, zero-warmup JFR using the JDK `profile` settings produced a four-second recording. It contained only four execution samples—too few for a CPU attribution claim—and showed the test spending its sampled time in framework startup/waiting/HTTP I/O rather than a demonstrated Java CPU hotspot. This result is supporting context, not the source of the reported speedup; the unprofiled repeated wall-time and command-count runs are the primary evidence. The installed Chrome 152 has no matching Selenium 4.39 CDP module in this repository, so a Chrome DevTools performance trace was **NOT RUN**; Selenium was not upgraded for the audit.

### Automatic action-label follow-up

The accepted `b8304b5` measurements above are the before baseline. The follow-up used the same three-command
native workload, two warmups, and five interleaved measured repetitions on local headless Chrome 152 and Firefox
156. The focused artifact is
`selenium-test-lens-browser-tests/target/performance-audit/selector-labels-focused`. The harness now records
Selenium 4.39's logical `getElementAccessibleName` command separately; it does not infer it from arguments or
script text.

| Browser | Profile | Before action median | Label follow-up median (range) | Commands before → after | `executeScript` before → after | Accessible-name calls | HUD batches after | Business clicks |
| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| Chrome | RAW | 119.103 ms | 386.905 ms (200.265–613.846) | 7 → 7 | 1 → 1 | 0 | 0 | 1 |
| Chrome | OBSERVED_DEFAULT | 426.423 ms | 1,071.513 ms (913.757–2,221.488) | 40 → 45 | 28 → 29 | 3 | 7 | 1 |
| Chrome | OBSERVED_FAST | 131.247 ms | 303.638 ms (241.596–690.942) | 7 → 7 | 1 → 1 | 0 | 0 | 1 |
| Chrome | OBSERVED_DEBUG | 491.074 ms | 1,241.856 ms (1,229.594–2,726.181) | 52 → 57 | 34 → 35 | 3 | 13 | 1 |
| Firefox | RAW | 95.885 ms | 109.627 ms (105.674–128.584) | 7 → 7 | 1 → 1 | 0 | 0 | 1 |
| Firefox | OBSERVED_DEFAULT | 333.580 ms | 422.094 ms (405.568–480.521) | 40 → 45 | 28 → 29 | 3 | 7 | 1 |
| Firefox | OBSERVED_FAST | 101.115 ms | 116.273 ms (112.064–117.413) | 7 → 7 | 1 → 1 | 0 | 0 | 1 |
| Firefox | OBSERVED_DEBUG | 402.047 ms | 523.047 ms (508.393–559.453) | 52 → 57 | 34 → 35 | 3 | 13 | 1 |

The structural delta is intentional and bounded. DEFAULT/DEBUG perform one accessible-name lookup for each of the
three unlabeled actions and one additional HUD revision batch; the remaining two logical commands are that
revision's existing alert probe and self-validating dispatch. FAST remains identical to its baseline command,
script, HUD-batch, and business-click counts. Wall-time samples, especially Chrome, moved with the whole browser
baseline and are too noisy to attribute as a stable latency regression; the extra DEFAULT round trips are therefore
reported explicitly rather than hidden behind a percentage claim.

## Network body capture

Added in 0.8.0 with [network body capture](advanced/network-bodies.md). The page sends its requests with `fetch`
to a local server, twelve at a time. Local headless Chrome 159 and Firefox 162, Selenium 4.39.0, JDK 17; six rounds
for each mode, the first discarded, medians of the remaining five. Nothing else was running on the machine.

- **page**: until the page reports that all its requests have finished.
- **settle**: after that, until Test Lens has recorded every response and every body.
- **trace JSON** and **report HTML**: size of the exported session.

300 `POST` requests, each with a 2 KB JSON response:

| Browser | Mode | page | settle | Bodies | trace JSON | report HTML |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Chrome | No network capture | 455 ms | 0 ms | 0 | 1 KiB | 78 KiB |
| Chrome | Events only, 0.7.2 | 489 ms | 1,457 ms | 0 | 2,664 KiB | 4,670 KiB |
| Chrome | Events only, 0.8.0 before body capture | 500 ms | 1,325 ms | 0 | 2,664 KiB | 4,684 KiB |
| Chrome | Events only, body capture off | 519 ms | 1,308 ms | 0 | 2,890 KiB | 5,236 KiB |
| Chrome | `observedRequestsOnly`, nothing observed | 489 ms | 1,334 ms | 0 | 2,987 KiB | 5,376 KiB |
| Chrome | Response bodies | 483 ms | 2,603 ms | 300 | 5,486 KiB | 8,929 KiB |
| Chrome | Request and response bodies | 480 ms | 2,754 ms | 600 | 6,212 KiB | 10,361 KiB |
| Chrome | Response bodies, `exportBodies(false)` | 482 ms | 2,786 ms | 300 | 4,342 KiB | 7,612 KiB |
| Firefox | No network capture | 487 ms | 0 ms | 0 | 1 KiB | 78 KiB |
| Firefox | Events only, body capture off | 1,096 ms | 0 ms | 0 | 3,004 KiB | 5,373 KiB |
| Firefox | `observedRequestsOnly`, nothing observed | 1,125 ms | 0 ms | 0 | 3,102 KiB | 5,516 KiB |
| Firefox | Response bodies | 1,079 ms | 687 ms | 300 | 5,836 KiB | 9,337 KiB |
| Firefox | Request and response bodies | 1,222 ms | 761 ms | 600 | 6,545 KiB | 10,734 KiB |
| Firefox | Response bodies, `exportBodies(false)` | 1,142 ms | 464 ms | 300 | 4,503 KiB | 7,805 KiB |

40 requests, each with a 200 KB JSON response:

| Browser | Mode | page | settle | Bodies | trace JSON | report HTML |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Chrome | No network capture | 140 ms | 0 ms | 0 | 1 KiB | 78 KiB |
| Chrome | Events only, body capture off | 155 ms | 309 ms | 0 | 393 KiB | 782 KiB |
| Chrome | `observedRequestsOnly`, nothing observed | 138 ms | 322 ms | 0 | 406 KiB | 801 KiB |
| Chrome | Response bodies | 134 ms | 4,967 ms | 40 | 6,782 KiB | 8,207 KiB |
| Chrome | Request and response bodies | 138 ms | 4,945 ms | 80 | 6,968 KiB | 8,499 KiB |
| Chrome | Response bodies, `exportBodies(false)` | 127 ms | 1,563 ms | 40 | 587 KiB | 1,101 KiB |
| Firefox | No network capture | 274 ms | 0 ms | 0 | 1 KiB | 78 KiB |
| Firefox | Events only, body capture off | 275 ms | 0 ms | 0 | 408 KiB | 800 KiB |
| Firefox | `observedRequestsOnly`, nothing observed | 231 ms | 0 ms | 0 | 421 KiB | 819 KiB |
| Firefox | Response bodies | 230 ms | 3,708 ms | 40 | 6,803 KiB | 8,231 KiB |
| Firefox | Request and response bodies | 236 ms | 3,888 ms | 80 | 6,993 KiB | 8,527 KiB |
| Firefox | Response bodies, `exportBodies(false)` | 217 ms | 501 ms | 40 | 621 KiB | 1,124 KiB |

What the numbers say:

- **The page is not slowed down by body capture.** The time until the page finished its requests is the same with
  bodies on and off, in both browsers. Bodies are read after the response, on a thread of their own.
- **With body capture off the cost is the one network capture already had.** Page and settle times are within the
  spread of 0.7.2 and of 0.8.0 before body capture. The trace is 8% larger (0.75 KiB a request) because each
  response now records its timing phases, protocol and query parameter names for the report.
- **Settle time on Chrome is Chrome's event delivery, not Test Lens.** Chrome delivers the events of 300 requests
  about 1.3 seconds after the page saw the responses, in 0.7.2 as well. Firefox delivers them at once.
- **Reading a small body costs about 4 ms on Chrome and 2 ms on Firefox**, one BiDi command each, after the test
  action has moved on.
- **A large exported body costs about 85 ms for each 200 KB**: about 40 ms to read and decode it and the rest to
  redact it field by field and write it to the trace. With `exportBodies(false)` only the read remains.
- **Published text is bounded.** One body contributes at most `maxExportedBodyChars` (65 536 characters by default) and a capture
  at most `maxTotalExportedChars`; the 200 KB bodies above are published cut, and marked as cut.
- An assertion does not wait for any of this: a read that an observation waits for goes first, and the observation
  gets the content before the copy for artifacts is made.

For a suite with many large responses, limit capture with `urlFilter`, `methods` or `observedRequestsOnly(true)`,
or keep the content out of artifacts with `exportBodies(false)`.
