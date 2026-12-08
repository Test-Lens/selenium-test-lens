package io.github.testlens.actions;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import io.github.testlens.OverlayConfig;
import io.github.testlens.HighlightState;
import io.github.testlens.core.AssertionBadgesJs;
import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.OverlayRootManager;
import io.github.testlens.core.logging.TargetDescriptor;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.hud.HudPanel;

import java.util.Objects;
import java.util.function.Function;

public class AssertActions {

    private final JavascriptExecutor js;
    private final OverlayRootManager rootManager;
    private final OverlayConfig config;
    private final HudPanel hudPanel;
    private final OverlayLogger logger;
    private final HighlightActions highlightActions;

    public AssertActions(WebDriver driver,
                         OverlayRootManager rootManager,
                         OverlayConfig config,
                         HudPanel hudPanel) {
        this(driver, rootManager, config, hudPanel, OverlayLogger.noop());
    }

    public AssertActions(WebDriver driver,
                         OverlayRootManager rootManager,
                         OverlayConfig config,
                         HudPanel hudPanel,
                         OverlayLogger logger) {
        this(driver, rootManager, config, hudPanel, logger,
                new HighlightActions(driver, rootManager, config, logger));
    }

    public AssertActions(WebDriver driver, OverlayRootManager rootManager, OverlayConfig config,
                         HudPanel hudPanel, OverlayLogger logger, HighlightActions highlightActions) {
        if (!(driver instanceof JavascriptExecutor)) {
            throw new IllegalArgumentException("WebDriver must implement JavascriptExecutor");
        }
        this.js = (JavascriptExecutor) driver;
        this.rootManager = rootManager;
        this.config = config;
        this.hudPanel = hudPanel;
        this.logger = logger != null ? logger : OverlayLogger.noop();
        this.highlightActions = Objects.requireNonNull(highlightActions, "highlightActions must not be null");
    }

    // ========== PUBLIC ASSERTIONS ==========

    /**
     * Compares the element text with the expected text after applying the supplied modifier to both values.
     * The result and HUD contain the modified values, while the visual badge remains attached to the
     * original element.
     */
    public OverlayAssertionResult assertTextEqualsModified(WebElement element,
                                                           String expected,
                                                           Function<String, String> modifier,
                                                           String contextLabel) {
        if (element == null) {
            return failNullElement("TEXT_EQUALS_MOD", contextLabel, expected);
        }

        String rawActual = element.getText();
        String actualMod = applyModifier(rawActual, modifier);
        String expectedMod = applyModifier(expected, modifier);

        boolean ok = Objects.equals(expectedMod, actualMod);

        OverlayAssertionResult result = buildResult(
                ok,
                "TEXT_EQUALS_MOD",
                contextLabel,
                expectedMod,
                actualMod
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel("TEXT_EQUALS_MOD", ok, contextLabel));
        return result;
    }

    /**
     * Checks whether the modified element text contains the modified expected substring.
     * This is useful when the supplied modifier removes presentation-specific formatting.
     */
    public OverlayAssertionResult assertTextContainsModified(WebElement element,
                                                             String expectedSubstring,
                                                             Function<String, String> modifier,
                                                             String contextLabel) {
        if (element == null) {
            return failNullElement("TEXT_CONTAINS_MOD", contextLabel, expectedSubstring);
        }

        String rawActual = safe(element.getText());
        String actualMod = safe(applyModifier(rawActual, modifier));
        String subMod = safe(applyModifier(expectedSubstring, modifier));

        boolean ok = actualMod.contains(subMod);

        OverlayAssertionResult result = buildResult(
                ok,
                "TEXT_CONTAINS_MOD",
                contextLabel,
                subMod,
                actualMod
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel("TEXT_CONTAINS_MOD", ok, contextLabel));
        return result;
    }

    private static String applyModifier(String s, Function<String, String> modifier) {
        if (modifier == null) return s;
        try {
            return modifier.apply(s);
        } catch (Exception e) {
            // Do not break the test with a normalizer exception; report it as FAIL with a readable actual value.
            return s;
        }
    }

    /** Compares {@link WebElement#getText()} with the expected text. */
    public OverlayAssertionResult assertTextEquals(WebElement element,
                                                   String expected,
                                                   String contextLabel) {
        if (element == null) {
            return failNullElement("TEXT_EQUALS", contextLabel, expected);
        }

        String actual = element.getText();
        boolean ok = Objects.equals(expected, actual);

        OverlayAssertionResult result = buildResult(
                ok,
                "TEXT_EQUALS",
                contextLabel,
                expected,
                actual
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel("TEXT_EQUALS", ok, contextLabel));
        return result;
    }

    /** Checks whether {@link WebElement#getText()} contains the expected substring. */
    public OverlayAssertionResult assertTextContains(WebElement element,
                                                     String expectedSubstring,
                                                     String contextLabel) {
        if (element == null) {
            return failNullElement("TEXT_CONTAINS", contextLabel, expectedSubstring);
        }

        String actual = safe(element.getText());
        String sub = safe(expectedSubstring);
        boolean ok = actual.contains(sub);

        OverlayAssertionResult result = buildResult(
                ok,
                "TEXT_CONTAINS",
                contextLabel,
                sub,
                actual
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel("TEXT_CONTAINS", ok, contextLabel));
        return result;
    }

    /** Compares an element attribute, such as {@code value}, {@code type}, or {@code id}. */
    public OverlayAssertionResult assertAttributeEquals(WebElement element,
                                                        String attributeName,
                                                        String expected,
                                                        String contextLabel) {
        String type = "ATTR_EQUALS:" + safe(attributeName);

        if (element == null) {
            return failNullElement(type, contextLabel, expected);
        }

        String actual = element.getAttribute(attributeName);
        boolean ok = Objects.equals(expected, actual);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                expected,
                actual
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        return result;
    }

    /** Compares a computed CSS value such as {@code font-weight}, {@code display}, or {@code background-color}. */
    public OverlayAssertionResult assertCssEquals(WebElement element,
                                                  String cssProperty,
                                                  String expected,
                                                  String contextLabel) {
        String type = "CSS_EQUALS:" + safe(cssProperty);

        if (element == null) {
            return failNullElement(type, contextLabel, expected);
        }

        String actual = element.getCssValue(cssProperty);
        boolean ok = Objects.equals(expected, actual);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                expected,
                actual
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        return result;
    }

    /**
     * Compares a computed color after normalizing {@code rgb(...)} and {@code rgba(...)} values to
     * {@code #rrggbb}, lowercasing the expected value, and removing spaces from both values.
     */
    public OverlayAssertionResult assertColorEquals(WebElement element,
                                                    String cssProperty,
                                                    String expectedColor,
                                                    String contextLabel) {
        String type = "COLOR_EQUALS:" + safe(cssProperty);

        if (element == null) {
            return failNullElement(type, contextLabel, expectedColor);
        }

        String actualRaw = element.getCssValue(cssProperty);
        String expectedNorm = normalizeColor(expectedColor);
        String actualNorm = normalizeColor(actualRaw);

        boolean ok = Objects.equals(expectedNorm, actualNorm);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                expectedNorm,
                actualNorm
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        return result;
    }

    /** Checks for an exact whitespace-delimited token in the element's {@code class} attribute. */
    public OverlayAssertionResult assertHasClass(WebElement element,
                                                 String className,
                                                 boolean expectedPresent,
                                                 String contextLabel) {
        String type = "HAS_CLASS:" + safe(className);

        if (element == null) {
            return failNullElement(type, contextLabel,
                    expectedPresent ? "present" : "absent");
        }

        String classAttr = element.getAttribute("class");
        boolean present = classAttr != null &&
                java.util.Arrays.stream(classAttr.split("\\s+"))
                        .anyMatch(c -> c.equals(className));

        boolean ok = (present == expectedPresent);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                String.valueOf(expectedPresent),
                String.valueOf(present)
        );

        hudUpdate(result.getMessage());
        drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        return result;
    }

    /** Compares the expected visibility with {@link WebElement#isDisplayed()}. */
    public OverlayAssertionResult assertVisible(WebElement element,
                                                boolean expectedVisible,
                                                String contextLabel) {
        String type = "VISIBLE";

        boolean actual = element != null && element.isDisplayed();
        boolean ok = (actual == expectedVisible);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                String.valueOf(expectedVisible),
                String.valueOf(actual)
        );

        hudUpdate(result.getMessage());
        if (element != null) {
            drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        }
        return result;
    }

    /** Enabled (isEnabled). */
    public OverlayAssertionResult assertEnabled(WebElement element,
                                                boolean expectedEnabled,
                                                String contextLabel) {
        String type = "ENABLED";

        boolean actual = element != null && element.isEnabled();
        boolean ok = (actual == expectedEnabled);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                String.valueOf(expectedEnabled),
                String.valueOf(actual)
        );

        hudUpdate(result.getMessage());
        if (element != null) {
            drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        }
        return result;
    }

    /** Compares the expected selected state with {@link WebElement#isSelected()}. */
    public OverlayAssertionResult assertSelected(WebElement element,
                                                 boolean expectedSelected,
                                                 String contextLabel) {
        String type = "SELECTED";

        boolean actual = element != null && element.isSelected();
        boolean ok = (actual == expectedSelected);

        OverlayAssertionResult result = buildResult(
                ok,
                type,
                contextLabel,
                String.valueOf(expectedSelected),
                String.valueOf(actual)
        );

        hudUpdate(result.getMessage());
        if (element != null) {
            drawOverlayBadge(element, ok, buildBadgeLabel(type, ok, contextLabel));
        }
        return result;
    }

    // ========== GENERIC / VALUE-BASED ASSERTIONS (bez WebElement) ==========

    public OverlayAssertionResult assertEquals(Object expected,
                                               Object actual,
                                               String contextLabel) {
        String exp = safe(String.valueOf(expected));
        String act = safe(String.valueOf(actual));
        boolean ok = Objects.equals(exp, act);

        OverlayAssertionResult result = buildResult(
                ok,
                "GENERIC_EQUALS",
                contextLabel,
                exp,
                act
        );

        hudUpdate(result.getMessage());
        return result;
    }

    public OverlayAssertionResult assertNotEquals(Object expected,
                                                  Object actual,
                                                  String contextLabel) {
        String exp = safe(String.valueOf(expected));
        String act = safe(String.valueOf(actual));
        boolean ok = !Objects.equals(exp, act);

        OverlayAssertionResult result = buildResult(
                ok,
                "GENERIC_NOT_EQUALS",
                contextLabel,
                exp,
                act
        );

        hudUpdate(result.getMessage());
        return result;
    }

    public OverlayAssertionResult assertContains(String actual,
                                                 String expectedSubstring,
                                                 String contextLabel) {
        String act = safe(actual);
        String sub = safe(expectedSubstring);
        boolean ok = act.contains(sub);

        OverlayAssertionResult result = buildResult(
                ok,
                "GENERIC_CONTAINS",
                contextLabel,
                sub,
                act
        );

        hudUpdate(result.getMessage());
        return result;
    }

    public OverlayAssertionResult assertNotContains(String actual,
                                                    String expectedSubstring,
                                                    String contextLabel) {
        String act = safe(actual);
        String sub = safe(expectedSubstring);
        boolean ok = !act.contains(sub);

        OverlayAssertionResult result = buildResult(
                ok,
                "GENERIC_NOT_CONTAINS",
                contextLabel,
                sub,
                act
        );

        hudUpdate(result.getMessage());
        return result;
    }

    public OverlayAssertionResult assertTrue(boolean condition,
                                             String contextLabel) {
        boolean ok = condition;

        OverlayAssertionResult result = buildResult(
                ok,
                "GENERIC_TRUE",
                contextLabel,
                "true",
                String.valueOf(condition)
        );

        hudUpdate(result.getMessage());
        return result;
    }

    public OverlayAssertionResult assertFalse(boolean condition,
                                              String contextLabel) {
        boolean ok = !condition;

        OverlayAssertionResult result = buildResult(
                ok,
                "GENERIC_FALSE",
                contextLabel,
                "false",
                String.valueOf(condition)
        );

        hudUpdate(result.getMessage());
        return result;
    }

    // ========== INTERNAL HELPERS ==========

    private OverlayAssertionResult failNullElement(String type,
                                                   String context,
                                                   String expected) {
        String msg = "[ASSERT FAIL] " + safe(context) +
                " | element == null, expected='" + safe(expected) + "'";
        hudUpdate(msg);
        OverlayAssertionResult result = new OverlayAssertionResult(
                false,
                type,
                safe(context),
                safe(expected),
                null,
                msg,
                System.currentTimeMillis()
        );
        emitAssertion(result, false);
        return result;
    }

    private OverlayAssertionResult buildResult(boolean ok,
                                               String type,
                                               String context,
                                               String expected,
                                               String actual) {
        String msg = String.format(
                "[ASSERT %s] %s | expected='%s', actual='%s'",
                ok ? "OK" : "FAIL",
                safe(context),
                safe(expected),
                safe(actual)
        );
        OverlayAssertionResult result = new OverlayAssertionResult(
                ok,
                type,
                safe(context),
                safe(expected),
                safe(actual),
                msg,
                System.currentTimeMillis()
        );
        emitAssertion(result, true);
        return result;
    }

    private void emitAssertion(OverlayAssertionResult result, boolean badge) {
        if (result == null) return;
        try {
            logger.emit(UiTestLensLogEntry.builder()
                    .level(result.isSuccess() ? UiTestLensLogLevel.INFO : UiTestLensLogLevel.WARN)
                    .eventType(UiTestLensEventType.ASSERTION)
                    .status(result.isSuccess() ? UiTestLensStatus.PASSED : UiTestLensStatus.FAILED)
                    .message(result.getMessage())
                    .action("assert")
                    .target(TargetDescriptor.label(result.getContext()))
                    .metadata("assertionName", truncate(result.getAssertionType()))
                    .metadata("expected", truncate(result.getExpected()))
                    .metadata("actual", truncate(result.getActual()))
                    .metadata("label", truncate(result.getContext()))
                    .metadata("badge", String.valueOf(badge))
                    .build());
        } catch (Exception ignored) {}
    }

    private static String truncate(String value) {
        if (value == null) {
            return "";
        }
        int max = 500;
        return value.length() <= max ? value : value.substring(0, max) + "...";
    }

    private void drawOverlayBadge(WebElement element, boolean ok) {
        drawOverlayBadge(element, ok, null);
    }

    /**
     * Adds a badge to the element's assertion container, stacking subsequent badges vertically.
     * A failed assertion changes the shared container border and badge background to the failure color.
     */
    private void drawOverlayBadge(WebElement element, boolean ok, String label) {
        highlightActions.highlight(element, label, ok ? HighlightState.SUCCESS : HighlightState.FAILURE, true);
    }

    private void hudUpdate(String msg) {
        if (hudPanel != null && config.isShowHudPanel()) {
            hudPanel.updateStep(logger.redactionPolicy().redact(msg));
        }
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String normalizeColor(String color) {
        if (color == null) return "";
        String c = color.trim().toLowerCase(java.util.Locale.ROOT);

        // hex: #rrggbb
        if (c.matches("#[0-9a-f]{6}")) {
            return c;
        }

        // rgb(...) or rgba(...)
        if (c.startsWith("rgb")) {
            int left = c.indexOf('(');
            int right = c.indexOf(')');
            if (left > 0 && right > left) {
                String inside = c.substring(left + 1, right);
                String[] parts = inside.split(",");
                if (parts.length >= 3) {
                    try {
                        int r = Integer.parseInt(parts[0].trim());
                        int g = Integer.parseInt(parts[1].trim());
                        int b = Integer.parseInt(parts[2].trim());
                        return String.format("#%02x%02x%02x", r, g, b);
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }

        // Fallback: return the value unchanged (for example "red").
        return c.replace(" ", "");
    }

    private String buildBadgeLabel(String type, boolean ok, String contextLabel) {
        String status = ok ? "OK" : "FAIL";
        String ctx = safe(contextLabel);
        if (ctx.isEmpty()) {
            return "[" + status + "] " + type;
        }
        return "[" + status + "] " + type + " - " + ctx;
    }

    // ========== RESULT ==========

    public static final class OverlayAssertionResult {
        private final boolean success;
        private final String assertionType;
        private final String context;
        private final String expected;
        private final String actual;
        private final String message;
        private final long timestampMillis;

        public OverlayAssertionResult(boolean success,
                                      String assertionType,
                                      String context,
                                      String expected,
                                      String actual,
                                      String message,
                                      long timestampMillis) {
            this.success = success;
            this.assertionType = assertionType;
            this.context = context;
            this.expected = expected;
            this.actual = actual;
            this.message = message;
            this.timestampMillis = timestampMillis;
        }

        public boolean isSuccess() { return success; }
        public String getAssertionType() { return assertionType; }
        public String getContext() { return context; }
        public String getExpected() { return expected; }
        public String getActual() { return actual; }
        public String getMessage() { return message; }
        public long getTimestampMillis() { return timestampMillis; }

        public String toMessage() {
            return message;
        }

        public String toJson() {
            return new StringBuilder()
                    .append("{")
                    .append("\"success\":").append(success).append(',')
                    .append("\"assertionType\":\"").append(escape(assertionType)).append("\",")
                    .append("\"context\":\"").append(escape(context)).append("\",")
                    .append("\"expected\":\"").append(escape(expected)).append("\",")
                    .append("\"actual\":").append(actual == null ? "null" :
                            "\"" + escape(actual) + "\"").append(",")
                    .append("\"message\":\"").append(escape(message)).append("\",")
                    .append("\"timestampMillis\":").append(timestampMillis)
                    .append("}")
                    .toString();
        }

        private static String escape(String s) {
            if (s == null) return "";
            return s.replace("\\", "\\\\").replace("\"", "\\\"");
        }
    }
}

