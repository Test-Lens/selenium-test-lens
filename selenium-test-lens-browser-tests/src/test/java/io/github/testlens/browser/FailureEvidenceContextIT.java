package io.github.testlens.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.testlens.ObservabilityMode;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensFinalizationResult;
import io.github.testlens.TestLensOptions;
import io.github.testlens.junit5.TestLensExtension;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureMode;
import io.github.testlens.selenium.evidence.VisualMaskMode;
import io.github.testlens.selenium.evidence.VisualMaskRule;
import io.github.testlens.selenium.evidence.VisualRedactionOptions;
import io.github.testlens.testng.DriverScope;
import io.github.testlens.testng.TestLensTestNg;
import io.github.testlens.testng.TestLensTestNgContext;
import io.github.testlens.testng.TestLensTestNgFactory;
import io.github.testlens.testng.TestLensTestNgListener;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.MutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.events.EventFiringDecorator;
import org.openqa.selenium.support.events.WebDriverListener;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;
import org.testng.TestNG;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Listeners;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Failure screenshots show the page the test failed on. The fixture answers 403 once the session cookie is gone, so an
 * image taken after a teardown that signs out shows the red error page. The failing state exists only in the loaded
 * document: a reload, even an authorized one, loses it.
 */
class FailureEvidenceContextIT {
    private static final int AT_FAILURE = 0xFF0000FF;
    private static final int LOADED = 0xFF00A000;
    private static final int FORBIDDEN = 0xFFFF0000;
    private static final int PERSONAL_DATA = 0xFFFFFF00;
    private static final int MASK = 0xFF2B2F36;
    private static final Path OUTPUT_ROOT = Path.of("target", "failure-evidence", BrowserTestHarness.browserName());
    private static final List<String> REQUESTS = new CopyOnWriteArrayList<>();
    private static HttpServer server;
    private static volatile Path outputRoot;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", FailureEvidenceContextIT::serve);
        server.start();
    }

    @AfterAll
    static void stopServer() { server.stop(0); }

    @Test
    void facadeCapturesTheFailedDocumentWithoutNavigationInEveryModeAndDriverWrapping() throws Exception {
        WebDriver browser = BrowserTestHarness.createDriver();
        try {
            verifyEveryWrapping(browser, "local");
        } finally {
            browser.quit();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.grid.url", matches = ".+")
    void gridSessionCapturesTheFailedDocumentWithoutNavigationInEveryModeAndDriverWrapping() throws Exception {
        MutableCapabilities capabilities = "firefox".equals(BrowserTestHarness.browserName())
                ? new FirefoxOptions().addArguments("-headless")
                : new ChromeOptions().addArguments("--headless=new", "--window-size=1280,900");
        WebDriver browser = new RemoteWebDriver(URI.create(System.getProperty("test.grid.url")).toURL(), capabilities);
        try {
            verifyEveryWrapping(browser, "grid");
        } finally {
            browser.quit();
        }
    }

    @Test
    void testNgPerMethodCapturesBeforeAfterMethod() throws Exception {
        assertShowsFailure(runTestNg(PerMethodFixture.class, "testng-per-method"), 1);
    }

    @Test
    void testNgPerClassCapturesBeforeAnAfterMethodThatSignsOut() throws Exception {
        assertShowsFailure(runTestNg(PerClassFixture.class, "testng-per-class"), 1);
    }

    @Test
    void testNgPerClassRetryCapturesEveryFailedAttemptBeforeItsAfterMethod() throws Exception {
        assertShowsFailure(runTestNg(PerClassRetryFixture.class, "testng-per-class-retry"), 2);
    }

    @Test
    void jUnitCapturesBeforeAnAfterEachThatSignsOut() throws Exception {
        outputRoot = OUTPUT_ROOT.resolve("junit5-" + System.nanoTime());
        EngineTestKit.engine("junit-jupiter").selectors(DiscoverySelectors.selectClass(JUnitFixture.class))
                .configurationParameter("junit.jupiter.conditions.deactivate", "org.junit.*DisabledCondition")
                .execute().testEvents().assertStatistics(statistics -> statistics.started(1).failed(1));
        assertShowsFailure(outputRoot, 1);
    }

    /**
     * The failed page has personal data that no configured mask knows, and a login dialog that is not displayed. The
     * configured masks are off, so only the masks supplied at the failure can protect the images.
     */
    @Test
    void masksSuppliedAtTheFailureCoverBothImagesOfTheFailedPageInEveryMode() throws Exception {
        WebDriver browser = BrowserTestHarness.createDriver();
        try {
            for (ObservabilityMode mode : ObservabilityMode.values()) {
                for (ScreenshotCaptureMode area : ScreenshotCaptureMode.values()) {
                    String name = "masked/" + mode + "/" + area;
                    Path root = OUTPUT_ROOT.resolve(name + "-" + System.nanoTime());
                    TestLens lens = TestLens.attach(browser, TestLensOptions.builder().observabilityMode(mode).outputRoot(root)
                            .visualRedaction(VisualRedactionOptions.disabled())
                            .failureBundleOptions(FailureBundleOptions.builder().screenshotCaptureMode(area).build()).build());
                    lens.startSession(name);
                    failOnPage(browser);
                    showPersonalData(browser);
                    REQUESTS.clear();

                    lens.captureFailureEvidence(driver -> List.of(
                            VisualMaskRule.ifPresent(By.id("customer"), VisualMaskMode.SOLID).named("customer"),
                            VisualMaskRule.ifPresent(By.id("not-on-this-page"), VisualMaskMode.SOLID)));

                    assertEquals(List.of(), REQUESTS, name + " must not load anything");
                    signOut(browser);
                    TestLensFinalizationResult result = lens.finishFailed(new AssertionError("expected failure"));

                    assertShowsFailure(root, 1);
                    for (Path image : List.of(result.failureScreenshot(), result.cleanFailureScreenshot().orElseThrow())) {
                        assertEquals(0, count(image, PERSONAL_DATA), "personal data in " + image);
                        assertTrue(count(image, MASK) > 5_000, "mask in " + image);
                    }
                    // The lookups of the masks are recorded without their locators, which can contain personal data.
                    String history = result.session().commandHistory().toString();
                    assertTrue(history.contains("id: locator not recorded"), history);
                    assertFalse(history.contains("not-on-this-page"), history);
                    assertFalse(Files.readString(result.htmlReport()).contains("not-on-this-page"), name);
                    assertFalse(Files.readString(result.jsonReport()).contains("not-on-this-page"), name);
                }
            }
        } finally {
            browser.quit();
        }
    }

    /** Regression: with the default options a password input in a closed dialog withheld every screenshot. */
    @Test
    void passwordInputThatIsNotDisplayedDoesNotWithholdTheDefaultFailureScreenshots() throws Exception {
        WebDriver browser = BrowserTestHarness.createDriver();
        try {
            for (ObservabilityMode mode : ObservabilityMode.values()) {
                Path root = OUTPUT_ROOT.resolve("hidden-password-" + mode + "-" + System.nanoTime());
                TestLens lens = TestLens.attach(browser, TestLensOptions.builder().observabilityMode(mode).outputRoot(root).build());
                lens.startSession("hidden password");
                failOnPage(browser);
                ((JavascriptExecutor) browser).executeScript("document.body.insertAdjacentHTML('beforeend',"
                        + "'<div style=\"display:none\"><input type=password value=x></div>')");
                lens.finishFailed(new AssertionError("expected failure"));
                assertShowsFailure(root, 1);
            }
        } finally {
            browser.quit();
        }
    }

    /** A 403 that really was the failed page is photographed; masks for the application page do not prevent it. */
    @Test
    void errorPageAtTheFailureIsPhotographedAlthoughItHasNothingToMask() throws Exception {
        WebDriver browser = BrowserTestHarness.createDriver();
        try {
            Path root = OUTPUT_ROOT.resolve("error-page-" + System.nanoTime());
            TestLens lens = TestLens.attach(browser, TestLensOptions.builder().outputRoot(root).maskProvider(driver ->
                    List.of(VisualMaskRule.ifPresent(By.id("customer"), VisualMaskMode.SOLID))).build());
            lens.startSession("error page");
            failOnPage(browser);
            signOut(browser);
            TestLensFinalizationResult result = lens.finishFailed(new AssertionError("expected failure"));
            assertEquals(FORBIDDEN, dominantColor(result.failureScreenshot()));
            assertEquals(FORBIDDEN, dominantColor(result.cleanFailureScreenshot().orElseThrow()));
        } finally {
            browser.quit();
        }
    }

    private static void showPersonalData(WebDriver browser) {
        ((JavascriptExecutor) browser).executeScript("""
                document.body.insertAdjacentHTML('beforeend', `
                  <div id="customer" style="width:300px;height:80px;background:#ffff00;color:#ffff00">Jan</div>
                  <div style="display:none"><input type="password" value="x"></div>`);
                """);
        assertEquals(80L, ((Number) ((JavascriptExecutor) browser).executeScript(
                "return document.getElementById('customer').offsetHeight")).longValue());
    }

    private static long count(Path file, int color) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        long count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) if (image.getRGB(x, y) == color) count++;
        }
        return count;
    }

    private static void verifyEveryWrapping(WebDriver browser, String label) throws Exception {
        List<String> calls = new CopyOnWriteArrayList<>();
        WebDriverListener recorder = new WebDriverListener() {
            @Override public void beforeAnyCall(Object target, Method method, Object[] args) {
                calls.add(method.getDeclaringClass().getSimpleName() + "." + method.getName());
            }
        };
        Map<String, UnaryOperator<WebDriver>> wrappings = Map.of(
                "raw", driver -> driver,
                "augmented", driver -> new Augmenter().augment(driver),
                "decorated", driver -> new EventFiringDecorator<>(WebDriver.class, recorder).decorate(driver));
        String sessionId = sessionId(browser);
        for (Map.Entry<String, UnaryOperator<WebDriver>> wrapping : wrappings.entrySet()) {
            for (ObservabilityMode mode : ObservabilityMode.values()) {
                for (boolean bundle : new boolean[]{true, false}) {
                    String name = label + "/" + wrapping.getKey() + "/" + mode + "/bundle=" + bundle;
                    WebDriver driver = wrapping.getValue().apply(browser);
                    Path root = OUTPUT_ROOT.resolve(name.replace('=', '-') + "-" + System.nanoTime());
                    TestLensOptions.Builder options = TestLensOptions.builder().observabilityMode(mode)
                            .screenshotOnFailure(true).outputRoot(root);
                    if (!bundle) options.failureBundleOptions(
                            FailureBundleOptions.builder().enabled(false).build());
                    TestLens lens = TestLens.attach(driver, options.build());
                    lens.startSession(name);
                    failOnPage(lens.observeDriver());
                    Set<String> windows = browser.getWindowHandles();
                    String window = browser.getWindowHandle();
                    REQUESTS.clear();
                    calls.clear();

                    TestLensFinalizationResult result = lens.finishFailed(new AssertionError("expected failure"));

                    assertEquals(List.of(), REQUESTS, name + " must not load anything");
                    assertTrue(calls.stream().noneMatch(FailureEvidenceContextIT::changesTheBrowser), name + " " + calls);
                    if ("decorated".equals(wrapping.getKey())) {
                        assertTrue(calls.contains("TakesScreenshot.getScreenshotAs"), name + " " + calls);
                    }
                    assertEquals(windows, browser.getWindowHandles(), name);
                    assertEquals(window, browser.getWindowHandle(), name);
                    assertEquals(sessionId, sessionId(driver), name);
                    assertEquals("state at failure", browser.getTitle(), name);
                    assertEquals(AT_FAILURE, dominantColor(result.failureScreenshot()), name);
                    assertShowsFailure(root, 1, bundle ? 2 : 1);
                }
            }
        }
    }

    /** The local harness hands out a proxy without a session id; there the single browser process stands for it. */
    private static String sessionId(WebDriver driver) {
        WebDriver current = driver;
        while (current instanceof org.openqa.selenium.WrapsDriver wrapper) current = wrapper.getWrappedDriver();
        return current instanceof RemoteWebDriver remote ? String.valueOf(remote.getSessionId()) : "";
    }

    private static boolean changesTheBrowser(String call) {
        // The HUD asks for an open alert before it runs a script; that reads the state and keeps window and frame.
        return call.startsWith("Navigation.")
                || call.startsWith("TargetLocator.") && !call.equals("TargetLocator.alert")
                || Set.of("WebDriver.get", "WebDriver.close", "WebDriver.quit", "Options.deleteAllCookies",
                        "Options.addCookie", "Options.deleteCookie", "Options.deleteCookieNamed").contains(call);
    }

    private static Path runTestNg(Class<?> fixture, String name) {
        outputRoot = OUTPUT_ROOT.resolve(name + "-" + System.nanoTime());
        TestNG testng = new TestNG(false);
        testng.setUseDefaultListeners(false);
        testng.setTestClasses(new Class<?>[]{fixture});
        testng.run();
        return outputRoot;
    }

    private static void assertShowsFailure(Path root, int sessions) throws IOException {
        assertShowsFailure(root, sessions, 2);
    }

    /** Every failure image, the page context next to it and the images the report displays belong to the failure. */
    private static void assertShowsFailure(Path root, int sessions, int imagesPerSession) throws IOException {
        List<Path> reports = files(root, "report.html").stream()
                .filter(report -> !report.getParent().endsWith("failure-bundle")).toList();
        assertEquals(sessions, reports.size(), "session reports below " + root);
        for (Path report : reports) {
            List<Path> images;
            try (Stream<Path> found = Files.walk(report.getParent())) {
                images = found.filter(path -> path.toString().endsWith(".png")).sorted().toList();
            }
            assertEquals(imagesPerSession, images.size(), images.toString());
            for (Path image : images) assertEquals(AT_FAILURE, dominantColor(image), describe(image));
            for (Path context : files(report.getParent(), "context.json")) {
                String json = Files.readString(context);
                assertTrue(json.contains("state at failure"), json);
            }
            String html = Files.readString(report);
            Matcher shown = Pattern.compile("<img[^>]*\\ssrc=\"([^\"]+)\"").matcher(html);
            int count = 0;
            while (shown.find()) {
                String source = shown.group(1);
                if (source.startsWith("data:")) continue;
                assertFalse(source.contains("://"), source);
                Path file = report.resolveSibling(source).normalize();
                assertTrue(Files.isRegularFile(file), source);
                assertEquals(AT_FAILURE, dominantColor(file), source);
                count++;
            }
            assertTrue(count > 0, "the report shows the failure screenshot");
            assertFalse(Pattern.compile("(src|href)=\"http://127\\.0\\.0\\.1").matcher(html).find(), "no live resource");
        }
    }

    private static String describe(Path image) throws IOException {
        int color = dominantColor(image);
        return image + " shows " + (color == FORBIDDEN ? "the 403 page" : color == LOADED ? "a reloaded page"
                : Integer.toHexString(color));
    }

    private static List<Path> files(Path root, String name) throws IOException {
        try (Stream<Path> found = Files.walk(root)) {
            return found.filter(path -> path.getFileName().toString().equals(name)).sorted().toList();
        }
    }

    private static int dominantColor(Path file) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        Map<Integer, Integer> counts = new HashMap<>();
        for (int y = 0; y < image.getHeight(); y += 4) {
            for (int x = 0; x < image.getWidth(); x += 4) counts.merge(image.getRGB(x, y), 1, Integer::sum);
        }
        return counts.entrySet().stream().max(Map.Entry.comparingByValue()).orElseThrow().getKey();
    }

    private static String url(String path) { return "http://127.0.0.1:" + server.getAddress().getPort() + path; }

    private static void failOnPage(WebDriver driver) {
        driver.get(url("/login"));
        ((JavascriptExecutor) driver).executeScript(
                "document.title = 'state at failure'; document.body.style.background = '#0000ff';");
    }

    private static void signOut(WebDriver driver) {
        driver.manage().deleteAllCookies();
        driver.get(url("/app"));
        assertEquals("403 Varnish Cache Server", driver.getTitle(), "the teardown reaches the error page");
    }

    private static void serve(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        if (!"/favicon.ico".equals(path)) REQUESTS.add(path);
        String cookies = String.valueOf(exchange.getRequestHeaders().getFirst("Cookie"));
        int status = 200;
        String title = "Application";
        String color = "#00a000";
        if ("/login".equals(path)) {
            exchange.getResponseHeaders().add("Set-Cookie", "fixture=signed-in; Path=/");
        } else if (!cookies.contains("fixture=signed-in")) {
            status = 403;
            title = "403 Varnish Cache Server";
            color = "#ff0000";
        }
        byte[] body = ("<!doctype html><html><head><title>" + title + "</title><link rel=icon href='data:,'></head>"
                + "<body style='background:" + color + "'><h1>" + title + "</h1></body></html>")
                .getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }

    private static TestLensOptions lensOptions() {
        return TestLensOptions.builder().screenshotOnFailure(true).outputRoot(outputRoot).build();
    }

    public static final class BrowserFactory implements TestLensTestNgFactory {
        @Override public WebDriver createDriver() { return BrowserTestHarness.createDriver(); }
        @Override public TestLensOptions lensOptions() { return FailureEvidenceContextIT.lensOptions(); }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = BrowserFactory.class)
    public static final class PerMethodFixture {
        private WebDriver driver;
        @org.testng.annotations.Test public void fails() {
            driver = TestLensTestNgContext.current().driver();
            failOnPage(driver);
            throw new AssertionError("expected failure");
        }
        @AfterMethod(alwaysRun = true) public void teardown() {
            // The adapter has closed the browser by now, so there is nothing left to photograph.
            org.testng.Assert.assertThrows(org.openqa.selenium.NoSuchSessionException.class, driver::getTitle);
        }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = BrowserFactory.class, driverScope = DriverScope.PER_CLASS)
    public static final class PerClassFixture {
        @org.testng.annotations.Test public void fails() {
            failOnPage(TestLensTestNgContext.current().driver());
            throw new AssertionError("expected failure");
        }
        @AfterMethod(alwaysRun = true) public void teardown() { signOut(TestLensTestNgContext.current().driver()); }
    }

    public static final class RetryOnce implements IRetryAnalyzer {
        private int retries;
        @Override public boolean retry(ITestResult result) { return retries++ < 1; }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = BrowserFactory.class, driverScope = DriverScope.PER_CLASS)
    public static final class PerClassRetryFixture {
        @org.testng.annotations.Test(retryAnalyzer = RetryOnce.class) public void fails() {
            failOnPage(TestLensTestNgContext.current().driver());
            throw new AssertionError("expected failure");
        }
        @AfterMethod(alwaysRun = true) public void teardown() { signOut(TestLensTestNgContext.current().driver()); }
    }

    @org.junit.jupiter.api.Disabled("Run by jUnitCapturesBeforeAnAfterEachThatSignsOut")
    static final class JUnitFixture {
        @RegisterExtension
        final TestLensExtension testLens = TestLensExtension.builder(() -> BrowserTestHarness.createDriver())
                .lensOptions(lensOptions()).build();
        private WebDriver driver;
        @Test void fails(WebDriver driver) {
            this.driver = driver;
            failOnPage(driver);
            throw new AssertionError("expected failure");
        }
        @AfterEach void teardown() { signOut(driver); }
    }
}
