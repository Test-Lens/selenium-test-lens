package io.github.testlens.selenium.evidence;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.NoSuchFrameException;
import org.openqa.selenium.NoSuchWindowException;
import org.openqa.selenium.WebDriver;

import java.util.Map;

/**
 * The document that a screenshot has to show. A document is identified by the time origin the browser assigned to it:
 * every navigation, reload, tab and frame has its own, and page scripts can neither lose nor change it.
 */
final class CapturedDocument {
    private static final String NO_IDENTITY = "unknown";
    /** Script expression with the identity of the current document. A page can replace {@code performance}. */
    static final String IDENTITY = "String(performance.timeOrigin || (performance.timing || {}).navigationStart || '"
            + NO_IDENTITY + "')";
    private static final String READ = "return {document: " + IDENTITY
            + ", address: location.href, topLevel: window.top === window};";

    enum State { SAME, REPLACED, UNREADABLE }

    private final WebDriver driver;
    private final String window;
    private String identity = "";
    private String address = "";
    private boolean topLevel;
    private boolean addressChanged;
    private boolean uncertain;

    private CapturedDocument(WebDriver driver) {
        this.driver = driver;
        this.window = window(driver);
        Object current = read();
        if (current instanceof RuntimeException) {
            // An open alert fails the first command and is closed by it. The page may have gone on since then.
            uncertain = true;
            current = read();
        }
        if (current instanceof Map<?, ?> page) adopt(page);
    }

    /** Remembers the document that is open now. Without script access the identity stays unknown. */
    static CapturedDocument current(WebDriver driver) { return new CapturedDocument(driver); }

    boolean known() { return !identity.isEmpty(); }
    String identity() { return identity; }

    /** Whether the browser could not tell at first which document was open, so a later image is not proven to show it. */
    boolean uncertain() { return uncertain || NO_IDENTITY.equals(identity); }

    /** Whether the driver was in a frame. An image then shows the page around it, which its lookups do not reach. */
    boolean insideFrame() { return known() && !topLevel; }

    /** Whether the same document got another address, as single-page applications do on a route change. */
    boolean addressChanged() { return addressChanged; }

    /** Asks the browser which document is open now. An unknown document cannot be compared and is unreadable. */
    State state() {
        if (!known()) return State.UNREADABLE;
        Object value = read();
        if (value instanceof RuntimeException failure) {
            return failure instanceof NoSuchWindowException || failure instanceof NoSuchFrameException
                    ? State.REPLACED : State.UNREADABLE;
        }
        if (!(value instanceof Map<?, ?> current) || text(current, "document").isEmpty()) return State.UNREADABLE;
        return matches(current) ? State.SAME : State.REPLACED;
    }

    /** Confirms a script result that came with the identity of the document it was executed in. */
    void confirm(Map<?, ?> observed, String phase) {
        if (!known()) adopt(observed);
        if (!known() || !matches(observed)) throw replaced(phase, null);
    }

    DocumentChangedException replaced(String phase, Throwable cause) {
        boolean switched = !window.isEmpty() && !window.equals(window(driver));
        if (!switched && read() instanceof Map<?, ?> current) {
            switched = topLevel != Boolean.TRUE.equals(current.get("topLevel"));
        }
        return new DocumentChangedException((switched
                ? "BROWSING_CONTEXT_CHANGED: the driver was switched to another window or frame " + phase
                        + ", so the original page could not be photographed or cleaned up"
                : "DOCUMENT_CHANGED: the page was replaced by a navigation or a reload " + phase)
                + "; an image of the current page would not show the original state", cause);
    }

    private void adopt(Map<?, ?> current) {
        identity = text(current, "document");
        address = text(current, "address");
        topLevel = Boolean.TRUE.equals(current.get("topLevel"));
    }

    private boolean matches(Map<?, ?> current) {
        if (!identity.equals(text(current, "document"))) return false;
        String now = text(current, "address");
        if (!now.isEmpty() && !address.isEmpty() && !now.equals(address)) addressChanged = true;
        return true;
    }

    /** Returns the script result, or the failure that prevented it. */
    private Object read() {
        if (!(driver instanceof JavascriptExecutor js)) return null;
        try {
            return js.executeScript(READ);
        } catch (RuntimeException failure) {
            return failure;
        }
    }

    private static String window(WebDriver driver) {
        try {
            String handle = driver.getWindowHandle();
            return handle == null ? "" : handle;
        } catch (RuntimeException unavailable) {
            return "";
        }
    }

    private static String text(Map<?, ?> values, String key) {
        return values.get(key) instanceof String value ? value : "";
    }

    static final class DocumentChangedException extends IllegalStateException {
        private DocumentChangedException(String message, Throwable cause) { super(message, cause); }
    }
}
