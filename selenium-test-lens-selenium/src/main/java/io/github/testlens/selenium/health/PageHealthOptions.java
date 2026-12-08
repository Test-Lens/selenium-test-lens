package io.github.testlens.selenium.health;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * Configuration of the automatic Page Health Guard, set through
 * {@code TestLensOptions.builder().pageHealth(...)}.
 *
 * <p>Defaults: mode {@link PageHealthMode#FAIL_FAST}; each category uses its
 * {@link PageHealthCategory#defaultPolicy() default policy} (fail-fast for network, TLS, browser, session and 5xx
 * failures; report-only for 4xx, 429 and application error signatures); fail-fast requires at least
 * {@link PageHealthConfidence#HIGH} confidence; at most one probe per second and eight probes per operation;
 * generic application error signatures disabled.
 *
 * @since 0.6.0
 */
public final class PageHealthOptions {
    /** Name of the built-in detector for internal browser error pages. */
    public static final String BROWSER_ERROR_PAGE_DETECTOR = "browser-error-page";
    /** Name of the built-in detector for the HTTP status of the main document. */
    public static final String MAIN_DOCUMENT_STATUS_DETECTOR = "main-document-status";
    /** Name of the built-in detector for standard proxy, gateway and CDN error pages. */
    public static final String INFRASTRUCTURE_SIGNATURES_DETECTOR = "infrastructure-signatures";
    /** Name of the optional built-in detector for generic application error pages. */
    public static final String APPLICATION_SIGNATURES_DETECTOR = "application-signatures";

    private static final Duration MIN_PROBE_INTERVAL = Duration.ofMillis(50);

    private final PageHealthMode mode;
    private final Map<PageHealthCategory, PageHealthPolicy> categoryPolicies;
    private final Map<Integer, PageHealthPolicy> statusPolicies;
    private final PageHealthConfidence failFastConfidence;
    private final Duration probeInterval;
    private final int maxProbesPerOperation;
    private final List<String> ignoredUrls;
    private final List<PageHealthSignature> signatures;
    private final List<PageHealthDetector> detectors;
    private final Set<String> disabledDetectors;
    private final boolean applicationErrorSignatures;

    private PageHealthOptions(Builder builder) {
        this.mode = builder.mode;
        this.categoryPolicies = Collections.unmodifiableMap(new EnumMap<>(builder.categoryPolicies));
        this.statusPolicies = Collections.unmodifiableMap(new TreeMap<>(builder.statusPolicies));
        this.failFastConfidence = builder.failFastConfidence;
        this.probeInterval = builder.probeInterval;
        this.maxProbesPerOperation = builder.maxProbesPerOperation;
        this.ignoredUrls = List.copyOf(builder.ignoredUrls);
        this.signatures = List.copyOf(builder.signatures);
        this.detectors = List.copyOf(builder.detectors);
        this.disabledDetectors = Collections.unmodifiableSet(new LinkedHashSet<>(builder.disabledDetectors));
        this.applicationErrorSignatures = builder.applicationErrorSignatures;
    }

    /** @return default options, with the guard active in fail-fast mode */
    public static PageHealthOptions defaults() { return builder().build(); }

    /** @return options that disable all automatic probes and page health events */
    public static PageHealthOptions disabled() { return builder().mode(PageHealthMode.DISABLED).build(); }

    /** @return a builder with default values */
    public static Builder builder() { return new Builder(); }

    /** @return a builder initialized with these options */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.mode = mode;
        builder.categoryPolicies.putAll(categoryPolicies);
        builder.statusPolicies.putAll(statusPolicies);
        builder.failFastConfidence = failFastConfidence;
        builder.probeInterval = probeInterval;
        builder.maxProbesPerOperation = maxProbesPerOperation;
        builder.ignoredUrls.addAll(ignoredUrls);
        builder.signatures.addAll(signatures);
        builder.detectors.addAll(detectors);
        builder.disabledDetectors.addAll(disabledDetectors);
        builder.applicationErrorSignatures = applicationErrorSignatures;
        return builder;
    }

    /** @return global mode */
    public PageHealthMode mode() { return mode; }

    /** @return explicitly configured category policies */
    public Map<PageHealthCategory, PageHealthPolicy> categoryPolicies() { return categoryPolicies; }

    /** @return explicitly configured HTTP status policies */
    public Map<Integer, PageHealthPolicy> statusPolicies() { return statusPolicies; }

    /** @return minimum confidence required for fail-fast */
    public PageHealthConfidence failFastConfidence() { return failFastConfidence; }

    /** @return minimum time between two automatic probes of the same Lens session */
    public Duration probeInterval() { return probeInterval; }

    /** @return maximum number of automatic probes during one Lens operation */
    public int maxProbesPerOperation() { return maxProbesPerOperation; }

    /** @return URL fragments for which detected failures are ignored */
    public List<String> ignoredUrls() { return ignoredUrls; }

    /** @return custom signatures */
    public List<PageHealthSignature> signatures() { return signatures; }

    /** @return custom detectors */
    public List<PageHealthDetector> detectors() { return detectors; }

    /** @return names of disabled built-in or custom detectors */
    public Set<String> disabledDetectors() { return disabledDetectors; }

    /** @return whether generic application error signatures such as the Spring Whitelabel page are enabled */
    public boolean applicationErrorSignatures() { return applicationErrorSignatures; }

    /**
     * Resolves the configured policy for a category and HTTP status, before mode and confidence are applied.
     *
     * @param category detected category
     * @param httpStatus main-document status, or a non-positive value when unknown
     * @return the policy configured for the status, otherwise for the category, otherwise the category default
     */
    public PageHealthPolicy policyFor(PageHealthCategory category, int httpStatus) {
        if (httpStatus > 0 && statusPolicies.containsKey(httpStatus)) return statusPolicies.get(httpStatus);
        PageHealthPolicy configured = categoryPolicies.get(category);
        return configured != null ? configured : category.defaultPolicy();
    }

    boolean detectorEnabled(String name) {
        return name == null || !disabledDetectors.contains(name);
    }

    /**
     * Builder for {@link PageHealthOptions}.
     *
     * @since 0.6.0
     */
    public static final class Builder {
        private PageHealthMode mode = PageHealthMode.FAIL_FAST;
        private final Map<PageHealthCategory, PageHealthPolicy> categoryPolicies = new EnumMap<>(PageHealthCategory.class);
        private final Map<Integer, PageHealthPolicy> statusPolicies = new TreeMap<>();
        private PageHealthConfidence failFastConfidence = PageHealthConfidence.HIGH;
        private Duration probeInterval = Duration.ofSeconds(1);
        private int maxProbesPerOperation = 8;
        private final List<String> ignoredUrls = new ArrayList<>();
        private final List<PageHealthSignature> signatures = new ArrayList<>();
        private final List<PageHealthDetector> detectors = new ArrayList<>();
        private final Set<String> disabledDetectors = new LinkedHashSet<>();
        private boolean applicationErrorSignatures;

        private Builder() {
        }

        /** @param value global mode @return this builder */
        public Builder mode(PageHealthMode value) {
            mode = Objects.requireNonNull(value, "mode must not be null");
            return this;
        }

        /** @param category category @param policy policy for the category @return this builder */
        public Builder policy(PageHealthCategory category, PageHealthPolicy policy) {
            categoryPolicies.put(Objects.requireNonNull(category, "category must not be null"),
                    Objects.requireNonNull(policy, "policy must not be null"));
            return this;
        }

        /**
         * Sets the policy for an HTTP status of the main document. Status policies take precedence over category
         * policies.
         *
         * @param status HTTP status between 400 and 599
         * @param policy policy for the status
         * @return this builder
         */
        public Builder httpStatusPolicy(int status, PageHealthPolicy policy) {
            if (status < 400 || status > 599) throw new IllegalArgumentException("HTTP status must be between 400 and 599");
            statusPolicies.put(status, Objects.requireNonNull(policy, "policy must not be null"));
            return this;
        }

        /** @param value minimum confidence for fail-fast; weaker diagnoses are reported only @return this builder */
        public Builder failFastConfidence(PageHealthConfidence value) {
            failFastConfidence = Objects.requireNonNull(value, "failFastConfidence must not be null");
            return this;
        }

        /** @param value minimum interval between automatic probes, at least 50 ms @return this builder */
        public Builder probeInterval(Duration value) {
            Objects.requireNonNull(value, "probeInterval must not be null");
            probeInterval = value.compareTo(MIN_PROBE_INTERVAL) < 0 ? MIN_PROBE_INTERVAL : value;
            return this;
        }

        /** @param value maximum automatic probes during one operation, at least 1 @return this builder */
        public Builder maxProbesPerOperation(int value) {
            if (value < 1) throw new IllegalArgumentException("maxProbesPerOperation must be at least 1");
            maxProbesPerOperation = value;
            return this;
        }

        /** @param urlFragment URL text for which failures are ignored, for example a known error test page @return this builder */
        public Builder ignoreUrl(String urlFragment) {
            if (urlFragment != null && !urlFragment.isBlank()) ignoredUrls.add(urlFragment.trim());
            return this;
        }

        /** @param value custom signature @return this builder */
        public Builder signature(PageHealthSignature value) {
            signatures.add(Objects.requireNonNull(value, "signature must not be null"));
            return this;
        }

        /** @param value custom detector @return this builder */
        public Builder detector(PageHealthDetector value) {
            detectors.add(Objects.requireNonNull(value, "detector must not be null"));
            return this;
        }

        /** @param name built-in or custom detector name to disable @return this builder */
        public Builder disableDetector(String name) {
            if (name != null && !name.isBlank()) disabledDetectors.add(name.trim());
            return this;
        }

        /** @param value enables generic application error signatures (reported only by default) @return this builder */
        public Builder applicationErrorSignatures(boolean value) {
            applicationErrorSignatures = value;
            return this;
        }

        /** @return the options */
        public PageHealthOptions build() { return new PageHealthOptions(this); }
    }
}
