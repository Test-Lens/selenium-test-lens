# Selenium Test Lens 0.7.2 — Screenshots of the page that failed

The [production release record](production-release-0.7.2.md) contains the certification evidence and the publication
receipts.

## Overview

0.7.2 corrects failure screenshots that showed another page than the one the test failed on, and adds masks that are
supplied when an image is taken. It follows 0.7.1 directly. The public API changed by additions only.

## Failure evidence

- The JUnit 5 and TestNG adapters capture directly after the failure, before teardown methods can sign out or navigate.
- `TestLens.captureFailureEvidence()` does the same for projects that manage `TestLens` themselves.
- Every image is confirmed to belong to the document that was open when the capture began. A page that replaced it is
  reported as `DOCUMENT_CHANGED` or `BROWSING_CONTEXT_CHANGED` and is never shown.
- `FULL_PAGE` no longer fails with `Full-page capture state is unavailable` when a page removes temporary script state,
  and it restores the page after a failed capture. Failure bundles fall back to a viewport image of the same document.
- Captures of one browser session run one after another.

## Masks for personal data

- `VisualMaskProvider` supplies masks before every image and every full-page tile: for a whole Lens
  (`TestLensOptions`), for one screenshot (`ScreenshotCaptureOptions`) or for the failure screenshots
  (`captureFailureEvidence(provider)`). Supplied masks are always fail-closed.
- `VisualMaskRule.ifPresent(...)` accepts a page without the element; `named(...)` gives a mask its name in reports.
- A failed mask is reported with its cause and without its locator.
- A password input that is not displayed no longer withholds every screenshot.

## Compatibility

- Java 17 and Selenium 4.39.0 remain the compile and minimum baselines. No dependency versions changed.
- The new API is marked `@since 0.7.2`.
- Changes that tools reading reports may notice are listed in
  [Migrating from 0.7.1 to 0.7.2](https://test-lens.github.io/selenium-test-lens/0.7.2/migrating-0.7.1-to-0.7.2/).

## Known limitations

- A page change between the failure of the test and the start of the capture is not detected.
- Lens cannot detect that it is attached to another driver than the one the test uses.
- Masks do not reach the content of other frames.
- If test code switches the window or the frame while a full-page capture runs, temporary changes of Test Lens can remain
  on the original page.
- No run against BrowserStack or another hosted provider was made.

## Links

- [What's new in 0.7.2](https://test-lens.github.io/selenium-test-lens/0.7.2/whats-new-0.7.2/)
- [TestNG without the adapter: retries, FAST and masks](https://test-lens.github.io/selenium-test-lens/0.7.2/integrations/testng-manual/)
- [Masks supplied at capture time](https://test-lens.github.io/selenium-test-lens/0.7.2/security/visual-redaction/#masks-supplied-at-capture-time-072)
- [Changelog](https://github.com/Test-Lens/selenium-test-lens/blob/main/CHANGELOG.md)
