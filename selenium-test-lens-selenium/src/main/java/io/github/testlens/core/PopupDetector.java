package io.github.testlens.core;

import io.github.testlens.OverlayConfig;
import io.github.testlens.actions.HighlightActions;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.util.Optional;
public class PopupDetector {
private final WebDriver driver;
private final JavascriptExecutor js;
private final OverlayConfig config;
private final OverlayRootManager rootManager;
private final HighlightActions highlightActions;

public PopupDetector(WebDriver driver,
                     OverlayConfig config,
                     OverlayRootManager rootManager,
                     HighlightActions highlightActions) {
    if (!(driver instanceof JavascriptExecutor)) {
        throw new IllegalArgumentException("WebDriver must implement JavascriptExecutor");
    }
    this.driver = driver;
    this.js = (JavascriptExecutor) driver;
    this.config = config;
    this.rootManager = rootManager;
    this.highlightActions = highlightActions;
}

/** Returns the highest-scoring visible popup candidate, if one is detected. */
public Optional<WebElement> findTopMostPopup() {
    Object result = js.executeScript(detectPopupScript());
    if (result instanceof WebElement) {
        return Optional.of((WebElement) result);
    }
    return Optional.empty();
}

    static String detectPopupScript() {
        return "var selectors = [" +
                "  '[role=\"dialog\"]'," +
                "  '[role=\"alertdialog\"]'," +
                "  '[aria-modal=\"true\"]'," +
                "  '.modal'," +
                "  '.dialog'," +
                "  '.popup'," +
                "  '.MuiDialog-root'," +
                "  '.ant-modal'," +
                "  '.cdk-overlay-pane'" +
                "];" +
                "var candidates = [];" +
                "selectors.forEach(function(sel) {" +
                "  try {" +
                "    var nodes = document.querySelectorAll(sel);" +
                "    for (var i = 0; i < nodes.length; i++) {" +
                "      candidates.push(nodes[i]);" +
                "    }" +
                "  } catch (e) {}" +
                "});" +
                "if (candidates.length === 0) {" +
                "  candidates = Array.prototype.slice.call(document.body.getElementsByTagName('*'));" +
                "}" +
                "var best = null;" +
                "var bestScore = 0;" +
                "for (var i = 0; i < candidates.length; i++) {" +
                "  var el = candidates[i];" +
                "  if (!el || !el.getBoundingClientRect) continue;" +
                "  var style = window.getComputedStyle(el);" +
                "  if (style.display === 'none' || style.visibility === 'hidden' || style.opacity === '0') continue;" +
                "  if (!(style.position === 'fixed' || style.position === 'absolute')) continue;" +
                "  var z = parseInt(style.zIndex, 10);" +
                "  if (isNaN(z)) { z = 0; }" +
                "  var rect = el.getBoundingClientRect();" +
                "  if (rect.width <= 0 || rect.height <= 0) continue;" +
                "  var minWidth = window.innerWidth * 0.3;" +
                "  var minHeight = window.innerHeight * 0.2;" +
                "  if (rect.width < minWidth || rect.height < minHeight) continue;" +
                "  if (rect.right < 0 || rect.bottom < 0 || rect.left > window.innerWidth || rect.top > window.innerHeight) continue;" +
                "  var area = rect.width * rect.height;" +
                "  var score = area + z * 1000;" +
                "  if (score > bestScore) {" +
                "    bestScore = score;" +
                "    best = el;" +
                "  }" +
                "}" +
                "return best;";
    }

    static String globalCloseButtonScript() {
        return "var sel = arguments[0];" +
                "function isVisible(el) {" +
                "  if (!el || !el.getBoundingClientRect) return false;" +
                "  var style = window.getComputedStyle(el);" +
                "  if (style.display === 'none' || style.visibility === 'hidden') return false;" +
                "  if (parseFloat(style.opacity || '1') < 0.05) return false;" +
                "  var rect = el.getBoundingClientRect();" +
                "  if (rect.width <= 0 || rect.height <= 0) return false;" +
                "  return true;" +
                "}" +
                "try {" +
                "  var btn = document.querySelector(sel);" +
                "  if (!btn) return null;" +
                "  return isVisible(btn) ? btn : null;" +
                "} catch (e) {" +
                "  return null;" +
                "}";
    }

    static String overlayAtViewportCenterScript() {
        return "var cx = (window.innerWidth || document.documentElement.clientWidth || 800) / 2;" +
                "var cy = (window.innerHeight || document.documentElement.clientHeight || 600) / 2;" +
                "var topEl = document.elementFromPoint(cx, cy);" +
                "if (!topEl) return null;" +
                "function isOverlayCandidate(node) {" +
                "  if (!node || !node.getBoundingClientRect) return false;" +
                "  var style = window.getComputedStyle(node);" +
                "  var pos = style.position;" +
                "  if (!(pos === 'fixed' || pos === 'absolute' || pos === 'sticky')) return false;" +
                "  var rect = node.getBoundingClientRect();" +
                "  if (rect.width < 80 || rect.height < 50) return false;" +
                "  var z = parseInt(style.zIndex, 10);" +
                "  if (isNaN(z)) z = 0;" +
                "  if (z < 10) return false;" +
                "  return true;" +
                "}" +
                "var overlay = topEl;" +
                "while (overlay && overlay !== document.body) {" +
                "  if (isOverlayCandidate(overlay)) {" +
                "    return overlay;" +
                "  }" +
                "  overlay = overlay.parentElement;" +
                "}" +
                "return null;";
    }

    static String closeButtonInsideScript() {
        return "var root = arguments[0];" +
                "if (!root) return null;" +
                "var selectors = [" +
                "  'button', 'a', '[role=\"button\"]'," +
                "  'button[id*=\"close\" i]'," +
                "  'button[id*=\"accept\" i]'," +
                "  'button[id*=\"agree\" i]'," +
                "  'button[id*=\"ok\" i]'," +
                "  '[class*=\"close\" i]'," +
                "  '[class*=\"accept\" i]'," +
                "  '[class*=\"consent\" i]'," +
                "  '[data-test*=\"close\" i]'," +
                "  '[data-testid*=\"close\" i]'," +
                "  '[aria-label*=\"close\" i]'," +
                "  '[aria-label*=\"zamknij\" i]'" +
                "];" +
                "var candidates = [];" +
                "for (var s = 0; s < selectors.length; s++) {" +
                "  try {" +
                "    var nodes = root.querySelectorAll(selectors[s]);" +
                "    for (var i = 0; i < nodes.length; i++) {" +
                "      candidates.push(nodes[i]);" +
                "    }" +
                "  } catch (e) {}" +
                "}" +
                "function isVisible(el) {" +
                "  if (!el || !el.getBoundingClientRect) return false;" +
                "  var style = window.getComputedStyle(el);" +
                "  if (style.display === 'none' || style.visibility === 'hidden') return false;" +
                "  if (parseFloat(style.opacity || '1') < 0.05) return false;" +
                "  var rect = el.getBoundingClientRect();" +
                "  if (rect.width <= 0 || rect.height <= 0) return false;" +
                "  return true;" +
                "}" +
                "var best = null;" +
                "var bestScore = 0;" +
                "for (var i = 0; i < candidates.length; i++) {" +
                "  var el = candidates[i];" +
                "  if (!isVisible(el)) continue;" +
                "  var text = (el.textContent || '').toLowerCase();" +
                "  var score = 0;" +
                "  if (text.indexOf('akceptuj') !== -1 || text.indexOf('akceptuję') !== -1 ||" +
                "      text.indexOf('accept') !== -1 || text.indexOf('agree') !== -1) {" +
                "    score += 50;" +
                "  }" +
                "  if (text.indexOf('zamknij') !== -1 || text.indexOf('close') !== -1 ||" +
                "      text === 'ok' || text.indexOf('ok') !== -1) {" +
                "    score += 40;" +
                "  }" +
                "  if (score === 0) {" +
                "    score += 10;" +
                "  }" +
                "  var rect = el.getBoundingClientRect();" +
                "  score += rect.width * rect.height / 1000;" +
                "  if (score > bestScore) {" +
                "    bestScore = score;" +
                "    best = el;" +
                "  }" +
                "}" +
                "return best;";
    }


/**
 * Detects a popup candidate and applies visual decoration when the overlay is enabled.
 *
 * @param label the visual label, such as {@code POPUP} or {@code MODAL}
 * @return {@code true} if a popup candidate was detected; otherwise {@code false}
 */
public boolean highlightPopupIfPresent(String label) {
    Optional<WebElement> popupOpt = findTopMostPopup();
    if (popupOpt.isPresent()) {
        WebElement popup = popupOpt.get();
        if (config.isEnabled()) {
            rootManager.ensureRootExists();
            highlightActions.automaticAction(popup, label != null ? label : "POPUP");
        }
        return true;
    }
    return false;
}
    /**
     * Attempts to close a popup using the configured global selector first and viewport-center
     * overlay heuristics second.
     *
     * @return {@code true} if a close control was clicked; otherwise {@code false}
     */
    public boolean closePopupIfPresent(String overlayLabel, String closeButtonLabel) {
        // 1) First try the global selector (for example #acceptCookies).
        BlockingOverlayHelper.requireNotInterrupted();
        WebElement button = findGlobalCloseButtonIfVisible();
        WebElement overlayRoot = null;

        if (button == null) {
            // 2) Try to find an overlay in the middle of the screen heuristically.
            overlayRoot = findOverlayAtViewportCenter();
            if (overlayRoot != null) {
                button = findCloseButtonInside(overlayRoot);
            }
        }

        if (button == null) {
            return false;
        }

        try {
            if (config.isEnabled() && highlightActions != null) {
                rootManager.ensureRootExists();
                // Optionally highlight the whole popup.
                if (overlayRoot != null && overlayLabel != null && !overlayLabel.isBlank()) {
                    highlightActions.automaticAction(overlayRoot, overlayLabel);
                }
                // And the close button itself.
                highlightActions.automaticAction(
                        button,
                        (closeButtonLabel != null && !closeButtonLabel.isBlank()) ? closeButtonLabel : "CLOSE"
                );
            }
            BlockingOverlayHelper.requireNotInterrupted();
            button.click();

            BlockingOverlayHelper.awaitDisappearance(overlayRoot != null ? overlayRoot : button);

            return true;
        } catch (Exception e) {
            BlockingOverlayHelper.requireNotInterrupted();
            // If something went wrong, do not fail the test; only report that closing did not succeed.
            return false;
        }
    }

    /** Attempts to close a popup using the default visual labels. */
    public boolean closePopupIfPresent() {
        return closePopupIfPresent("POPUP", "CLOSE");
    }
    /** Finds a visible global close control using the configured selector. */
    private WebElement findGlobalCloseButtonIfVisible() {
        String selector = config.getGlobalOverlayCloseButtonSelector();
        if (selector == null || selector.isBlank()) {
            return null;
        }

        Object result = js.executeScript(globalCloseButtonScript(), selector);

        if (result instanceof WebElement) {
            return (WebElement) result;
        }
        return null;
    }

    /** Finds an overlay candidate among the ancestors of the element at the viewport center. */
    private WebElement findOverlayAtViewportCenter() {
        Object result = js.executeScript(overlayAtViewportCenterScript());

        if (result instanceof WebElement) {
            return (WebElement) result;
        }
        return null;
    }
    /** Finds a visible close or accept control inside the supplied overlay. */
    private WebElement findCloseButtonInside(WebElement overlayRoot) {
        if (overlayRoot == null) {
            return null;
        }

        Object result = js.executeScript(closeButtonInsideScript(), overlayRoot);

        if (result instanceof WebElement) {
            return (WebElement) result;
        }
        return null;
    }

}

