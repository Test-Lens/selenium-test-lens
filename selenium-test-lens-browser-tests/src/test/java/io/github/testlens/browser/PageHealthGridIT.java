package io.github.testlens.browser;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.selenium.health.PageHealthCategory;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.health.PageHealthScope;
import io.github.testlens.selenium.locator.UiLocatorException;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.openqa.selenium.By;
import org.openqa.selenium.Capabilities;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.TimeoutException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.chrome.ChromeOptions;
import org.openqa.selenium.devtools.HasDevTools;
import org.openqa.selenium.firefox.FirefoxOptions;
import org.openqa.selenium.remote.Augmenter;
import org.openqa.selenium.remote.Command;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.HttpCommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Page Health Guard against a real Selenium Grid through {@link RemoteWebDriver}. Runs only when
 * {@code -Dtest.grid.url} names a Grid whose browser can reach this machine's loopback fixture, for example a
 * standalone Grid started on {@code 127.0.0.1}. Scenario results are written to
 * {@code target/page-health-guard/grid-<browser>.tsv}.
 */
@EnabledIfSystemProperty(named = "test.grid.url", matches = ".+")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class PageHealthGridIT {
    private static final By SUBMIT = By.id("submit");
    private final List<String> results = new CopyOnWriteArrayList<>();
    private PageHealthFixtureServer fixture;

    @BeforeAll
    void start() throws IOException {
        fixture = new PageHealthFixtureServer();
    }

    @AfterAll
    void stop() throws IOException {
        fixture.close();
        Path out = Path.of("target", "page-health-guard", "grid-" + BrowserTestHarness.browserName() + ".tsv");
        Files.createDirectories(out.getParent());
        Files.write(out, results, StandardCharsets.UTF_8);
    }

    @Test
    void g01RemoteDriverWithoutBiDiOrCdpDetectsTheRealBrowserErrorPage() throws Exception {
        Remote remote = remote(false);
        try {
            assertFalse(remote.driver instanceof HasDevTools, "no CDP");
            assertFalse(remote.driver instanceof HasBiDi, "no BiDi");
            navigate(remote.driver, PageHealthFixtureServer.refusedUrl() + "?token=grid-secret-123");
            TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(15));
            UiTestLensSession session = lens.startSession("grid browser error page");

            long started = System.nanoTime();
            PageHealthException failure = assertThrows(PageHealthException.class,
                    () -> lens.locator(SUBMIT, "Submit button").click());
            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

            assertEquals(PageHealthCategory.CONNECTION_ERROR, failure.category());
            assertTrue(elapsedMs < 5_000, "detected after " + elapsedMs + " ms");
            String reports = session.exportJson() + session.exportHtml() + failure.getMessage();
            assertTrue(session.exportHtml().contains("PAGE HEALTH FAILURE"));
            assertTrue(session.exportJson().contains("PAGE HEALTH FAILURE"));
            assertFalse(reports.contains("grid-secret-123"), "query values must not leak into reports");
            record("g01", "remote no BiDi/CDP, browser error page", failure.category() + " "
                    + failure.diagnosis().confidence() + " " + failure.diagnosis().source(), elapsedMs);
        } finally {
            remote.driver.quit();
        }
    }

    @Test
    void g02RemoteDriverWithBiDiDetectsHttp503() throws Exception {
        Remote remote = remote(true);
        try {
            assertTrue(remote.driver instanceof HasBiDi, "BiDi session");
            navigate(remote.driver, fixture.url("/status/503"));
            TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(15));

            long started = System.nanoTime();
            PageHealthException failure = assertThrows(PageHealthException.class,
                    () -> lens.locator(SUBMIT, "Submit button").click());
            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

            assertEquals(503, failure.diagnosis().httpStatus().orElse(-1));
            assertTrue(elapsedMs < 5_000, "detected after " + elapsedMs + " ms");
            record("g02", "remote with BiDi, HTTP 503", failure.category() + " status=503 "
                    + failure.diagnosis().source(), elapsedMs);
        } finally {
            remote.driver.quit();
        }
    }

    @Test
    void g03HealthyPageIssuesTheSameWebDriverCommandsAsDisabled() {
        Remote remote = remote(false);
        try {
            navigate(remote.driver, fixture.url("/ok"));
            TestLens disabled = lens(remote.driver, PageHealthOptions.disabled(), Duration.ofSeconds(5));
            TestLens enabled = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(5));
            disabled.locator(SUBMIT).click();
            enabled.locator(SUBMIT).click();

            remote.executor.reset();
            for (int i = 0; i < 10; i++) disabled.locator(SUBMIT).click();
            Map<String, Integer> withoutGuard = remote.executor.snapshot();
            remote.executor.reset();
            for (int i = 0; i < 10; i++) enabled.locator(SUBMIT).click();
            Map<String, Integer> withGuard = remote.executor.snapshot();

            assertEquals(withoutGuard, withGuard, "the success path adds no WebDriver command");
            int total = withGuard.values().stream().mapToInt(Integer::intValue).sum();
            record("g03", "healthy page, 10 clicks, commands enabled vs disabled",
                    "equal: " + total + " commands " + withGuard, 0);
        } finally {
            remote.driver.quit();
        }
    }

    @Test
    void g04MissingElementOnAHealthyPageKeepsTheTimeout() {
        Remote remote = remote(false);
        try {
            navigate(remote.driver, fixture.url("/ok"));
            TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(3));
            UiTestLensSession session = lens.startSession("grid missing element");

            long started = System.nanoTime();
            UiLocatorException failure = assertThrows(UiLocatorException.class,
                    () -> lens.locator(By.id("missing")).click());
            long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

            assertNotNull(findCause(failure, TimeoutException.class), "the 0.5.2 timeout is kept");
            assertTrue(elapsedMs >= 2_900, "the full timeout is used on a healthy page: " + elapsedMs + " ms");
            assertEquals(0, pageHealthEvents(session));
            record("g04", "healthy page, missing element", "UiLocatorException(TimeoutException), 0 page health events",
                    elapsedMs);
        } finally {
            remote.driver.quit();
        }
    }

    @Test
    void g05ExpectedHttpErrorIsReportedNotFailed() {
        Remote remote = remote(false);
        try {
            navigate(remote.driver, fixture.url("/status/404"));
            TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(2));
            UiTestLensSession session = lens.startSession("grid expected 404");

            try (PageHealthScope ignored = lens.pageHealth().expectHttpStatus(404)) {
                lens.pageHealth().assertHttpStatus(404);
                UiLocatorException failure = assertThrows(UiLocatorException.class,
                        () -> lens.locator(SUBMIT).click());
                assertNotNull(findCause(failure, TimeoutException.class));
            }
            assertEquals(0, session.events().stream()
                    .filter(event -> "FAIL_FAST".equals(event.attributes().get("metadata.pageHealthDecision")))
                    .count());
            record("g05", "expected HTTP 404 scope", "assertHttpStatus(404) passed; timeout kept; no FAIL_FAST", 0);
        } finally {
            remote.driver.quit();
        }
    }

    @Test
    void g06ParallelRemoteSessionsAreIsolated() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<String> broken = pool.submit(() -> {
                Remote remote = remote(false);
                try {
                    navigate(remote.driver, PageHealthFixtureServer.refusedUrl());
                    TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(10));
                    lens.startSession("grid parallel broken");
                    PageHealthException failure = assertThrows(PageHealthException.class,
                            () -> lens.locator(SUBMIT).click());
                    return failure.category().name();
                } finally {
                    remote.driver.quit();
                }
            });
            Future<Long> healthy = pool.submit(() -> {
                Remote remote = remote(false);
                try {
                    navigate(remote.driver, fixture.url("/ok"));
                    TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(10));
                    UiTestLensSession session = lens.startSession("grid parallel healthy");
                    for (int i = 0; i < 5; i++) lens.locator(SUBMIT).click();
                    return pageHealthEvents(session);
                } finally {
                    remote.driver.quit();
                }
            });
            assertEquals(PageHealthCategory.CONNECTION_ERROR.name(), broken.get());
            assertEquals(0L, healthy.get(), "the healthy session records no page health event");
            record("g06", "two parallel Grid sessions", "broken=" + broken.get() + ", healthy events=" + healthy.get(), 0);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void g07SessionDeletedOnTheGridKeepsTheOriginalException() throws Exception {
        Remote remote = remote(false);
        navigate(remote.driver, fixture.url("/ok"));
        TestLens lens = lens(remote.driver, PageHealthOptions.defaults(), Duration.ofSeconds(5));
        UiTestLensSession session = lens.startSession("grid session lost");
        deleteSessionOnGrid(remote.driver.getSessionId().toString());

        long started = System.nanoTime();
        UiLocatorException failure = assertThrows(UiLocatorException.class, () -> lens.locator(SUBMIT).click());
        long elapsedMs = (System.nanoTime() - started) / 1_000_000L;

        NoSuchSessionException original = assertInstanceOf(NoSuchSessionException.class,
                findCause(failure, NoSuchSessionException.class));
        assertTrue(Arrays.stream(original.getSuppressed()).anyMatch(PageHealthException.class::isInstance),
                "the classification is attached to the original exception");
        assertTrue(session.exportJson().contains("\"metadata.pageHealthCategory\":\"SESSION_LOST\""));
        record("g07", "session deleted on the Grid", "NoSuchSessionException kept, SESSION_LOST attached", elapsedMs);
        try {
            remote.driver.quit();
        } catch (WebDriverException alreadyGone) {
            // The session no longer exists on the Grid.
        }
    }

    private void record(String id, String scenario, String outcome, long elapsedMs) {
        results.add(String.join("\t", id, BrowserTestHarness.browserName(), scenario, "PASS", outcome,
                elapsedMs + " ms"));
    }

    private static void navigate(WebDriver driver, String url) {
        try {
            driver.get(url);
        } catch (WebDriverException navigationError) {
            // Firefox reports some network errors from get(); the error page is still displayed.
        }
    }

    private static TestLens lens(WebDriver driver, PageHealthOptions pageHealth, Duration timeout) {
        return TestLens.attach(driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false)
                .locatorOptions(UiLocatorOptions.builder().timeout(timeout).pollInterval(Duration.ofMillis(100))
                        .maxRetries(2).build())
                .pageHealth(pageHealth)
                .build());
    }

    private static long pageHealthEvents(UiTestLensSession session) {
        return session.events().stream()
                .filter(event -> event.attributes().containsKey("metadata.pageHealthDecision"))
                .count();
    }

    private static Throwable findCause(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable current = failure; current != null; current = current.getCause()) {
            if (type.isInstance(current)) return current;
        }
        return null;
    }

    private static URI gridUri() {
        return URI.create(System.getProperty("test.grid.url").trim());
    }

    private static void deleteSessionOnGrid(String sessionId) throws IOException, InterruptedException {
        String base = gridUri().toString().replaceAll("/+$", "");
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create(base + "/session/" + sessionId)).DELETE()
                        .timeout(Duration.ofSeconds(30)).build(),
                HttpResponse.BodyHandlers.ofString());
        assertEquals(200, response.statusCode(), "Grid session deletion: " + response.body());
    }

    private static Remote remote(boolean bidi) {
        Capabilities options;
        if ("firefox".equals(BrowserTestHarness.browserName())) {
            FirefoxOptions firefox = new FirefoxOptions().addArguments("-headless");
            options = bidi ? firefox.enableBiDi() : firefox;
        } else {
            ChromeOptions chrome = new ChromeOptions().addArguments("--headless=new", "--window-size=1280,900");
            options = bidi ? chrome.enableBiDi() : chrome;
        }
        CountingExecutor executor;
        try {
            executor = new CountingExecutor(new HttpCommandExecutor(gridUri().toURL()));
        } catch (java.net.MalformedURLException invalid) {
            throw new IllegalArgumentException("Invalid test.grid.url", invalid);
        }
        RemoteWebDriver driver = new RemoteWebDriver(executor, options);
        if (!bidi) return new Remote(driver, executor);
        try {
            return new Remote((RemoteWebDriver) new Augmenter().augment(driver), executor);
        } catch (RuntimeException | Error failure) {
            driver.quit();
            throw failure;
        }
    }

    private record Remote(RemoteWebDriver driver, CountingExecutor executor) {}

    /** Counts every WebDriver command sent to the Grid, by command name. */
    private static final class CountingExecutor implements CommandExecutor {
        private final CommandExecutor delegate;
        private final Map<String, AtomicInteger> counts = new ConcurrentHashMap<>();

        CountingExecutor(CommandExecutor delegate) {
            this.delegate = delegate;
        }

        @Override
        public Response execute(Command command) throws IOException {
            counts.computeIfAbsent(command.getName(), ignored -> new AtomicInteger()).incrementAndGet();
            return delegate.execute(command);
        }

        void reset() {
            counts.clear();
        }

        Map<String, Integer> snapshot() {
            Map<String, Integer> copy = new java.util.TreeMap<>();
            counts.forEach((name, value) -> copy.put(name, value.get()));
            return copy;
        }
    }
}
