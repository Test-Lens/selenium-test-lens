# Screenshots and evidence

Screenshots capture browser pixels as PNG evidence. `VIEWPORT` is the compatible default. The opt-in `FULL_PAGE` mode captures a bounded snapshot of the current top-level document by scrolling and stitching standard Selenium screenshots. Configured [visual redaction](../security/visual-redaction.md) is applied at the shared capture seam in both modes. Use an explicit screenshot at a meaningful checkpoint, or let failed-session finalization attempt one automatically.

## Automatic failure screenshot

Start and finalize a normal Test Lens session. When the test fails, pass the original failure to [`finishFailed(...)`](../reference/test-lens.md#creation-and-lifecycle):

```java
TestLens lens = TestLens.attach(driver);
lens.startSession("Checkout");

try {
    lens.getByRole("button", "Pay").click();
    lens.finishPassed();
} catch (Throwable failure) {
    lens.finishFailed(failure);
    throw failure;
}
```

Finalization photographs the page that is open at that moment. The JUnit 5 and TestNG adapters therefore capture the evidence as soon as a test has failed. If your own listener or base class calls `finishFailed(...)` after teardown code, call `captureFailureEvidence()` first, directly after the failure:

```java
lens.captureFailureEvidence(); // the page that failed is still open
signOut();
lens.finishFailed(failure);    // uses the evidence captured above
```

If the page shows sensitive data that the configured masks do not cover, pass the masks with the call: `captureFailureEvidence(maskProvider)`. See [Masks supplied at capture time](../security/visual-redaction.md#masks-supplied-at-capture-time-072).

Both images belong to the document that was open when the first one was started. If the browser navigates, reloads or is switched to another window or frame in between, the new page is not photographed; the report states `DOCUMENT_CHANGED` or `BROWSING_CONTEXT_CHANGED` instead. If the browser cannot tell at first which page is open, for example because an alert is displayed, the image is kept with a warning that it can show a later page. The page can still change between the failure of the test and the start of the capture, which Test Lens cannot detect.

Failed finalization first attempts `failure-diagnostic.png` with the current HUD/highlight, then temporarily hides only Test Lens artifacts for the separately requested `failure-bundle/failure-clean.png`. In full-page mode the diagnostic image contains one frozen snapshot of the complete overlay; the clean image starts from the intentionally hidden overlay state. Sensitive masks are installed independently on both images: “clean” never means unredacted. Both are controlled by `screenshotOnFailure`; independent flags live in `FailureBundleOptions`. Previous HUD visibility is restored in `finally` before normal cleanup. No failed action, click, locator resolve, frame switch, or navigation is repeated. Passed and skipped finalization never requests either screenshot. See [Failure bundles](failure-bundles.md).

## Explicit screenshots

Call `captureScreenshot(...)` when a checkpoint is useful even if the test ultimately passes:

```java
ScreenshotCaptureResult screenshot = lens.captureScreenshot("Order summary");
if (!screenshot.isCaptured()) {
    System.err.println(screenshot.message());
}
```

Explicit capture is not automatic. It uses [`ScreenshotCaptureOptions.defaults()`](../reference/configuration.md#screenshotcaptureoptions) unless options are supplied.

### Portable full-page capture

```java
ScreenshotCaptureOptions fullPage = ScreenshotCaptureOptions.builder()
        .captureMode(ScreenshotCaptureMode.FULL_PAGE)
        .build();

ScreenshotCaptureResult result = lens.captureScreenshot("checkout-page", fullPage);
```

At the beginning of the overall capture, the implementation snapshots the complete Test Lens overlay host and open shadow tree. The immutable clone is positioned in document coordinates at the initial viewport rectangle; the live host is hidden as one unit, so HUD updates and decoration cleanup cannot mix later overlay states into subsequent tiles. Before measuring each attempt, capture installs a temporary page guard and waits for two animation frames. The guard pauses application CSS animations, disables transitions and smooth/snap scrolling, and hides the blinking caret without stopping application JavaScript or replacing timers. Capture then takes a CSS-pixel snapshot of document dimensions, viewport dimensions, and scroll position. It keeps the current window size and responsive layout, scrolls horizontally and vertically, derives independent image scales from the returned PNG dimensions, removes clamped overlap, and publishes the final PNG only after stitching succeeds. It uses `TakesScreenshot`, `JavascriptExecutor`, `BufferedImage`, and `ImageIO`; it does not use CDP, change the browser window size, or ask JavaScript for screenshot pixels.

Full-page capture treats viewport width, viewport height, document width, device-pixel ratio, and top-level browsing-context identity as hard stitching invariants. A hard-invariant change retries the entire guarded capture once; the first partial image is discarded. Document height is instead a dynamic capture extent: growth appends newly required bottom positions, shrinkage clamps the remaining extent, actual browser scroll positions prevent duplicate bottom tiles, and two consecutive post-scroll geometry samples must confirm that the captured bottom is stable before final allocation and cropping.

Dynamic capture remains bounded by `maxPixelCount` (40 million by default), `maxTileCount` (200 by default), at most eight increases beyond the previous maximum document height, and a geometry-observation budget derived from the configured tile limit. Every tile is confirmed to come from the document that was open when the capture began; a page that replaced it is reported as `DOCUMENT_CHANGED` and never stitched, retried or published. Continued growth reports `DOCUMENT_HEIGHT_DID_NOT_STABILIZE`; pixel/tile extent limits report `CAPTURE_HEIGHT_LIMIT_EXCEEDED`; hard changes report `VIEWPORT_GEOMETRY_CHANGED`; and a PNG/tile failure reports `TILE_CAPTURE_FAILED`. Limits, non-stabilizing height, invalid PNG, or restoration failure are not retried and produce an explicit non-captured result with no partial final file.

With `viewportFallback(true)`, which failure bundles always use, a failed full-page capture is replaced by an image of the viewport. The original document must still be open, and all masks are resolved and verified again. If the document was replaced after the first tile, that tile of the original page is used. The result keeps `FULL_PAGE` as `requestedMode()`, reports `VIEWPORT` as `capturedMode()` and carries the full-page failure in `exception()` and `message()`. A failed mask has no fallback, and neither has a capture inside a frame.

Captures of one browser session run one after another, also when several threads or differently decorated drivers request them.

The original scroll position is restored and the guard stylesheet is removed in `finally`, including capture failures and retry boundaries. One overlay snapshot is retained across a dimension retry, then removed in the outer `finally`; the live host's exact prior inline visibility and priority are restored without reinjection. Highlight cleanup timers and HUD rendering may continue normally on the hidden live tree, but cannot change the frozen evidence clone; after capture the live overlay resumes at its naturally elapsed lifecycle state. Visual-mask locators and document rectangles are refreshed after every scroll and before every tile. Other visible `fixed` and `sticky` page elements are captured in the first tile in which they appear and then hidden with `visibility` for later tiles; their original inline value and priority are restored. Scanning covers the open document tree, not closed shadow roots.

`FULL_PAGE` is supported only in the current top-level browsing context. It never changes windows or frames. When invoked inside a frame it returns `SKIPPED` and preserves that context; switch to default content explicitly if a top-level image is wanted. Rendered iframe and shadow-DOM pixels visible in the top-level page are captured, but iframe documents and nested scroll containers are not expanded. Scroll events can run application code during capture.

### TestLens.captureScreenshot overloads

<!-- API SIGNATURES: io.github.testlens.TestLens -->
```java
ScreenshotCaptureResult captureScreenshot(String name)
ScreenshotCaptureResult captureScreenshot(String name, ScreenshotCaptureOptions options)
```

The first uses defaults. Capture requires a driver implementing Selenium `TakesScreenshot`. It creates a PNG path and, by default, attaches a trace artifact when a session is active. Configure output directory, prefix, timestamps, overwrite behavior, and session attachment through [`ScreenshotCaptureOptions`](../reference/configuration.md#screenshotcaptureoptions).

The current `TestLens.captureScreenshot(...)` path represents unsupported-driver, I/O, and runtime capture failures in `ScreenshotCaptureResult`; it does not throw `ScreenshotCaptureException` for those failures. `ScreenshotCaptureException` remains a public exception type but is not thrown by the current `ScreenshotCapture.capture(...)` implementation.

## ScreenshotCapture

Advanced direct service:

<!-- API SIGNATURES: io.github.testlens.selenium.evidence.ScreenshotCapture -->
```java
ScreenshotCapture(WebDriver driver)
ScreenshotCapture(WebDriver driver, VisualRedactionOptions visualRedaction)
ScreenshotCaptureResult capture(String name, ScreenshotCaptureOptions options)
ScreenshotCaptureResult capture(String name, ScreenshotCaptureOptions options, UiTestLensSession session)
ScreenshotCapture forCurrentDocument()
boolean documentReplaced()
```

The constructor rejects a null driver. A null options argument uses `ScreenshotCaptureOptions.defaults()`. A null or blank name becomes `"Screenshot"`. The two-argument overload captures without a session. The three-argument overload can attach the resulting `TraceArtifact` when `options.attachToSession()` is true and `session` is non-null. A driver without `TakesScreenshot`, or an I/O/runtime failure during capture, produces a failed result rather than throwing from these methods.

Normal consumers use `TestLens.captureScreenshot(...)`.

## ScreenshotCaptureResult

<!-- API SIGNATURES: io.github.testlens.selenium.evidence.ScreenshotCaptureResult -->
```java
ScreenshotCaptureStatus status()
String name()
Path path()
TraceArtifact artifact()
String message()
Throwable exception()
Instant capturedAt()
boolean isCaptured()
ScreenshotCaptureMode requestedMode()
ScreenshotCaptureMode capturedMode()
int width()
int height()
int tileCount()
```

`status()` is `CAPTURED`, `FAILED`, or `SKIPPED`, and `isCaptured()` is true only for `CAPTURED`. The result distinguishes requested and completed modes and reports final PNG dimensions and tile count; a viewport capture uses one tile. `capturedMode()` is null and dimensions are zero when no image was completed. `name()`, `message()`, and `capturedAt()` are never null. `path()` is null for skipped results and can be null when failure happens before a destination is determined. `artifact()` is non-null only when capture succeeded and attachment to a non-null session was requested.

### Artifact status and identity (0.7.1)

<!-- API SIGNATURES: io.github.testlens.selenium.evidence.ScreenshotCaptureResult -->
```java
TraceArtifactStatus artifactStatus()
```

`artifactStatus()` says where in its lifecycle a screenshot ended:

| Status | Meaning |
| --- | --- |
| `CAPTURED` | The image was written and the file was verified to exist and to be non-empty. |
| `CAPTURE_FAILED` | The browser did not return an image, or the driver cannot take screenshots. |
| `REDACTION_FAILED` | A required [visual mask](../security/visual-redaction.md) could not be applied. The image is not written. |
| `WRITE_FAILED` | The directory or the file could not be written. |
| `MISSING` | The artifact was recorded, but its file was not found when the report was generated. |
| `SKIPPED_BY_CONFIGURATION` | The capture is disabled, for example `screenshotOnFailure(false)`. |

A screenshot attached to a session gets a unique id, the session id, its size and, in the report manifest, a SHA-256
checksum. A capture that did not produce a file is still recorded, with its status and a reason and without a path,
so the report can say why there is no screenshot. Reports link only files they verified; see
[Report package and artifact integrity](reports.md#report-package-and-artifact-integrity-071).

<!-- API SIGNATURES: io.github.testlens.selenium.evidence.ScreenshotCaptureOptions$Builder -->
```java
ScreenshotCaptureOptions.Builder purpose(String purpose)
ScreenshotCaptureOptions.Builder operationId(String operationId)
```

`purpose` labels what a screenshot is for; the report uses it when a test has several screenshots. Test Lens sets
`failure-diagnostic`, `failure-clean` and `failed-step` for its own captures. `operationId` links a screenshot to the
step or operation it belongs to, so the report shows it inside that step instead of guessing from timestamps.

Two captures with the same name no longer overwrite each other when `overwriteExisting` is `false`. The file is
published atomically, and a capture that finds its name taken, including by a test running in parallel, gets a
unique name instead.

## VideoEvidence

Video evidence links a video produced by Selenium Grid, a cloud provider, CI, or another recorder to the Test Lens trace. It is opt-in: Test Lens does **not** record video.

The ergonomic advanced facade uses its attached session:

```java
VideoEvidenceResult video = overlay.attachVideoFile(
        "Browser recording",
        Path.of("target/recordings/checkout.mp4")
);
```

Use [`VideoEvidenceOptions`](../reference/configuration.md#videoevidenceoptions) to describe the source/media type, validate a local path, control session attachment, or add metadata. URL attachment creates a reference; it does not download or validate the remote resource.

The direct advanced service exposes these methods:

<!-- API SIGNATURES: io.github.testlens.selenium.evidence.VideoEvidence -->
```java
VideoEvidence()
VideoEvidenceResult attachFile(String name, Path path, VideoEvidenceOptions options, UiTestLensSession session)
VideoEvidenceResult attachUrl(String name, String url, VideoEvidenceOptions options, UiTestLensSession session)
```

`attachFile(...)` creates a reference to an existing local file. It checks existence only when `validateLocalFileExists()` is true. `attachUrl(...)` requires a non-blank URL but does not fetch or validate the remote resource. A null options argument uses defaults. A blank evidence name throws `IllegalArgumentException`. When `attachToSession()` is true and the session is null, the result is `SKIPPED`; when attachment is disabled, the result is `ATTACHED` with a null artifact because only the reference was prepared.

`VideoEvidenceStatus` is `ATTACHED`, `FAILED`, or `SKIPPED`. `VideoEvidenceException` remains available for evidence integrations, but the two direct attachment methods return validation/attachment failures through `VideoEvidenceResult` for their normal failure paths.

`JsOverlayDebug.attachVideoFile(...)` and `attachVideoUrl(...)` are the more ergonomic advanced facade overloads: they use defaults when options are omitted and use the facade's currently attached session.

## Security

Screenshots and video can expose credentials, personal data, tokens, and internal URLs. Central text redaction does not modify pixels; configure [visual redaction](../security/visual-redaction.md) for screenshot pixels. Video remains outside this protection. Keep `target/ui-test-lens*`, CI report archives, and auth/network output out of source control and apply retention/access controls.
