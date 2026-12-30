package io.github.testlens.junit5;

import io.github.testlens.TestLensOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** The failure is photographed before user teardown can leave the failed page, and before the browser is closed. */
class FailureEvidenceOrderTest {
    private static final List<String> EVENTS = new CopyOnWriteArrayList<>();

    @Test
    void failuresAreCapturedBeforeAfterEach() {
        run(FailingTest.class);
        assertEquals(List.of("test", "screenshot", "screenshot", "after", "quit"), EVENTS);
        run(FailingSetup.class);
        assertEquals(List.of("before", "screenshot", "screenshot", "after", "quit"), EVENTS);
    }

    @Test
    void passedAndAbortedTestsTakeNoFailureImages() {
        run(PassingTest.class);
        assertEquals(List.of("test", "after", "quit"), EVENTS);
        run(AbortedTest.class);
        assertEquals(List.of("test", "after", "quit"), EVENTS);
    }

    private static void run(Class<?> fixture) {
        EVENTS.clear();
        EngineTestKit.engine("junit-jupiter").selectors(selectClass(fixture)).execute();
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

    static class Fixture {
        @RegisterExtension
        final TestLensExtension testLens = TestLensExtension.builder(() -> browser()).lensOptions(options()).build();
        @AfterEach void after() { EVENTS.add("after"); }
    }

    static final class FailingTest extends Fixture {
        @Test void fails() { EVENTS.add("test"); throw new AssertionError("boom"); }
    }

    static final class FailingSetup extends Fixture {
        @BeforeEach void before() { EVENTS.add("before"); throw new AssertionError("boom"); }
        @Test void blocked() { EVENTS.add("test"); }
    }

    static final class PassingTest extends Fixture {
        @Test void passes() { EVENTS.add("test"); }
    }

    static final class AbortedTest extends Fixture {
        @Test void aborted() { EVENTS.add("test"); Assumptions.abort("not applicable"); }
    }
}
