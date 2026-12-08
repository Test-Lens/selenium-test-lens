package io.github.testlens.selenium.health;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

/**
 * Immutable result of a page health inspection.
 *
 * <p>The URL and title are sanitized before a diagnosis leaves the guard: the query string, fragment and user
 * information are removed and the configured redaction policy is applied. Values that were not observed are empty;
 * in particular the HTTP status is present only when the browser reported the status of the current main document.
 *
 * @since 0.6.0
 */
public final class PageHealthDiagnosis {
    private final PageHealthState state;
    private final PageHealthCategory category;
    private final PageHealthConfidence confidence;
    private final PageHealthSource source;
    private final int httpStatus;
    private final String browserErrorCode;
    private final String signature;
    private final String summary;
    private final String url;
    private final String title;
    private final String documentId;
    private final boolean frameContext;
    private final String detector;
    private final Instant detectedAt;
    private final List<String> supportingSignals;

    private PageHealthDiagnosis(Builder builder) {
        this.state = builder.state;
        this.category = builder.category;
        this.confidence = builder.confidence;
        this.source = builder.source;
        this.httpStatus = builder.httpStatus;
        this.browserErrorCode = text(builder.browserErrorCode);
        this.signature = text(builder.signature);
        this.summary = text(builder.summary);
        this.url = text(builder.url);
        this.title = text(builder.title);
        this.documentId = text(builder.documentId);
        this.frameContext = builder.frameContext;
        this.detector = text(builder.detector);
        this.detectedAt = builder.detectedAt == null ? Instant.now() : builder.detectedAt;
        this.supportingSignals = Collections.unmodifiableList(new ArrayList<>(builder.supportingSignals));
    }

    /**
     * Creates a builder for an unhealthy diagnosis, typically from a custom {@link PageHealthDetector}.
     *
     * @param category detected category
     * @param confidence confidence of the evidence
     * @param source kind of evidence
     * @return a builder
     */
    public static Builder unhealthy(PageHealthCategory category, PageHealthConfidence confidence,
                                    PageHealthSource source) {
        Builder builder = new Builder(PageHealthState.UNHEALTHY);
        builder.category = Objects.requireNonNull(category, "category must not be null");
        builder.confidence = Objects.requireNonNull(confidence, "confidence must not be null");
        builder.source = Objects.requireNonNull(source, "source must not be null");
        return builder;
    }

    /**
     * Creates a healthy diagnosis.
     *
     * @return a healthy diagnosis with the current time
     */
    public static PageHealthDiagnosis healthy() {
        return new Builder(PageHealthState.HEALTHY).summary("No page health failure detected").build();
    }

    /**
     * Creates a diagnosis for a page that could not be inspected.
     *
     * @param reason short reason, without page content
     * @return an unknown diagnosis
     */
    public static PageHealthDiagnosis unknown(String reason) {
        return new Builder(PageHealthState.UNKNOWN).summary(reason == null ? "Page health unknown" : reason).build();
    }

    /** @return health state */
    public PageHealthState state() { return state; }

    /** @return {@code true} only for {@link PageHealthState#HEALTHY}; {@code UNKNOWN} is not healthy */
    public boolean isHealthy() { return state == PageHealthState.HEALTHY; }

    /** @return {@code true} for {@link PageHealthState#UNHEALTHY} */
    public boolean isUnhealthy() { return state == PageHealthState.UNHEALTHY; }

    /** @return category, or {@code null} unless unhealthy */
    public PageHealthCategory category() { return category; }

    /** @return confidence, or {@code null} unless unhealthy */
    public PageHealthConfidence confidence() { return confidence; }

    /** @return evidence source, or {@code null} unless unhealthy */
    public PageHealthSource source() { return source; }

    /** @return HTTP status of the current main document when the browser reported it */
    public OptionalInt httpStatus() { return httpStatus > 0 ? OptionalInt.of(httpStatus) : OptionalInt.empty(); }

    /** @return browser error code such as {@code ERR_NAME_NOT_RESOLVED} or {@code dnsNotFound}, or empty */
    public String browserErrorCode() { return browserErrorCode; }

    /** @return name of the matched signature or rule, or empty */
    public String signature() { return signature; }

    /** @return one-line human-readable summary */
    public String summary() { return summary; }

    /** @return sanitized URL of the inspected document, or empty */
    public String url() { return url; }

    /** @return sanitized and shortened document title, or empty */
    public String title() { return title; }

    /** @return opaque identifier of the inspected document, or empty */
    public String documentId() { return documentId; }

    /** @return {@code true} when the inspected context was a frame selected by the test, not the top document */
    public boolean frameContext() { return frameContext; }

    /** @return name of the detector that produced the diagnosis, or empty */
    public String detector() { return detector; }

    /** @return time of the inspection */
    public Instant detectedAt() { return detectedAt; }

    /** @return further independent signals that support the diagnosis, without page content */
    public List<String> supportingSignals() { return supportingSignals; }

    /**
     * Returns a copy with another HTTP status, summary or document context. Used by the guard to attach context.
     *
     * @return a builder initialized from this diagnosis
     */
    public Builder toBuilder() {
        Builder builder = new Builder(state);
        builder.category = category;
        builder.confidence = confidence;
        builder.source = source;
        builder.httpStatus = httpStatus;
        builder.browserErrorCode = browserErrorCode;
        builder.signature = signature;
        builder.summary = summary;
        builder.url = url;
        builder.title = title;
        builder.documentId = documentId;
        builder.frameContext = frameContext;
        builder.detector = detector;
        builder.detectedAt = detectedAt;
        builder.supportingSignals.addAll(supportingSignals);
        return builder;
    }

    /**
     * Returns a multi-line description with the observed values only.
     *
     * @return description suitable for exception messages and reports
     */
    public String describe() {
        StringBuilder text = new StringBuilder();
        text.append("State: ").append(state);
        if (category != null) text.append("\nCategory: ").append(category);
        if (confidence != null) text.append("\nConfidence: ").append(confidence);
        if (httpStatus > 0) text.append("\nHTTP status: ").append(httpStatus);
        if (!browserErrorCode.isEmpty()) text.append("\nBrowser error code: ").append(browserErrorCode);
        if (!signature.isEmpty()) text.append("\nDetected signature: ").append(signature);
        if (source != null) text.append("\nDetection source: ").append(source);
        if (!url.isEmpty()) text.append("\nURL: ").append(url);
        if (!title.isEmpty()) text.append("\nPage title: ").append(title);
        if (frameContext) text.append("\nScope: current frame");
        if (!summary.isEmpty()) text.append("\nSummary: ").append(summary);
        return text.toString();
    }

    @Override
    public String toString() {
        return "PageHealthDiagnosis{" + describe().replace('\n', ',').replace(": ", "=") + "}";
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }

    /**
     * Builder for {@link PageHealthDiagnosis}.
     *
     * @since 0.6.0
     */
    public static final class Builder {
        private final PageHealthState state;
        private PageHealthCategory category;
        private PageHealthConfidence confidence;
        private PageHealthSource source;
        private int httpStatus = -1;
        private String browserErrorCode;
        private String signature;
        private String summary;
        private String url;
        private String title;
        private String documentId;
        private boolean frameContext;
        private String detector;
        private Instant detectedAt;
        private final List<String> supportingSignals = new ArrayList<>();

        private Builder(PageHealthState state) {
            this.state = state;
        }

        /**
         * Sets the HTTP status. Set it only from a status the browser reported, never from page text.
         *
         * @param value HTTP status, or a non-positive value for unknown
         * @return this builder
         */
        public Builder httpStatus(int value) { httpStatus = value; return this; }

        /**
         * @param value browser error code
         * @return this builder
         */
        public Builder browserErrorCode(String value) { browserErrorCode = value; return this; }

        /**
         * @param value matched signature or rule name
         * @return this builder
         */
        public Builder signature(String value) { signature = value; return this; }

        /**
         * @param value one-line summary without page content or secrets
         * @return this builder
         */
        public Builder summary(String value) { summary = value; return this; }

        /**
         * @param value additional supporting signal without page content
         * @return this builder
         */
        public Builder supportingSignal(String value) {
            if (value != null && !value.isBlank() && !supportingSignals.contains(value)) supportingSignals.add(value);
            return this;
        }

        Builder url(String value) { url = value; return this; }

        Builder title(String value) { title = value; return this; }

        Builder documentId(String value) { documentId = value; return this; }

        Builder frameContext(boolean value) { frameContext = value; return this; }

        Builder detector(String value) { detector = value; return this; }

        Builder detectedAt(Instant value) { detectedAt = value; return this; }

        /** @return the diagnosis */
        public PageHealthDiagnosis build() { return new PageHealthDiagnosis(this); }
    }
}
