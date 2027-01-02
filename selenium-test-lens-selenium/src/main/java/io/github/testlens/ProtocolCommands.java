package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.command.CommandCategory;
import io.github.testlens.core.trace.command.CommandContext;
import io.github.testlens.core.trace.command.CommandDescription;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Describes protocol commands from an allow-list of parameters. A parameter that is not named here is never read into
 * a description: typed text, script sources, script arguments, cookies, credentials, file contents and values of
 * unknown vendor commands cannot reach the history. Neither can a locator while
 * {@link CommandContext#withheldLocators(String)} is open.
 *
 * <p>One instance belongs to one session. Element and window ids are replaced by short aliases of that session.
 */
final class ProtocolCommands {
    private static final String ELEMENT_KEY = "element-6066-11e4-a52e-4f735466cecf";
    private static final String SHADOW_KEY = "shadow-6066-11e4-a52e-4f735466cecf";
    private static final int MAX_ALIASES = 5_000;
    static final String WITHHELD_LOCATOR = "locator not recorded";
    private static final Map<String, CommandCategory> CATEGORIES = categories();

    private final RedactionPolicy redaction;
    private final Map<String, String> elements = bounded();
    private final Map<String, String> windows = bounded();
    private int elementCount;
    private int windowCount;

    ProtocolCommands(RedactionPolicy redaction) {
        this.redaction = redaction;
    }

    synchronized CommandDescription describe(String name, Map<String, ?> parameters) {
        Map<String, ?> values = parameters == null ? Map.of() : parameters;
        String target = "";
        String detail = "";
        switch (name) {
            case "get" -> detail = url(values.get("url"));
            case "findElement", "findElements" -> target = locator(values);
            case "findChildElement", "findChildElements", "findElementFromShadowRoot", "findElementsFromShadowRoot" -> {
                target = locator(values);
                Object parent = values.containsKey("shadowId") ? values.get("shadowId") : values.get("id");
                detail = "within " + element(parent);
            }
            case "getElementAttribute", "getElementDomAttribute", "getElementDomProperty" -> {
                target = element(values.get("id"));
                detail = scalar(values.get("name"));
            }
            case "getElementValueOfCssProperty" -> {
                target = element(values.get("id"));
                detail = scalar(values.get("propertyName"));
            }
            case "sendKeysToElement" -> {
                target = element(values.get("id"));
                detail = "text not recorded";
            }
            case "executeScript", "executeAsyncScript" -> detail = script(values);
            case "switchToFrame" -> target = frame(values.get("id"));
            case "switchToWindow" -> target = window(values.containsKey("handle") ? values.get("handle") : values.get("name"));
            case "newWindow" -> detail = scalar(values.get("type"));
            case "setTimeout" -> detail = timeouts(values);
            case "actions" -> detail = actions(values.get("actions"));
            case "setAlertValue" -> detail = "text not recorded";
            case "addCookie", "deleteCookie", "getCookie" -> detail = "cookie not recorded";
            case "uploadFile" -> detail = "file not recorded";
            case "getLog" -> detail = scalar(values.get("type"));
            case "executeCdpCommand" -> detail = scalar(values.get("cmd"));
            case "setCurrentWindowSize", "setWindowPosition" -> detail = geometry(values);
            default -> {
                if (name.contains("Element") && values.get("id") != null) target = element(values.get("id"));
            }
        }
        return new CommandDescription(name, category(name), target, detail);
    }

    /** Remembers what the elements and windows of an answer are, so later commands can name them. */
    synchronized void learn(String name, CommandDescription command, Object value) {
        switch (name) {
            case "findElement", "findChildElement", "findElementFromShadowRoot" -> name(value, command.target());
            case "findElements", "findChildElements", "findElementsFromShadowRoot" -> {
                if (!(value instanceof Collection<?> found)) return;
                int index = 0;
                for (Object item : found) {
                    name(item, command.target() + " [" + index++ + "]");
                    if (index >= 100) return;
                }
            }
            case "getActiveElement" -> name(value, "active element");
            case "getElementShadowRoot" -> name(value, "shadow root of " + command.target());
            default -> { }
        }
    }

    static CommandCategory category(String name) {
        CommandCategory known = CATEGORIES.get(name);
        if (known != null) return known;
        // Browser-specific and newer commands keep a useful category when their name follows the usual pattern.
        if (name.startsWith("findElement")) return CommandCategory.FIND;
        if (name.startsWith("getElement") || name.startsWith("isElement")) return CommandCategory.READ;
        return CommandCategory.OTHER;
    }

    /** The kind of a value, never the value. */
    static String resultType(Object value) {
        if (value == null) return "";
        if (value instanceof CharSequence) return "string";
        if (value instanceof Boolean) return "boolean";
        if (value instanceof Number) return "number";
        if (value instanceof Collection<?> values) return "list of " + values.size();
        if (id(value) != null) return "element";
        if (value instanceof Map<?, ?>) return "object";
        return value.getClass().getSimpleName().toLowerCase(Locale.ROOT);
    }

    private String url(Object value) {
        if (value == null) return "";
        String url = String.valueOf(value);
        String scheme = url.length() < 5 ? "" : url.substring(0, 5).toLowerCase(Locale.ROOT);
        // The body of a data: or blob: URL is a document, not an address.
        if (scheme.equals("data:") || scheme.equals("blob:")) return scheme + " content not recorded";
        return redaction.redactUrl(url);
    }

    private String locator(Map<String, ?> values) {
        String using = scalar(values.get("using"));
        // The locator of a visual mask can contain the value the mask hides. Its strategy says enough.
        if (CommandContext.locatorsWithheld()) return (using.isEmpty() ? "" : using + ": ") + WITHHELD_LOCATOR;
        Object value = values.get("value");
        String text = value instanceof CharSequence ? value.toString() : value == null ? "" : "complex locator";
        return redaction.redactSelector(using.isEmpty() ? text : using + ": " + text);
    }

    private String element(Object reference) {
        String id = id(reference);
        if (id == null) return "element";
        String known = elements.get(id);
        if (known != null) return known;
        // Found before the session, by a script or by another tool: it can be recognised again, but not described.
        String alias = "element #" + (++elementCount);
        elements.put(id, alias);
        return alias;
    }

    private void name(Object value, String description) {
        String id = id(value);
        if (id != null && !elements.containsKey(id)) {
            elements.put(id, description + " (#" + (++elementCount) + ")");
        }
    }

    private String window(Object handle) {
        if (handle == null) return "window";
        return windows.computeIfAbsent(String.valueOf(handle), ignored -> "window #" + (++windowCount));
    }

    private String frame(Object reference) {
        if (reference == null) return "top-level document";
        if (reference instanceof Number number) return "frame index " + number;
        if (reference instanceof CharSequence) return "frame by name";
        return "frame " + element(reference);
    }

    private static String script(Map<String, ?> values) {
        Object source = values.get("script");
        Object arguments = values.get("args");
        int count = arguments instanceof Collection<?> list ? list.size() : 0;
        String text = source instanceof CharSequence characters
                ? characters.subSequence(0, Math.min(40, characters.length())).toString().stripLeading() : "";
        // Cloud providers send their own instructions as scripts. Only the fixed prefix is recorded.
        if (text.startsWith("browserstack_executor:")) return "vendor instruction browserstack_executor";
        if (text.startsWith("sauce:")) return "vendor instruction sauce";
        if (text.startsWith("lambda-")) return "vendor instruction lambdatest";
        if (text.startsWith("mobile:")) return "vendor instruction mobile";
        return "source not recorded, " + count + (count == 1 ? " argument" : " arguments");
    }

    private static String timeouts(Map<String, ?> values) {
        StringBuilder out = new StringBuilder();
        for (String key : new String[]{"implicit", "pageLoad", "script"}) {
            if (values.get(key) instanceof Number number) {
                out.append(out.isEmpty() ? "" : ", ").append(key).append(' ').append(number).append(" ms");
            }
        }
        return out.toString();
    }

    private static String geometry(Map<String, ?> values) {
        StringBuilder out = new StringBuilder();
        for (String key : new String[]{"x", "y", "width", "height"}) {
            if (values.get(key) instanceof Number number) {
                out.append(out.isEmpty() ? "" : ", ").append(key).append(' ').append(number);
            }
        }
        return out.toString();
    }

    /** Which devices act and how many steps they take. Keys and coordinates are not recorded. */
    private static String actions(Object value) {
        if (!(value instanceof Collection<?> sources)) return "";
        StringBuilder out = new StringBuilder();
        for (Object source : sources) {
            Map<?, ?> encoded = source instanceof Map<?, ?> map ? map : encode(source);
            if (encoded == null) continue;
            int steps = encoded.get("actions") instanceof Collection<?> list ? list.size() : 0;
            String type = scalar(encoded.get("type"));
            if (!type.isEmpty()) out.append(out.isEmpty() ? "" : ", ").append(type).append(" ×").append(steps);
        }
        return out.toString();
    }

    private static Map<?, ?> encode(Object source) {
        return source instanceof org.openqa.selenium.interactions.Sequence sequence ? sequence.encode() : null;
    }

    private static String id(Object value) {
        if (value instanceof CharSequence text) return text.toString();
        if (value instanceof org.openqa.selenium.remote.RemoteWebElement element) return element.getId();
        if (!(value instanceof Map<?, ?> map)) return null;
        Object id = map.get(ELEMENT_KEY);
        if (id == null) id = map.get(SHADOW_KEY);
        if (id == null) id = map.get("ELEMENT");
        return id == null ? null : id.toString();
    }

    private static String scalar(Object value) {
        return value instanceof CharSequence || value instanceof Number || value instanceof Boolean || value instanceof Enum<?>
                ? value.toString() : "";
    }

    private static Map<String, String> bounded() {
        return new LinkedHashMap<>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                return size() > MAX_ALIASES;
            }
        };
    }

    private static Map<String, CommandCategory> categories() {
        Map<String, CommandCategory> map = new java.util.HashMap<>();
        put(map, CommandCategory.ACTION, "clickElement", "clearElement", "sendKeysToElement", "submitElement",
                "uploadFile", "actions", "clearActionState");
        put(map, CommandCategory.NAVIGATION, "get", "goBack", "goForward", "refresh");
        put(map, CommandCategory.FIND, "findElement", "findElements", "findChildElement", "findChildElements",
                "findElementFromShadowRoot", "findElementsFromShadowRoot", "getActiveElement", "getElementShadowRoot");
        put(map, CommandCategory.READ, "getElementText", "getElementTagName", "isElementSelected", "isElementEnabled",
                "isElementDisplayed", "getElementRect", "getElementLocation",
                "getElementLocationOnceScrolledIntoView", "getElementSize", "getElementDomProperty",
                "getElementDomAttribute", "getElementAttribute", "getElementValueOfCssProperty", "getElementAriaRole",
                "getElementAccessibleName", "getCurrentUrl", "getTitle", "getPageSource");
        put(map, CommandCategory.SCRIPT, "executeScript", "executeAsyncScript", "executeCdpCommand");
        put(map, CommandCategory.CONTEXT, "getCurrentWindowHandle", "getWindowHandles", "switchToWindow", "newWindow",
                "switchToFrame", "switchToParentFrame", "close", "setWindowPosition", "getWindowPosition",
                "setCurrentWindowSize", "getCurrentWindowSize", "maximizeCurrentWindow", "minimizeCurrentWindow",
                "fullscreenCurrentWindow");
        put(map, CommandCategory.COOKIE, "addCookie", "getCookies", "getCookie", "deleteCookie", "deleteAllCookies");
        put(map, CommandCategory.ALERT, "acceptAlert", "dismissAlert", "getAlertText", "setAlertValue");
        put(map, CommandCategory.CAPTURE, "screenshot", "elementScreenshot", "printPage",
                "fullPageScreenshot");
        put(map, CommandCategory.SESSION, "newSession", "quit", "status", "getCapabilities", "getTimeouts", "setTimeout",
                "implicitlyWait", "setScriptTimeout", "getAvailableLogTypes", "getLog");
        return Map.copyOf(map);
    }

    private static void put(Map<String, CommandCategory> map, CommandCategory category, String... names) {
        for (String name : names) map.put(name, category);
    }
}
