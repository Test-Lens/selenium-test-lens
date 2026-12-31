package io.github.testlens.react;

import io.github.testlens.core.trace.command.CommandContext;
import org.openqa.selenium.*;

import java.util.concurrent.TimeUnit;

/** Provides JavaScript-based helpers for components that follow React Select DOM conventions. */
public class ReactSelectHelper {

    private final WebDriver driver;

    public ReactSelectHelper(WebDriver driver) {
        this.driver = driver;
    }

    /** Resolves a React Select base identifier from the group container and combobox ARIA relationships. */
    public String resolveReactSelectBaseId(WebElement group, WebElement combo) {
        Object v = script(
                "var g=arguments[0], c=arguments[1];" +
                        "if(!g) return null;" +
                        "if(c){ var ctr=c.getAttribute('aria-controls');" +
                        "  if(ctr) return ctr.replace(/-listbox$/,''); }" +
                        "var lr=g.querySelector('[id^=\"react-select-\"][id$=\"-live-region\"]');" +
                        "if(lr && lr.id) return lr.id.replace(/-live-region$/,'');" +
                        "var ph=g.querySelector('[id^=\"react-select-\"][id$=\"-placeholder\"]');" +
                        "if(ph && ph.id) return ph.id.replace(/-placeholder$/,'');" +
                        "if(c){ var d=c.getAttribute('aria-describedby');" +
                        "  if(d && d.indexOf('react-select-')===0) return d.replace(/-placeholder$/,''); }" +
                        "return null;",
                group, combo
        );
        return v == null ? null : String.valueOf(v).trim();
    }

    /**
     * Finds a visible option whose identifier starts with {@code baseId-option-} and whose text contains
     * the supplied value, then activates it with JavaScript. This low-level helper does not use the native
     * click contract of {@code UiLocator.click()}.
     */
    public boolean jsClickReactSelectOptionContaining(String baseId, String needle) {
        Object r = script(
                "var base=arguments[0], needle=arguments[1];" +
                        "if(!base||!needle) return false;" +
                        "var sel=\"[id^='\"+base+\"-option-']\";" +
                        "var opts=document.querySelectorAll(sel);" +
                        "for(var i=0;i<opts.length;i++){" +
                        "  var o=opts[i];" +
                        "  if(!o) continue;" +
                        "  var visible = !!(o.offsetParent) && (getComputedStyle(o).visibility!=='hidden');" +
                        "  if(!visible) continue;" +
                        "  var t=(o.textContent||o.innerText||'').trim();" +
                        "  if(t.indexOf(needle)!==-1){" +
                        "    try{ o.scrollIntoView({block:'nearest'});}catch(e){}" +
                        "    o.click();" +
                        "    return true;" +
                        "  }" +
                        "}" +
                        "return false;",
                baseId, needle
        );
        return r instanceof Boolean && (Boolean) r;
    }

    public void pickByLabel(ReactOverlaySupport overlay,
                            String labelContains,
                            String valueToType,
                            String hiddenName,
                            long timeoutMs,
                            String xpathPrefix) {
        ReactSafeExecutor reactSafe = new ReactSafeExecutor(driver, overlay);
        final String needle = valueToType == null ? "" : valueToType.trim();
        if (needle.isEmpty()) throw new IllegalArgumentException("valueToType must not be blank");

        By groupBy = By.xpath(xpathPrefix + "//div[@role='group' and not(ancestor-or-self::*[@hidden]) and .//label[contains(normalize-space(.), " + xpathLiteral(labelContains) + ")]]");
        By comboBy = By.xpath(xpathPrefix + "//div[@role='group' and not(ancestor-or-self::*[@hidden]) and .//label[contains(normalize-space(.), " + xpathLiteral(labelContains) + ")]]//input[@role='combobox']");
        By hiddenBy = By.xpath(xpathPrefix + "//div[@role='group' and not(ancestor-or-self::*[@hidden]) and .//label[contains(normalize-space(.), " + xpathLiteral(labelContains) + ")]]//input[@type='hidden' and @name=" + xpathLiteral(hiddenName) + "]");

        // One monotonic deadline is shared by the option-selection and confirmation polling phases.
        final long deadlineNanos = deadlineAfter(timeoutMs);

        // 1) Type into the combobox and trigger the option list.
        reactSafe.doWithRetry(comboBy, "TYPE_COMBO: " + labelContains, combo -> {
            ((JavascriptExecutor) driver).executeScript(
                    "arguments[0].scrollIntoView({block:'center',inline:'nearest'});" +
                            "try{arguments[0].focus();}catch(e){}",
                    combo
            );
            combo.click();
            combo.sendKeys(Keys.chord(Keys.CONTROL, "a"));
            combo.sendKeys(Keys.BACK_SPACE);
            combo.sendKeys(needle);
            return true;
        });

        reactSafe.doWithRetry(comboBy, "ARROWDOWN: " + labelContains, combo -> {
            combo.sendKeys(Keys.ARROW_DOWN);
            return true;
        });

        // 2) resolve baseId
        final String[] baseIdHolder = new String[1];
        reactSafe.doWithRetry(comboBy, "BASEID: " + labelContains, combo -> {
            WebElement group = driver.findElement(groupBy);
            String baseId = resolveReactSelectBaseId(group, combo);
            if (baseId == null || baseId.isBlank()) throw new NoSuchElementException("baseId not ready");
            baseIdHolder[0] = baseId;
            return true;
        });

        // 3) Select the option through JavaScript.
        boolean clicked = false;
        while (!deadlineReached(deadlineNanos)) {
            ensureNotInterrupted("option selection");
            if (jsClickReactSelectOptionContaining(baseIdHolder[0], needle)) {
                clicked = true;
                break;
            }
            pauseBeforeNextPoll(OPTION_POLL_INTERVAL_MS, "option selection");
        }
        if (!clicked) throw new NoSuchElementException("No option containing: " + needle + " for " + labelContains);

        // 4) Confirm the selection through the hidden input. The confirmation uses the remaining shared budget
        // and evaluates the hidden value at least once, even when the option was clicked at the deadline.
        reactSafe.doWithRetry(hiddenBy, "CONFIRM: " + labelContains, h -> {
            do {
                ensureNotInterrupted("selection confirmation");
                String v = h.getAttribute("value");
                if (v != null && v.trim().contains(needle)) return true;
                if (deadlineReached(deadlineNanos)) break;
                pauseBeforeNextPoll(CONFIRM_POLL_INTERVAL_MS, "selection confirmation");
            } while (!deadlineReached(deadlineNanos));
            throw new NoSuchElementException("Hidden not updated for " + labelContains + ", current=" + h.getAttribute("value"));
        });
    }

    private static final long OPTION_POLL_INTERVAL_MS = 150;
    private static final long CONFIRM_POLL_INTERVAL_MS = 120;

    private static long deadlineAfter(long timeoutMs) {
        long now = System.nanoTime();
        long timeoutNanos = TimeUnit.MILLISECONDS.toNanos(Math.max(0L, timeoutMs));
        return timeoutNanos > Long.MAX_VALUE - Math.max(0L, now) ? Long.MAX_VALUE : now + timeoutNanos;
    }

    private static boolean deadlineReached(long deadlineNanos) {
        return System.nanoTime() - deadlineNanos >= 0;
    }

    /** Stops before another browser command once the calling test has been canceled. */
    private static void ensureNotInterrupted(String phase) {
        if (Thread.currentThread().isInterrupted()) {
            throw new WebDriverException("React Select " + phase + " interrupted",
                    new InterruptedException("React Select cancellation"));
        }
    }

    /** Waits between polls; cancellation restores the interrupt flag and ends the operation immediately. */
    private static void pauseBeforeNextPoll(long millis, String phase) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new WebDriverException("React Select " + phase + " interrupted", interrupted);
        }
    }

    private Object script(String source, Object... arguments) {
        try (CommandContext.Mark ignored = CommandContext.operation("react")) {
            return ((JavascriptExecutor) driver).executeScript(source, arguments);
        }
    }

    public String textContent(WebElement el) {
        if (el == null) return "";
        Object r = script("return (arguments[0].textContent || arguments[0].innerText || '').trim();", el);
        return r == null ? "" : String.valueOf(r).trim();
    }

    public static String xpathLiteral(String s) {
        if (s == null) return "''";
        if (!s.contains("'")) return "'" + s + "'";
        if (!s.contains("\"")) return "\"" + s + "\"";
        return "concat('" + s.replace("'", "',\"'\",'") + "')";
    }

    public static String cssEscape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("'", "\\'");
    }
}

