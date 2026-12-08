package io.github.testlens.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Local HTTP and HTTPS fixture for page health browser tests; no public internet is used. */
final class PageHealthFixtureServer implements AutoCloseable {
    private static final String OK_BODY = "<button id='submit' onclick=\"this.textContent='Done'\">Submit</button>";

    private final HttpServer http;
    private final HttpsServer https;
    private final Map<String, AtomicInteger> requests = new ConcurrentHashMap<>();
    private final AtomicInteger swap = new AtomicInteger();
    private final ServerSocket plainTextTls;
    private final ServerSocket silent;
    private final java.util.List<java.net.Socket> held = new java.util.concurrent.CopyOnWriteArrayList<>();

    PageHealthFixtureServer() throws IOException {
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/", this::handle);
        http.setExecutor(Executors.newCachedThreadPool());
        http.start();
        https = startSelfSignedHttps();
        plainTextTls = rawServer(socket -> {
            try (socket) {
                socket.getOutputStream().write("HTTP/1.1 400 Bad Request\r\nContent-Length: 0\r\n\r\n"
                        .getBytes(StandardCharsets.US_ASCII));
                socket.getOutputStream().flush();
                Thread.sleep(200);
            }
        });
        silent = rawServer(held::add);
    }

    String url(String path) {
        return "http://127.0.0.1:" + http.getAddress().getPort() + path;
    }

    /** HTTPS with a certificate no browser trusts. Returns {@code null} when keytool is unavailable. */
    String untrustedHttpsUrl(String path) {
        return https == null ? null : "https://127.0.0.1:" + https.getAddress().getPort() + path;
    }

    /** An HTTPS URL whose server answers the TLS handshake with plain HTTP text, so TLS negotiation fails. */
    String tlsProtocolErrorUrl(String path) {
        return "https://127.0.0.1:" + plainTextTls.getLocalPort() + path;
    }

    /** An HTTPS URL whose server accepts the connection but never answers the handshake. */
    String silentTlsUrl(String path) {
        return "https://127.0.0.1:" + silent.getLocalPort() + path;
    }

    static String refusedUrl() throws IOException {
        try (ServerSocket socket = new ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))) {
            return "http://127.0.0.1:" + socket.getLocalPort() + "/checkout";
        }
    }

    int requests(String path) {
        AtomicInteger count = requests.get(path);
        return count == null ? 0 : count.get();
    }

    private void handle(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        int request = requests.computeIfAbsent(path, ignored -> new AtomicInteger()).incrementAndGet();
        try (exchange) {
            if (path.equals("/ok")) {
                send(exchange, 200, page("Checkout", OK_BODY));
            } else if (path.startsWith("/status/")) {
                int status = Integer.parseInt(path.substring("/status/".length()));
                String reason = reason(status);
                boolean empty = "empty".equals(exchange.getRequestURI().getQuery());
                send(exchange, status, empty ? "" : "<html><head><title>" + status + " " + reason + "</title></head>"
                        + "<body><center><h1>" + status + " " + reason + "</h1></center><hr><center>nginx</center></body></html>");
            } else if (path.equals("/drop")) {
                exchange.getHttpContext().getServer();
                // Closing without a response produces an empty response in the browser.
                exchange.getResponseBody().close();
            } else if (path.equals("/redirect-ok")) {
                redirect(exchange, "/ok");
            } else if (path.equals("/redirect-503")) {
                redirect(exchange, "/status/503");
            } else if (path.equals("/flaky")) {
                send(exchange, request == 1 ? 503 : 200, request == 1 ? page("503 Service Unavailable", "<h1>503</h1>")
                        : page("Checkout", OK_BODY));
            } else if (path.equals("/swap")) {
                int version = swap.incrementAndGet();
                send(exchange, version == 1 ? 200 : 503, version == 1 ? page("Checkout", OK_BODY)
                        : page("503 Service Unavailable", "<h1>503 Service Unavailable</h1>"));
            } else if (path.equals("/docs")) {
                send(exchange, 200, page("HTTP and network error reference",
                        "<h1>Troubleshooting</h1><p>If Chrome shows <q>This site can't be reached</q> with "
                                + "<code>ERR_CONNECTION_REFUSED</code>, check the server.</p><p>Your connection is not private: "
                                + "NET::ERR_CERT_AUTHORITY_INVALID.</p><h2>500 Internal Server Error</h2><h2>502 Bad Gateway</h2>"
                                + "<h2>503 Service Unavailable</h2><pre>upstream connect error or disconnect/reset before headers</pre>"
                                + "<p>Something went wrong? Read on. </p>" + "<p>More text.</p>".repeat(20)));
            } else if (path.equals("/error-sample")) {
                send(exchange, 200, page("Error page gallery", "<div class='neterror' id='main-frame-error'>"
                        + "<h1>This site can’t be reached</h1><div class='error-code'>ERR_CONNECTION_REFUSED</div></div>"
                        + "<p>The sample above is part of our design system.</p>"));
            } else if (path.equals("/hidden-error")) {
                send(exchange, 200, page("Register", "<div style='display:none'>This site can't be reached "
                        + "ERR_CONNECTION_REFUSED 503 Service Unavailable</div><form><input id='zip'>"
                        + "<p class='validation'>Unexpected error in field 'zip': use five digits.</p></form>"));
            } else if (path.equals("/broken-resources")) {
                send(exchange, 200, page("Dashboard", "<h1>Dashboard</h1><img src='/missing.png'>"
                        + "<script>fetch('/status/500').catch(function(){});</script><div id='widget-error'>Widget failed</div>"));
            } else if (path.equals("/iframe-404")) {
                send(exchange, 200, page("Portal", "<h1>Portal</h1><iframe src='/status/404'></iframe>"));
            } else if (path.equals("/app-error")) {
                send(exchange, 200, page("Error", "<h1>Whitelabel Error Page</h1>"
                        + "<p>This application has no explicit mapping for /error.</p>"));
            } else if (path.equals("/maintenance")) {
                send(exchange, 200, page("Planned maintenance",
                        "<div id='maintenance-banner'>We are upgrading the shop.</div>"));
            } else if (path.equals("/spa-error")) {
                send(exchange, 200, page("Shop", "<div id='app'>Loading</div><script>setTimeout(function(){"
                        + "document.getElementById('app').innerHTML = \"<div id='fatal-error'>Application crashed</div>\";"
                        + "}, 300);</script>"));
            } else if (path.equals("/delayed")) {
                send(exchange, 200, page("Checkout", "<script>setTimeout(function(){document.body.insertAdjacentHTML("
                        + "'beforeend', \"" + OK_BODY.replace("\"", "\\\"") + "\");}, 700);</script>"));
            } else {
                send(exchange, 404, "");
            }
        }
    }

    private static String page(String title, String body) {
        return "<!doctype html><html><head><meta charset='utf-8'><title>" + title + "</title></head><body>"
                + body + "</body></html>";
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
    }

    private static void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        exchange.sendResponseHeaders(302, -1);
    }

    private static String reason(int status) {
        return switch (status) {
            case 403 -> "Forbidden";
            case 404 -> "Not Found";
            case 408 -> "Request Timeout";
            case 429 -> "Too Many Requests";
            case 500 -> "Internal Server Error";
            case 501 -> "Not Implemented";
            case 502 -> "Bad Gateway";
            case 503 -> "Service Unavailable";
            case 504 -> "Gateway Timeout";
            default -> "Error";
        };
    }

    private static HttpsServer startSelfSignedHttps() {
        try {
            Path directory = Files.createTempDirectory("page-health-tls");
            Path keystore = directory.resolve("fixture.p12");
            String password = "fixture-" + Long.toHexString(System.nanoTime());
            String keytool = Path.of(System.getProperty("java.home"), "bin",
                    System.getProperty("os.name").toLowerCase().contains("win") ? "keytool.exe" : "keytool").toString();
            Process process = new ProcessBuilder(keytool, "-genkeypair", "-alias", "fixture", "-keyalg", "RSA",
                    "-keysize", "2048", "-validity", "2", "-dname", "CN=page-health.fixture", "-storetype", "PKCS12",
                    "-keystore", keystore.toString(), "-storepass", password, "-keypass", password)
                    .redirectErrorStream(true).start();
            process.getInputStream().readAllBytes();
            if (process.waitFor() != 0) return null;
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(keystore)) {
                store.load(in, password.toCharArray());
            }
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(store, password.toCharArray());
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(), null, null);
            HttpsServer server = HttpsServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.setHttpsConfigurator(new HttpsConfigurator(context));
            server.createContext("/", exchange -> {
                try (exchange) {
                    send(exchange, 200, page("Secure checkout", OK_BODY));
                }
            });
            server.start();
            return server;
        } catch (Exception unavailable) {
            return null;
        }
    }

    private interface SocketHandler {
        void handle(java.net.Socket socket) throws Exception;
    }

    private static ServerSocket rawServer(SocketHandler handler) throws IOException {
        ServerSocket socket = new ServerSocket(0, 50, java.net.InetAddress.getByName("127.0.0.1"));
        Thread acceptor = new Thread(() -> {
            while (!socket.isClosed()) {
                try {
                    java.net.Socket client = socket.accept();
                    Thread worker = new Thread(() -> {
                        try {
                            handler.handle(client);
                        } catch (Exception ignored) {
                            // Fixture connections end abruptly by design.
                        }
                    });
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException closed) {
                    return;
                }
            }
        }, "page-health-raw-fixture");
        acceptor.setDaemon(true);
        acceptor.start();
        return socket;
    }

    @Override
    public void close() {
        http.stop(0);
        if (https != null) https.stop(0);
        try {
            plainTextTls.close();
            silent.close();
            for (java.net.Socket socket : held) socket.close();
        } catch (IOException ignored) {
            // Fixture shutdown is best effort.
        }
    }
}
