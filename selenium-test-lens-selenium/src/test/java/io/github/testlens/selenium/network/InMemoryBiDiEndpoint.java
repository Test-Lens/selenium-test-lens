package io.github.testlens.selenium.network;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.bidi.BiDi;
import org.openqa.selenium.bidi.Command;
import org.openqa.selenium.bidi.Connection;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.json.Json;
import org.openqa.selenium.remote.http.HttpClient;
import org.openqa.selenium.remote.http.WebSocket;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A WebDriver BiDi remote end that lives in memory. Selenium's own {@link BiDi} and {@link Connection} run unchanged
 * on top of it; only the WebSocket is replaced, through interfaces resolved at run time. Nothing of Selenium whose
 * signature differs between versions is overridden, so the fixture compiles and runs with every Selenium version of
 * the compatibility matrix.
 */
public final class InMemoryBiDiEndpoint {
    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\\d+)");
    private static final Pattern EVENT = Pattern.compile("\"events\"\\s*:\\s*\\[\\s*\"([^\"]+)\"");
    private static final Pattern COMMAND_METHOD = Pattern.compile("\"method\"\\s*:\\s*\"([^\"]+)\"");

    private final List<String> subscribed = new CopyOnWriteArrayList<>();
    private final List<String> commands = new CopyOnWriteArrayList<>();
    private final List<String> rejected = new CopyOnWriteArrayList<>();
    private final List<String> unanswered = new CopyOnWriteArrayList<>();
    private final List<String> unansweredOnce = new CopyOnWriteArrayList<>();
    private final AtomicInteger subscriptions = new AtomicInteger();
    private volatile boolean sessionGone;
    private volatile WebSocket.Listener listener;
    private final AtomicInteger socketCloses = new AtomicInteger();
    private final AtomicInteger clientCloses = new AtomicInteger();
    private final BiDi bidi;

    public InMemoryBiDiEndpoint() {
        WebSocket socket = (WebSocket) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebSocket.class}, (proxy, method, args) -> {
                    if (method.getName().equals("close")) {
                        socketCloses.incrementAndGet();
                    } else if (method.getName().equals("sendText")) {
                        answer(String.valueOf(args[0]));
                    } else if (method.getName().equals("send") && args != null && args.length == 1) {
                        String text = textOf(args[0]);
                        if (text != null) answer(text);
                    }
                    return method.getReturnType() == WebSocket.class ? proxy : null;
                });
        HttpClient client = (HttpClient) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpClient.class}, (proxy, method, args) -> {
                    if (method.getName().equals("openSocket")) {
                        listener = (WebSocket.Listener) args[1];
                        return socket;
                    }
                    if (method.getName().equals("close")) clientCloses.incrementAndGet();
                    return null;
                });
        bidi = newBiDi(new Connection(client, "ws://in-memory/session"));
    }

    /**
     * The subscription of this event fails with the exception Selenium raises from {@code Connection.sendAndWait}
     * when a command gets no answer. It is raised when the command is sent, so a test does not sit out Selenium's
     * fixed 30 second command timeout; the call stack is the real one of {@code BiDi.addListener}.
     */
    public InMemoryBiDiEndpoint unanswered(String event) {
        unanswered.add(event);
        return this;
    }

    /** As {@link #unanswered(String)}, for the first subscription only. */
    public InMemoryBiDiEndpoint unansweredOnce(String event) {
        unansweredOnce.add(event);
        return this;
    }

    /** The remote end answers the subscription of this event with a protocol error. */
    public InMemoryBiDiEndpoint rejected(String event) {
        rejected.add(event);
        return this;
    }

    /** From now on every command is answered with an error, as by a remote end whose session went away. */
    public void loseSession() {
        sessionGone = true;
    }

    /** Events the remote end accepted a subscription for, in order. */
    public List<String> subscribed() { return List.copyOf(subscribed); }

    /** Every command that reached the endpoint, in order: the method, and for a subscription its event. */
    public List<String> commands() { return List.copyOf(commands); }

    /** How often the driver's own connection was asked to close. */
    public int closes() { return Math.max(socketCloses.get(), clientCloses.get()); }

    public void deliver(String method, Map<String, Object> params) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", "event");
        message.put("method", method);
        message.put("params", params);
        listener.onText(new Json().toJson(message));
    }

    /**
     * Lets Selenium finish dispatching what was delivered. Selenium hands every message to a thread pool, so there
     * is no completion signal for an event that has no handler: a few command round trips and a short observation
     * window stand in for it. Use it before asserting that something did <em>not</em> arrive.
     */
    public void settle() {
        for (int round = 0; round < 3; round++) {
            try {
                bidi.send(new Command<>("session.status", Map.of()));
            } catch (RuntimeException ignored) {
                // Only the round trip matters here.
            }
        }
        try {
            Thread.sleep(150);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** A driver that only offers BiDi. */
    public WebDriver driver() {
        return driver(null);
    }

    /** {@code delegate} with this endpoint as its BiDi connection; the connection belongs to the driver. */
    public WebDriver driver(WebDriver delegate) {
        Set<Class<?>> interfaces = new LinkedHashSet<>();
        interfaces.add(WebDriver.class);
        interfaces.add(HasBiDi.class);
        if (delegate != null) interfaces.addAll(List.of(delegate.getClass().getInterfaces()));
        return (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(), interfaces.toArray(Class<?>[]::new),
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getBiDi": return bidi;
                        case "maybeGetBiDi": return Optional.of(bidi);
                        default:
                    }
                    if (delegate != null) {
                        try {
                            return method.invoke(delegate, args);
                        } catch (InvocationTargetException failure) {
                            throw failure.getCause();
                        }
                    }
                    return switch (method.getName()) {
                        case "toString" -> "in-memory-bidi-driver";
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == args[0];
                        default -> null;
                    };
                });
    }

    public static Map<String, Object> requestEvent(String id, String url) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("context", "ctx-1");
        map.put("isBlocked", false);
        map.put("navigation", "nav-1");
        map.put("redirectCount", 0L);
        Map<String, Object> request = new LinkedHashMap<>();
        request.put("request", id);
        request.put("url", url);
        request.put("method", "POST");
        request.put("headers", new ArrayList<>());
        request.put("cookies", new ArrayList<>());
        request.put("headersSize", 0L);
        request.put("bodySize", null);
        request.put("destination", "");
        request.put("initiatorType", "");
        Map<String, Object> timings = new LinkedHashMap<>();
        for (String name : List.of("timeOrigin", "requestTime", "redirectStart", "redirectEnd", "fetchStart", "dnsStart",
                "dnsEnd", "connectStart", "connectEnd", "tlsStart", "requestStart", "responseStart", "responseEnd")) {
            timings.put(name, 0.0);
        }
        request.put("timings", timings);
        map.put("request", request);
        map.put("timestamp", 1_700_000_000_000L);
        map.put("intercepts", List.of());
        map.put("initiator", Map.of("type", "script"));
        return map;
    }

    public static Map<String, Object> responseEvent(String id, String url, int status) {
        Map<String, Object> map = requestEvent(id, url);
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("url", url);
        response.put("protocol", "http/1.1");
        response.put("status", status);
        response.put("statusText", "Created");
        response.put("fromCache", false);
        response.put("headers", List.of());
        response.put("mimeType", "application/json");
        response.put("bytesReceived", 42L);
        response.put("headersSize", 12L);
        response.put("bodySize", 30L);
        response.put("content", Map.of("size", 30L));
        map.put("response", response);
        return map;
    }

    private void answer(String command) {
        Matcher id = ID.matcher(command);
        if (!id.find()) return;
        if (sessionGone) {
            error(id.group(1), "no such frame", "session is gone");
            return;
        }
        Matcher event = EVENT.matcher(command);
        String name = event.find() ? event.group(1) : "";
        Matcher method = COMMAND_METHOD.matcher(command);
        commands.add((method.find() ? method.group(1) : "unknown") + (name.isEmpty() ? "" : " " + name));
        String result = "{}";
        if (command.contains("\"session.subscribe\"")) {
            if (unanswered.contains(name) || unansweredOnce.remove(name)) {
                throw new org.openqa.selenium.TimeoutException(new java.util.concurrent.TimeoutException());
            }
            if (rejected.contains(name)) {
                error(id.group(1), "invalid argument", "unknown event");
                return;
            }
            subscribed.add(name);
            result = "{\"subscription\":\"subscription-" + subscriptions.incrementAndGet() + "\"}";
        } else if (command.contains("\"session.status\"")) {
            result = "{\"ready\":false,\"message\":\"in-memory session\"}";
        }
        listener.onText("{\"type\":\"success\",\"id\":" + id.group(1) + ",\"result\":" + result + "}");
    }

    private void error(String id, String code, String message) {
        listener.onText("{\"type\":\"error\",\"id\":" + id + ",\"error\":\"" + code + "\",\"message\":\"" + message + "\"}");
    }

    /** The text of a WebSocket text message, whatever the Selenium version calls its accessor. */
    private static String textOf(Object message) {
        if (message == null) return null;
        try {
            Object text = message.getClass().getMethod("text").invoke(message);
            return text == null ? null : String.valueOf(text);
        } catch (ReflectiveOperationException | RuntimeException notText) {
            return null;
        }
    }

    /**
     * Selenium's own BiDi over the in-memory connection. Its constructor differs between Selenium versions (4.40.0
     * takes a command timeout), so it is found at run time; a close is counted where it arrives, at the socket.
     */
    private static BiDi newBiDi(Connection connection) {
        try {
            for (java.lang.reflect.Constructor<?> constructor : BiDi.class.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                if (types.length == 1 && types[0] == Connection.class) return (BiDi) constructor.newInstance(connection);
            }
            for (java.lang.reflect.Constructor<?> constructor : BiDi.class.getConstructors()) {
                Class<?>[] types = constructor.getParameterTypes();
                if (types.length == 2 && types[0] == Connection.class && types[1] == java.time.Duration.class) {
                    return (BiDi) constructor.newInstance(connection, java.time.Duration.ofSeconds(30));
                }
            }
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot create Selenium BiDi for the in-memory endpoint", failure);
        }
        throw new IllegalStateException("No known BiDi constructor: " + List.of(BiDi.class.getConstructors()));
    }
}
