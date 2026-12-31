package io.github.testlens.selenium.network;

/**
 * The body of an observed request or response, for assertions in the test. It holds the content as the browser
 * provided it, in memory only, until {@link #release()} or until the observation it belongs to is closed. Test Lens
 * never writes this content to a report, a trace, a log or a Failure Bundle; what is published is the separate,
 * redacted {@link NetworkCapturedBody}.
 *
 * <p>Reading the content of a body that is not {@link NetworkBodyStatus#AVAILABLE} or
 * {@link NetworkBodyStatus#EMPTY} fails with a {@link NetworkAssertionError} that says why. A missing body therefore
 * never satisfies an assertion.
 *
 * @since 0.8.0
 */
public final class NetworkBody {
    private final NetworkBodyDirection direction;
    private final String contentType;
    private final long sizeBytes;
    private final NetworkAssertionContext context;
    private NetworkBodyStatus status;
    private String reason;
    private String content;
    private NetworkJsonBody json;

    NetworkBody(NetworkBodyDirection direction, NetworkBodyStatus status, String reason, String content,
                String contentType, long sizeBytes, NetworkAssertionContext context) {
        this.direction = direction;
        this.status = status;
        this.reason = reason == null ? "" : reason;
        this.content = status == NetworkBodyStatus.AVAILABLE ? content : null;
        this.contentType = contentType == null ? "" : contentType;
        this.sizeBytes = sizeBytes;
        this.context = context;
    }

    public NetworkBodyDirection direction() { return direction; }

    /** {@code AVAILABLE}, {@code EMPTY}, or the reason the content is not known. */
    public synchronized NetworkBodyStatus status() { return status; }

    /** Why the content is not known, in words that never quote it; empty when it is. */
    public synchronized String reason() { return reason; }

    /** The media type declared for the body; empty when none was declared. */
    public String contentType() { return contentType; }

    /** The size of the decoded body in bytes, or {@code -1} when it is not known. */
    public long sizeBytes() { return sizeBytes; }

    /** Whether the body has content that can be read. */
    public synchronized boolean isAvailable() { return status == NetworkBodyStatus.AVAILABLE; }

    /** Whether the exchange is known to have had no body. Not known is not empty. */
    public synchronized boolean isEmpty() { return status == NetworkBodyStatus.EMPTY; }

    /**
     * The content as text; an empty string for an empty body. The caller decides what happens to it: Test Lens does
     * not redact a value that the test writes to its own output.
     *
     * @throws NetworkAssertionError when the content is not known
     */
    public synchronized String text() {
        if (status == NetworkBodyStatus.EMPTY) return "";
        requireAvailable();
        return content;
    }

    /**
     * The content as a JSON document.
     *
     * @throws NetworkAssertionError when the content is not known, is empty, or is not valid JSON
     */
    public synchronized NetworkJsonBody json() {
        if (status == NetworkBodyStatus.EMPTY) {
            throw context.failed(label() + " of " + context.subject() + " is empty; JSON was expected");
        }
        requireAvailable();
        if (json == null) {
            Object root;
            try {
                root = JsonDocument.parse(content);
            } catch (IllegalArgumentException invalid) {
                throw context.failed(label() + " of " + context.subject() + " is not valid JSON ("
                        + invalid.getMessage() + ")");
            }
            json = new NetworkJsonBody(root, label() + " of " + context.subject(), context);
        }
        return json;
    }

    /** Asserts that the content is present and not empty. */
    public synchronized NetworkBody assertAvailable() {
        if (status == NetworkBodyStatus.EMPTY) {
            throw context.failed(label() + " of " + context.subject() + " is empty");
        }
        requireAvailable();
        context.passed(label() + " of " + context.subject() + " is available");
        return this;
    }

    /** Asserts that the exchange is known to have had no body. An unavailable body fails this assertion. */
    public synchronized NetworkBody assertEmpty() {
        if (status == NetworkBodyStatus.AVAILABLE) {
            throw context.failed(label() + " of " + context.subject() + " is not empty");
        }
        if (status != NetworkBodyStatus.EMPTY) throw unavailable();
        context.passed(label() + " of " + context.subject() + " is empty");
        return this;
    }

    /** Asserts that the text contains a fragment. The fragment and the content are not quoted on failure. */
    public synchronized NetworkBody assertContains(String fragment) {
        if (fragment == null || fragment.isEmpty()) throw new IllegalArgumentException("fragment must not be empty");
        if (!text().contains(fragment)) {
            throw context.failed(label() + " of " + context.subject() + " does not contain the expected text");
        }
        context.passed(label() + " of " + context.subject() + " contains the expected text");
        return this;
    }

    /** Drops the content held for assertions. Later reads fail and say that the body was released. */
    public synchronized void release() {
        if (content == null && json == null) return;
        content = null;
        if (json != null) json.release();
        json = null;
        if (status == NetworkBodyStatus.AVAILABLE) {
            status = NetworkBodyStatus.UNAVAILABLE;
            reason = "The body was released after use";
        }
    }

    private void requireAvailable() {
        if (status != NetworkBodyStatus.AVAILABLE) throw unavailable();
    }

    private NetworkAssertionError unavailable() {
        return context.failed(label() + " of " + context.subject() + " is not available: " + status
                + (reason.isEmpty() ? "" : " (" + reason + ")"));
    }

    private String label() {
        return direction == NetworkBodyDirection.REQUEST ? "Request body" : "Response body";
    }

    /** Names the state, never the content. */
    @Override
    public synchronized String toString() {
        return "NetworkBody[" + direction + ", " + status + (sizeBytes >= 0 ? ", " + sizeBytes + " bytes" : "") + "]";
    }
}
