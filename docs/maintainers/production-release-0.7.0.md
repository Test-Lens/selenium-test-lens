# Test Lens 0.7.0 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.7.0 — Reports
that explain the failure**. 0.7.0 follows 0.6.0 directly.

**Status: published on 2026-12-09.** The owner approved the release source `c10197fc`. The publication receipts are
listed at the end of this document.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| HTML reports | Answer-first session, suite and log-exported reports | [Reports](../observability/reports.md), [What's new](../whats-new-0.7.0.md) |
| Sensor final failure | `SensorFailure` and `SensorDiagnostics` snapshots, public API additions | [Sensor final failure](../observability/reports.md#sensor-final-failure) |
| Runtime details | Allowlisted `runtime.*` attributes on the configuration event | [CHANGELOG](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md) |
| Fixes | Failure bundle attributes, page wait durations | [CHANGELOG](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md) |
| Release metadata | Reactor `0.7.0`, publication policy, MkDocs release fields, documentation | This document |

## Release process

The process is unchanged from [0.6.0](production-release-0.6.0.md):

1. Review and merge the verified source. Hosted CI and the manual **Release Check** workflow run on the merged commit.
2. Stage locally with the existing `central-release` profile. The profile signs with the existing key
   `7C21B14451B2C876E87796C2723272178ED7A876` through `gpg-agent` and pinentry, and uses `autoPublish=false` and
   `waitUntil=validated`. No passphrase is stored in any file, log or setting.
3. Validate the staged deployment, then publish it in the Central Portal after owner approval.
4. Verify the public Central artifacts and signatures.
5. Create the annotated tag `v0.7.0` on the published commit. The tag triggers the **Documentation** workflow, which
   publishes `/0.7.0/` and moves `latest`. Older versions stay unchanged.
6. Create the GitHub Release from the prepared [release notes](release-notes-0.7.0.md) and run the post-release
   consumer smoke test.

## Pre-publication evidence

Results are recorded below as each check completes.

### Page Health Guard performance: 0.6.0 and 0.7.0 under identical conditions

The full local Chrome `browser-it` run once reported a P2 failure in `PageHealthPerformanceIT`. The median overhead
of the guard on the success path was 15.9 ms against a limit of 12.9 ms. The test passed when run alone, and its code
path is unchanged since 0.6.0. The Page Health Guard and network packages have no source changes since `v0.6.0`.

To separate load from a regression, the unchanged test was run three times for each version. The runs alternated
between clean worktrees of `v0.6.0` (`69f6c407`) and the 0.7.0 candidate (`79b2e8a2`). The machine, headless
Chrome 158 and JDK 17 were the same, and nothing else was running. The limit is the larger of 5% of the median
without the guard and 2 ms, so it follows the machine's speed.

| Run | Median without guard | Median with guard | Median overhead | Limit | Commands per operation |
| --- | --- | --- | --- | --- | --- |
| 0.6.0, run 1 | 334.9 ms | 341.2 ms | 6.4 ms | 16.7 ms | 15.00 = 15.00 |
| 0.6.0, run 2 | 310.5 ms | 307.9 ms | -2.6 ms | 15.5 ms | 15.00 = 15.00 |
| 0.6.0, run 3 | 236.9 ms | 239.6 ms | 2.7 ms | 11.8 ms | 15.00 = 15.00 |
| 0.7.0, run 1 | 285.6 ms | 291.4 ms | 5.8 ms | 14.3 ms | 15.00 = 15.00 |
| 0.7.0, run 2 | 322.5 ms | 324.8 ms | 2.3 ms | 16.1 ms | 15.00 = 15.00 |
| 0.7.0, run 3 | 282.1 ms | 281.8 ms | -0.3 ms | 14.1 ms | 15.00 = 15.00 |

Every run passed, with no probe on the success path. The mean overhead was 2.1 ms for 0.6.0 and 2.6 ms for 0.7.0.
Both ranges lie within the same noise band of about 9 ms, and the guard issues no extra WebDriver command.

**Conclusion.** The earlier failure came from load on the machine during the full browser run. A CPU-bound
neighbour widens the measured spread and lowers the limit. It is not a regression, and the threshold was not changed.

### Publication receipts

| Item | Receipt |
| --- | --- |
| Release source | `c10197fc6e6930aa31ed1fc67a309c469d5a9f19`, the merge of [PR #7](https://github.com/Test-Lens/selenium-test-lens/pull/7). Its tree is identical to the PR head `2aebec06`, on which the full `mvn verify` passed. |
| Hosted checks on the release source | CI [48192530240](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48192530240), Documentation [48192530219](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48192530219) and Release Check [48192568269](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48192568269): success |
| Signing | Built with JDK 17.0.20 and the `central-release` profile from a clean worktree at the release source, with key `7C21B14451B2C876E87796C2723272178ED7A876` (gpg-agent and pinentry; no passphrase stored) |
| Central deployment | `1c1d3431-ace8-4b29-ba2b-e63e8f19b581`: VALIDATED with `autoPublish=false`, then published by the owner in the Central Portal |
| Uploaded bundle | SHA-256 `539763b3e5b856a6707751cbab1c72d71d664dc2a1050d21cb26e5de5fedbce5` |
| Public artifacts | 16 coordinates under `io.github.test-lens`, the same set as 0.6.0, with no internal modules. All 366 files downloaded from `repo1.maven.org` are byte-identical with the uploaded bundle. See the next row for the checks. |
| Artifact checks | 61/61 signatures valid against the full fingerprint; 244/244 checksums valid; 16/16 POMs at 0.7.0 without SNAPSHOT; 15 JARs with maximum class-file major 61 (Java 17); `SensorFailure` present in the core main, sources and Javadoc JARs; `maven-metadata.xml` reports `release` 0.7.0 |
| Tag | Signed annotated tag [`v0.7.0`](https://github.com/Test-Lens/selenium-test-lens/tree/v0.7.0) on the release source. Its signature is valid for the full fingerprint above. |
| Documentation | Documentation run [48247236203](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48247236203) published `/0.7.0/` with the `latest` alias (`gh-pages` `7dfa39eb`). `/0.6.0/` and older versions are unchanged. See the next row for the Pages deployment. |
| Pages deployment | As with 0.6.0, the tag run's Pages deployment reused build version `c10197fc`, which had already been deployed from `main`, so Pages kept serving the earlier tree. The next deployment from `main` serves the complete `gh-pages` tree. |
| GitHub Release | [Selenium Test Lens 0.7.0 — Reports that explain the failure](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.7.0) |
| Post-release consumer smoke | See the next section |

### Post-release consumer smoke (2026-12-09)

The three consumer projects from 0.6.0 were updated to 0.7.0 and resolved it from Maven Central only. The Maven projects used an empty local repository and settings without mirrors. The Gradle project used an empty `GRADLE_USER_HOME` and `mavenCentral()` only. All 31 resolved Test Lens files are byte-identical with the published bundle. Tests ran against local headless Chrome 158.

| Consumer | Result |
| --- | --- |
| Maven, JUnit 5 extension and Allure | 8/8 PASS |
| Maven, TestNG listener and factory | 2/2 PASS |
| Gradle 8.10.2, JUnit 5 and Allure | 8/8 PASS |

The 0.6.0 checks were kept: a healthy-page click, JSON and HTML reports, an Allure attachment, step and `OverlayWait` durations, and the Page Health Guard cases. A Chrome "site can't be reached" page without BiDi gave `CONNECTION_ERROR` in 60 ms, or 280 ms through TestNG. An HTTP 503 page with BiDi gave `SERVICE_UNAVAILABLE` in 38–39 ms. An expected 404 gave an ordinary locator failure, and the disabled guard waited the full 2 s timeout.

A new check covers 0.7.0. It marks a session as a sensor and lets a locator miss its 2 s timeout. `sensorFailure()` then returns a `FAILED` snapshot, `UNKNOWN` with reason `NO_ASSERTION_REFERENCE` because the failure was a locator action rather than an assertion. The exported HTML report opens with **Why it failed** and keeps the earlier sections under `id="technical-details"`.

The first Maven JUnit 5 attempt failed once. The refused-connection page was classified as `BROWSER_ERROR` instead of `CONNECTION_ERROR`. The Chrome error code of that run was not retained. The same test then passed in 2/2 isolated and 4/4 full-class runs on 0.7.0, and in 1/1 isolated and 3/3 full-class runs on the published 0.6.0 artifacts, alternating on the same machine. The Page Health Guard package has no source changes since `v0.6.0`. No harness or product change was made for it.
