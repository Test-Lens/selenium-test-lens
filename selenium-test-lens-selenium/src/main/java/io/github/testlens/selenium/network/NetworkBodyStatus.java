package io.github.testlens.selenium.network;

/**
 * What is known about the body of a request or a response. Only {@link #AVAILABLE}, {@link #REDACTED} and
 * {@link #EMPTY} say that the content is known; every other value says why it is not, so that a missing body is never
 * mistaken for an empty one.
 *
 * @since 0.8.0
 */
public enum NetworkBodyStatus {
    /** The body was captured and is present unchanged. */
    AVAILABLE,
    /** The body was captured; the published copy has masked values. */
    REDACTED,
    /** The exchange had no body, or a body of zero bytes. */
    EMPTY,
    /** Body capture is not enabled for this direction. */
    DISABLED,
    /** Body capture is enabled, but its URL, method or content type filter excludes this exchange. */
    FILTERED,
    /** The browser, the protocol or the connection could not provide the body. */
    UNAVAILABLE,
    /** The body is larger than the configured limit and was not read. */
    TOO_LARGE,
    /** The body is not text that Test Lens can read, such as an image or an archive. */
    UNSUPPORTED_FORMAT,
    /** The body was captured but must not be published: redaction failed, is disabled, or export is turned off. */
    WITHHELD;

    /** Whether the content is known: present, present with masked values, or known to be empty. */
    public boolean known() {
        return this == AVAILABLE || this == REDACTED || this == EMPTY;
    }
}
