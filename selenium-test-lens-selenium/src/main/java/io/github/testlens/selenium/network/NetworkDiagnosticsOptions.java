package io.github.testlens.selenium.network;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

/** Options for bounded manual or WebDriver BiDi network diagnostics collection. */
public final class NetworkDiagnosticsOptions {
    /** Default maximum number of captured request, response, and fetch-error events. */
    public static final int DEFAULT_MAX_CAPTURED_EVENTS = 10_000;
    /**
     * Largest accepted value of {@link Builder#maxStartAttempts(int)}.
     *
     * @since 0.7.1
     */
    public static final int MAX_START_ATTEMPTS = 3;

    private final NetworkCaptureMode captureMode;
    private final boolean includeHeaders;
    private final boolean maskSensitiveHeaders;
    private final int failedStatusThreshold;
    private final List<Pattern> ignoredUrlPatterns;
    private final int maxCapturedEvents;
    private final NetworkHudFilter hudFilter;
    private final NetworkCaptureAvailability availability;
    private final int maxStartAttempts;
    private final NetworkBodyCaptureOptions bodyCapture;
    private final boolean includeQueryParameters;

    private NetworkDiagnosticsOptions(Builder builder) {
        this.captureMode = builder.captureMode == null ? NetworkCaptureMode.MANUAL : builder.captureMode;
        this.includeHeaders = builder.includeHeaders;
        this.maskSensitiveHeaders = builder.maskSensitiveHeaders;
        this.failedStatusThreshold = builder.failedStatusThreshold <= 0 ? 400 : builder.failedStatusThreshold;
        this.ignoredUrlPatterns = Collections.unmodifiableList(new ArrayList<>(builder.ignoredUrlPatterns));
        this.maxCapturedEvents = builder.maxCapturedEvents;
        this.hudFilter = builder.hudFilter == null ? NetworkHudFilter.defaults() : builder.hudFilter;
        this.availability = builder.availability == null ? NetworkCaptureAvailability.OPTIONAL : builder.availability;
        this.maxStartAttempts = builder.maxStartAttempts;
        this.bodyCapture = builder.bodyCapture == null ? NetworkBodyCaptureOptions.disabled() : builder.bodyCapture;
        this.includeQueryParameters = builder.includeQueryParameters;
    }

    public static NetworkDiagnosticsOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public NetworkCaptureMode captureMode() {
        return captureMode;
    }

    public boolean includeHeaders() {
        return includeHeaders;
    }

    public boolean maskSensitiveHeaders() {
        return maskSensitiveHeaders;
    }

    public int failedStatusThreshold() {
        return failedStatusThreshold;
    }

    public List<Pattern> ignoredUrlPatterns() {
        return ignoredUrlPatterns;
    }

    /** Maximum captured events retained before later events are counted as dropped. */
    public int maxCapturedEvents() {
        return maxCapturedEvents;
    }

    /** Presentation-only rules for raw network entries shown in the HUD. */
    public NetworkHudFilter hudFilter() { return hudFilter; }

    /**
     * What happens when the requested capture cannot be provided. The default is
     * {@link NetworkCaptureAvailability#OPTIONAL}, which is the behavior of 0.7.0.
     *
     * @since 0.7.1
     */
    public NetworkCaptureAvailability availability() { return availability; }

    /**
     * How many times a start may try to open the browser capture before it is reported as failed. The default is
     * {@code 1}: one attempt and no retry, as in 0.7.0.
     *
     * @since 0.7.1
     */
    public int maxStartAttempts() { return maxStartAttempts; }

    /**
     * Which request and response bodies are captured through WebDriver BiDi data collectors. The default captures
     * none.
     *
     * @since 0.8.0
     */
    public NetworkBodyCaptureOptions bodyCapture() { return bodyCapture; }

    /**
     * Whether the report shows the redacted values of query parameters next to their names. The default shows the
     * names only.
     *
     * @since 0.8.0
     */
    public boolean includeQueryParameters() { return includeQueryParameters; }

    public boolean isIgnored(String url) {
        String safe = url == null ? "" : url;
        return ignoredUrlPatterns.stream().anyMatch(pattern -> pattern.matcher(safe).matches());
    }

    public static final class Builder {
        private NetworkCaptureMode captureMode = NetworkCaptureMode.MANUAL;
        private boolean includeHeaders;
        private boolean maskSensitiveHeaders = true;
        private int failedStatusThreshold = 400;
        private final List<Pattern> ignoredUrlPatterns = new ArrayList<>();
        private int maxCapturedEvents = DEFAULT_MAX_CAPTURED_EVENTS;
        private NetworkHudFilter hudFilter = NetworkHudFilter.defaults();
        private NetworkCaptureAvailability availability = NetworkCaptureAvailability.OPTIONAL;
        private int maxStartAttempts = 1;
        private NetworkBodyCaptureOptions bodyCapture = NetworkBodyCaptureOptions.disabled();
        private boolean includeQueryParameters;

        private Builder() {}

        public Builder captureMode(NetworkCaptureMode captureMode) {
            this.captureMode = captureMode;
            return this;
        }

        public Builder includeHeaders(boolean includeHeaders) {
            this.includeHeaders = includeHeaders;
            return this;
        }

        public Builder maskSensitiveHeaders(boolean maskSensitiveHeaders) {
            this.maskSensitiveHeaders = maskSensitiveHeaders;
            return this;
        }

        public Builder failedStatusThreshold(int failedStatusThreshold) {
            this.failedStatusThreshold = failedStatusThreshold;
            return this;
        }

        public Builder ignoreUrlPattern(String pattern) {
            if (pattern != null && !pattern.isBlank()) {
                ignoredUrlPatterns.add(Pattern.compile(pattern));
            }
            return this;
        }

        /** Sets the positive per-diagnostics event retention limit. */
        public Builder maxCapturedEvents(int value) {
            if (value <= 0) {
                throw new IllegalArgumentException("maxCapturedEvents must be positive");
            }
            this.maxCapturedEvents = value;
            return this;
        }

        /** Sets HUD-only filtering; {@code null} restores {@link NetworkHudFilter#defaults()}. */
        public Builder hudFilter(NetworkHudFilter value) {
            this.hudFilter = value == null ? NetworkHudFilter.defaults() : value;
            return this;
        }

        /**
         * Sets whether an unavailable capture is an error ({@link NetworkCaptureAvailability#REQUIRED}) or a reported
         * condition the test continues with ({@link NetworkCaptureAvailability#OPTIONAL}, the default). {@code null}
         * restores the default. The policy does not depend on {@code ObservabilityMode} and never selects another
         * capture source.
         *
         * @since 0.7.1
         */
        public Builder availability(NetworkCaptureAvailability value) {
            this.availability = value == null ? NetworkCaptureAvailability.OPTIONAL : value;
            return this;
        }

        /**
         * Allows a start to open the browser capture again after a transient failure, such as a BiDi command that
         * timed out or a remote endpoint that could not be reached. Every failed attempt releases its listeners and
         * the connection it created before the next one begins. Failures that another attempt cannot change, such as
         * an unsupported session or an incompatible Selenium version, are never retried. Accepts {@code 1} to
         * {@link #MAX_START_ATTEMPTS}; the default {@code 1} does not retry.
         *
         * @since 0.7.1
         */
        public Builder maxStartAttempts(int value) {
            if (value < 1 || value > MAX_START_ATTEMPTS) {
                throw new IllegalArgumentException("maxStartAttempts must be between 1 and " + MAX_START_ATTEMPTS);
            }
            this.maxStartAttempts = value;
            return this;
        }

        /**
         * Enables capture of request bodies, response bodies or both through WebDriver BiDi data collectors, in
         * {@link NetworkCaptureMode#BIDI} and {@link NetworkCaptureMode#AUTO}. {@code null} restores the default,
         * which captures no body. No other technology is used: when the browser or the remote end has no data
         * collectors, {@link NetworkDiagnostics#bodyCapture()} says so and every body is reported as unavailable.
         *
         * @since 0.8.0
         */
        public Builder bodyCapture(NetworkBodyCaptureOptions value) {
            this.bodyCapture = value == null ? NetworkBodyCaptureOptions.disabled() : value;
            return this;
        }

        /**
         * Shows the redacted values of query parameters in the report. Off by default: the report then lists the
         * names of the parameters and says that their values were not recorded.
         *
         * @since 0.8.0
         */
        public Builder includeQueryParameters(boolean value) {
            this.includeQueryParameters = value;
            return this;
        }

        public NetworkDiagnosticsOptions build() {
            return new NetworkDiagnosticsOptions(this);
        }
    }
}

