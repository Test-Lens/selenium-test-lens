# Test Lens 0.7.2 production release

This document records the release process and the pre-publication evidence for **Selenium Test Lens 0.7.2 —
Screenshots of the page that failed**. 0.7.2 follows 0.7.1 directly.

**Status: release candidate.** Nothing is published until the publication receipts are listed at the end of this
document.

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
