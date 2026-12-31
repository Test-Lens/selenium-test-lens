package io.github.testlens.selenium.network;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Selects the request whose response an observation waits for. Every condition that is set must hold; a criteria
 * without conditions selects any request. The URL conditions are compared with the URL the browser requested, before
 * redaction.
 *
 * @since 0.8.0
 */
public final class NetworkRequestCriteria {
    private final String method;
    private final String urlContains;
    private final String exactUrl;
    private final Pattern urlPattern;
    private final String browsingContext;

    private NetworkRequestCriteria(Builder builder) {
        this.method = builder.method;
        this.urlContains = builder.urlContains;
        this.exactUrl = builder.exactUrl;
        this.urlPattern = builder.urlPattern;
        this.browsingContext = builder.browsingContext;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** A request with this HTTP method whose URL contains the text. */
    public static NetworkRequestCriteria of(String method, String urlContains) {
        return builder().method(method).urlContains(urlContains).build();
    }

    /** The HTTP method in upper case; empty when any method matches. */
    public String method() { return method; }

    /** The text the URL must contain; empty when it is not restricted. */
    public String urlContains() { return urlContains; }

    /** The URL the request must have; empty when it is not restricted. */
    public String exactUrl() { return exactUrl; }

    /** The pattern the URL must contain a match of; {@code null} when it is not restricted. */
    public Pattern urlPattern() { return urlPattern; }

    /** The WebDriver BiDi browsing context the request must belong to; empty when any context matches. */
    public String browsingContext() { return browsingContext; }

    boolean matches(String requestMethod, String url, String context) {
        if (!method.isEmpty() && !method.equalsIgnoreCase(requestMethod == null ? "" : requestMethod)) return false;
        String value = url == null ? "" : url;
        if (!exactUrl.isEmpty() && !exactUrl.equals(value)) return false;
        if (!urlContains.isEmpty() && !value.contains(urlContains)) return false;
        if (urlPattern != null && !urlPattern.matcher(value).find()) return false;
        return browsingContext.isEmpty() || browsingContext.equals(context == null ? "" : context);
    }

    /** The conditions in words, for a message. */
    public String describe() {
        StringBuilder out = new StringBuilder(method.isEmpty() ? "any method" : method);
        if (!exactUrl.isEmpty()) out.append(" url=").append(exactUrl);
        if (!urlContains.isEmpty()) out.append(" urlContains=").append(urlContains);
        if (urlPattern != null) out.append(" urlRegex=").append(urlPattern.pattern());
        if (!browsingContext.isEmpty()) out.append(" context=").append(browsingContext);
        return out.toString();
    }

    @Override
    public String toString() {
        return "NetworkRequestCriteria[" + describe() + "]";
    }

    /** @since 0.8.0 */
    public static final class Builder {
        private String method = "";
        private String urlContains = "";
        private String exactUrl = "";
        private Pattern urlPattern;
        private String browsingContext = "";

        private Builder() {}

        /** Requires the HTTP method; {@code null} or blank accepts any. */
        public Builder method(String value) {
            method = value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
            return this;
        }

        /** Requires the URL to contain the text. */
        public Builder urlContains(String value) {
            urlContains = value == null ? "" : value;
            return this;
        }

        /** Requires the URL to be exactly this one, including its query. */
        public Builder exactUrl(String value) {
            exactUrl = value == null ? "" : value;
            return this;
        }

        /** Requires the URL to contain a match of the regular expression. */
        public Builder urlRegex(String regex) {
            urlPattern = regex == null || regex.isEmpty() ? null : Pattern.compile(regex);
            return this;
        }

        /** Requires the request to come from this browsing context, as WebDriver BiDi names it. */
        public Builder browsingContext(String value) {
            browsingContext = value == null ? "" : value;
            return this;
        }

        public NetworkRequestCriteria build() {
            return new NetworkRequestCriteria(this);
        }
    }
}
