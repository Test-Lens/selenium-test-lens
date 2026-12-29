package io.github.testlens.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;

/** Local pages for the locator-observability and report-portability browser tests. */
final class ObservabilityFixture implements AutoCloseable {
    private final HttpServer server;

    private ObservabilityFixture(HttpServer server) {
        this.server = server;
    }

    static ObservabilityFixture start() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", ObservabilityFixture::serve);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
        server.start();
        return new ObservabilityFixture(server);
    }

    String url(String path) {
        return "http://127.0.0.1:" + server.getAddress().getPort() + path;
    }

    @Override
    public void close() {
        server.stop(0);
    }

    private static void serve(HttpExchange exchange) throws IOException {
        switch (exchange.getRequestURI().getPath()) {
            case "/form" -> send(exchange, """
                    <!doctype html><html lang="en"><head><meta charset="utf-8"><title>Sign in</title>
                    <link rel="stylesheet" href="/css">
                    <style>body{font:16px system-ui;margin:40px}button{font:inherit;padding:8px 14px}</style></head><body>
                    <h1>Sign in</h1>
                    <label>Email <input type="email" id="email" style="display:none"></label>
                    <label>Name <input type="text" id="name"></label>
                    <button id="submit" type="button" disabled>Sign in</button>
                    <ul id="rows"><li class="row">First</li><li class="row">Second</li></ul>
                    <div id="slot"></div>
                    <script>
                      // An element that appears hidden, is removed and appears hidden again.
                      window.startFlicker = () => {
                        const slot = document.getElementById('slot');
                        const add = () => {
                          const node = document.createElement('p');
                          node.id = 'flicker';
                          node.style.display = 'none';
                          node.textContent = 'flicker';
                          slot.append(node);
                        };
                        setTimeout(add, 350);
                        setTimeout(() => slot.replaceChildren(), 800);
                        setTimeout(add, 1250);
                      };
                      window.showLater = (id, delay) => setTimeout(() => {
                        const node = document.createElement('p');
                        node.id = id;
                        node.textContent = 'Ready';
                        document.body.append(node);
                      }, delay);
                    </script></body></html>""");
            case "/css" -> {
                // The stylesheet request fails: the connection is closed without a response.
                exchange.getRequestBody().readAllBytes();
                exchange.close();
            }
            default -> {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
            }
        }
    }

    private static void send(HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
