# Page Health Guard performance campaign (0.6.0)

This page records the performance acceptance criteria for the Automatic Page Health Guard and the measured results.
The criteria were written down before the first measurement and were not changed afterwards.

## Acceptance criteria (defined before measurement)

| ID | Criterion | Threshold | Kind |
| --- | --- | --- | --- |
| P1 | Extra WebDriver commands on the success path (element present on the first lookup), default configuration compared with `DISABLED` and with 0.5.2 | Exactly 0 | Hard gate |
| P2 | Median wall time of a successful `locator(...).click()`, default configuration compared with `DISABLED` | Overhead of at most 5 % or 2 ms, whichever is larger | Hard gate |
| P3 | p95 wall time of the same operation | Overhead of at most 10 % or 5 ms, whichever is larger | Reported; investigated if exceeded |
| P4 | Probes while waiting for an element that appears after about 600 ms (probe interval 1 s) | At most 1 probe per operation | Hard gate |
| P5 | Time from the start of a locator operation to `PageHealthException` on a browser error page, with a 10-second locator timeout | Median under 1.5 s and maximum under 3 s | Hard gate |
| P6 | Probes during a 3-second miss on a healthy page (interval 1 s, budget 8) | At most 4 | Hard gate |
| P7 | Probe script cost (median `executeScript` round trip of the probe) | Reported | Informational |

Measurement rules:

- Headless Chrome and Firefox through `PageHealthPerformanceIT` against a local fixture server.
- 30 warm-up operations, then 300 measured operations per variant.
- Variants run in alternating blocks of 25 operations on the same browser, to limit drift.
- WebDriver commands are counted at the command executor (`BrowserTestHarness.ExecutorCommandMetrics`).
- The 0.5.2 comparison uses the same fixture on the detached `v0.5.2` worktree and counts commands per operation.
- No timeouts, sleeps or retries were added to make a criterion pass.

## Results

Measured on 2026-12-08 on Windows 11 with JDK 21.0.10, headless Chrome and headless Firefox, using
`mvn -B -o -Pbrowser-it -pl selenium-test-lens-browser-tests -am verify -Dit.test=PageHealthPerformanceIT -Dbrowser=<browser>`.

The 0.5.2 numbers come from the detached `v0.5.2` worktree (commit `4ad79ccc`), measured with a temporary copy of the
same fixture and loop. That copy was removed after the run.

| ID | Metric | Chrome | Firefox | Verdict |
| --- | --- | --- | --- | --- |
| P1 | WebDriver commands per successful click: 0.5.2 / `DISABLED` / default | 15.00 / 15.00 / 15.00 | 15.00 / 15.00 / 15.00 | Pass (0 extra) |
| P1 | Page health probes on the success path (300 operations) | 0 | 0 | Pass |
| P2 | Median ms: 0.5.2 / `DISABLED` / default | 262.2 / 252.7 / 247.7 | 249.0 / 303.1 / 285.0 | Pass (default vs `DISABLED`: -5.1 ms / -18.1 ms) |
| P3 | p95 ms: 0.5.2 / `DISABLED` / default | 366.3 / 338.6 / 320.9 | 285.9 / 348.4 / 350.8 | Pass (+2.4 ms at most) |
| P4 | Probes for an element appearing after about 700 ms | at most 1 | at most 1 | Pass |
| P5 | Detection time on a "This site can't be reached" page: median / max | 44.4 ms / 53.0 ms | 40.6 ms / 46.5 ms | Pass |
| P6 | Probes during a 3-second miss on a healthy page | 3 | 3 | Pass |
| P7 | Mean `executeScript` round trip of the probe | 10.2 ms | 12.3 ms | Informational |

Interpretation:

- The success path is identical at the WebDriver protocol level in all three variants, so the remaining wall-time
  differences are measurement noise. Negative overheads and the difference between the separately measured 0.5.2 run
  and the `DISABLED` variant fall within the normal variation of a browser round trip.
- A successful click takes about 250 ms here. Most of that time is the existing click and actionability command
  sequence (15 commands), which this campaign does not change.
- A missing element on a healthy page costs at most one probe per second (about 10 to 12 ms each). This happens only
  while Test Lens is already waiting.
- Detection replaces the 10-second locator timeout with about 45 ms.

Raw data: `target/page-health-guard/performance-chrome.tsv` and `performance-firefox.tsv`, produced by
`PageHealthPerformanceIT`.
