package io.github.testlens.selenium.network;

import io.github.testlens.core.redaction.PayloadRedactionRules;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Options for capturing request and response bodies through WebDriver BiDi data collectors. Capture is off unless a
 * direction is enabled here, and each direction is enabled on its own.
 *
 * <p>WebDriver BiDi has no URL filter for a data collector. While capture is enabled the browser therefore keeps the
 * body of every exchange in the collected browsing contexts, up to {@link #maxBodyBytes()} each, until Test Lens
 * releases it. The filters of this class decide which of those bodies Test Lens reads; every other body is released
 * in the browser as soon as its response completes and is never transferred to the test process.
 *
 * @since 0.8.0
 */
public final class NetworkBodyCaptureOptions {
    /** Default largest body, in bytes, that is read. */
    public static final long DEFAULT_MAX_BODY_BYTES = 256 * 1024L;
    /** Largest value WebDriver BiDi implementations accept for one collected body. */
    public static final long MAX_BODY_BYTES_LIMIT = 200_000_000L;
    /** Default total, in characters, of published body text kept for one diagnostics instance. */
    public static final long DEFAULT_MAX_TOTAL_EXPORTED_CHARS = 8 * 1024 * 1024L;
    /** Default largest published text, in characters, of one body. */
    public static final int DEFAULT_MAX_EXPORTED_BODY_CHARS = 64 * 1024;
    private static final List<String> DEFAULT_CONTENT_TYPES = List.of(
            "application/json", "+json", "text/plain", "application/x-www-form-urlencoded");
    private static final NetworkBodyCaptureOptions DISABLED = builder().build();

    private final boolean requestBodies;
    private final boolean responseBodies;
    private final boolean observedRequestsOnly;
    private final boolean exportBodies;
    private final String urlContains;
    private final Pattern urlPattern;
    private final Set<String> methods;
    private final List<String> contentTypes;
    private final List<String> browsingContexts;
    private final long maxBodyBytes;
    private final long maxTotalExportedChars;
    private final int maxExportedBodyChars;
    private final PayloadRedactionRules redaction;

    private NetworkBodyCaptureOptions(Builder builder) {
        this.requestBodies = builder.requestBodies;
        this.responseBodies = builder.responseBodies;
        this.observedRequestsOnly = builder.observedRequestsOnly;
        this.exportBodies = builder.exportBodies;
        this.urlContains = builder.urlContains;
        this.urlPattern = builder.urlPattern;
        this.methods = Set.copyOf(builder.methods);
        this.contentTypes = builder.contentTypes.isEmpty() ? DEFAULT_CONTENT_TYPES : List.copyOf(builder.contentTypes);
        this.browsingContexts = List.copyOf(builder.browsingContexts);
        this.maxBodyBytes = builder.maxBodyBytes;
        this.maxTotalExportedChars = builder.maxTotalExportedChars;
        this.maxExportedBodyChars = builder.maxExportedBodyChars;
        this.redaction = builder.redaction;
    }

    /** No body is captured. This is the default of {@link NetworkDiagnosticsOptions}. */
    public static NetworkBodyCaptureOptions disabled() {
        return DISABLED;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Whether request bodies are captured. */
    public boolean requestBodies() { return requestBodies; }

    /** Whether response bodies are captured. */
    public boolean responseBodies() { return responseBodies; }

    /** Whether any direction is captured. */
    public boolean enabled() { return requestBodies || responseBodies; }

    /** Whether a direction is captured. */
    public boolean captures(NetworkBodyDirection direction) {
        return direction == NetworkBodyDirection.REQUEST ? requestBodies : responseBodies;
    }

    /** Whether only the exchanges of an active {@link NetworkResponseObservation} are read. */
    public boolean observedRequestsOnly() { return observedRequestsOnly; }

    /** Whether redacted bodies are published in the network log, the trace and the report. */
    public boolean exportBodies() { return exportBodies; }

    /** The text a URL must contain; empty when it is not restricted. */
    public String urlContains() { return urlContains; }

    /** The pattern a URL must contain a match of; {@code null} when it is not restricted. */
    public Pattern urlPattern() { return urlPattern; }

    /** The HTTP methods, in upper case, that are captured; empty when every method is. */
    public Set<String> methods() { return methods; }

    /** The media types that are read as text. */
    public List<String> contentTypes() { return contentTypes; }

    /** The top-level browsing contexts the collector is limited to; empty for the whole session. */
    public List<String> browsingContexts() { return browsingContexts; }

    /** The largest body, in bytes, that is read. A larger one is reported as {@link NetworkBodyStatus#TOO_LARGE}. */
    public long maxBodyBytes() { return maxBodyBytes; }

    /** The total of published body text, in characters, kept for one diagnostics instance. */
    public long maxTotalExportedChars() { return maxTotalExportedChars; }

    /** The largest published text of one body, in characters; a longer one is cut and marked as truncated. */
    public int maxExportedBodyChars() { return maxExportedBodyChars; }

    /** The rules applied, with the central redaction policy, to a body before it is published. */
    public PayloadRedactionRules redaction() { return redaction; }

    boolean matchesUrl(String url) {
        String value = url == null ? "" : url;
        if (!urlContains.isEmpty() && !value.contains(urlContains)) return false;
        return urlPattern == null || urlPattern.matcher(value).find();
    }

    boolean matchesMethod(String method) {
        return methods.isEmpty() || methods.contains(method == null ? "" : method.toUpperCase(Locale.ROOT));
    }

    /** Whether the declared media type is one this configuration reads as text. An undeclared type is not. */
    boolean readable(String contentType) {
        String value = mediaType(contentType);
        if (value.isEmpty()) return false;
        for (String accepted : contentTypes) {
            if (accepted.startsWith("+") ? value.endsWith(accepted)
                    : accepted.endsWith("/") ? value.startsWith(accepted) : value.equals(accepted)) return true;
        }
        return false;
    }

    static String mediaType(String contentType) {
        String value = contentType == null ? "" : contentType;
        int parameters = value.indexOf(';');
        if (parameters >= 0) value = value.substring(0, parameters);
        return value.trim().toLowerCase(Locale.ROOT);
    }

    /** @since 0.8.0 */
    public static final class Builder {
        private boolean requestBodies;
        private boolean responseBodies;
        private boolean observedRequestsOnly;
        private boolean exportBodies = true;
        private String urlContains = "";
        private Pattern urlPattern;
        private final Set<String> methods = new LinkedHashSet<>();
        private final List<String> contentTypes = new ArrayList<>();
        private final List<String> browsingContexts = new ArrayList<>();
        private long maxBodyBytes = DEFAULT_MAX_BODY_BYTES;
        private long maxTotalExportedChars = DEFAULT_MAX_TOTAL_EXPORTED_CHARS;
        private int maxExportedBodyChars = DEFAULT_MAX_EXPORTED_BODY_CHARS;
        private PayloadRedactionRules redaction = PayloadRedactionRules.defaults();

        private Builder() {}

        /** Captures request bodies. Off by default. */
        public Builder captureRequestBodies(boolean value) {
            requestBodies = value;
            return this;
        }

        /** Captures response bodies. Off by default. */
        public Builder captureResponseBodies(boolean value) {
            responseBodies = value;
            return this;
        }

        /**
         * Reads only the bodies of exchanges that an active {@link NetworkResponseObservation} is waiting for. Nothing
         * else is transferred to the test process or published.
         */
        public Builder observedRequestsOnly(boolean value) {
            observedRequestsOnly = value;
            return this;
        }

        /**
         * Publishes redacted bodies in the network log, the trace and the report; on by default. When it is off,
         * a body is available to the assertions of an observation and reported everywhere else as
         * {@link NetworkBodyStatus#WITHHELD}.
         */
        public Builder exportBodies(boolean value) {
            exportBodies = value;
            return this;
        }

        /** Reads bodies only of exchanges whose URL contains this text; {@code null} or empty removes the filter. */
        public Builder urlContains(String value) {
            urlContains = value == null ? "" : value;
            return this;
        }

        /** Reads bodies only of exchanges whose URL contains a match; {@code null} or empty removes the filter. */
        public Builder urlRegex(String regex) {
            urlPattern = regex == null || regex.isEmpty() ? null : Pattern.compile(regex);
            return this;
        }

        /** Reads bodies only of exchanges with one of these HTTP methods. */
        public Builder methods(String... values) {
            methods.clear();
            for (String value : values) {
                if (value == null || value.isBlank()) throw new IllegalArgumentException("method must not be blank");
                methods.add(value.trim().toUpperCase(Locale.ROOT));
            }
            return this;
        }

        /**
         * Replaces the media types that are read as text. An entry is a full type such as {@code application/xml},
         * a suffix such as {@code +json}, or a prefix that ends with a slash such as {@code text/}. The default is
         * JSON, {@code text/plain} and form encoded content; a body of any other type is reported as
         * {@link NetworkBodyStatus#UNSUPPORTED_FORMAT}.
         */
        public Builder contentTypes(String... values) {
            contentTypes.clear();
            for (String value : values) {
                if (value == null || value.isBlank()) throw new IllegalArgumentException("content type must not be blank");
                contentTypes.add(value.trim().toLowerCase(Locale.ROOT));
            }
            return this;
        }

        /** Limits the data collector to these top-level browsing contexts, as WebDriver BiDi names them. */
        public Builder browsingContexts(String... values) {
            browsingContexts.clear();
            for (String value : values) {
                if (value == null || value.isBlank()) throw new IllegalArgumentException("browsing context must not be blank");
                browsingContexts.add(value);
            }
            return this;
        }

        /** Sets the largest body that is read, from 1 to {@link #MAX_BODY_BYTES_LIMIT} bytes. */
        public Builder maxBodyBytes(long value) {
            if (value < 1 || value > MAX_BODY_BYTES_LIMIT) {
                throw new IllegalArgumentException("maxBodyBytes must be between 1 and " + MAX_BODY_BYTES_LIMIT);
            }
            maxBodyBytes = value;
            return this;
        }

        /** Sets the total of published body text kept for one diagnostics instance, in characters. */
        public Builder maxTotalExportedChars(long value) {
            if (value < 0) throw new IllegalArgumentException("maxTotalExportedChars must not be negative");
            maxTotalExportedChars = value;
            return this;
        }

        /** Sets the largest published text of one body, in characters. */
        public Builder maxExportedBodyChars(int value) {
            if (value < 1) throw new IllegalArgumentException("maxExportedBodyChars must be positive");
            maxExportedBodyChars = value;
            return this;
        }

        /** Sets the body rules; {@code null} restores {@link PayloadRedactionRules#defaults()}. */
        public Builder redaction(PayloadRedactionRules value) {
            redaction = value == null ? PayloadRedactionRules.defaults() : value;
            return this;
        }

        public NetworkBodyCaptureOptions build() {
            return new NetworkBodyCaptureOptions(this);
        }
    }
}
