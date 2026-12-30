# Test Lens 0.7.2 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.7.2 —
Screenshots of the page that failed**. 0.7.2 follows 0.7.1 directly.

**Status: published on 2026-12-30.** The owner published the deployment of the release source `bd8d027d`. The
publication receipts are listed at the end of this document.

## Scope

| Area | Change | Evidence |
| --- | --- | --- |
| Moment of the capture | Adapters capture directly after the failure, before teardown; `captureFailureEvidence()` for other integrations | [Screenshots](../observability/screenshots-evidence.md), [TestNG without the adapter](../integrations/testng-manual.md) |
| Identity of the page | An image of a page that replaced the original one is never published | [Screenshots](../observability/screenshots-evidence.md) |
| Full-page capture | Independent of temporary script state, restores the page, one capture per session at a time, viewport fallback in failure bundles | [Screenshots](../observability/screenshots-evidence.md) |
| Masks | `VisualMaskProvider`, `ifPresent`, `named`, causes of failed masks | [Visual redaction](../security/visual-redaction.md#masks-supplied-at-capture-time-072) |

## Release process

The process is unchanged from [0.7.1](production-release-0.7.1.md):

1. Pull request with the reactor at 0.7.2; every blocking job of CI and Documentation passes.
2. Merge; CI, Documentation and **Release Check** pass on the merged commit.
3. Signed Central deployment from a clean worktree at the merged commit with `autoPublish=false`. The owner unlocks the
   signing key.
4. Verification of the validated bundle: signatures, checksums, POMs, bytecode, and the consumer projects against the
   staged files.
5. The owner publishes the deployment in the Central Portal.
6. Verification of the public artifacts, the signed tag `v0.7.2`, versioned documentation, the GitHub Release and the
   consumer projects against Maven Central with empty local repositories.
7. Pull request with the receipts, which also refreshes the Pages deployment.

## Pre-publication evidence

Local qualification on Windows 11 with JDK 17, headless Chrome 158 and Firefox. Hosted runs are recorded with the
publication receipts.

| Check | Result |
| --- | --- |
| Unit tests of the reactor | 2235 tests, 0 failures, 39 skipped |
| Browser suite, Chrome 158 | 189 passed, 0 failures, 16 skipped |
| Browser suite, Firefox | 169 passed, 0 failures, 22 skipped. The suite ran before the corrections of the independent review; the two classes that cover the corrected code were repeated afterwards (15 passed, 1 skipped without a Grid) |
| `FullPageCaptureLifecycleIT`, `FailureEvidenceContextIT` with Selenium 4.55.0 on Grid 4.55.0 | 16 of 16 passed |
| Manual TestNG consumer | 5 of 5 passed. A control run without the capture call failed in 3 of 5 tests, so the project detects images taken after teardown |
| Public API against `v0.7.1` | 1 type and 14 callables added, none removed |

### Reproduction on 0.7.1

A probe ran the published 0.7.1 artifacts with Selenium 4.55.0 on Grid 4.55.0 and `FULL_PAGE` failure screenshots. The
test server answered the navigation during the capture with HTTP 403:

| Interference | 0.7.1 | 0.7.2 |
| --- | --- | --- |
| Navigation directly after the first tile | Diagnostic image missing with `javascript error: Full-page capture state is unavailable`; the clean image shows the 403 page | `DOCUMENT_CHANGED`, no image of the 403 page |
| Navigation between two tiles | Both images show the 403 page, no error | `DOCUMENT_CHANGED`; the first tile of the original page is kept |
| The page deletes the temporary script state | Diagnostic image missing; a guard stylesheet stays in the page | Both images complete, page restored |

### Independent review

A review of the production code before the release found defects in the new code. They were corrected with regression
tests:

- The new viewport fallback could publish an image from inside a frame although the masks of the page around it had not
  been looked up. A capture inside a frame has no fallback, and supplied masks withhold an image taken in a frame.
- When the first identification of the page failed, for example because of an open alert, a later page could be shown
  without a note. The image now carries a warning.
- A page that replaced the original one could keep an animation guard or a changed scroll position.
- An `Error` of a mask provider or a lack of memory could replace the exception of the test. It is reported as a capture
  failure.

### One unit test measured two clocks

`UiLocatorWaitObservabilityTest.perCallTimeoutAppliesToThatCallOnlyAndTheDefaultStaysConfigured` failed once in four full
runs with 399 ms instead of at least 400 ms. The test measures with the monotonic clock, while Selenium ends the wait by
the wall clock; [Observability limitations](../observability/limitations.md#locator-waits) describes the difference.
The locator code and the test are the same as in 0.7.1 and were not changed.

### Not covered

No run against BrowserStack or another hosted provider was made, and Safari was not tested. The identity of a page is
its `performance.timeOrigin`.

### Publication receipts

| Item | Receipt |
| --- | --- |
| Release source | `bd8d027dd97d551e18a5b6e5a620285ccfee644f`, the merge of [PR #11](https://github.com/Test-Lens/selenium-test-lens/pull/11). Its tree is identical to the PR head `9dfefc0c`. |
| Hosted checks on the PR head | CI [52726261078](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52726261078) and Documentation [52726261034](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52726261034): every blocking job passed, including Windows / Chrome 157, both browser suites and the consumers on JDK 17 and 21. Both non-blocking Chrome 158 canaries failed. |
| Hosted checks on the release source | CI [52728967040](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52728967040), Documentation [52728966983](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52728966983) and Release Check [52728972784](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52728972784): success. The non-blocking Chrome 158 canary failed locally and passed through Grid. |
| Chrome 158 canaries | They run a raw protocol probe without Test Lens. Both failures of the PR run are in the same assertion of the probe, `eachControlledRedirectHasBothRawCompletedResponses`. |
| Signing | Built with JDK 17.0.20 and the `central-release` profile from a clean worktree at the release source, with key `7C21B14451B2C876E87796C2723272178ED7A876` (gpg-agent and pinentry; no passphrase stored) |
| Central deployment | `3a32a9aa-1fd4-4902-b5a0-ce52a7e0827f`: VALIDATED with `autoPublish=false`, then published by the owner in the Central Portal |
| Uploaded bundle | SHA-256 `b57fe6fa5f20baa00aa4a75329d2ccd8c098a303c4048a6cdd12a420bc94bd1c` |
| Public artifacts | 16 coordinates under `io.github.test-lens`, the same set as 0.7.1. All 366 files downloaded from `repo1.maven.org` are byte-identical with the uploaded bundle. |
| Artifact checks | 61/61 signatures valid against the full fingerprint; 244/244 checksums valid; 16/16 POMs at 0.7.2; 15 JARs with maximum class-file major 61 (Java 17); `maven-metadata.xml` reports `release` 0.7.2 for all 16 coordinates |
| Tag | Signed annotated tag [`v0.7.2`](https://github.com/Test-Lens/selenium-test-lens/tree/v0.7.2) on the release source. Its signature is valid for the full fingerprint above. GitHub shows `unknown_key`, as for the previous releases, because the public key is not registered there. |
| Documentation | Documentation run [52734629944](https://github.com/Test-Lens/selenium-test-lens/actions/runs/52734629944) published `/0.7.2/` with the `latest` alias (`gh-pages` `604a8ced`). |
| Pages deployment | As with the previous releases, the Pages deployment of the tag run reused a build version that had already been deployed from `main`, and `/0.7.2/` returned 404 afterwards. The next deployment from `main` serves the complete `gh-pages` tree. |
| GitHub Release | [Selenium Test Lens 0.7.2 — Screenshots of the page that failed](https://github.com/Test-Lens/selenium-test-lens/releases/tag/v0.7.2) |
| Post-release consumer smoke | See the next section |

### Post-release consumer smoke (2026-12-30)

The four consumer projects resolved 0.7.2 from Maven Central only: an empty local repository per Maven run, an empty
`GRADLE_USER_HOME` per Gradle run, no mirrors and no local installation. All 76 resolved Test Lens JAR and POM files are
byte-identical with the published bundle. Tests ran on Windows with JDK 17 and local headless Chrome 158.

| Consumer | Selenium 4.39.0 | Selenium 4.55.0 |
| --- | --- | --- |
| Maven, TestNG without the adapter | 5/5 PASS | 5/5 PASS |
| Maven, JUnit 5 extension and Allure | 15/15 PASS | 15/15 PASS |
| Maven, TestNG listener and factory | 2/2 PASS | 2/2 PASS |
| Gradle 8.10.2, JUnit 5 and Allure | 15/15 PASS | 15/15 PASS |

The checks of 0.7.1 were kept. The new project uses the listener and base class of
[TestNG without the adapter](../integrations/testng-manual.md) with `RetryAnalyzer`, `FAST`, full-page capture, masks
supplied at capture time and a failure inside a frame. The Maven consumers also passed against the staged files before
publication.
