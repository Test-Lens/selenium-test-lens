package io.github.testlens;

import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchElementException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/** Deterministic WebDriver double for page health tests: one page state, an element switch and command counters. */
final class PageHealthFakeBrowser {
    static final String PROBE_MARKER = "var sigs = arguments[0]";

    final Map<String, AtomicInteger> commands = new ConcurrentHashMap<>();
    final AtomicInteger probes = new AtomicInteger();
    volatile Map<String, Object> page = healthyPage();
    volatile boolean elementPresent;
    volatile int elementAfterLookups = -1;
    volatile String currentUrl = "https://shop.example/checkout";
    volatile RuntimeException lookupFailure;
    volatile RuntimeException probeFailure;
    volatile Supplier<Map<String, Object>> pageSupplier;
    private final AtomicInteger lookups = new AtomicInteger();
    final WebDriver driver;

    PageHealthFakeBrowser() {
        this.driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    switch (name) {
                        case "toString": return "page-health-fake";
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: break;
                    }
                    commands.computeIfAbsent(name, ignored -> new AtomicInteger()).incrementAndGet();
                    switch (name) {
                        case "findElement": return find();
                        case "findElements": return present() ? List.of(element()) : List.of();
                        case "getCurrentUrl": return currentUrl;
                        case "getTitle": return String.valueOf(page.getOrDefault("title", ""));
                        case "executeScript": return script(args);
                        default: break;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    if (type == long.class || type == int.class) return 0;
                    return null;
                });
    }

    int count(String command) {
        AtomicInteger value = commands.get(command);
        return value == null ? 0 : value.get();
    }

    int totalCommands() {
        return commands.values().stream().mapToInt(AtomicInteger::get).sum();
    }

    private Object find() {
        if (lookupFailure != null) throw lookupFailure;
        if (present()) return element();
        throw new NoSuchElementException("no such element: #submit");
    }

    private boolean present() {
        int lookup = lookups.incrementAndGet();
        return elementPresent || (elementAfterLookups >= 0 && lookup > elementAfterLookups);
    }

    private Object script(Object[] args) {
        String script = args == null || args.length == 0 ? "" : String.valueOf(args[0]);
        if (!script.contains(PROBE_MARKER)) return null;
        probes.incrementAndGet();
        if (probeFailure != null) throw probeFailure;
        return pageSupplier != null ? pageSupplier.get() : page;
    }

    private WebElement element() {
        return (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {WebElement.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "isDisplayed":
                        case "isEnabled":
                            return true;
                        case "getText":
                            return "Submit";
                        case "toString":
                            return "fake-element";
                        case "hashCode":
                            return System.identityHashCode(proxy);
                        case "equals":
                            return proxy == args[0];
                        case "findElements":
                            return List.of();
                        default:
                            break;
                    }
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    return null;
                });
    }

    static Map<String, Object> healthyPage() {
        return page("https://shop.example/checkout", "Checkout", 200, "Checkout", false, "", "t1");
    }

    static Map<String, Object> chromeError(String code) {
        return page("chrome-error://chromewebdata/", "shop.example", -1, "This site can't be reached", true, code, "t2");
    }

    static Map<String, Object> status(int status, String title) {
        return page("https://shop.example/checkout", title, status, title, false, "", "t3-" + status);
    }

    static Map<String, Object> page(String href, String title, int status, String text, boolean internal, String code,
                                    String timeOrigin) {
        Map<String, Object> page = new LinkedHashMap<>();
        page.put("href", href);
        page.put("uri", href);
        page.put("title", title);
        page.put("readyState", "complete");
        page.put("frame", false);
        page.put("timeOrigin", timeOrigin);
        page.put("status", status);
        page.put("text", text);
        page.put("internal", internal);
        page.put("code", code);
        page.put("matched", List.of());
        return page;
    }

    static By submit() {
        return By.cssSelector("#submit");
    }
}
