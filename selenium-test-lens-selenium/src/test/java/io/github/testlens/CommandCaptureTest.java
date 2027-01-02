package io.github.testlens;

import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandCategory;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandOrigin;
import io.github.testlens.core.trace.command.CommandOutcome;
import io.github.testlens.core.trace.PassedTraceRetention;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.selenium.evidence.VisualMaskMode;
import io.github.testlens.selenium.evidence.VisualMaskRule;
import io.github.testlens.selenium.evidence.VisualRedactionOptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.Cookie;
import org.openqa.selenium.ImmutableCapabilities;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WrapsDriver;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.Command;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.HttpCommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.remote.SessionId;
import org.openqa.selenium.support.FindBy;
import org.openqa.selenium.support.PageFactory;
import org.openqa.selenium.support.events.EventFiringDecorator;
import org.openqa.selenium.support.events.WebDriverListener;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Command capture against a real {@link RemoteWebDriver} with a scripted remote end. */
class CommandCaptureTest {
    private static final String SESSION_ID = "canary-session-id";
    @TempDir Path output;

    @Test
    void everyWireCommandIsRecordedOnceWhicheverApiSentIt() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("capture");
        remote.sent.clear();

        driver.get("https://example.test/");
        Page page = new Page();
        PageFactory.initElements(driver, page);
        page.save.click();
        remote.missing = 2;
        new WebDriverWait(driver, Duration.ofSeconds(5)).pollingEvery(Duration.ofMillis(1))
                .until(current -> current.findElement(By.id("late")));
        new Actions(driver).moveToElement(driver.findElement(By.id("menu"))).click().perform();
        lens.observeDriver().findElement(By.id("observed")).click();
        driver.manage().addCookie(new Cookie("n", "v"));
        driver.switchTo().alert().accept();
        driver.manage().window().maximize();
        lens.step("Pay", () -> lens.locator(By.id("pay")).textContent());

        List<String> sent = List.copyOf(remote.sent);
        CommandHistory history = lens.finishPassed().session().commandHistory();
        assertEquals(sent, history.entries().stream().map(CommandEntry::name).toList().subList(0, sent.size()));
        assertEquals(remote.sent.size(), history.timing().commands());
        assertEquals(CommandCaptureMode.SESSION, history.coverage().effective());
        assertTrue(history.loss().none());
        assertEquals(2, history.entries().stream()
                .filter(entry -> entry.target().contains("late") && entry.outcome() == CommandOutcome.FAILED).count());
        CommandEntry click = history.entries().stream().filter(entry -> entry.name().equals("clickElement")).findFirst().orElseThrow();
        assertTrue(click.target().contains("save"), click.target());
        assertEquals(CommandCategory.ACTION, click.category());
        assertEquals("", click.scopeId());
        CommandEntry text = history.entries().stream().filter(entry -> entry.name().equals("getElementText")).findFirst().orElseThrow();
        assertEquals(CommandOrigin.LENS_OPERATION, text.origin());
        assertFalse(text.scopeId().isEmpty());
    }

    @Test
    void captureAddsNoCommandAndChangesNoResultOrFailure() {
        List<String> withCapture = workload(CommandHistoryOptions.defaults());
        List<String> without = workload(CommandHistoryOptions.builder().captureMode(CommandCaptureMode.OFF).build());
        assertEquals(without, withCapture);
    }

    private List<String> workload(CommandHistoryOptions history) {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().commandHistory(history).build());
        lens.startSession("workload");
        assertEquals("Title", driver.getTitle());
        remote.missing = 1;
        assertThrows(NoSuchElementException.class, () -> driver.findElement(By.id("x")));
        IOException broken = new IOException("connection lost");
        remote.failure = broken;
        RuntimeException thrown = assertThrows(RuntimeException.class, driver::getTitle);
        assertSame(broken, thrown.getCause());
        lens.finishPassed();
        return List.copyOf(remote.sent);
    }

    @Test
    void theOriginalExecutorReturnsAfterTheSessionAndHttpCastsKeepWorking() throws Exception {
        RemoteEnd scripted = new RemoteEnd();
        HttpEnd remote = new HttpEnd(scripted);
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("restore");
        assertNotSame(remote, driver.getCommandExecutor());
        HttpCommandExecutor active = assertInstanceOf(HttpCommandExecutor.class, driver.getCommandExecutor());
        assertEquals(remote.getAddressOfRemoteServer(), active.getAddressOfRemoteServer());
        assertSame(remote.client, active.client);
        lens.finishPassed();
        assertSame(remote, driver.getCommandExecutor());
        lens.startSession("again");
        driver.getTitle();
        assertEquals(1, lens.finishPassed().session().commandHistory().timing().testCommands());
        assertSame(remote, driver.getCommandExecutor());
    }

    @Test
    void anExecutorWrappedByAnotherToolBeforeOrAfterIsLeftInPlace() {
        RemoteEnd remote = new RemoteEnd();
        ForeignExecutor before = new ForeignExecutor(remote);
        OpenDriver driver = new OpenDriver(before);
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("foreign");
        ForeignExecutor after = new ForeignExecutor(driver.getCommandExecutor());
        driver.replace(after);
        driver.getTitle();
        assertEquals(1, lens.finishPassed().session().commandHistory().timing().testCommands());
        assertSame(after, driver.getCommandExecutor());
        int sent = remote.sent.size();
        driver.getTitle();
        assertEquals(sent + 1, remote.sent.size());
        assertEquals(before.count.get(), remote.sent.size());

        lens.startSession("wrapped again");
        driver.getTitle();
        assertEquals(1, lens.finishPassed().session().commandHistory().timing().testCommands());
    }

    @Test
    void aTransportFailureIsRecordedAndReachesTheTestUnchanged() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("transport");
        IOException broken = new IOException("connection reset");
        remote.failure = broken;
        Throwable thrown = assertThrows(org.openqa.selenium.WebDriverException.class, driver::getTitle);
        while (thrown.getCause() != null) thrown = thrown.getCause();
        assertSame(broken, thrown);
        CommandEntry entry = lens.finishPassed().session().commandHistory().entries().get(0);
        assertEquals(CommandOutcome.FAILED, entry.outcome());
        assertEquals("IOException", entry.error());
        assertFalse(entry.toString().contains("connection reset"));
    }

    @Test
    void parametersThatCannotBeDescribedNeverStopTheCommand() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("unreadable");
        OpenDriver open = new OpenDriver(driver.getCommandExecutor());
        open.send("get", new java.util.HashMap<>() {
            @Override public Object get(Object key) { throw new IllegalStateException("unreadable"); }
        });
        assertEquals("get", remote.sent.get(remote.sent.size() - 1));
        List<CommandEntry> entries = lens.finishPassed().session().commandHistory().entries();
        CommandEntry entry = entries.get(entries.size() - 1);
        assertEquals("get", entry.name());
        assertEquals(CommandOutcome.SUCCEEDED, entry.outcome());
        assertEquals("parameters could not be described", entry.detail());
    }

    @Test
    void aProxyThatHidesItsDriverIsReportedInsteadOfUnwrappedByForce() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver raw = new RemoteWebDriver(remote, new ImmutableCapabilities());
        WebDriver opaque = proxy(raw, WebDriver.class, JavascriptExecutor.class);
        TestLens lens = TestLens.attach(opaque, options().build());
        lens.startSession("opaque");
        opaque.getTitle();
        CommandHistory history = lens.finishPassed().session().commandHistory();
        assertEquals(CommandCaptureMode.FACADE, history.coverage().effective());
        assertTrue(history.coverage().reason().contains("WrapsDriver"), history.coverage().reason());
        assertSame(remote, raw.getCommandExecutor());

        WebDriver open = proxy(raw, WebDriver.class, JavascriptExecutor.class, WrapsDriver.class);
        lens = TestLens.attach(open, options().build());
        lens.startSession("open");
        open.getTitle();
        history = lens.finishPassed().session().commandHistory();
        assertTrue(history.coverage().complete());
        assertEquals(1, history.timing().testCommands());
    }

    private static WebDriver proxy(RemoteWebDriver raw, Class<?>... types) {
        return (WebDriver) Proxy.newProxyInstance(CommandCaptureTest.class.getClassLoader(), types, (self, method, args) -> {
            if (method.getName().equals("getWrappedDriver")) return raw;
            try {
                return method.invoke(raw, args);
            } catch (java.lang.reflect.InvocationTargetException failure) {
                throw failure.getCause();
            }
        });
    }

    @Test
    void theThreadNameOfTheTestIsKeptAndTheSessionIdIsNotRecorded() throws Exception {
        RemoteWebDriver driver = new RemoteWebDriver(new RemoteEnd(), new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("thread");
        driver.findElement(By.id("x")).click();
        TestLensFinalizationResult result = lens.finishPassed();
        assertTrue(result.session().commandHistory().entries().stream()
                .allMatch(entry -> entry.threadName().equals(Thread.currentThread().getName())));
        assertFalse(Files.readString(result.jsonReport()).contains(SESSION_ID));
        assertFalse(Files.readString(result.htmlReport()).contains(SESSION_ID));
    }

    @Test
    void endingTheSessionObjectDirectlyPutsTheOriginalExecutorBack() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens.attach(driver, options().build()).startSession("direct").finishPassed();
        assertSame(remote, driver.getCommandExecutor());
    }

    @Test
    void aCopyMadeByTheAugmenterIsObservedInEverySessionAndItsBlindSpotIsStated() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().build());
        lens.startSession("first");
        WebDriver copy = new Augmenter().addDriverAugmentation(capabilities -> true, Custom.class,
                (capabilities, method) -> () -> method.execute("getTitle", Map.of())).augment(driver);
        assertNotSame(driver, copy);
        copy.getTitle();
        ((Custom) copy).custom();
        CommandHistory history = lens.finishPassed().session().commandHistory();
        assertEquals(2, history.timing().testCommands());
        assertTrue(history.coverage().complete());

        lens.startSession("second");
        copy.getTitle();
        ((Custom) copy).custom();
        assertEquals(2, lens.finishPassed().session().commandHistory().timing().testCommands());

        TestLens onCopy = TestLens.attach(copy, options().build());
        onCopy.startSession("third");
        copy.getTitle();
        history = onCopy.finishPassed().session().commandHistory();
        assertEquals(1, history.timing().testCommands());
        assertFalse(history.coverage().complete());
        assertTrue(history.coverage().reason().contains("Augmenter"), history.coverage().reason());
    }

    /** Public because Selenium's Augmenter implements it in another class loader. */
    public interface Custom { Object custom(); }

    @Test
    void driverDecoratorsNeitherHideNorDuplicateCommands() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver raw = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TitleListener listener = new TitleListener();
        WebDriver decorated = new EventFiringDecorator<>(listener).decorate(raw);
        TestLens lens = TestLens.attach(decorated, options().build());
        lens.startSession("decorated");
        decorated.getTitle();
        lens.observeDriver().getTitle();
        raw.getTitle();
        CommandHistory history = lens.finishPassed().session().commandHistory();
        assertEquals(CommandCaptureMode.SESSION, history.coverage().effective());
        assertEquals(3, history.timing().testCommands());
        assertEquals(2, listener.count.get());
    }

    @Test
    void twoLensSessionsOnOneDriverEachRecordEveryCommandOnce() {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens first = TestLens.attach(driver, options().build());
        TestLens second = TestLens.attach(driver, options().build());
        first.startSession("first");
        second.startSession("second");
        driver.getTitle();
        assertEquals(1, first.finishPassed().session().commandHistory().timing().testCommands());
        driver.getTitle();
        assertEquals(2, second.finishPassed().session().commandHistory().timing().testCommands());
        assertSame(remote, driver.getCommandExecutor());
    }

    @Test
    void secretsNeverReachTheHistoryOrTheReport() throws Exception {
        RemoteEnd remote = new RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options()
                .redactionPolicy(RedactionPolicy.builder().secret("canary-literal").build()).build());
        lens.startSession("secrets");
        driver.get("https://user:canary-password@example.test/?token=canary-token&q=canary-literal");
        driver.get("data:text/html,canary-document");
        WebElement field = driver.findElement(By.id("password"));
        field.sendKeys("canary-typed");
        field.getAttribute("value");
        remote.scriptResult = "canary-result";
        ((JavascriptExecutor) driver).executeScript("return 'canary-source'", "canary-argument");
        ((JavascriptExecutor) driver).executeScript("browserstack_executor: {\"canary\":\"canary-vendor\"}");
        driver.manage().addCookie(new Cookie("canary-cookie-name", "canary-cookie-value"));
        driver.switchTo().alert().sendKeys("canary-prompt");
        new Actions(driver).sendKeys("canary-key").perform();
        TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failed"));
        String history = result.session().commandHistory().toString();
        assertFalse(history.contains("canary"), history);
        assertTrue(history.contains("vendor instruction browserstack_executor"));
        assertFalse(Files.readString(result.jsonReport()).contains("canary"));
        assertFalse(Files.readString(result.htmlReport()).contains("canary"));
    }

    @Test
    void theLocatorOfAVisualMaskNeverReachesTheHistoryOrTheReport() throws Exception {
        for (boolean present : new boolean[]{false, true}) {
            RemoteEnd remote = new RemoteEnd();
            remote.found = present ? 2 : 0;
            RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities());
            List<String> askedByTheProvider = new ArrayList<>();
            TestLens lens = TestLens.attach(driver, options()
                    .visualRedaction(VisualRedactionOptions.builder()
                            .mask(By.cssSelector("[data-iban='canary-configured']"), VisualMaskMode.SOLID)
                            .build())
                    .maskProvider(page -> {
                        // A provider can look at the page itself before it names its masks.
                        askedByTheProvider.add(page.findElements(By.name("canary-provider")).size() + " found");
                        return List.of(new VisualMaskRule(By.xpath("//td[text()='canary-supplied']"), VisualMaskMode.SOLID)
                                .named("account number"));
                    }).build());
            lens.startSession("mask " + present);
            driver.findElement(By.id("visible-locator")).click();
            TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failed"));

            CommandHistory history = result.session().commandHistory();
            List<CommandEntry> lookups = history.entries().stream()
                    .filter(entry -> entry.target().contains(ProtocolCommands.WITHHELD_LOCATOR)).toList();
            assertFalse(askedByTheProvider.isEmpty(), "the masks were looked up");
            assertTrue(lookups.stream().anyMatch(entry -> entry.target().equals("css selector: locator not recorded")),
                    history.toString());
            assertTrue(lookups.stream().anyMatch(entry -> entry.target().equals("xpath: locator not recorded")),
                    history.toString());
            assertTrue(lookups.stream().noneMatch(entry -> entry.origin() == CommandOrigin.TEST), history.toString());
            assertFalse(history.toString().contains("canary"), history.toString());
            assertFalse(Files.readString(result.jsonReport()).contains("canary"));
            assertFalse(Files.readString(result.htmlReport()).contains("canary"));
            // Locators of the test are recorded as before.
            assertTrue(history.entries().stream().anyMatch(entry -> entry.target().equals("id: visible-locator")));
        }
    }

    @Test
    void fastKeepsTheHistoryAndRetentionIsConfiguredSeparately() {
        assertEquals(1, titleHistory(options().observabilityMode(ObservabilityMode.FAST).build()).entries().size());
        CommandHistory summary = titleHistory(options().observabilityMode(ObservabilityMode.DEFAULT)
                .commandHistory(CommandHistoryOptions.builder()
                        .passedSessionRetention(PassedTraceRetention.SUMMARY_ONLY).build()).build());
        assertEquals(0, summary.entries().size());
        assertTrue(summary.loss().discardedByPolicy() > 0);
    }

    private static CommandHistory titleHistory(TestLensOptions options) {
        RemoteWebDriver driver = new RemoteWebDriver(new RemoteEnd(), new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options);
        lens.startSession("history");
        driver.getTitle();
        return lens.finishPassed().session().commandHistory();
    }

    @Test
    void facadeModeRecordsFacadeCallsAndStatesItsLimits() {
        RemoteWebDriver driver = new RemoteWebDriver(new RemoteEnd(), new ImmutableCapabilities());
        TestLens lens = TestLens.attach(driver, options().commandHistory(CommandHistoryOptions.builder()
                .captureMode(CommandCaptureMode.FACADE).build()).build());
        lens.startSession("facade");
        WebDriver observed = lens.observeDriver();
        observed.getTitle();
        observed.findElement(By.id("save")).click();
        observed.manage().window().maximize();
        observed.manage().addCookie(new Cookie("n", "canary"));
        driver.getTitle();
        CommandHistory history = lens.finishPassed().session().commandHistory();
        assertEquals(List.of("getTitle", "findElement", "clickElement", "maximizeCurrentWindow", "addCookie"),
                history.entries().stream().map(CommandEntry::name).toList());
        assertFalse(history.coverage().complete());
        assertFalse(history.toString().contains("canary"));
    }

    private TestLensOptions.Builder options() {
        return TestLensOptions.builder().outputRoot(output).overlayConfig(OverlayConfig.builder().enabled(false).build());
    }

    /** Public because Selenium calls listeners by reflection. */
    public static final class TitleListener implements WebDriverListener {
        private final AtomicInteger count = new AtomicInteger();
        @Override public void afterGetTitle(WebDriver driver, String result) { count.incrementAndGet(); }
    }

    static final class Page { @FindBy(id = "save") WebElement save; }

    static final class OpenDriver extends RemoteWebDriver {
        OpenDriver(CommandExecutor executor) { super(executor, new ImmutableCapabilities()); }
        void replace(CommandExecutor executor) { setCommandExecutor(executor); }
        void send(String name, Map<String, ?> parameters) { execute(name, parameters); }
    }

    static final class ForeignExecutor implements CommandExecutor {
        private final CommandExecutor delegate;
        private final AtomicInteger count = new AtomicInteger();
        ForeignExecutor(CommandExecutor delegate) { this.delegate = delegate; }
        @Override public Response execute(Command command) throws IOException {
            count.incrementAndGet();
            return delegate.execute(command);
        }
    }

    static final class HttpEnd extends HttpCommandExecutor {
        private final RemoteEnd end;
        HttpEnd(RemoteEnd end) throws Exception { super(new URL("http://127.0.0.1:9/")); this.end = end; }
        @Override public Response execute(Command command) throws IOException { return end.execute(command); }
    }

    static final class RemoteEnd implements CommandExecutor {
        final List<String> sent = Collections.synchronizedList(new ArrayList<>());
        volatile int missing;
        volatile IOException failure;
        volatile Object scriptResult;
        volatile int found;
        private final AtomicInteger ids = new AtomicInteger();

        @Override public Response execute(Command command) throws IOException {
            sent.add(command.getName());
            IOException broken = failure;
            if (broken != null) { failure = null; throw broken; }
            Response response = new Response(new SessionId(SESSION_ID));
            response.setState("success");
            switch (command.getName()) {
                case "newSession" -> response.setValue(Map.of("browserName", "scripted"));
                case "getTitle" -> response.setValue("Title");
                case "getElementText", "getAlertText", "getElementAttribute" -> response.setValue("canary-read");
                case "isElementDisplayed", "isElementEnabled" -> response.setValue(true);
                case "executeScript" -> response.setValue(scriptResult);
                case "findElements" -> {
                    List<Object> elements = new ArrayList<>();
                    for (int i = 0; i < found; i++) {
                        elements.add(Map.of("element-6066-11e4-a52e-4f735466cecf", "id-" + ids.incrementAndGet()));
                    }
                    response.setValue(elements);
                }
                case "findElement", "findChildElement" -> {
                    if (missing > 0) {
                        missing--;
                        response.setState("no such element");
                        response.setValue(new NoSuchElementException("missing"));
                    } else {
                        response.setValue(Map.of("element-6066-11e4-a52e-4f735466cecf", "id-" + ids.incrementAndGet()));
                    }
                }
                default -> { }
            }
            return response;
        }
    }
}
