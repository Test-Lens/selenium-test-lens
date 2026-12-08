# Test Lens 0.6.0 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.6.0 — Runtime
Reliability & Automatic Page Health Guard**. 0.6.0 follows 0.5.2 directly; there is no 0.5.3.

**Status: published on 2026-12-08.** The owner approved the release source `69f6c407`. The publication receipts are
listed at the end of this document.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| Runtime reliability | Real wait outcomes, cancellation, monotonic time, locale independence | [Runtime reliability audit](runtime-reliability-audit-0.6.0.md) |
| Code quality | Formatting-only commit for 105 long-line sources | [Source formatting](code-formatting-0.6.0.md) |
| Automatic Page Health Guard | New default-on guard, public API additions | [Feature guide](../features/page-health-guard.md), [performance campaign](page-health-guard-performance-0.6.0.md) |
| Release metadata | Reactor `0.6.0`, publication policy, MkDocs release fields, documentation | This document |

## Release process

The process is unchanged from [0.5.2](production-release-0.5.2.md) and
[documentation versioning](documentation-versioning.md):

1. Review and merge the verified source. Hosted CI and the manual **Release Check** workflow run on the merged commit.
   Release Check builds without signing.
2. Stage locally with the existing `central-release` profile. The profile signs with the existing key
   `7C21B14451B2C876E87796C2723272178ED7A876` through `gpg-agent` and pinentry, and uses `autoPublish=false` and
   `waitUntil=validated`. No passphrase is stored in any file, log or setting.
3. Validate the staged deployment, then publish it in the Central Portal after owner approval.
4. Verify the public Central artifacts and signatures.
5. Create the annotated tag `v0.6.0` on the published commit. The tag triggers the **Documentation** workflow:
   - Mike publishes `/0.6.0/` and moves `latest` to 0.6.0;
   - `/0.5.2/` and older versions stay unchanged;
   - there is no `mkdocs gh-deploy` and no force-push.
6. Create the GitHub Release from the prepared [release notes](release-notes-0.6.0.md) and run the post-release
   consumer smoke test.

## Pre-publication evidence

Results are recorded below as each check completes.

### Local certification (Windows 11, 2026-12-08)

All runs used the candidate source on branch `feat/page-health-guard` with reactor version `0.6.0`, offline Maven,
and no hosted CI. Hosted results are listed in the next section.

| Check | Environment | Result |
| --- | --- | --- |
| Full reactor (`mvn verify`), commit `6e26b422` | JDK 17.0.20, isolated Maven repository | 1939 tests, 0 failures, 0 errors, 39 skipped (the same 39 skips as 0.5.2) |
| Full reactor and all `browser-it` suites, commit `6e26b422` | JDK 21.0.10, headless Firefox 161.0.1 | 2105 tests, 0 failures, 0 errors, 62 skipped (55 as before, plus the 7 `PageHealthGridIT` methods without `-Dtest.grid.url`) |
| Full reactor and all `browser-it` suites, commit `6e26b422` | JDK 21.0.10, headless Chrome 158.0.8127.108 | 2105 tests, 1 failure, 0 errors, 57 skipped. The failure is the pre-existing timing race described below. |
| Earlier runs, commit `b9860e61` | JDK 21 / JDK 17 / Chrome / Firefox | 1933 / 1933 / 2092 / 2092 tests, 0 failures |
| `PageHealthGuardBrowserIT` scenarios | Chrome and Firefox | 24 of 24 passed in each browser; renderer crash NOT VERIFIED in Firefox (no deterministic trigger) |
| `PageHealthPerformanceIT` (P1-P7) | Chrome and Firefox | All hard criteria passed; see the [performance campaign](page-health-guard-performance-0.6.0.md) |
| `PageHealthGridIT` (Selenium Grid 4.53.0 standalone, `RemoteWebDriver`) | JDK 21, Chrome 158 and Firefox 161 | 7 of 7 in each browser: no BiDi/CDP error page, BiDi HTTP 503, command parity on a healthy page (150 = 150), missing element, expected 404, parallel isolation, session deleted on the Grid. See the [guide](../features/page-health-guard.md#selenium-grid). |
| BrowserStack | - | NOT VERIFIED: no BrowserStack credentials or configuration exist in this environment, and no paid service was configured. |
| Selenium binary matrix (`test-selenium-bidi-compatibility.ps1`) | JDK 21 | PASS on 4.39.0, 4.40.0, 4.41.0, 4.45.0, 4.46.0, 4.47.0, 4.51.0, 4.52.0, 4.53.0 with one frozen Lens JAR |
| Reactor versions (`check-reactor-versions.ps1 -IncludeBrowserIt`) | - | 22 projects use 0.6.0 |
| Public API (`check-public-api.ps1`, `check-public-api-since.ps1`) | - | 811 types, 5843 callables; additions only; 18 types and 134 callables `@since 0.6.0` against `v0.5.2`; see the [API review](page-health-guard-api-review-0.6.0.md) |
| Central profile without signing (`-Pcentral-release -Dgpg.skip=true verify`) | JDK 17 | BUILD SUCCESS |
| Release packaging (`validate-release-packaging.ps1`) | - | PASS; 61 files, the same 16 coordinates and classifiers as 0.5.2 |
| Published bytecode (`validate-published-bytecode.ps1`) | - | PASS; 15 JARs, maximum class-file major 61 (Java 17) |
| Clean-room consumers (`validate-consumer-compatibility.ps1`) | JDK 17, empty local repository | PASS; Maven, Gradle and optional Allure consumers |
| Stable documentation examples, Gradle wrapper, prepared-release policy, Javadoc language, release doc repair | - | PASS |
| Documentation: links, signatures, product overview, AI Integration Builder, version boundary | - | PASS |
| `mkdocs build --strict` | MkDocs 1.6.1, Material 9.7.7 | PASS |
| `validate-versioned-docs.ps1` | PowerShell 7.7.0 (portable, Microsoft-signed, SHA-256 verified) | PASS: dev=0.6.0 source, latest=0.6.0, history preserved, SEO contract PASS. The first run revealed that the CHANGELOG `[Unreleased]` section and compare link still targeted `v0.5.2`; fixed in `3e6735ec`. One of three runs failed in the local Python HTTP probe of `check-doc-seo.ps1` (`Error while copying content to a stream`), before any content assertion; the rerun with unchanged input passed. |
| `test-release-tooling.ps1` | PowerShell 7.7.0 | PASS. Under Windows PowerShell 5.1 or a Git Bash parent shell it fails on the non-ASCII fixture path because of console encoding, identically on `v0.5.2`. |
| `check-patch-release.ps1` | - | Not applicable: it accepts patch releases only (`0.x.y`, `y >= 1`). Its individual checks are listed above. |

Pre-existing timing race: `RealBrowserContractsIT.automaticHighlightStatesReceiveFullDurationsAndIgnoreStaleTransitions`.

- **Mechanism.** The test samples fixed-duration highlight states (ACTION 350 ms, SUCCESS 650 ms) through
  `WebDriverWait` with its default 500 ms polling interval, then checks SUCCESS once more after five further
  WebDriver commands. Whether a sample falls inside a state depends on the polling phase.
- **On the unchanged `v0.5.2` baseline.** The sampling skipped ACTION, and the test timed out at line 991.
- **On commit `6e26b422`.** SUCCESS was observed late and had expired at the single check on line 1025 ("late
  transitional feedback cannot repaint a terminal state").
- **Other runs.** The test passed in the full Chrome run of commit `b9860e61`.
- **Unchanged code.** Neither the test nor the highlight runtime changed since `v0.5.2`.
- **Not altered for this release.** The test was not modified, and no timeout was raised. A fix belongs to a separate
  change, for example sampling the recorded highlight timeline instead of polling the live DOM.

### Hosted CI and Release Check ([PR #5](https://github.com/Test-Lens/selenium-test-lens/pull/5))

| Source | CI | Documentation | Release Check |
| --- | --- | --- | --- |
| `9dcd73fb` | [48041964221](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48041964221): failure | [48041964230](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48041964230): success | [48041978921](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48041978921): failure |
| `b94d7eb8` | [48044081509](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48044081509): success, all jobs including both non-blocking Chrome 158 canaries | [48044081532](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48044081532): success | [48044071128](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48044071128): success |

#### The `9dcd73fb` failure

- **What failed.** `StepDurationTimelineRegressionTest.failedStepKeepsMeasuredDurationAndClosesTheScope`, a 0.6.0
  regression test, failed in three Linux jobs: a 40 ms step body measured about 0.6 ms.
- **Cause.** `LockSupport.parkNanos` returns at once when the thread holds a park permit left by an earlier test in
  the same fork. The first test of the class consumed the permit, and the second measured 43 ms. Product timing was
  correct.
- **Reproduction.** Unparking the thread before the test reproduced the failure deterministically on Windows.
- **Fix.** `b94d7eb8` spends the work against a `System.nanoTime()` deadline, and both tests now pre-arm a permit.
  The assertion of at least 40 ms is unchanged.

#### The non-blocking local canary on `9dcd73fb`

The local Chrome 158 protocol canary (`ProtocolRedirectIntegrityTest`, raw BiDi without Test Lens) reported a
missing redirect response at stimulus 42. This is the upstream stock Linux Chrome 158 `chromium-bidi` redirect
mapping defect recorded for [0.5.2](production-release-0.5.2.md). The same canary family also failed on `main`
`4ad79ccc` (grid variant), and its code is unchanged since `v0.5.2`. No change was made for it, and both canaries
passed on `b94d7eb8`.

### Signing preflight

The owner entered the passphrase through local pinentry; a detached proof signature verified with key `7C21B14451B2C876E87796C2723272178ED7A876`. The existing `central-release` profile then completed signed `verify` (no deploy; `autoPublish=false`, `waitUntil=validated` unchanged) on JDK 17 for commit `e7b79298` with:

```powershell
mvn -B -o -Pcentral-release -DskipTests `
  '-Dgpg.keyname=7C21B14451B2C876E87796C2723272178ED7A876' `
  '-Dgpg.executable=C:/Program Files/GnuPG/bin/gpg.exe' `
  '-Dgpg.useagent=true' verify
```

**All 61 signatures across the 16 publishable coordinates verified against the expected fingerprint** (parent POM; 15 module POMs, main JARs, sources and Javadoc), the same inventory as 0.5.2. No key was generated or exported, and no passphrase was written to any file, log, setting or environment variable. This is local signing evidence, not a Central deployment. The final signed artifacts for Central are built again from the exact merged release commit.

### Publication receipts

| Item | Receipt |
| --- | --- |
| Release source | `69f6c40771ca83a88315ed224b29a8fd2b1e1a82`, the merge of [PR #5](https://github.com/Test-Lens/selenium-test-lens/pull/5) |
| Hosted checks on the release source | CI [48049772279](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48049772279), Documentation [48049772146](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48049772146) and Release Check [48049810257](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48049810257): success. Only the non-blocking local Chrome 158 canary failed (the upstream defect described above). |
| Signing | Built with JDK 17 and the `central-release` profile from a clean worktree at the release source, with key `7C21B14451B2C876E87796C2723272178ED7A876` (gpg-agent and pinentry; no passphrase stored) |
| Central deployment | `9e2fcc02-0227-49b1-a1c7-b12102791fba`: VALIDATED with `autoPublish=false`, then published by the owner in the Central Portal; the final status is `PUBLISHED` |
| Uploaded bundle | SHA-256 `a009137316b72849fd32494b98a951b5b912ec17beeae4aa9162846fd24a86d6` |
| Public artifacts | 16 coordinates under `io.github.test-lens`, the same set as 0.5.2, with no internal modules. All 366 files downloaded from `repo1.maven.org` are byte-identical with the uploaded bundle. See the next row for the checks. |
| Artifact checks | 61/61 signatures valid against the full fingerprint; 244/244 checksums valid; POM, JAR, sources and Javadoc present for every module (the parent has a POM only); 15 JARs with maximum class-file major 61 (Java 17); `maven-metadata.xml` reports `release` 0.6.0 |
| Tag | Signed annotated tag [`v0.6.0`](https://github.com/Test-Lens/selenium-test-lens/tree/v0.6.0) on the release source. Its signature is valid for the full fingerprint above. |
| Documentation | Mike published `/0.6.0/` with the `latest` alias in Documentation run [48071637033](https://github.com/Test-Lens/selenium-test-lens/actions/runs/48071637033). `/0.5.2/` and older versions are unchanged. See the next row for the Pages deployment. |
| Pages deployment | The tag run's Pages deployment reused build version `69f6c407`, which had already been deployed from `main`, so Pages kept serving the earlier tree. The next deployment from `main` serves the complete `gh-pages` tree. |
| GitHub Release | [Selenium Test Lens 0.6.0 — Runtime Reliability & Automatic Page Health Guard](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.6.0) |
| Post-release consumer smoke | See the next section |

### Post-release consumer smoke (2026-12-08)

Three new consumer projects resolved 0.6.0 from Maven Central only. The Maven projects used an empty local repository and settings without mirrors. The Gradle project used an empty `GRADLE_USER_HOME` and `mavenCentral()` only. All resolved Test Lens files matched the published inventory. Tests ran against local headless Chrome.

| Consumer | Result |
| --- | --- |
| Maven, JUnit 5 extension and Allure | 7/7 PASS |
| Maven, TestNG listener and factory | 2/2 PASS |
| Gradle 8.10.2, JUnit 5 and Allure | 7/7 PASS |

The tests covered:

- a locator click on a healthy page;
- JSON and HTML reports;
- an Allure attachment;
- a step duration of at least the real work;
- `OverlayWait` terminal events: `DONE`/PASSED and `TIMEOUT`/FAILED, with real durations.

Page Health Guard results:

- A Chrome "site can't be reached" page without BiDi gave `CONNECTION_ERROR` in 64–67 ms, or 295 ms through TestNG, with a 15 s timeout. The query value was not leaked.
- An HTTP 503 page with BiDi gave `SERVICE_UNAVAILABLE`, status 503, in 44–53 ms.
- An expected 404 inside `expectHttpStatus(404)` gave an ordinary locator failure.
- With `PageHealthOptions.disabled()`, the locator failure came after the full 2 s timeout.

The first smoke attempt failed in the harness: Chrome reports `ERR_CONNECTION_REFUSED` from `driver.get(...)`, which Test Lens does not intercept, as documented. The harness then tolerated that navigation error in the same way as `PageHealthGridIT`.
