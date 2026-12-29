package io.github.testlens.selenium.evidence;

import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

import java.io.File;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScreenshotCaptureTest {
    @TempDir
    Path tempDir;

    @Test
    void captureCreatesDestinationFileAndAttachesArtifact() throws Exception {
        Path source = tempDir.resolve("source.png");
        writePng(source, 3, 2);
        UiTestLensSession session = UiTestLensSession.start("Checkout");
        ScreenshotCaptureOptions options = ScreenshotCaptureOptions.builder()
                .outputDirectory(tempDir.resolve("screens"))
                .fileNamePrefix("shot")
                .includeTimestamp(false)
                .build();

        FakeScreenshotDriver driver = new FakeScreenshotDriver(source);
        ScreenshotCaptureResult result = new ScreenshotCapture(driver, VisualRedactionOptions.disabled())
                .capture("After save", options, session);

        assertEquals(ScreenshotCaptureStatus.CAPTURED, result.status());
        assertTrue(Files.exists(result.path()));
        assertEquals(3, ImageIO.read(result.path().toFile()).getWidth());
        assertEquals(2, ImageIO.read(result.path().toFile()).getHeight());
        assertEquals(ScreenshotCaptureMode.VIEWPORT, result.capturedMode());
        assertEquals(1, result.tileCount());
        assertEquals(1, driver.screenshotCalls);
        assertNotNull(result.artifact());
        assertEquals(TraceArtifactType.SCREENSHOT, session.artifacts().get(0).type());
    }

    @Test
    void unsupportedDriverReturnsFailedResult() {
        ScreenshotCaptureResult result = new ScreenshotCapture(new UnsupportedDriver())
                .capture("After save", ScreenshotCaptureOptions.builder().outputDirectory(tempDir).build());

        assertEquals(ScreenshotCaptureStatus.FAILED, result.status());
        assertFalse(result.isCaptured());
        assertTrue(result.message().contains("TakesScreenshot"));
    }

    @Test
    void captureWithoutSessionStillWritesFile() throws Exception {
        Path source = tempDir.resolve("source.png");
        writePng(source, 2, 2);
        ScreenshotCaptureOptions options = ScreenshotCaptureOptions.builder()
                .outputDirectory(tempDir.resolve("screens"))
                .includeTimestamp(false)
                .build();

        ScreenshotCaptureResult result = new ScreenshotCapture(new FakeScreenshotDriver(source),
                VisualRedactionOptions.disabled()).capture("After save", options, null);

        assertEquals(ScreenshotCaptureStatus.CAPTURED, result.status());
        assertTrue(Files.exists(result.path()));
        assertEquals(null, result.artifact());
        assertTrue(result.message().contains("no UiTestLensSession"));
    }

    @Test
    void capturedArtifactCarriesIdentityPurposeOperationAndVerifiedSize() throws Exception {
        Path source = tempDir.resolve("source.png");
        writePng(source, 3, 2);
        UiTestLensSession session = UiTestLensSession.start("Checkout");
        ScreenshotCaptureResult result = new ScreenshotCapture(new FakeScreenshotDriver(source), VisualRedactionOptions.disabled())
                .capture("Failed step", ScreenshotCaptureOptions.builder().outputDirectory(tempDir.resolve("screens"))
                        .includeTimestamp(false).purpose("failed-step").operationId("op-7").build(), session);

        assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.CAPTURED, result.artifactStatus());
        io.github.testlens.core.trace.TraceArtifact artifact = session.artifacts().get(0);
        assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.CAPTURED, artifact.status());
        assertFalse(artifact.id().isBlank(), "every artifact has an id");
        assertEquals("failed-step", artifact.purpose());
        assertEquals("op-7", artifact.operationId());
        assertEquals(session.id(), artifact.metadata().get(io.github.testlens.core.trace.TraceArtifact.SESSION_ID));
        assertEquals(Files.size(result.path()), artifact.sizeBytes(), "the recorded size is the size of the written file");
    }

    @Test
    void failedCaptureLeavesAnArtifactRecordWithAReasonAndNoFile() throws Exception {
        UiTestLensSession session = UiTestLensSession.start("Checkout");
        FakeScreenshotDriver driver = new FakeScreenshotDriver(tempDir.resolve("source.png")) {
            @Override
            public <X> X getScreenshotAs(OutputType<X> target) {
                throw new org.openqa.selenium.WebDriverException("browser window was closed");
            }
        };
        Path screens = tempDir.resolve("screens");
        ScreenshotCaptureResult result = new ScreenshotCapture(driver, VisualRedactionOptions.disabled())
                .capture("Failure", ScreenshotCaptureOptions.builder().outputDirectory(screens).includeTimestamp(false).build(), session);

        assertEquals(ScreenshotCaptureStatus.FAILED, result.status());
        assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.CAPTURE_FAILED, result.artifactStatus());
        assertEquals(1, session.artifacts().size(), "the failure is recorded instead of leaving nothing behind");
        io.github.testlens.core.trace.TraceArtifact artifact = session.artifacts().get(0);
        assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.CAPTURE_FAILED, artifact.status());
        assertFalse(artifact.statusReason().isBlank());
        assertTrue(artifact.path() == null || artifact.path().isBlank(), "no path is recorded for a file that was never written");
        try (var files = Files.exists(screens) ? Files.list(screens) : java.util.stream.Stream.<Path>empty()) {
            assertEquals(0, files.count(), "no partial file is left behind");
        }
        session.finishFailed(new AssertionError("failed"));
        String html = session.exportHtml();
        assertTrue(html.contains("data-artifact-status=\"CAPTURE_FAILED\""));
        assertFalse(html.contains("<img src=\"Failure"), "an uncaptured screenshot is never linked");
    }

    @Test
    void failedWriteIsDistinguishedFromAFailedCapture() throws Exception {
        Path source = tempDir.resolve("source.png");
        writePng(source, 2, 2);
        Path blocker = tempDir.resolve("not-a-directory");
        Files.writeString(blocker, "x");
        UiTestLensSession session = UiTestLensSession.start("Checkout");
        FakeScreenshotDriver driver = new FakeScreenshotDriver(source);

        ScreenshotCaptureResult result = new ScreenshotCapture(driver, VisualRedactionOptions.disabled())
                .capture("Failure", ScreenshotCaptureOptions.builder().outputDirectory(blocker.resolve("screens"))
                        .includeTimestamp(false).build(), session);

        assertEquals(ScreenshotCaptureStatus.FAILED, result.status());
        assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.WRITE_FAILED, result.artifactStatus());
        assertEquals(io.github.testlens.core.trace.TraceArtifactStatus.WRITE_FAILED, session.artifacts().get(0).status());
        assertFalse(session.exportJson().contains(tempDir.toString().replace("\\", "\\\\")),
                "the unavailable artifact does not record a machine path");
    }

    @Test
    void attachToSessionDisabledRecordsNothingEvenWhenCaptureFails() {
        UiTestLensSession session = UiTestLensSession.start("Checkout");
        ScreenshotCaptureResult result = new ScreenshotCapture(new UnsupportedDriver())
                .capture("Failure", ScreenshotCaptureOptions.builder().outputDirectory(tempDir).attachToSession(false).build(), session);

        assertEquals(ScreenshotCaptureStatus.FAILED, result.status());
        assertTrue(session.artifacts().isEmpty(), "the caller opted out of attaching artifacts");
    }

    @Test
    void parallelCapturesWithTheSameNameNeverOverwriteEachOther() throws Exception {
        int threads = 12;
        Path screens = tempDir.resolve("shared screens");
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(threads);
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        try {
            List<java.util.concurrent.Future<ScreenshotCaptureResult>> futures = new java.util.ArrayList<>();
            for (int index = 0; index < threads; index++) {
                int width = index + 1;
                Path source = tempDir.resolve("source-" + width + ".png");
                writePng(source, width, 1);
                futures.add(pool.submit(() -> {
                    start.await();
                    return new ScreenshotCapture(new FakeScreenshotDriver(source), VisualRedactionOptions.disabled())
                            .capture("failure", ScreenshotCaptureOptions.builder().outputDirectory(screens)
                                    .fileNamePrefix("screenshot").includeTimestamp(false).build(), UiTestLensSession.start("t" + width));
                }));
            }
            start.countDown();
            Set<Path> paths = new java.util.HashSet<>();
            for (int index = 0; index < threads; index++) {
                ScreenshotCaptureResult result = futures.get(index).get(30, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(ScreenshotCaptureStatus.CAPTURED, result.status(), result.message());
                assertTrue(paths.add(result.path()), "two captures were given the same file: " + result.path());
                assertEquals(index + 1, ImageIO.read(result.path().toFile()).getWidth(),
                        "each test keeps its own screenshot, not another test's");
            }
            try (var files = Files.list(screens)) {
                assertEquals(threads, files.filter(path -> path.toString().endsWith(".png")).count(), "no temporary files remain");
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static void writePng(Path path, int width, int height) throws Exception {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        ImageIO.write(image, "png", path.toFile());
    }

    private static class FakeScreenshotDriver extends UnsupportedDriver implements TakesScreenshot {
        private final Path source;
        private int screenshotCalls;

        private FakeScreenshotDriver(Path source) {
            this.source = source;
        }

        @Override
        public <X> X getScreenshotAs(OutputType<X> target) {
            screenshotCalls++;
            return target.convertFromPngBytes(readBytes(source));
        }

        private static byte[] readBytes(Path path) {
            try {
                return Files.readAllBytes(path);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static class UnsupportedDriver implements WebDriver {
        @Override
        public void get(String url) {}

        @Override
        public String getCurrentUrl() {
            return "";
        }

        @Override
        public String getTitle() {
            return "";
        }

        @Override
        public List<org.openqa.selenium.WebElement> findElements(org.openqa.selenium.By by) {
            return List.of();
        }

        @Override
        public org.openqa.selenium.WebElement findElement(org.openqa.selenium.By by) {
            throw new org.openqa.selenium.NoSuchElementException("not implemented");
        }

        @Override
        public String getPageSource() {
            return "";
        }

        @Override
        public void close() {}

        @Override
        public void quit() {}

        @Override
        public Set<String> getWindowHandles() {
            return Set.of();
        }

        @Override
        public String getWindowHandle() {
            return "";
        }

        @Override
        public TargetLocator switchTo() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Navigation navigate() {
            throw new UnsupportedOperationException();
        }

        @Override
        public Options manage() {
            throw new UnsupportedOperationException();
        }
    }
}

