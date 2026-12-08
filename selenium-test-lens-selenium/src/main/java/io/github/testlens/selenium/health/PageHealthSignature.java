package io.github.testlens.selenium.health;

import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * Declarative description of an application-specific error page.
 *
 * <p>All configured conditions must match. Text conditions are case-insensitive and are checked against the
 * document title, URL and the first {@value PageHealthSnapshot#MAX_VISIBLE_TEXT} characters of visible text.
 * A selector condition matches only a visible element and is evaluated in the same browser call as the rest of
 * the probe, so signatures add no WebDriver commands.
 *
 * <pre>{@code
 * PageHealthSignature maintenance = PageHealthSignature.builder("checkout-maintenance")
 *         .category(PageHealthCategory.SERVICE_UNAVAILABLE)
 *         .visibleSelector("#maintenance-banner")
 *         .titleContains("Maintenance")
 *         .build();
 * }</pre>
 *
 * @since 0.6.0
 */
public final class PageHealthSignature {
    private final String name;
    private final PageHealthCategory category;
    private final PageHealthConfidence confidence;
    private final String visibleSelector;
    private final String titleContains;
    private final String textContains;
    private final String urlContains;
    private final int httpStatus;

    private PageHealthSignature(Builder builder) {
        this.name = builder.name;
        this.category = builder.category;
        this.confidence = builder.confidence;
        this.visibleSelector = builder.visibleSelector;
        this.titleContains = builder.titleContains;
        this.textContains = builder.textContains;
        this.urlContains = builder.urlContains;
        this.httpStatus = builder.httpStatus;
    }

    /**
     * Starts a signature definition.
     *
     * @param name unique, non-blank name shown in reports
     * @return a builder
     */
    public static Builder builder(String name) {
        return new Builder(name);
    }

    /** @return signature name */
    public String name() { return name; }

    /** @return category reported when the signature matches */
    public PageHealthCategory category() { return category; }

    /** @return confidence reported when the signature matches */
    public PageHealthConfidence confidence() { return confidence; }

    /** @return CSS selector of a visible element, or empty */
    public String visibleSelector() { return visibleSelector; }

    Optional<PageHealthDiagnosis> match(PageHealthSnapshot snapshot) {
        if (!visibleSelector.isEmpty() && !snapshot.matchedSignatures().contains(name)) return Optional.empty();
        if (!contains(snapshot.title(), titleContains)) return Optional.empty();
        if (!contains(snapshot.visibleText(), textContains)) return Optional.empty();
        if (!contains(snapshot.documentUrl(), urlContains)) return Optional.empty();
        if (httpStatus > 0 && snapshot.httpStatus().orElse(-1) != httpStatus) return Optional.empty();
        PageHealthSource source = !visibleSelector.isEmpty() ? PageHealthSource.DOM_SIGNATURE
                : !titleContains.isEmpty() ? PageHealthSource.PAGE_TITLE
                : !textContains.isEmpty() ? PageHealthSource.VISIBLE_TEXT
                : httpStatus > 0 ? PageHealthSource.MAIN_DOCUMENT_HTTP_STATUS
                : PageHealthSource.PAGE_TITLE;
        PageHealthDiagnosis.Builder diagnosis = PageHealthDiagnosis.unhealthy(category, confidence, source)
                .signature(name)
                .summary("Page matched the configured signature '" + name + "'");
        snapshot.httpStatus().ifPresent(diagnosis::httpStatus);
        return Optional.of(diagnosis.build());
    }

    private static boolean contains(String value, String expected) {
        return expected.isEmpty() || value.toLowerCase(Locale.ROOT).contains(expected);
    }

    /**
     * Builder for {@link PageHealthSignature}.
     *
     * @since 0.6.0
     */
    public static final class Builder {
        private final String name;
        private PageHealthCategory category = PageHealthCategory.CUSTOM_ERROR;
        private PageHealthConfidence confidence = PageHealthConfidence.HIGH;
        private String visibleSelector = "";
        private String titleContains = "";
        private String textContains = "";
        private String urlContains = "";
        private int httpStatus = -1;

        private Builder(String name) {
            if (name == null || name.isBlank()) throw new IllegalArgumentException("signature name must not be blank");
            this.name = name.trim();
        }

        /**
         * @param value reported category; defaults to {@link PageHealthCategory#CUSTOM_ERROR}
         * @return this builder
         */
        public Builder category(PageHealthCategory value) {
            category = Objects.requireNonNull(value, "category must not be null");
            return this;
        }

        /**
         * @param value reported confidence; defaults to {@link PageHealthConfidence#HIGH}
         * @return this builder
         */
        public Builder confidence(PageHealthConfidence value) {
            confidence = Objects.requireNonNull(value, "confidence must not be null");
            return this;
        }

        /**
         * @param cssSelector CSS selector of an element that must be present and visible
         * @return this builder
         */
        public Builder visibleSelector(String cssSelector) { visibleSelector = normalize(cssSelector, false); return this; }

        /**
         * @param value text the document title must contain
         * @return this builder
         */
        public Builder titleContains(String value) { titleContains = normalize(value, true); return this; }

        /**
         * @param value text the visible document text must contain
         * @return this builder
         */
        public Builder textContains(String value) { textContains = normalize(value, true); return this; }

        /**
         * @param value text the document URL must contain
         * @return this builder
         */
        public Builder urlContains(String value) { urlContains = normalize(value, true); return this; }

        /**
         * @param value HTTP status the current main document must have
         * @return this builder
         */
        public Builder httpStatus(int value) {
            if (value < 100 || value > 599) throw new IllegalArgumentException("HTTP status must be between 100 and 599");
            httpStatus = value;
            return this;
        }

        /** @return the signature */
        public PageHealthSignature build() {
            if (visibleSelector.isEmpty() && titleContains.isEmpty() && textContains.isEmpty()
                    && urlContains.isEmpty() && httpStatus < 0) {
                throw new IllegalStateException("signature '" + name + "' needs at least one condition");
            }
            return new PageHealthSignature(this);
        }

        private static String normalize(String value, boolean lowerCase) {
            if (value == null || value.isBlank()) return "";
            String trimmed = value.trim();
            return lowerCase ? trimmed.toLowerCase(Locale.ROOT) : trimmed;
        }
    }
}
