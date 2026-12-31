package io.github.testlens.browser;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensFinalizationResult;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandOrigin;
import io.github.testlens.selenium.network.NetworkCaptureMode;
import io.github.testlens.selenium.network.NetworkDiagnosticsOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.openqa.selenium.By;
import org.openqa.selenium.Capabilities;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.Command;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.HttpCommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.support.FindBy;
import org.openqa.selenium.support.PageFactory;
import org.openqa.selenium.support.events.EventFiringDecorator;
import org.openqa.selenium.support.events.WebDriverListener;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The command history against a real browser. The commands counted by the driver or by the executor under Lens are the
 * reference: the history has to name the same commands, no more and no fewer. The Grid tests run only when
 * {@code -Dtest.grid.url} names a Grid whose browser can reach the loopback fixture of this machine.
 */
class CommandHistoryIT {
    private static final Path ROOT = Path.of("target", "command-history").toAbsolutePath().normalize();

    @Test
    void aLocalBrowserSessionRecordsExactlyTheCommandsTheDriverSent() throws Exception {
        BrowserTestHarness.ExecutorCommandMetrics metrics = new BrowserTestHarness.ExecutorCommandMetrics();
        WebDriver driver = BrowserTestHarness.createDriver(metrics);
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            Map<String, Integer> sent = new TreeMap<>();
            CommandHistory history = workload(driver, fixture, metrics::reset, () -> metrics.snapshot()
                    .forEach((name, value) -> sent.put(name, value.count())), "local");
            assertEquals(sent, recorded(history));
        } finally {
            driver.quit();
        }
    }

    @Test
    void decoratedDriversAreObservedOnceAndListenersKeepWorking() throws Exception {
        WebDriver raw = BrowserTestHarness.createDriver();
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            CountingListener listener = new CountingListener();
            WebDriver decorated = new EventFiringDecorator<>(listener).decorate(raw);
            TestLens lens = TestLens.attach(decorated, options());
            UiTestLensSession session = lens.startSession("decorated");
            decorated.get(fixture.url("/form"));
            decorated.findElement(By.id("name")).sendKeys("value");
            lens.finishPassed();
            CommandHistory history = session.commandHistory();
            assertTrue(history.coverage().complete(), history.coverage().toString());
            assertEquals(List.of("get", "findElement", "sendKeysToElement"), history.entries().stream()
                    .filter(entry -> entry.origin() == CommandOrigin.TEST).map(CommandEntry::name).toList());
            assertEquals(1, listener.typed.size());
        } finally {
            raw.quit();
        }
    }

    @Test
    void browserEventsAreOnTheAxisWithoutAStep() throws Exception {
        WebDriver driver = BrowserTestHarness.createBiDiDriver();
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            bidi(driver, fixture, "bidi");
        } finally {
            driver.quit();
        }
    }

    @Test
    void parallelBrowsersKeepSeparateHistories() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(3);
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int worker = 1; worker <= 3; worker++) {
                int titles = worker * 5;
                results.add(pool.submit(() -> {
                    WebDriver driver = BrowserTestHarness.createDriver();
                    try {
                        TestLens lens = TestLens.attach(driver, options());
                        UiTestLensSession session = lens.startSession("parallel " + titles);
                        driver.get(fixture.url("/form"));
                        lens.step("Read", () -> { for (int index = 0; index < titles; index++) driver.getTitle(); });
                        lens.finishPassed();
                        return session.commandHistory().entries().stream()
                                .filter(entry -> entry.name().equals("getTitle")).count() == titles;
                    } finally {
                        driver.quit();
                    }
                }));
            }
            for (Future<Boolean> result : results) assertTrue(result.get());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.grid.url", matches = ".+")
    void aGridSessionRecordsExactlyTheCommandsTheExecutorSent() throws Exception {
        CountingExecutor executor = new CountingExecutor(new HttpCommandExecutor(URI.create(System.getProperty("test.grid.url")).toURL()));
        RemoteWebDriver driver = new RemoteWebDriver(executor, capabilities(false));
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            Map<String, Integer> sent = new TreeMap<>();
            CommandHistory history = workload(driver, fixture, executor.names::clear,
                    () -> executor.names.forEach(name -> sent.merge(name, 1, Integer::sum)), "grid");
            assertEquals(sent, recorded(history));
        } finally {
            driver.quit();
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "test.grid.url", matches = ".+")
    void anAugmentedGridDriverIsObservedWithItsBrowserEvents() throws Exception {
        RemoteWebDriver driver = new RemoteWebDriver(URI.create(System.getProperty("test.grid.url")).toURL(), capabilities(true));
        try (ObservabilityFixture fixture = ObservabilityFixture.start()) {
            bidi(new Augmenter().augment(driver), fixture, "grid bidi");
        } finally {
            driver.quit();
        }
    }

    /** Every way a test talks to the browser, once. */
    private static CommandHistory workload(WebDriver driver, ObservabilityFixture fixture, Runnable reset,
                                           Runnable count, String name) throws IOException {
        TestLens lens = TestLens.attach(driver, options());
        UiTestLensSession session = lens.startSession(name);
        reset.run();
        long already = session.commandHistory().timing().commands();
        driver.get(fixture.url("/form"));
        FormPage page = new FormPage();
        PageFactory.initElements(driver, page);
        lens.step("Sign in", () -> {
            page.name.sendKeys("canary-typed");
            ((JavascriptExecutor) driver).executeScript("window.showLater('late', 400)");
            new WebDriverWait(driver, Duration.ofSeconds(5)).pollingEvery(Duration.ofMillis(100))
                    .until(ExpectedConditions.visibilityOfElementLocated(By.id("late")));
            new Actions(driver).moveToElement(driver.findElement(By.id("late"))).click().perform();
            lens.locator(By.id("name"), "Name").fill("second");
            lens.locator(By.cssSelector(".row"), "Rows").waitUntilCount(2);
        });
        lens.observeDriver().findElement(By.id("name")).click();
        driver.manage().window().getSize();
        ((TakesScreenshot) driver).getScreenshotAs(OutputType.BYTES);
        count.run();
        CommandHistory open = session.commandHistory();
        assertEquals(0, already);
        TestLensFinalizationResult result = lens.finishPassed();

        assertEquals(CommandCaptureMode.SESSION, open.coverage().effective(), open.coverage().reason());
        assertTrue(open.loss().none());
        assertTrue(open.entries().stream().anyMatch(entry -> entry.name().equals("findElement") && entry.failed()),
                "polling is recorded");
        assertTrue(open.entries().stream().allMatch(entry -> entry.duration() != null));
        String json = Files.readString(result.jsonReport());
        assertFalse(json.contains("canary-typed"));
        String html = Files.readString(result.htmlReport());
        assertFalse(html.contains("canary-typed"));
        assertTrue(html.contains("id=\"tl-commands\""));
        return open;
    }

    private static void bidi(WebDriver driver, ObservabilityFixture fixture, String name) {
        TestLens lens = TestLens.attach(driver, options());
        UiTestLensSession session = lens.startSession(name);
        lens.network().start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
        lens.step("Open", () -> driver.get(fixture.url("/form")));
        lens.network().waitForResponse("/form", 200);
        lens.finishPassed();
        CommandHistory history = session.commandHistory();
        List<CommandEntry> events = history.entries().stream().filter(CommandEntry::event).toList();
        assertTrue(events.stream().anyMatch(event -> event.name().equals("network.responseCompleted")), history.toString());
        assertTrue(events.stream().allMatch(event -> event.scopeId().isEmpty()));
        assertTrue(history.entries().stream().anyMatch(entry -> entry.name().equals("get") && !entry.scopeId().isEmpty()));
    }

    private static Map<String, Integer> recorded(CommandHistory history) {
        Map<String, Integer> names = new TreeMap<>();
        history.entries().stream().filter(entry -> !entry.event()).forEach(entry -> names.merge(entry.name(), 1, Integer::sum));
        return names;
    }

    private static TestLensOptions options() {
        return TestLensOptions.builder().outputRoot(ROOT).overlayConfig(OverlayConfig.builder().enabled(false).build()).build();
    }

    private static Capabilities capabilities(boolean bidi) {
        if ("firefox".equals(BrowserTestHarness.browserName())) {
            FirefoxOptions firefox = new FirefoxOptions().addArguments("-headless");
            return bidi ? firefox.enableBiDi() : firefox;
        }
        ChromeOptions chrome = new ChromeOptions().addArguments("--headless=new", "--window-size=1280,900");
        return bidi ? chrome.enableBiDi() : chrome;
    }

    static final class FormPage { @FindBy(id = "name") WebElement name; }

    /** Public because Selenium calls listeners by reflection. */
    public static final class CountingListener implements WebDriverListener {
        private final List<String> typed = new CopyOnWriteArrayList<>();
        @Override public void afterSendKeys(WebElement element, CharSequence... keysToSend) { typed.add("typed"); }
    }

    /** Another tool's executor under Lens, as a cloud SDK or a proxy installs one. */
    private static final class CountingExecutor implements CommandExecutor {
        private final CommandExecutor delegate;
        private final List<String> names = new CopyOnWriteArrayList<>();

        CountingExecutor(CommandExecutor delegate) { this.delegate = delegate; }

        @Override public Response execute(Command command) throws IOException {
            names.add(command.getName());
            return delegate.execute(command);
        }
    }
}
