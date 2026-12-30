# Migrating from 0.7.1 to 0.7.2

0.7.2 is a drop-in upgrade for code that calls the public API: no signature was removed or changed. Java 17 and Selenium
4.39.0 remain the baseline.

## 1. Update the version

Change the Test Lens version to `0.7.2` in every Test Lens artifact you use, and keep all of them on the same version.
Do not change the Selenium version for this upgrade.

## 2. Check where you finalize

With the JUnit 5 or TestNG adapter there is nothing to do. If your own listener or base class calls `finishFailed(...)`
after teardown code, call `lens.captureFailureEvidence()` directly after the failure. See
[TestNG without the adapter](integrations/testng-manual.md).

## 3. Check what your tooling reads

| If you read | In 0.7.1 | In 0.7.2 |
| --- | --- | --- |
| Failure screenshots of tests with an `@AfterMethod` (`PER_CLASS`) or `@AfterEach` | Taken after those methods | Taken before them |
| The number of failure screenshots | An image could show a page that had replaced the original one | That image is missing, and its status message starts with `DOCUMENT_CHANGED` or `BROWSING_CONTEXT_CHANGED` |
| `captureMode` of a full-page failure screenshot | Always `FULL_PAGE` | `VIEWPORT` when the full-page capture failed; `requestedMode` keeps `FULL_PAGE` |
| The page source in a failure bundle | Taken from the page that was open | `SKIPPED` when the original page was replaced during the capture |
| The message of a failed visual redaction | Counters per status | The mask, its cause and the counters; a failed element lookup is `LOOKUP_FAILED`, no longer `TARGET_MISSING` |
| A screenshot taken in a frame with configured masks | No note in the report | The report states that the masks were not looked up on the page around the frame |
| A screenshot under `BEST_EFFORT` with an incomplete mask | No note in the report | The report and the manifest state the warning |
