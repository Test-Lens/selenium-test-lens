package io.github.testlens.testng;

import io.github.testlens.TestLensOptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.testng.IRetryAnalyzer;
import org.testng.ITestResult;
import org.testng.TestNG;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Listeners;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The failure is photographed before user teardown can leave the failed page, and before the browser is closed. */
class FailureEvidenceOrderTest {
    private static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    @BeforeEach
    void reset() { EVENTS.clear(); }

    @Test
    void perClassCapturesBetweenTheFailedTestAndAfterMethod() {
        run(PerClassFixture.class);
        assertEquals(List.of("test", "screenshot", "screenshot", "after", "quit"), EVENTS);
    }

    @Test
    void perMethodCapturesOnceAndBeforeQuit() {
        run(PerMethodFixture.class);
        assertEquals(List.of("test", "screenshot", "screenshot", "quit", "after"), EVENTS);
    }

    @Test
    void everyRetriedAttemptIsCapturedBeforeItsOwnAfterMethod() {
        run(RetryFixture.class);
        assertEquals(List.of("test", "screenshot", "screenshot", "after",
                "test", "screenshot", "screenshot", "after", "quit"), EVENTS);
    }

    @Test
    void failedBeforeMethodIsCapturedBeforeAfterMethod() {
        run(SetupFixture.class);
        assertEquals(List.of("before", "screenshot", "screenshot", "after", "quit"), EVENTS);
    }

    @Test
    void passedTestTakesNoFailureImages() {
        run(PassingFixture.class);
        assertEquals(List.of("test", "after", "quit"), EVENTS);
    }

    private static void run(Class<?> fixture) {
        TestNG testng = new TestNG(false);
        testng.setUseDefaultListeners(false);
        testng.setVerbose(0);
        testng.setTestClasses(new Class<?>[]{fixture});
        testng.run();
    }

    /** A browser whose images can be taken; every screenshot command is written to the event list. */
    private static WebDriver browser() {
        return (WebDriver) Proxy.newProxyInstance(FailureEvidenceOrderTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class, TakesScreenshot.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getScreenshotAs": {
                            EVENTS.add("screenshot");
                            ByteArrayOutputStream png = new ByteArrayOutputStream();
                            ImageIO.write(new BufferedImage(4, 3, BufferedImage.TYPE_INT_ARGB), "png", png);
                            return ((OutputType<?>) args[0]).convertFromPngBytes(png.toByteArray());
                        }
                        case "quit": EVENTS.add("quit"); return null;
                        case "findElements": return List.of();
                        case "getWindowHandles": return Set.of("window");
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: break;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == String.class) return "";
                    if (type == boolean.class) return false;
                    if (type == int.class) return 0;
                    return null;
                });
    }

    private static TestLensOptions options() {
        return TestLensOptions.builder().outputRoot(Path.of("target", "failure-evidence-order")).screenshotOnFailure(true).build();
    }

    public static final class Factory implements TestLensTestNgFactory {
        @Override public WebDriver createDriver() { return browser(); }
        @Override public TestLensOptions lensOptions() { return options(); }
    }

    public static final class RetryOnce implements IRetryAnalyzer {
        private int retries;
        @Override public boolean retry(ITestResult result) { return retries++ < 1; }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class, driverScope = DriverScope.PER_CLASS)
    public static final class PerClassFixture {
        @org.testng.annotations.Test public void fails() { EVENTS.add("test"); throw new AssertionError("boom"); }
        @AfterMethod(alwaysRun = true) public void after() { EVENTS.add("after"); }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class)
    public static final class PerMethodFixture {
        @org.testng.annotations.Test public void fails() { EVENTS.add("test"); throw new AssertionError("boom"); }
        @AfterMethod(alwaysRun = true) public void after() { EVENTS.add("after"); }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class, driverScope = DriverScope.PER_CLASS)
    public static final class RetryFixture {
        @org.testng.annotations.Test(retryAnalyzer = RetryOnce.class)
        public void fails() { EVENTS.add("test"); throw new AssertionError("boom"); }
        @AfterMethod(alwaysRun = true) public void after() { EVENTS.add("after"); }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class, driverScope = DriverScope.PER_CLASS)
    public static final class SetupFixture {
        @BeforeMethod public void before() { EVENTS.add("before"); throw new AssertionError("boom"); }
        @org.testng.annotations.Test public void blocked() { EVENTS.add("test"); }
        @AfterMethod(alwaysRun = true) public void after() { EVENTS.add("after"); }
    }

    @Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class, driverScope = DriverScope.PER_CLASS)
    public static final class PassingFixture {
        @org.testng.annotations.Test public void passes() { EVENTS.add("test"); }
        @AfterMethod(alwaysRun = true) public void after() { EVENTS.add("after"); }
    }
}
