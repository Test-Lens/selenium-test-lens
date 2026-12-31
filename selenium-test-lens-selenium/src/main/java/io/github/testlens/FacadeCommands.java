package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.command.CommandDescription;
import io.github.testlens.core.trace.command.CommandOutcome;
import io.github.testlens.core.trace.command.CommandTimeline;
import org.openqa.selenium.Alert;
import org.openqa.selenium.By;
import org.openqa.selenium.Dimension;
import org.openqa.selenium.Point;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Records calls through the observing facade for drivers whose command executor cannot be observed. Calls that send
 * a command are recorded under the protocol name of that command, from the same allow-list of parameters.
 */
final class FacadeCommands {
    private static final Map<String, String> ELEMENT = names("click", "clickElement", "clear", "clearElement",
            "sendKeys", "sendKeysToElement", "submit", "submitElement", "getText", "getElementText",
            "getTagName", "getElementTagName", "getAttribute", "getElementAttribute",
            "getDomAttribute", "getElementDomAttribute", "getDomProperty", "getElementDomProperty",
            "getCssValue", "getElementValueOfCssProperty", "getRect", "getElementRect",
            "getLocation", "getElementLocation", "getSize", "getElementSize", "isDisplayed", "isElementDisplayed",
            "isEnabled", "isElementEnabled", "isSelected", "isElementSelected", "getShadowRoot", "getElementShadowRoot",
            "getAriaRole", "getElementAriaRole", "getAccessibleName", "getElementAccessibleName",
            "getScreenshotAs", "elementScreenshot", "findElement", "findChildElement",
            "findElements", "findChildElements");
    private static final Map<String, String> DRIVER = names("get", "get", "getCurrentUrl", "getCurrentUrl",
            "getTitle", "getTitle", "getPageSource", "getPageSource", "findElement", "findElement",
            "findElements", "findElements", "getWindowHandle", "getCurrentWindowHandle",
            "getWindowHandles", "getWindowHandles", "close", "close", "quit", "quit",
            "executeScript", "executeScript", "executeAsyncScript", "executeAsyncScript", "perform", "actions",
            "resetInputState", "clearActionState", "getScreenshotAs", "screenshot", "print", "printPage");
    private static final Map<String, String> NAVIGATION = names("to", "get", "back", "goBack", "forward", "goForward",
            "refresh", "refresh");
    private static final Map<String, String> TARGET = names("frame", "switchToFrame", "parentFrame", "switchToParentFrame",
            "window", "switchToWindow", "newWindow", "newWindow", "defaultContent", "switchToFrame",
            "activeElement", "getActiveElement", "alert", "getAlertText");
    private static final Map<String, String> ALERT = names("accept", "acceptAlert", "dismiss", "dismissAlert",
            "getText", "getAlertText", "sendKeys", "setAlertValue");
    private static final Map<String, String> OPTIONS = names("addCookie", "addCookie", "getCookies", "getCookies",
            "getCookieNamed", "getCookie", "deleteCookie", "deleteCookie", "deleteCookieNamed", "deleteCookie",
            "deleteAllCookies", "deleteAllCookies");
    private static final Map<String, String> TIMEOUTS = names("implicitlyWait", "setTimeout",
            "pageLoadTimeout", "setTimeout", "scriptTimeout", "setTimeout", "setScriptTimeout", "setTimeout",
            "getImplicitWaitTimeout", "getTimeouts", "getPageLoadTimeout", "getTimeouts",
            "getScriptTimeout", "getTimeouts");
    private static final Map<String, String> WINDOW = names("getSize", "getCurrentWindowSize", "setSize", "setCurrentWindowSize",
            "getPosition", "getWindowPosition", "setPosition", "setWindowPosition", "maximize", "maximizeCurrentWindow",
            "minimize", "minimizeCurrentWindow", "fullscreen", "fullscreenCurrentWindow");
    private static final Map<String, String> SEARCH = names("findElement", "findElementFromShadowRoot",
            "findElements", "findElementsFromShadowRoot");

    private FacadeCommands() { }

    /** Returns {@code null} for a call that sends no command, for example {@code driver.manage()}. */
    static Call begin(CommandTimeline timeline, RedactionPolicy redaction, Object receiver, String method, Object[] args,
                      String element) {
        try {
            String name = commandName(receiver, method);
            if (name == null) return null;
            CommandDescription protocol = new ProtocolCommands(redaction).describe(name, parameters(name, method, args));
            element = redaction.redactSelector(element);
            boolean search = name.startsWith("find");
            String target = !search && !element.isEmpty() ? element : protocol.target();
            String detail = search ? element.isEmpty() ? "" : "within " + element : protocol.detail();
            return new Call(timeline, timeline.begin(
                    new CommandDescription(name, protocol.category(), target, detail)));
        } catch (RuntimeException | LinkageError unavailable) {
            timeline.lost();
            return null;
        }
    }

    private static String commandName(Object receiver, String method) {
        // Drivers and elements implement SearchContext as well, so the specific types come first.
        if (receiver instanceof WebElement) return ELEMENT.get(method);
        if (receiver instanceof WebDriver) return DRIVER.get(method);
        if (receiver instanceof WebDriver.Navigation) return NAVIGATION.get(method);
        if (receiver instanceof WebDriver.TargetLocator) return TARGET.get(method);
        if (receiver instanceof Alert) return ALERT.get(method);
        if (receiver instanceof WebDriver.Options) return OPTIONS.get(method);
        if (receiver instanceof WebDriver.Timeouts) return TIMEOUTS.get(method);
        if (receiver instanceof WebDriver.Window) return WINDOW.get(method);
        return receiver instanceof SearchContext ? SEARCH.get(method) : null;
    }

    private static Map<String, Object> parameters(String name, String method, Object[] args) {
        Object first = args == null || args.length == 0 ? null : args[0];
        Map<String, Object> values = new LinkedHashMap<>();
        if (first instanceof By by) {
            LocatorObservationMetadata.Locator locator = LocatorObservationMetadata.locator(by, "");
            values.put("using", locator.strategy());
            values.put("value", locator.value().isEmpty() ? locator.display() : locator.value());
            return values;
        }
        switch (name) {
            case "get" -> values.put("url", first == null ? null : first.toString());
            case "getElementAttribute", "getElementDomAttribute", "getElementDomProperty" -> values.put("name", first);
            case "getElementValueOfCssProperty" -> values.put("propertyName", first);
            case "executeScript", "executeAsyncScript" -> {
                values.put("script", first instanceof CharSequence ? first : null);
                values.put("args", args != null && args.length > 1 && args[1] instanceof Object[] scriptArgs
                        ? java.util.Arrays.asList(scriptArgs) : List.of());
            }
            case "switchToFrame" -> values.put("id", first instanceof WebElement ? Map.of() : first);
            case "newWindow" -> values.put("type", first);
            case "actions" -> values.put("actions", first instanceof Collection<?> ? first : List.of());
            case "setTimeout" -> {
                if (first instanceof java.time.Duration duration) {
                    values.put(method.startsWith("implicit") ? "implicit" : method.startsWith("page") ? "pageLoad" : "script",
                            duration.toMillis());
                }
            }
            case "setCurrentWindowSize" -> {
                if (first instanceof Dimension size) { values.put("width", size.width); values.put("height", size.height); }
            }
            case "setWindowPosition" -> {
                if (first instanceof Point point) { values.put("x", point.x); values.put("y", point.y); }
            }
            default -> { }
        }
        return values;
    }

    private static Map<String, String> names(String... pairs) {
        Map<String, String> map = new java.util.HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put(pairs[i], pairs[i + 1]);
        return Map.copyOf(map);
    }

    /** A call in progress. */
    static final class Call {
        private final CommandTimeline timeline;
        private final CommandTimeline.Pending pending;

        private Call(CommandTimeline timeline, CommandTimeline.Pending pending) {
            this.timeline = timeline;
            this.pending = pending;
        }

        void finish(long finishedNanos, Object result, Throwable failure) {
            timeline.finish(pending, finishedNanos, failure == null ? CommandOutcome.SUCCEEDED : CommandOutcome.FAILED,
                    failure == null ? "" : failure.getClass().getSimpleName(),
                    result instanceof WebElement ? "element" : ProtocolCommands.resultType(
                            result instanceof WebDriver || result instanceof Alert ? null : result));
        }
    }
}
