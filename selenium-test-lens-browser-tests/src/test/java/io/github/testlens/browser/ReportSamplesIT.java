package io.github.testlens.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.RetryOutcomePolicy;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.HtmlReportTheme;
import io.github.testlens.core.trace.export.TraceHtmlExportOptions;
import io.github.testlens.core.trace.export.TraceHtmlExporter;
import io.github.testlens.selenium.assertions.UiAssertionOptions;
import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.health.PageHealthOptions;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import io.github.testlens.selenium.network.NetworkCaptureMode;
import io.github.testlens.selenium.network.NetworkDiagnosticsOptions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Generates real HTML reports from real Chrome runs against a local fixture shop. The reports are written to
 * {@code target/report-samples} and are the source of the documentation screenshots and the visual review of the
 * 0.7.0 report layout. Every scenario uses the public Test Lens facade; nothing in the reports is synthetic.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ReportSamplesIT {
    static final Path ROOT = Path.of("target", "report-samples").toAbsolutePath().normalize();
    private static final List<UiTestLensSession> SUITE = new ArrayList<>();
    private static final Map<String, Path> REPORTS = new java.util.LinkedHashMap<>();
    private static HttpServer server;
    private static String baseUrl;

    @BeforeAll
    static void startShop() throws IOException {
        // Screenshots, script-free rendering and the BiDi retry fixture rely on Chrome DevTools and Chrome BiDi.
        org.junit.jupiter.api.Assumptions.assumeTrue(BrowserTestHarness.browserName().equals("chrome"),
                "report samples are generated with Chrome");
        Files.createDirectories(ROOT);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ReportSamplesIT::serve);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopShop() {
        if (server != null) server.stop(0);
    }

    @Test
    @Order(7)
    void failedSensorWithConfirmedAssertionAndStepPath() {
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(driver, "sensor", true);
            UiTestLensSession session = lens.startSession("CheckoutSensor.confirmsOrder");
            session.markSensor(io.github.testlens.core.trace.SensorMetadata.builder("checkout-confirmation", "Checkout confirmation sensor").build());
            Throwable failure = null;
            try {
                lens.step("Checkout", () -> {
                    driver.get(baseUrl + "/checkout");
                    lens.step("Confirm order", () -> {
                        lens.locator(By.id("place-order"), "Place order").click();
                        lens.locator(By.id("order-confirmation"), "Order confirmation")
                                .expect(UiAssertionOptions.builder().timeout(Duration.ofSeconds(3)).build()).toBeVisible();
                    });
                });
            } catch (Throwable expected) {
                failure = expected;
            }
            assertNotNull(failure, "the sensor scenario must fail on the missing confirmation");
            lens.finishFailed(failure);
            var sensorFailure = session.sensorFailure().orElseThrow();
            org.junit.jupiter.api.Assertions.assertEquals(io.github.testlens.core.trace.SensorFailure.Correlation.CONFIRMED,
                    sensorFailure.correlation());
            org.junit.jupiter.api.Assertions.assertEquals(List.of("Checkout", "Confirm order"),
                    sensorFailure.stepPath().stream().map(io.github.testlens.core.trace.SensorFailure.StepExecution::name).toList());
            org.junit.jupiter.api.Assertions.assertEquals(Duration.ofSeconds(3), sensorFailure.configuredTimeout().orElseThrow());
            String html = session.exportHtml();
            String why = html.substring(html.indexOf("class=\"tl-panel tl-why\""), html.indexOf("</section>", html.indexOf("class=\"tl-panel tl-why\"")));
            assertTrue(why.contains("Checkout › Confirm order"), "the Why panel shows the confirmed step path");
            assertTrue(why.contains("Confirmed: the thrown failure matches this assertion"), "the Why panel shows the correlation");
            assertTrue(why.contains("timeout 3.0 s"), "the Why panel shows the configured timeout");
            assertTrue(html.contains("id=\"sensor-final-failure\""), "Technical details keep the full sensor section");
            keep(session, "sensor");
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(8)
    void suiteReportAndScreenshots() throws IOException {
        TraceHtmlExporter exporter = new TraceHtmlExporter();
        for (HtmlReportTheme theme : HtmlReportTheme.values()) {
            Path suite = exporter.exportSuiteTo(SUITE, ROOT.resolve("suite").resolve("report-" + theme.name().toLowerCase(java.util.Locale.ROOT) + ".html"),
                    TraceHtmlExportOptions.builder().title("checkout-tests").theme(theme).build());
            REPORTS.put("suite-" + theme.name().toLowerCase(java.util.Locale.ROOT), suite);
        }
        Path screens = ROOT.resolve("screens");
        Files.createDirectories(screens);
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            for (Map.Entry<String, Path> report : REPORTS.entrySet()) {
                String name = report.getKey();
                boolean auto = name.endsWith("-auto");
                for (int width : new int[] {1440, 375}) {
                    if (auto) {
                        ReportScreenshots.capture(driver, report.getValue(), screens.resolve(name + "-light-" + width + ".png"), width, "light");
                        ReportScreenshots.capture(driver, report.getValue(), screens.resolve(name + "-dark-" + width + ".png"), width, "dark");
                    } else {
                        ReportScreenshots.capture(driver, report.getValue(), screens.resolve(name + "-" + width + ".png"), width, "light");
                    }
                }
            }
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(1)
    void failedCheckoutWithRetryServerErrorAndTimedOutAssertion() {
        WebDriver driver = BrowserTestHarness.createBiDiDriver();
        try {
            TestLens lens = lens(driver, "failed", true);
            UiTestLensSession session = lens.startSession("CheckoutTest.placesOrder");
            lens.network().start(NetworkDiagnosticsOptions.builder().captureMode(NetworkCaptureMode.BIDI).build());
            Throwable failure = null;
            try {
                lens.step("Open shop", () -> {
                    driver.get(baseUrl + "/shop");
                    lens.expect(By.id("products"), "Product list").toBeVisible();
                });
                lens.step("Add to cart", () -> {
                    lens.locator(By.cssSelector(".product-card button"), "Buy").click();
                    lens.expect(By.id("cart-badge"), "Cart badge").toHaveText("1");
                });
                lens.step("Checkout", () -> {
                    driver.get(baseUrl + "/checkout");
                    lens.locator(By.id("email"), "Email").fill("buyer@example.com");
                    lens.locator(By.id("place-order"), "Place order").click();
                    lens.locator(By.id("order-confirmation"), "Order confirmation")
                            .expect(UiAssertionOptions.builder().timeout(Duration.ofSeconds(5)).build()).toBeVisible();
                });
            } catch (Throwable expected) {
                failure = expected;
            }
            assertNotNull(failure, "the checkout scenario must fail on the missing confirmation");
            lens.finishFailed(failure);
            keep(session, "failed");
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(2)
    void passedBrowseWithScreenshots() {
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(driver, "passed-screenshots", false);
            UiTestLensSession session = lens.startSession("CatalogTest.browsesProducts");
            lens.step("Open shop", () -> {
                driver.get(baseUrl + "/shop?promo=off");
                lens.expect(By.id("products"), "Product list").toBeVisible();
                lens.captureScreenshot("product-list");
            });
            lens.step("Add to cart", () -> {
                lens.locator(By.cssSelector(".product-card button"), "Buy").click();
                lens.expect(By.id("cart-badge"), "Cart badge").toHaveText("1");
                lens.captureScreenshot("cart-updated");
            });
            lens.finishPassed();
            keep(session, "passed-screenshots");
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(3)
    void passedFlakyBrowseWithoutScreenshots() {
        WebDriver driver = BrowserTestHarness.createBiDiDriver();
        try {
            TestLens lens = lens(driver, "passed-plain", false);
            UiTestLensSession session = lens.startSession("CheckoutTest.fillsContactDetails");
            lens.step("Open checkout", () -> {
                driver.get(baseUrl + "/checkout");
                lens.expect(By.id("place-order"), "Place order").toBeVisible();
            });
            lens.step("Fill contact details", () -> {
                lens.locator(By.id("email"), "Email").fill("buyer@example.com");
                lens.expect(By.id("email"), "Email").toHaveValue("buyer@example.com");
            });
            lens.finishPassed();
            assertTrue(session.retrySummary().totalRetries() >= 1, "the flaky sample needs a real recovery retry");
            keep(session, "passed-plain");
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(4)
    void skippedTest() {
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(driver, "skipped", false);
            UiTestLensSession session = lens.startSession("PaymentTest.paysWithVoucher");
            lens.step("Open shop", () -> {
                driver.get(baseUrl + "/shop?promo=off");
                lens.expect(By.id("products"), "Product list").toBeVisible();
            });
            lens.finishSkipped("Voucher service is disabled in this environment");
            keep(session, "skipped");
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(5)
    void failedOnUnhealthyPage() {
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(driver, "page-health", true);
            UiTestLensSession session = lens.startSession("CheckoutTest.opensCheckoutDuringOutage");
            Throwable failure = assertThrows(RuntimeException.class, () -> lens.step("Open checkout", () -> {
                driver.get(baseUrl + "/down");
                lens.locator(By.id("place-order"), "Place order").click();
            }));
            lens.finishFailed(failure);
            keep(session, "page-health");
        } finally {
            driver.quit();
        }
    }

    @Test
    @Order(6)
    void failedOnWaitTimeout() {
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            TestLens lens = lens(driver, "wait", true);
            UiTestLensSession session = lens.startSession("DashboardTest.waitsForQuietNetwork");
            Throwable failure = assertThrows(RuntimeException.class, () -> lens.step("Open live dashboard", () -> {
                driver.get(baseUrl + "/busy");
                lens.waitForNetworkIdle(Duration.ofMillis(600), Duration.ofSeconds(3));
            }));
            lens.finishFailed(failure);
            keep(session, "wait");
        } finally {
            driver.quit();
        }
    }

    private static TestLens lens(WebDriver driver, String scenario, boolean bundle) {
        return TestLens.attach(driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(true).build())
                .outputRoot(ROOT.resolve(scenario))
                .screenshotOnFailure(true)
                .retryOutcomePolicy(RetryOutcomePolicy.WARN)
                .failureBundleOptions(bundle ? FailureBundleOptions.defaults() : FailureBundleOptions.builder().enabled(false).build())
                .locatorOptions(UiLocatorOptions.builder().timeout(Duration.ofSeconds(4))
                        .pollInterval(Duration.ofMillis(100)).build())
                .pageHealth(PageHealthOptions.defaults())
                .build());
    }

    @Test
    @Order(9)
    void reportInteractionsWorkInChrome() {
        WebDriver driver = BrowserTestHarness.createDriver();
        try {
            ReportInteractions.failedReport(driver, REPORTS.get("failed-light"));
            ReportInteractions.readableWithoutScript(driver, REPORTS.get("failed-dark"));
            ReportInteractions.suiteReport(driver, REPORTS.get("suite-light"));
        } finally {
            driver.quit();
        }
    }

    /** Exports the three themes next to the session's own report so relative evidence links resolve. */
    private static void keep(UiTestLensSession session, String scenario) {
        SUITE.add(session);
        TraceHtmlExporter exporter = new TraceHtmlExporter();
        Path directory;
        try (java.util.stream.Stream<Path> paths = Files.walk(ROOT.resolve(scenario))) {
            directory = paths.filter(path -> path.getFileName().toString().equals(session.id())).findFirst()
                    .orElse(ROOT.resolve(scenario).resolve(session.id()));
            for (HtmlReportTheme theme : HtmlReportTheme.values()) {
                String key = theme.name().toLowerCase(java.util.Locale.ROOT);
                Path report = exporter.exportTo(session, directory.resolve("report-" + key + ".html"),
                        TraceHtmlExportOptions.builder().title("checkout-tests").theme(theme).build());
                REPORTS.put(scenario + "-" + key, report);
            }
            Files.writeString(directory.resolve("trace-sample.json"), session.exportJson(), StandardCharsets.UTF_8);
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
        assertTrue(Files.exists(directory.resolve("report-light.html")));
    }

    private static void serve(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String query = exchange.getRequestURI().getQuery();
        switch (path) {
            case "/shop" -> send(exchange, 200, page("Shop", shop(query != null && query.contains("promo=off"))));
            case "/checkout" -> send(exchange, 200, page("Checkout", """
                    <h1>Checkout</h1>
                    <label>Email <input id="email" type="email"></label>
                    <button id="place-order" type="button">Place order</button>
                    <p id="status" aria-live="polite"></p>
                    <script>
                      // The form re-renders the e-mail field once when it is first focused, like a framework hydrating it.
                      const email = document.getElementById('email');
                      email.addEventListener('focus', () => email.replaceWith(email.cloneNode(true)), {once: true});
                      document.getElementById('place-order').addEventListener('click', async () => {
                        document.getElementById('status').textContent = 'Placing order...';
                        const response = await fetch('/api/orders', {method: 'POST', body: '{"items":1}'});
                        if (response.ok) {
                          const done = document.createElement('div');
                          done.id = 'order-confirmation';
                          done.textContent = 'Order confirmed';
                          document.body.append(done);
                        }
                      });
                    </script>"""));
            case "/api/orders" -> {
                exchange.getRequestBody().readAllBytes();
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                byte[] body = "{\"error\":\"order service unavailable\"}".getBytes(StandardCharsets.UTF_8);
                try { Thread.sleep(300); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                exchange.sendResponseHeaders(500, body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            }
            case "/down" -> send(exchange, 503, page("503 Service Unavailable",
                    "<h1>503 Service Unavailable</h1><p>The checkout service is temporarily unavailable.</p>"));
            case "/busy" -> send(exchange, 200, page("Live dashboard", """
                    <h1>Live dashboard</h1><p id="ticks">0</p>
                    <script>
                      let ticks = 0;
                      setInterval(() => fetch('/api/ping?t=' + Date.now()).then(() => {
                        document.getElementById('ticks').textContent = String(++ticks);
                      }), 150);
                    </script>"""));
            case "/api/ping" -> {
                try { Thread.sleep(450); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                send(exchange, 200, "pong");
            }
            default -> send(exchange, 404, page("Not found", "<h1>Not found</h1>"));
        }
    }

    private static String shop(boolean promoOff) {
        String promo = promoOff ? "" : """
                <div id="promo" style="position:fixed;inset:0;background:rgba(24,32,46,.35);z-index:10"></div>
                <script>setTimeout(() => document.getElementById('promo').remove(), 700);</script>""";
        return """
                <h1>Shop</h1>
                <p>Cart <span id="cart-badge">0</span></p>
                <ul id="products">
                  <li class="product-card"><strong>Desk lamp</strong> <button type="button">Buy</button></li>
                  <li class="product-card"><strong>Notebook</strong> <button type="button">Buy</button></li>
                </ul>
                <script>
                  document.querySelectorAll('.product-card button').forEach(button => button.addEventListener('click', () => {
                    const badge = document.getElementById('cart-badge');
                    badge.textContent = String(Number(badge.textContent) + 1);
                  }));
                </script>""" + promo;
    }

    private static String page(String title, String body) {
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>" + title
                + "</title><style>body{font:16px system-ui;margin:40px}button{font:inherit;padding:8px 14px}</style></head><body>"
                + body + "</body></html>";
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", body.startsWith("<!doctype") ? "text/html; charset=utf-8" : "text/plain");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
