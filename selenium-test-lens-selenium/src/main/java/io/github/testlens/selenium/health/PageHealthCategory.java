package io.github.testlens.selenium.health;

/**
 * Classification of an unhealthy page. Each category has a default policy that applies when the
 * {@link PageHealthOptions} do not configure another one.
 *
 * @since 0.6.0
 */
public enum PageHealthCategory {
    /** The host name could not be resolved. */
    DNS_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The browser has no usable network, or the network changed during navigation. */
    NETWORK_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The connection was refused, reset, closed or returned an empty response. */
    CONNECTION_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The connection attempt timed out. */
    CONNECTION_TIMEOUT(PageHealthPolicy.FAIL_FAST),
    /** The secure connection could not be negotiated. */
    TLS_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The server certificate was rejected, for example because it is untrusted, expired or for another host. */
    CERTIFICATE_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The configured proxy or tunnel failed. */
    PROXY_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The main document returned HTTP 502 or 504. The responsible component is not inferred. */
    GATEWAY_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The main document returned another HTTP 5xx status. */
    HTTP_SERVER_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The main document returned HTTP 503. */
    SERVICE_UNAVAILABLE(PageHealthPolicy.FAIL_FAST),
    /** The main document returned an HTTP 4xx status other than 429. Reported only by default. */
    HTTP_CLIENT_ERROR(PageHealthPolicy.REPORT_ONLY),
    /** The main document returned HTTP 429. Reported only by default. */
    RATE_LIMITED(PageHealthPolicy.REPORT_ONLY),
    /** The browser showed another internal error page, for example for a redirect loop or a blocked request. */
    BROWSER_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The renderer or tab crashed. */
    BROWSER_CRASH(PageHealthPolicy.FAIL_FAST),
    /** The WebDriver session or the connection to the browser or remote provider was lost. */
    SESSION_LOST(PageHealthPolicy.FAIL_FAST),
    /** The application rendered a technical error page. Detected by signatures, which are heuristic by default. */
    APPLICATION_ERROR(PageHealthPolicy.REPORT_ONLY),
    /** A user-defined signature or detector matched. */
    CUSTOM_ERROR(PageHealthPolicy.FAIL_FAST),
    /** The browser showed an error page that could not be classified more precisely. */
    UNKNOWN_PAGE_ERROR(PageHealthPolicy.FAIL_FAST);

    private final PageHealthPolicy defaultPolicy;

    PageHealthCategory(PageHealthPolicy defaultPolicy) {
        this.defaultPolicy = defaultPolicy;
    }

    /**
     * Returns the policy used when no category or status policy is configured.
     *
     * @return default policy of this category
     */
    public PageHealthPolicy defaultPolicy() {
        return defaultPolicy;
    }
}
