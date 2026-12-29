# Test Lens 0.7.1 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.7.1 —
Diagnostics that say what they saw**. 0.7.1 follows 0.7.0 directly.

**Status: published on 2026-12-29.** The owner published the deployment of the release source `10c08f56`. The
publication receipts are listed at the end of this document.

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
| Unit tests of the reactor | 2206 tests, 0 failures, 39 skipped |
| Browser suite, Firefox | 181 tests, 0 failures, 26 skipped |
| Browser suite, Chrome 158 | 195 tests, 21 skipped; 2 failures in `BrowserProfileCleanupIT` while a second Chrome suite ran next to it, see below |
| `NetworkBiDiBrowserIT` repeated | 8 of 8 runs passed (6 Chrome, 2 Firefox) |
| Same-JAR Selenium matrix | 10 versions from 4.39.0 to 4.55.0: binary, local Chrome, Grid 4.53.0 and both report comparisons passed |
| Public API against `v0.7.0` | 7 types and 79 callables added, none removed |

### `BrowserProfileCleanupIT` next to a second Chrome suite

The last local run executed two halves of the Chrome suite at the same time. Two tests of `BrowserProfileCleanupIT`
failed because they found a new `scoped_dir*` directory in the shared temporary directory of the machine. The test
compares that whole directory before and after, so it also sees directories of other ChromeDriver processes. Run
without another Chrome suite, the class passed 6 of 6 tests in repeated runs, and the complete hosted Chrome suite
passed. The test and the product were not changed.

### Path length on Windows

`ReportPortabilityIT` failed in Chrome and Firefox when the project was tested from a deeply nested copy. The packaged
screenshots existed, but their paths had 296 characters, and a Windows browser opens at most 259. The nesting of that
copy came from the test setup. The cause was in the product as well:

- The directory of a session used the full test name, and the file name of a screenshot used the full label. A label
  above the file name limit of the file system made the capture fail.
- A packaged screenshot carried a second full UUID, 65 to 78 characters below the session directory.

Names are now bounded: the files of a session add at most 150 characters to `outputRoot`. `ArtifactPathLengthTest`
covers a 280-character test name with four attempts, its screenshots, the package and the unzipped Failure Bundle; it
fails without the change. `ReportPortabilityIT` opens the report and the unzipped bundle of such a test in the browser
from an `outputRoot` of 109 characters. No public API changed. Names within the limits are the same as in 0.7.0.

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

### Publication receipts

| Item | Receipt |
| --- | --- |
| Release source | `10c08f5693d7ae18781616b3a2d577951c460e00`, the merge of [PR #9](https://github.com/Test-Lens/selenium-test-lens/pull/9). Its tree is identical to the PR head `4e146d50`. |
| Hosted checks on the PR head | CI [52547781926](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52547781926): every blocking job passed, including Windows / Chrome 157, both browser suites and the Maven and Gradle consumers on JDK 17 and 21. Both non-blocking Chrome 158 canaries failed. |
| Hosted checks on the release source | CI [52550844436](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52550844436), Documentation [52550844453](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52550844453) and Release Check [52550851035](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52550851035): success. The non-blocking Chrome 158 canary passed locally and failed through Grid. |
| Chrome 158 canaries | They run a raw protocol probe without Test Lens. In the PR run, the raw BiDi responses disagreed with the controlled server at one redirect of each probe, which matches the known redirect-hop defect. |
| Signing | Built with JDK 17.0.20 and the `central-release` profile from a clean worktree at the release source, with key `7C21B14451B2C876E87796C2723272178ED7A876` (gpg-agent and pinentry; no passphrase stored) |
| Central deployment | `b90d9479-b911-4f6e-b867-7e0f427aedef`: VALIDATED with `autoPublish=false`, then published by the owner in the Central Portal |
| Uploaded bundle | SHA-256 `509d3316616ef07f18742babfe9a24d177f948cc013c88e4b0e8d954ee1be840` |
| Public artifacts | 16 coordinates under `io.github.test-lens`, the same set as 0.7.0. All 366 files downloaded from `repo1.maven.org` are byte-identical with the uploaded bundle. |
| Artifact checks | 61/61 signatures valid against the full fingerprint; 244/244 checksums valid; 16/16 POMs at 0.7.1; 15 JARs with maximum class-file major 61 (Java 17); `maven-metadata.xml` reports `release` 0.7.1 for all 16 coordinates |
| Tag | Signed annotated tag [`v0.7.1`](https://github.com/Test-Lens/selenium-test-lens/tree/v0.7.1) on the release source. Its signature is valid for the full fingerprint above. GitHub shows `unknown_key`, as for 0.6.0 and 0.7.0, because the public key is not registered there. |
| Documentation | Documentation run [52559021672](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52559021672) published `/0.7.1/` with the `latest` alias (`gh-pages` `c2edd1c7`). |
| Pages deployment | As with 0.6.0 and 0.7.0, the Pages deployment of the tag run reused build version `10c08f56`, which had already been deployed from `main`. Pages kept serving the earlier tree, and `/0.7.1/` returned 404. The next deployment from `main` serves the complete `gh-pages` tree. |
| GitHub Release | [Selenium Test Lens 0.7.1 — Diagnostics that say what they saw](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.7.1) |
| Post-release consumer smoke | See the next section |

### Post-release consumer smoke (2026-12-29)

The three consumer projects resolved 0.7.1 from Maven Central only: an empty local repository per Maven run, an empty
`GRADLE_USER_HOME` per Gradle run, no mirrors and no local installation. All 62 resolved Test Lens JAR and POM files are
byte-identical with the published bundle. Tests ran on Windows with JDK 17 and local headless Chrome 158.

| Consumer | Selenium 4.39.0 | Selenium 4.55.0 |
| --- | --- | --- |
| Maven, JUnit 5 extension and Allure | 15/15 PASS | 15/15 PASS |
| Maven, TestNG listener and factory | 2/2 PASS | 2/2 PASS |
| Gradle 8.10.2, JUnit 5 and Allure | 15/15 PASS | 15/15 PASS |

The checks of 0.7.0 were kept. New checks cover the Selenium version on the classpath, per-call timeouts, the
diagnostics of a failed wait, `OPTIONAL` and `REQUIRED` with a BiDi session, both policies without one, and a report of
a test with a long name that is opened in the browser after it was moved and after its Failure Bundle was unzipped.

The same Maven consumers ran against the staged files before publication. The first run failed in the report check: it
asked whether every image was loaded without waiting for lazy thumbnails. The check now requests every image and then
asserts that none is broken. The report was not changed.
