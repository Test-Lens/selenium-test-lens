package io.github.testlens.selenium.health;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Maps stable browser error codes to categories. Language-dependent page text is never used here. */
final class BrowserErrorCodes {
    private static final Pattern CHROME_CODE = Pattern.compile("\\b((?:NET::)?ERR_[A-Z0-9_]+|DNS_PROBE_[A-Z0-9_]+)\\b");
    private static final Pattern CHROME_HTTP = Pattern.compile("HTTP\\s+ERROR\\s+([1-5]\\d\\d)", Pattern.CASE_INSENSITIVE);
    private static final Pattern FIREFOX_CODE = Pattern.compile("[?&]e=([A-Za-z0-9_]+)");

    private static final Map<String, PageHealthCategory> CHROME = Map.ofEntries(
            Map.entry("ERR_NAME_NOT_RESOLVED", PageHealthCategory.DNS_ERROR),
            Map.entry("ERR_NAME_RESOLUTION_FAILED", PageHealthCategory.DNS_ERROR),
            Map.entry("ERR_CONNECTION_REFUSED", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_CONNECTION_RESET", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_CONNECTION_CLOSED", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_CONNECTION_ABORTED", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_CONNECTION_FAILED", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_ADDRESS_UNREACHABLE", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_ADDRESS_INVALID", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_EMPTY_RESPONSE", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_SOCKET_NOT_CONNECTED", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("ERR_CONNECTION_TIMED_OUT", PageHealthCategory.CONNECTION_TIMEOUT),
            Map.entry("ERR_TIMED_OUT", PageHealthCategory.CONNECTION_TIMEOUT),
            Map.entry("ERR_INTERNET_DISCONNECTED", PageHealthCategory.NETWORK_ERROR),
            Map.entry("ERR_NETWORK_CHANGED", PageHealthCategory.NETWORK_ERROR),
            Map.entry("ERR_NETWORK_ACCESS_DENIED", PageHealthCategory.NETWORK_ERROR),
            Map.entry("ERR_NETWORK_IO_SUSPENDED", PageHealthCategory.NETWORK_ERROR),
            Map.entry("ERR_PROXY_CONNECTION_FAILED", PageHealthCategory.PROXY_ERROR),
            Map.entry("ERR_TUNNEL_CONNECTION_FAILED", PageHealthCategory.PROXY_ERROR),
            Map.entry("ERR_MANDATORY_PROXY_CONFIGURATION_FAILED", PageHealthCategory.PROXY_ERROR),
            Map.entry("ERR_HTTP_RESPONSE_CODE_FAILURE", PageHealthCategory.HTTP_SERVER_ERROR),
            Map.entry("ERR_TOO_MANY_REDIRECTS", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_INVALID_RESPONSE", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_CONTENT_DECODING_FAILED", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_BLOCKED_BY_CLIENT", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_BLOCKED_BY_ADMINISTRATOR", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_BLOCKED_BY_RESPONSE", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_UNSAFE_PORT", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_FILE_NOT_FOUND", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_INVALID_URL", PageHealthCategory.BROWSER_ERROR),
            Map.entry("ERR_UNKNOWN_URL_SCHEME", PageHealthCategory.BROWSER_ERROR));

    private static final Map<String, PageHealthCategory> FIREFOX = Map.ofEntries(
            Map.entry("dnsNotFound", PageHealthCategory.DNS_ERROR),
            Map.entry("connectionFailure", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("netReset", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("netInterrupt", PageHealthCategory.CONNECTION_ERROR),
            Map.entry("netTimeout", PageHealthCategory.CONNECTION_TIMEOUT),
            Map.entry("netOffline", PageHealthCategory.NETWORK_ERROR),
            Map.entry("proxyConnectFailure", PageHealthCategory.PROXY_ERROR),
            Map.entry("proxyResolveFailure", PageHealthCategory.PROXY_ERROR),
            Map.entry("nssBadCert", PageHealthCategory.CERTIFICATE_ERROR),
            Map.entry("nssFailure2", PageHealthCategory.TLS_ERROR),
            Map.entry("redirectLoop", PageHealthCategory.BROWSER_ERROR),
            Map.entry("unknownProtocolFound", PageHealthCategory.BROWSER_ERROR),
            Map.entry("malformedURI", PageHealthCategory.BROWSER_ERROR),
            Map.entry("fileNotFound", PageHealthCategory.BROWSER_ERROR),
            Map.entry("contentEncodingError", PageHealthCategory.BROWSER_ERROR),
            Map.entry("corruptedContentErrorv2", PageHealthCategory.BROWSER_ERROR),
            Map.entry("blockedByPolicy", PageHealthCategory.BROWSER_ERROR),
            Map.entry("deniedPortAccess", PageHealthCategory.BROWSER_ERROR));

    private BrowserErrorCodes() {
    }

    /** Extracts a Chrome or Edge network error code from error-page text such as {@code net::ERR_NAME_NOT_RESOLVED}. */
    static String chromeCode(String text) {
        if (text == null || text.isBlank()) return "";
        Matcher http = CHROME_HTTP.matcher(text);
        if (http.find()) return "HTTP ERROR " + http.group(1);
        Matcher matcher = CHROME_CODE.matcher(text.toUpperCase(Locale.ROOT));
        return matcher.find() ? matcher.group(1).replace("NET::", "") : "";
    }

    /** Returns the HTTP status shown by a Chromium error page such as {@code HTTP ERROR 500}, or -1. */
    static int chromeHttpStatus(String code) {
        Matcher http = CHROME_HTTP.matcher(code == null ? "" : code);
        return http.find() ? Integer.parseInt(http.group(1)) : -1;
    }

    static PageHealthCategory chromeCategory(String code) {
        if (code == null || code.isBlank()) return null;
        int status = chromeHttpStatus(code);
        if (status > 0) return HttpStatusCategories.categoryFor(status);
        PageHealthCategory known = CHROME.get(code);
        if (known != null) return known;
        if (code.startsWith("DNS_PROBE_") || code.startsWith("ERR_DNS_")) return PageHealthCategory.DNS_ERROR;
        if (code.startsWith("ERR_CERT_") || code.startsWith("NET::ERR_CERT_")) return PageHealthCategory.CERTIFICATE_ERROR;
        if (code.startsWith("ERR_SSL_") || code.startsWith("ERR_BAD_SSL_") || code.startsWith("ERR_QUIC_")) {
            return PageHealthCategory.TLS_ERROR;
        }
        if (code.startsWith("ERR_PROXY_")) return PageHealthCategory.PROXY_ERROR;
        return null;
    }

    /** Extracts the {@code e=} code from a Firefox {@code about:neterror} or {@code about:certerror} address. */
    static String firefoxCode(String documentUri) {
        if (documentUri == null) return "";
        Matcher matcher = FIREFOX_CODE.matcher(documentUri);
        return matcher.find() ? matcher.group(1) : "";
    }

    static PageHealthCategory firefoxCategory(String documentUri, String code) {
        String uri = documentUri == null ? "" : documentUri;
        if (uri.startsWith("about:tabcrashed")) return PageHealthCategory.BROWSER_CRASH;
        if (uri.startsWith("about:blocked")) return PageHealthCategory.BROWSER_ERROR;
        PageHealthCategory known = code == null ? null : FIREFOX.get(code);
        if (known != null) return known;
        if (code != null && (code.startsWith("SEC_ERROR_") || code.startsWith("MOZILLA_PKIX_ERROR_"))) {
            return PageHealthCategory.CERTIFICATE_ERROR;
        }
        if (code != null && code.startsWith("SSL_ERROR_")) return PageHealthCategory.TLS_ERROR;
        if (uri.startsWith("about:certerror")) return PageHealthCategory.CERTIFICATE_ERROR;
        return null;
    }

    /** Returns whether a document address belongs to an internal browser error page. */
    static boolean isInternalErrorAddress(String address) {
        if (address == null) return false;
        return address.startsWith("chrome-error:")
                || address.startsWith("about:neterror")
                || address.startsWith("about:certerror")
                || address.startsWith("about:tabcrashed")
                || address.startsWith("about:blocked")
                || address.startsWith("about:httpsonlyerror");
    }
}
