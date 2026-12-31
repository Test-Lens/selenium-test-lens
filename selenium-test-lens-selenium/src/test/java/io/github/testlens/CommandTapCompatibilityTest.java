package io.github.testlens;

import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.ImmutableCapabilities;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.remote.Command;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.CommandPayload;
import org.openqa.selenium.remote.HttpCommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.remote.http.ClientConfig;
import org.openqa.selenium.remote.http.Contents;
import org.openqa.selenium.remote.http.HttpClient;
import org.openqa.selenium.remote.http.HttpRequest;
import org.openqa.selenium.remote.http.HttpResponse;
import org.openqa.selenium.remote.http.WebSocket;

import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The life of the command observer next to other tools, with Selenium's own HTTP executor and codecs and a client that
 * answers from memory. {@link SdkDriver} and {@link SdkExecutor} act at the places where the agent of the BrowserStack
 * Java SDK 1.85.18 changes Selenium. This shows how the two mechanisms meet; it is no proof of a run on BrowserStack.
 */
class CommandTapCompatibilityTest {
    @TempDir Path output;

    @Test
    void anSdkAboveAndInsideTheExecutorSeesEveryCommandOnceAndUnchanged() throws Exception {
        Wire wire = new Wire();
        SdkExecutor executor = new SdkExecutor(wire);
        SdkDriver driver = new SdkDriver(executor);
        driver.reported.clear();
        wire.requests.clear();

        TestLens lens = lens(driver);
        lens.startSession("cloud");
        driver.get("https://example.com/");
        driver.findElement(By.id("save")).click();
        assertThrows(NoSuchElementException.class, () -> driver.findElement(By.id("missing")));
        String status = "browserstack_executor: {\"action\":\"setSessionStatus\",\"arguments\":{\"status\":\"passed\",\"reason\":\"canary-reason\"}}";
        driver.executeScript(status);
        CommandHistory history = lens.finishPassed().session().commandHistory();
        driver.quit();

        List<String> commands = List.of("get", "findElement", "clickElement", "findElement", "executeScript");
        assertEquals(commands, history.entries().stream().map(CommandEntry::name).toList());
        assertEquals(CommandCaptureMode.SESSION, history.coverage().effective());
        assertEquals(List.of("WebDriver.get", "WebDriver.findElement", "WebElement.click", "WebDriver.findElement",
                "WebDriver.executeScript"), history.entries().stream().map(CommandEntry::api).toList());
        assertTrue(history.entries().stream().allMatch(entry -> entry.caller().startsWith("CommandTapCompatibilityTest.")
                && !entry.caller().contains("execute")), history.toString());
        List<String> withQuit = new ArrayList<>(commands);
        withQuit.add("quit");
        assertEquals(withQuit, driver.reported, "what the SDK reports from the driver");
        assertEquals(withQuit, executor.passed.subList(1, executor.passed.size()), "what passes the patched executor");
        assertEquals(6, wire.requests.size(), "what reaches the network");
        assertEquals(1, wire.requests.stream().filter(request -> request.contains("setSessionStatus")).count());
        assertTrue(wire.requests.stream().anyMatch(request -> request.contains("canary-reason")), "sent as written");
        assertTrue(history.entries().get(4).detail().contains("browserstack_executor"), history.entries().get(4).detail());
        assertFalse(history.toString().contains("canary-reason"));
    }

    @Test
    void anSdkThatMovesTheConnectionToAnotherHubDuringTheSessionStaysInControl() throws Exception {
        Wire first = new Wire();
        Wire nearest = new Wire();
        SdkExecutor executor = new SdkExecutor(first);
        SdkDriver driver = new SdkDriver(executor);
        TestLens lens = lens(driver);
        lens.startSession("optimal hub");
        executor.moveTo = nearest;
        driver.getTitle();
        driver.getTitle();
        assertEquals(2, lens.finishPassed().session().commandHistory().entries().size());
        driver.getTitle();
        assertEquals(1, first.requests.size(), "only the new session");
        assertEquals(3, nearest.requests.size());
    }

    @Test
    void aDriverRedirectedToAnotherDriverIsNeverGivenItsExecutor() throws Exception {
        Wire ownWire = new Wire();
        Wire otherWire = new Wire();
        SdkDriver shared = new SdkDriver(new SdkExecutor(ownWire));
        SdkDriver ofThread = new SdkDriver(new SdkExecutor(otherWire));
        CommandExecutor own = shared.getCommandExecutor();
        shared.redirect = ofThread;

        TestLens lens = lens(shared);
        lens.startSession("static driver");
        shared.getTitle();
        var result = lens.finishPassed();
        CommandHistory history = result.session().commandHistory();
        assertEquals(CommandCaptureMode.FACADE, history.coverage().effective());
        assertTrue(history.coverage().reason().contains("redirects the calls"), history.coverage().reason());
        assertTrue(Files.readString(result.htmlReport()).contains("redirects the calls"), "the report states the limit");

        shared.redirect = null;
        assertSame(own, shared.getCommandExecutor());
        ownWire.requests.clear();
        otherWire.requests.clear();
        shared.getTitle();
        assertEquals(1, ownWire.requests.size());
        assertEquals(0, otherWire.requests.size());

        TestLens second = lens(ofThread);
        second.startSession("driver of the thread");
        ofThread.getTitle();
        assertTrue(second.finishPassed().session().commandHistory().coverage().complete());
    }

    @Test
    void aRedirectThatStartsDuringTheSessionDoesNotKeepTheObserverInstalled() throws Exception {
        SdkDriver driver = new SdkDriver(new SdkExecutor(new Wire()));
        CommandExecutor own = driver.getCommandExecutor();
        TestLens lens = lens(driver);
        lens.startSession("late redirect");
        driver.redirect = new SdkDriver(new SdkExecutor(new Wire()));
        lens.finishPassed();
        driver.redirect = null;
        assertSame(own, driver.getCommandExecutor());
    }

    @Test
    void theUsualCastsKeepWorkingDuringASession() throws Exception {
        SdkExecutor executor = new SdkExecutor(new Wire());
        SdkDriver driver = new SdkDriver(executor);
        TestLens lens = lens(driver);
        lens.startSession("casts");
        CommandExecutor observed = driver.getCommandExecutor();
        assertNotSame(executor, observed);
        HttpCommandExecutor http = assertInstanceOf(HttpCommandExecutor.class, observed);
        assertEquals(executor.getAddressOfRemoteServer(), http.getAddressOfRemoteServer());
        assertSame(executor.client, http.client);
        Response answer = http.execute(new Command(driver.getSessionId(), "getTitle"));
        assertEquals("Title", answer.getValue());
        assertEquals(1, lens.finishPassed().session().commandHistory().entries().size());
        assertSame(executor, driver.getCommandExecutor());
    }

    @Test
    void repeatedAttachAndRepeatedSessionsNeverStackObservers() throws Exception {
        Wire wire = new Wire();
        SdkExecutor executor = new SdkExecutor(wire);
        SdkDriver driver = new SdkDriver(executor);
        wire.requests.clear();
        for (int attempt = 1; attempt <= 25; attempt++) {
            TestLens lens = lens(driver);
            lens.startSession("attempt " + attempt);
            driver.getTitle();
            boolean passed = attempt % 2 == 0;
            CommandHistory history = (passed ? lens.finishPassed() : lens.finishFailed(new AssertionError("retry")))
                    .session().commandHistory();
            assertEquals(1, history.entries().stream().filter(entry -> entry.name().equals("getTitle")
                    && entry.origin() == io.github.testlens.core.trace.command.CommandOrigin.TEST).count(), "attempt " + attempt);
            assertSame(executor, driver.getCommandExecutor(), "attempt " + attempt);
        }
        TestLens lens = lens(driver);
        lens.startSession("first");
        lens.startSession("second without finishing the first");
        driver.getTitle();
        assertEquals(1, lens.finishPassed().session().commandHistory().entries().size());
        assertSame(executor, driver.getCommandExecutor());
    }

    @Test
    void commandsAfterTheSessionAreSentButNotRecorded() throws Exception {
        Wire wire = new Wire();
        SdkDriver driver = new SdkDriver(new SdkExecutor(wire));
        TestLens lens = lens(driver);
        lens.startSession("ended");
        CommandExecutor kept = driver.getCommandExecutor();
        driver.getTitle();
        var session = lens.finishPassed().session();
        CommandHistory history = session.commandHistory();
        wire.requests.clear();
        driver.getTitle();
        kept.execute(new Command(driver.getSessionId(), "getTitle"));
        assertEquals(2, wire.requests.size(), "a reference kept by the test still sends each command once");
        assertEquals(1, history.entries().size());
        assertEquals(1, session.commandHistory().entries().size());
    }

    @Test
    void parallelSessionsNeverShareAnObserver() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (int worker = 1; worker <= 32; worker++) {
                int titles = worker;
                results.add(pool.submit(() -> {
                    SdkExecutor executor = new SdkExecutor(new Wire());
                    SdkDriver driver = new SdkDriver(executor);
                    TestLens lens = lens(driver);
                    lens.startSession("worker " + titles);
                    for (int index = 0; index < titles; index++) driver.getTitle();
                    return lens.finishPassed().session().commandHistory().entries().size() == titles
                            && driver.getCommandExecutor() == executor;
                }));
            }
            for (Future<Boolean> result : results) assertTrue(result.get());
        } finally {
            pool.shutdownNow();
        }
    }

    private TestLens lens(RemoteWebDriver driver) {
        return TestLens.attach(driver, TestLensOptions.builder().outputRoot(output)
                .overlayConfig(OverlayConfig.builder().enabled(false).build()).build());
    }

    /** Reports commands from the driver and can redirect its public methods to the driver of the current thread. */
    private static final class SdkDriver extends RemoteWebDriver {
        private List<String> reported;
        private RemoteWebDriver redirect;

        private SdkDriver(CommandExecutor executor) { super(executor, new ImmutableCapabilities("browserName", "chrome")); }

        @Override protected Response execute(CommandPayload payload) {
            if (reported == null) reported = new CopyOnWriteArrayList<>();
            reported.add(payload.getName());
            return super.execute(payload);
        }

        @Override public CommandExecutor getCommandExecutor() {
            return redirect == null ? super.getCommandExecutor() : redirect.getCommandExecutor();
        }

        @Override public String getTitle() { return redirect == null ? super.getTitle() : redirect.getTitle(); }
    }

    /** Replaces the client of the executor before the first command after the new session. */
    private static final class SdkExecutor extends HttpCommandExecutor {
        private final List<String> passed = new CopyOnWriteArrayList<>();
        private volatile HttpClient moveTo;

        private SdkExecutor(Wire wire) throws Exception {
            super(Map.of(), ClientConfig.defaultConfig().baseUrl(url()), config -> wire);
        }

        private static URL url() throws Exception { return URI.create("http://hub.invalid/wd/hub").toURL(); }

        @Override public Response execute(Command command) throws IOException {
            passed.add(command.getName());
            if (moveTo != null) {
                try {
                    Field client = HttpCommandExecutor.class.getDeclaredField("client");
                    client.setAccessible(true);
                    client.set(this, moveTo);
                } catch (ReflectiveOperationException failure) {
                    throw new IOException(failure);
                }
                moveTo = null;
            }
            return super.execute(command);
        }
    }

    /** The remote end as HTTP answers. */
    private static final class Wire implements HttpClient {
        private final List<String> requests = new CopyOnWriteArrayList<>();

        @Override public HttpResponse execute(HttpRequest request) {
            String body = Contents.string(request);
            requests.add(request.getMethod() + " " + request.getUri() + " " + body);
            String uri = request.getUri();
            if (uri.endsWith("/session")) {
                return json(200, "{\"value\":{\"sessionId\":\"0123456789abcdef\",\"capabilities\":{\"browserName\":\"chrome\"}}}");
            }
            if (uri.endsWith("/title")) return json(200, "{\"value\":\"Title\"}");
            if (uri.endsWith("/element")) {
                return body.contains("missing")
                        ? json(404, "{\"value\":{\"error\":\"no such element\",\"message\":\"missing\",\"stacktrace\":\"\"}}")
                        : json(200, "{\"value\":{\"element-6066-11e4-a52e-4f735466cecf\":\"e1\"}}");
            }
            return json(200, "{\"value\":null}");
        }

        private static HttpResponse json(int status, String body) {
            return new HttpResponse().setStatus(status).setHeader("Content-Type", "application/json; charset=utf-8")
                    .setContent(Contents.utf8String(body));
        }

        @Override public <T> java.net.http.HttpResponse<T> sendNative(java.net.http.HttpRequest request,
                java.net.http.HttpResponse.BodyHandler<T> handler) {
            throw new UnsupportedOperationException();
        }

        @Override public <T> java.util.concurrent.CompletableFuture<java.net.http.HttpResponse<T>> sendAsyncNative(
                java.net.http.HttpRequest request, java.net.http.HttpResponse.BodyHandler<T> handler) {
            throw new UnsupportedOperationException();
        }

        @Override public WebSocket openSocket(HttpRequest request, WebSocket.Listener listener) {
            throw new UnsupportedOperationException();
        }
    }
}
