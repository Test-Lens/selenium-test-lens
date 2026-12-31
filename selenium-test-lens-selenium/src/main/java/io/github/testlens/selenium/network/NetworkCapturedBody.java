package io.github.testlens.selenium.network;

/**
 * The copy of a request or response body that Test Lens publishes in the network log, the trace and the HTML report.
 * Its text has passed the central redaction policy and the body rules of
 * {@link NetworkBodyCaptureOptions#redaction()}; the original content is never kept here.
 *
 * @since 0.8.0
 */
public final class NetworkCapturedBody {
    private final String requestId;
    private final long redirectCount;
    private final NetworkBodyDirection direction;
    private final NetworkBodyStatus status;
    private final String reason;
    private final String text;
    private final boolean truncated;
    private final long sizeBytes;
    private final String contentType;

    NetworkCapturedBody(String requestId, long redirectCount, NetworkBodyDirection direction, NetworkBodyStatus status,
                        String reason, String text, boolean truncated, long sizeBytes, String contentType) {
        this.requestId = requestId == null ? "" : requestId;
        this.redirectCount = redirectCount;
        this.direction = direction;
        this.status = status;
        this.reason = reason == null ? "" : reason;
        this.text = text == null ? "" : text;
        this.truncated = truncated;
        this.sizeBytes = sizeBytes;
        this.contentType = contentType == null ? "" : contentType;
    }

    /** The WebDriver BiDi request id of the exchange. */
    public String requestId() { return requestId; }

    /** The redirect hop of the exchange; {@code 0} for a request that was not redirected. */
    public long redirectCount() { return redirectCount; }

    public NetworkBodyDirection direction() { return direction; }

    public NetworkBodyStatus status() { return status; }

    /** Why the content is not present, in words that never quote it; empty when it is present. */
    public String reason() { return reason; }

    /** The publishable text; empty unless the status is {@code AVAILABLE} or {@code REDACTED}. */
    public String text() { return text; }

    /** Whether {@link #text()} was cut at {@link NetworkBodyCaptureOptions#maxExportedBodyChars()}. */
    public boolean truncated() { return truncated; }

    /** The size of the decoded body in bytes, or {@code -1} when it is not known. */
    public long sizeBytes() { return sizeBytes; }

    /** The media type the exchange declared for the body; empty when it declared none. */
    public String contentType() { return contentType; }

    @Override
    public String toString() {
        return "NetworkCapturedBody[" + direction + ", " + status + (truncated ? ", truncated" : "")
                + (sizeBytes >= 0 ? ", " + sizeBytes + " bytes" : "") + "]";
    }
}
