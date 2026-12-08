package io.github.testlens.selenium.health;

/**
 * Kind of evidence that produced a diagnosis.
 *
 * @since 0.6.0
 */
public enum PageHealthSource {
    /** A WebDriver exception that identifies a lost session, crashed tab or browser error page. */
    WEBDRIVER_EXCEPTION,
    /** The document address is an internal browser error page, such as {@code chrome-error://} or {@code about:neterror}. */
    BROWSER_INTERNAL_URL,
    /** A browser network or security error code shown on the internal error page. */
    BROWSER_ERROR_CODE,
    /** A user-defined signature matched a visible element selected by CSS. */
    DOM_SIGNATURE,
    /** The document title matched a signature. */
    PAGE_TITLE,
    /** Visible text matched a signature. */
    VISIBLE_TEXT,
    /** The HTTP status of the current main document, read from the browser Navigation Timing API. */
    MAIN_DOCUMENT_HTTP_STATUS,
    /** A user-supplied {@link PageHealthDetector}. */
    CUSTOM_DETECTOR
}
