package io.github.testlens.browser;

import com.sun.net.httpserver.HttpServer;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensFinalizationResult;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.evidence.ScreenshotCapture;
import io.github.testlens.selenium.evidence.ScreenshotCaptureMode;
import io.github.testlens.selenium.evidence.ScreenshotCaptureOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureResult;
import io.github.testlens.selenium.evidence.VisualMaskMode;
import io.github.testlens.selenium.evidence.VisualMaskRule;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.events.EventFiringDecorator;
import org.openqa.selenium.support.events.WebDriverListener;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What a full-page capture does when the page, the browsing context or its own page state changes under it. The
 * interference runs at an exact command of the capture, so no test depends on timing. With {@code test.grid.url} the
 * browser is a Selenium Grid session.
 */
class FullPageCaptureLifecycleIT {
    private static final int APPLICATION = 0xFF0000FF;
    private static final int FORBIDDEN = 0xFFFF0000;
    private static final int PERSONAL_DATA = 0xFFFFFF00;
    private static final int MASK = 0xFF2B2F36;
    private static final Path OUTPUT_ROOT = Path.of("target", "full-page-lifecycle", BrowserTestHarness.browserName());
    private static HttpServer server;
    private static WebDriver browser;
    private final AssertionError testFailure = new AssertionError("original test failure");
    private Path root;

    private enum Moment { AFTER_FIRST_TILE, BETWEEN_TILES }

    @BeforeAll
    static void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            boolean application = "/app".equals(path);
            byte[] body = ("<!doctype html><html><head><title>" + (application ? "Application" : "403 Varnish Cache Server")
                    + "</title><link rel=icon href='data:,'></head><body style='margin:0;background:"
                    + (application ? "#0000ff" : "/frame".equals(path) ? "#ffffff" : "#ff0000") + "'>"
                    + (application ? "<div id=header style='position:fixed;top:0;width:100%;height:40px;background:#00a000'></div>"
                    + "<div id=customer style='position:absolute;top:100px;width:300px;height:80px;background:#ffff00'></div>"
                    + "<iframe id=frame src='/frame' style='position:absolute;top:200px;width:50px;height:50px'></iframe>" : "")
                    + "<div style='height:3000px'></div></body></html>").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
            exchange.sendResponseHeaders(application ? 200 : 403, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        String grid = System.getProperty("test.grid.url", "");
        if (grid.isBlank()) {
            browser = BrowserTestHarness.createDriver();
        } else {
            MutableCapabilities capabilities = "firefox".equals(BrowserTestHarness.browserName())
                    ? new FirefoxOptions().addArguments("-headless")
                    : new ChromeOptions().addArguments("--headless=new", "--window-size=1280,900");
            browser = new RemoteWebDriver(URI.create(grid).toURL(), capabilities);
        }
    }

    @AfterAll
    static void stop() {
        try { if (browser != null) browser.quit(); } finally { server.stop(0); }
    }

    @BeforeEach
    void openApplication() {
        browser.get(url("/app"));
        ((JavascriptExecutor) browser).executeScript("window.scrollTo(0, 60)");
        root = OUTPUT_ROOT.resolve(Long.toString(System.nanoTime())).toAbsolutePath();
    }

    /** 0.7.1 published the 403 page as the failure screenshot, or failed with "capture state is unavailable". */
    @Test
    void navigationDuringTheCaptureIsReportedAndTheNewPageIsNeverPublished() throws Exception {
        for (Moment moment : Moment.values()) {
            openApplication();
            assertNoOtherPage(failWith(interfering(moment, () -> browser.get(url("/403")))), moment, "DOCUMENT_CHANGED");
            assertEquals("403 Varnish Cache Server", browser.getTitle());
            assertEquals("0|0", script("return Math.round(scrollY) + '|' + document.adoptedStyleSheets.length"),
                    "the new page is left alone");
        }
    }

    /** An image taken in a frame shows the page around it, where the masks were not looked up. */
    @Test
    void captureInsideAFrameNeverShowsTheUnmaskedPageAroundIt() throws Exception {
        for (ScreenshotCaptureMode mode : ScreenshotCaptureMode.values()) {
            openApplication();
            browser.switchTo().frame("frame");
            TestLensFinalizationResult result = failWith(browser, mode);
            for (TraceArtifact shot : screenshots(result)) {
                assertTrue(shot.statusReason().contains(mode == ScreenshotCaptureMode.FULL_PAGE
                        ? "top-level browsing context" : "switch to the default content first"), shot.statusReason());
            }
            try (Stream<Path> files = Files.walk(result.outputDirectory())) {
                assertEquals(0, files.filter(path -> path.toString().endsWith(".png")).count());
            }
            browser.switchTo().defaultContent();
            assertEquals(0, count(ImageIO.read(failWith(browser, mode).failureScreenshot().toFile()), PERSONAL_DATA));
        }
    }

    /** A reload looks the same but has lost the state of the failure. */
    @Test
    void reloadDuringTheCaptureIsReportedAndTheFreshPageIsNeverPublished() throws Exception {
        for (Moment moment : Moment.values()) {
            openApplication();
            assertNoOtherPage(failWith(interfering(moment, () -> browser.navigate().refresh())), moment, "DOCUMENT_CHANGED");
            // The browser chooses the scroll position after a reload.
            assertPageRestored(((Number) script("return Math.round(scrollY)")).longValue());
        }
    }

    @Test
    void switchToAnotherWindowOrFrameDuringTheCaptureIsReported() throws Exception {
        String original = browser.getWindowHandle();
        for (Moment moment : Moment.values()) {
            openApplication();
            TestLensFinalizationResult result = failWith(interfering(moment, () -> {
                browser.switchTo().newWindow(WindowType.TAB);
                browser.get(url("/403"));
            }));
            try {
                assertNoOtherPage(result, moment, "BROWSING_CONTEXT_CHANGED");
                assertFalse(original.equals(browser.getWindowHandle()), "Test Lens leaves the window selection alone");
            } finally {
                browser.close();
                browser.switchTo().window(original);
            }
            openApplication();
            assertNoOtherPage(failWith(interfering(moment, () -> browser.switchTo().frame("frame"))), moment,
                    "BROWSING_CONTEXT_CHANGED");
            browser.switchTo().defaultContent();
        }
    }

    /** 0.7.1 failed here and left its animation guard in the page. */
    @Test
    void lossOfTheTemporaryScriptStateNeitherFailsTheCaptureNorLeavesThePageChanged() throws Exception {
        for (Moment moment : Moment.values()) {
            openApplication();
            TestLensFinalizationResult result = failWith(interfering(moment, () -> script("""
                    for (const name of Object.getOwnPropertyNames(window)) {
                      if (name.startsWith('__testLens')) delete window[name];
                    }
                    """)));
            assertFullPage(result.failureScreenshot());
            assertFullPage(result.cleanFailureScreenshot().orElseThrow());
            assertPageRestored(60);
        }
    }

    @Test
    void failedTileRestoresThePageAndFallsBackToAMaskedViewportThatStatesTheCause() throws Exception {
        WebDriver driver = interfering(Moment.BETWEEN_TILES, () -> { throw new WebDriverException("simulated browser failure"); });

        TestLensFinalizationResult result = failWith(driver);

        BufferedImage diagnostic = ImageIO.read(result.failureScreenshot().toFile());
        assertTrue(diagnostic.getHeight() < 1500, "only the viewport was taken");
        assertEquals(0, count(diagnostic, PERSONAL_DATA), "the fallback image is masked again");
        assertTrue(count(diagnostic, MASK) > 5_000);
        assertFullPage(result.cleanFailureScreenshot().orElseThrow());
        TraceArtifact shot = screenshots(result).get(0);
        assertTrue(shot.statusReason().contains("shows only the visible part of the page"), shot.statusReason());
        assertTrue(shot.statusReason().contains("simulated browser failure"), shot.statusReason());
        assertTrue(Files.readString(result.htmlReport()).contains("shows only the visible part of the page"));
        assertTrue(result.diagnosticFailures().stream().flatMap(failure -> Stream.iterate(failure,
                java.util.Objects::nonNull, Throwable::getCause)).anyMatch(failure ->
                String.valueOf(failure.getMessage()).contains("simulated browser failure")), "the cause is kept");
        assertPageRestored(60);
    }

    @Test
    void parallelCapturesOfOneSessionProduceTheSameImageAndRestoreThePage() throws Exception {
        CyclicBarrier together = new CyclicBarrier(3);
        ExecutorService threads = Executors.newFixedThreadPool(3);
        try {
            List<Future<ScreenshotCaptureResult>> captures = Stream.of("a", "b", "c").map(name -> threads.submit(
                    (Callable<ScreenshotCaptureResult>) () -> {
                        together.await(30, TimeUnit.SECONDS);
                        // A decorated and a raw reference are the same session.
                        WebDriver driver = "a".equals(name) ? browser
                                : new EventFiringDecorator<>(WebDriver.class).decorate(browser);
                        return new ScreenshotCapture(driver).capture(name, ScreenshotCaptureOptions.builder()
                                .outputDirectory(root).captureMode(ScreenshotCaptureMode.FULL_PAGE)
                                .maskProvider(page -> List.of(new VisualMaskRule(By.id("customer"), VisualMaskMode.SOLID)))
                                .build());
                    })).toList();
            for (Future<ScreenshotCaptureResult> capture : captures) {
                ScreenshotCaptureResult result = capture.get(90, TimeUnit.SECONDS);
                assertTrue(result.isCaptured(), result.message());
                assertFullPage(result.path());
            }
        } finally {
            threads.shutdownNow();
        }
        assertPageRestored(60);
    }

    private TestLensFinalizationResult failWith(WebDriver driver) { return failWith(driver, ScreenshotCaptureMode.FULL_PAGE); }

    private TestLensFinalizationResult failWith(WebDriver driver, ScreenshotCaptureMode mode) {
        TestLens lens = TestLens.attach(driver, TestLensOptions.builder().outputRoot(root)
                .maskProvider(page -> List.of(VisualMaskRule.ifPresent(By.id("customer"), VisualMaskMode.SOLID)))
                .failureBundleOptions(FailureBundleOptions.builder()
                        .screenshotCaptureMode(mode).build()).build());
        lens.startSession("full page");
        return lens.finishFailed(testFailure);
    }

    /** Runs the action once, directly after the capture command that ends the given moment. */
    private static WebDriver interfering(Moment moment, Runnable action) {
        AtomicBoolean done = new AtomicBoolean();
        return new EventFiringDecorator<>(WebDriver.class, new WebDriverListener() {
            @Override public boolean throwsExceptions() { return true; }
            @Override public void afterAnyCall(Object target, Method method, Object[] args, Object result) {
                boolean reached = moment == Moment.AFTER_FIRST_TILE ? method.getName().equals("getScreenshotAs")
                        : method.getName().equals("executeScript") && String.valueOf(args[0]).contains("'sticky'");
                if (reached && done.compareAndSet(false, true)) action.run();
            }
        }).decorate(browser);
    }

    /**
     * The only image is the first tile, and only if the original page was still open after it was taken. Both records
     * and the report name the cause, and the test failure stays the failure.
     */
    private void assertNoOtherPage(TestLensFinalizationResult result, Moment moment, String cause) throws IOException {
        List<TraceArtifact> shots = screenshots(result);
        assertEquals(2, shots.size());
        for (TraceArtifact shot : shots) assertTrue(shot.statusReason().contains(cause), shot.name() + ": " + shot.statusReason());
        assertTrue(Files.readString(result.htmlReport()).contains(cause));
        assertTrue(result.diagnosticFailures().stream().anyMatch(failure -> failure.getMessage().contains(cause)));
        try (Stream<Path> files = Files.walk(result.outputDirectory())) {
            List<Path> images = files.filter(path -> path.toString().endsWith(".png")).toList();
            assertEquals(moment == Moment.BETWEEN_TILES ? List.of(result.failureScreenshot()) : List.of(), images);
            for (Path file : images) {
                BufferedImage image = ImageIO.read(file.toFile());
                assertEquals(APPLICATION, image.getRGB(image.getWidth() / 2, image.getHeight() - 50));
                assertEquals(0, count(image, FORBIDDEN));
                assertEquals(0, count(image, PERSONAL_DATA));
                assertTrue(count(image, MASK) > 5_000);
            }
        }
        assertEquals(testFailure.getMessage(), result.session().events().stream().map(event -> event.failure())
                .filter(java.util.Objects::nonNull).reduce((first, last) -> last).orElseThrow().message());
        assertEquals(0, testFailure.getSuppressed().length);
    }

    private static List<TraceArtifact> screenshots(TestLensFinalizationResult result) {
        return result.session().artifacts().stream().filter(artifact -> artifact.type() == TraceArtifactType.SCREENSHOT).toList();
    }

    private static void assertFullPage(Path file) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        assertTrue(image.getHeight() >= 3000, file + " height " + image.getHeight());
        assertEquals(APPLICATION, image.getRGB(image.getWidth() / 2, image.getHeight() - 50));
        assertEquals(0, count(image, FORBIDDEN));
        assertEquals(0, count(image, PERSONAL_DATA));
        assertTrue(count(image, MASK) > 5_000);
    }

    private static void assertPageRestored(long scrollY) {
        assertEquals("visible||0|0|" + scrollY, script("""
                const header = document.getElementById('header');
                return [getComputedStyle(header).visibility, header.getAttribute('style').includes('visibility') ? 'inline' : '',
                  document.adoptedStyleSheets.length,
                  document.querySelectorAll('[data-test-lens-capture-hidden],[data-test-lens-capture-visibility],'
                    + '[data-test-lens-overlay-snapshot],[data-test-lens-screenshot-guard],[data-test-lens-visual-mask]').length,
                  Math.round(scrollY)].join('|');
                """));
    }

    private static Object script(String source) { return ((JavascriptExecutor) browser).executeScript(source); }

    private static long count(BufferedImage image, int color) {
        long count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) if (image.getRGB(x, y) == color) count++;
        }
        return count;
    }

    private static String url(String path) { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }
}
