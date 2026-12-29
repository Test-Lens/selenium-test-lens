# Test Lens 0.7.1 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.7.1 —
Diagnostics that say what they saw**. 0.7.1 follows 0.7.0 directly.

**Status: release candidate.** The publication receipts are added after publication.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| Locator and action observability | Failed waits report method, selector, condition, timeout, elapsed time and last observed state; per-call timeouts | [Waiting](../elements/waiting.md#what-a-failed-wait-reports-071) |
| Reports and artifacts | Step-centric reports, portable report packages, artifact statuses and checksums | [Reports](../observability/reports.md) |
| Managed Auth State | Lifecycle stages in the exception, the trace and the report | [Auth state](../advanced/auth-state.md#diagnosing-a-failed-lifecycle-071) |
| Network capture | `NetworkCaptureAvailability`, `captureState()`, bounded start recovery, release of a lost capture | [Capture availability policy](../advanced/network.md#capture-availability-policy-071) |
| Step exceptions | Bounded and redacted before shortening, on every route | [What a failed step records](../advanced/steps-business-assertions.md#what-a-failed-step-records-071) |

## Release process

The process is unchanged from [0.7.0](production-release-0.7.0.md): reviewed pull request, hosted CI, **Release Check**
on the merged commit, a signed Central deployment with `autoPublish=false`, publication, verification of the public
artifacts, the signed tag `v0.7.1`, versioned documentation, the GitHub Release and a post-release consumer smoke test.

## Pre-publication evidence

Local qualification on Windows 11 with JDK 17, headless Chrome 158 and Firefox. Hosted runs are recorded with the
publication receipts.

| Check | Result |
| --- | --- |
| Unit tests of the reactor | 2203 tests, 0 failures, 39 skipped |
| Browser suite, Firefox | 180 tests, 0 failures, 26 skipped |
| Browser suite, Chrome 158 | 194 tests, 0 failures, 21 skipped |
| `NetworkBiDiBrowserIT` repeated | 8 of 8 runs passed (6 Chrome, 2 Firefox) |
| Same-JAR Selenium matrix | 10 versions from 4.39.0 to 4.55.0: binary, local Chrome, Grid 4.53.0 and both report comparisons passed |
| Public API against `v0.7.0` | 7 types and 79 callables added, none removed |

### Redirect correlation in Chrome 158

One earlier full Chrome run failed because the final hop of a redirect chain was reported with the status of the
previous hop. A stress test with an independent Selenium listener reproduced this once in 6200 chains: none in 3200
chains on an idle machine and one in 3000 chains with 20 busy threads. The independent listener received the same
event as Lens, so the browser reported it that way. In that run the listener was also subscribed to
`network.responseStarted`, which Selenium 4.39.0 cannot decode for Chrome 158. Two occurrences are too few to name a
trigger. It matches the known redirect-hop defect of the stock 158 mapper; the release gate stays on Chrome 157.

### Cost of the start recovery

100 starts and stops of a healthy capture per round, Chrome 158, median start time:

| Round | 0.7.0 | 0.7.1 default | 0.7.1 `REQUIRED`, 3 attempts |
| --- | --- | --- | --- |
| 1 | 6.28 ms | 5.97 ms | 6.04 ms |
| 2 | 6.31 ms | 6.88 ms | 6.21 ms |
| 3 | 7.00 ms | 8.62 ms | 9.71 ms |
| 4 | 5.59 ms | 5.89 ms | 6.20 ms |
| 5 | 5.72 ms | 5.97 ms | 6.19 ms |

All three variants were slower in round 3; the cause was not determined. A wire-level test asserts that a successful
start sends the same commands with and without recovery. When every attempt fails at once, one, two and three attempts
took 0, 256 and 779 ms, which is the backoff.

### Not covered

No run against BrowserStack or another hosted provider was made. The unanswered `session.subscribe` that motivated the
availability policy was reproduced only with a simulated endpoint.
