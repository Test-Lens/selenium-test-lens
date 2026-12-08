package io.github.testlens.selenium.health;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.OptionalInt;
import java.util.Set;

/**
 * Bounded set of facts read from the current browsing context by one page health probe. Custom detectors receive
 * a snapshot instead of the driver, so they cannot issue further WebDriver commands.
 *
 * <p>The snapshot can contain unsanitized values such as the full document URL and a bounded visible-text excerpt.
 * It is kept in memory for detection only and is never written to traces or reports.
 *
 * @since 0.6.0
 */
public final class PageHealthSnapshot {
    /** Maximum number of visible-text characters collected by the built-in probe. */
    public static final int MAX_VISIBLE_TEXT = 2000;

    private final String documentUrl;
    private final String title;
    private final String readyState;
    private final int httpStatus;
    private final boolean browserErrorPage;
    private final String browserErrorCode;
    private final String visibleText;
    private final boolean frameContext;
    private final String documentId;
    private final Set<String> matchedSignatures;

    private PageHealthSnapshot(Builder builder) {
        this.documentUrl = text(builder.documentUrl);
        this.title = text(builder.title);
        this.readyState = text(builder.readyState);
        this.httpStatus = builder.httpStatus;
        this.browserErrorPage = builder.browserErrorPage;
        this.browserErrorCode = text(builder.browserErrorCode);
        String text = text(builder.visibleText);
        this.visibleText = text.length() > MAX_VISIBLE_TEXT ? text.substring(0, MAX_VISIBLE_TEXT) : text;
        this.frameContext = builder.frameContext;
        this.documentId = text(builder.documentId);
        this.matchedSignatures = Collections.unmodifiableSet(new LinkedHashSet<>(builder.matchedSignatures));
    }

    /**
     * Creates a builder, mainly for unit tests of custom detectors.
     *
     * @return a builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /** @return address of the current document as seen by the page, for example {@code chrome-error://chromewebdata/} */
    public String documentUrl() { return documentUrl; }

    /** @return document title */
    public String title() { return title; }

    /** @return {@code document.readyState} */
    public String readyState() { return readyState; }

    /** @return HTTP status of the current main document reported by the Navigation Timing API */
    public OptionalInt httpStatus() { return httpStatus > 0 ? OptionalInt.of(httpStatus) : OptionalInt.empty(); }

    /** @return {@code true} when the document is an internal browser error page */
    public boolean browserErrorPage() { return browserErrorPage; }

    /** @return error code shown by the internal browser error page, or empty */
    public String browserErrorCode() { return browserErrorCode; }

    /** @return start of the visible document text, at most {@link #MAX_VISIBLE_TEXT} characters */
    public String visibleText() { return visibleText; }

    /** @return {@code true} when the probe ran inside a frame selected by the test */
    public boolean frameContext() { return frameContext; }

    /** @return opaque identifier that changes with every new document */
    public String documentId() { return documentId; }

    /** @return names of configured signatures whose CSS selector matched a visible element */
    public Set<String> matchedSignatures() { return matchedSignatures; }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    /**
     * Builder for {@link PageHealthSnapshot}.
     *
     * @since 0.6.0
     */
    public static final class Builder {
        private String documentUrl;
        private String title;
        private String readyState;
        private int httpStatus = -1;
        private boolean browserErrorPage;
        private String browserErrorCode;
        private String visibleText;
        private boolean frameContext;
        private String documentId;
        private final Set<String> matchedSignatures = new LinkedHashSet<>();

        private Builder() {
        }

        /** @param value document URL @return this builder */
        public Builder documentUrl(String value) { documentUrl = value; return this; }

        /** @param value title @return this builder */
        public Builder title(String value) { title = value; return this; }

        /** @param value ready state @return this builder */
        public Builder readyState(String value) { readyState = value; return this; }

        /** @param value HTTP status, or a non-positive value for unknown @return this builder */
        public Builder httpStatus(int value) { httpStatus = value; return this; }

        /** @param value whether the document is a browser error page @return this builder */
        public Builder browserErrorPage(boolean value) { browserErrorPage = value; return this; }

        /** @param value browser error code @return this builder */
        public Builder browserErrorCode(String value) { browserErrorCode = value; return this; }

        /** @param value visible text excerpt @return this builder */
        public Builder visibleText(String value) { visibleText = value; return this; }

        /** @param value whether the probe ran in a frame @return this builder */
        public Builder frameContext(boolean value) { frameContext = value; return this; }

        /** @param value document identifier @return this builder */
        public Builder documentId(String value) { documentId = value; return this; }

        /** @param name signature whose selector matched @return this builder */
        public Builder matchedSignature(String name) {
            if (name != null && !name.isBlank()) matchedSignatures.add(name);
            return this;
        }

        /** @return the snapshot */
        public PageHealthSnapshot build() { return new PageHealthSnapshot(this); }
    }
}
