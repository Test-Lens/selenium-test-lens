package io.github.testlens.selenium.network;

import java.time.Duration;
import java.util.Map;

/**
 * A response that an observation received for the request it selected, with the bodies that were captured for it.
 * The HTTP status and the content are separate facts: a response with status 200 can carry a business error, and a
 * response with status 400 can carry a JSON document worth asserting.
 *
 * @since 0.8.0
 */
public final class NetworkObservedResponse {
    private final String requestId;
    private final String method;
    private final String url;
    private final int status;
    private final String statusText;
    private final String mimeType;
    private final long redirectCount;
    private final String browsingContext;
    private final Duration duration;
    private final Map<String, String> headers;
    private final NetworkBody requestBody;
    private final NetworkBody body;
    private final NetworkAssertionContext context;

    NetworkObservedResponse(String requestId, String method, String url, int status, String statusText,
                            String mimeType, long redirectCount, String browsingContext, Duration duration,
                            Map<String, String> headers, NetworkBody requestBody, NetworkBody body,
                            NetworkAssertionContext context) {
        this.requestId = requestId;
        this.method = method;
        this.url = url;
        this.status = status;
        this.statusText = statusText;
        this.mimeType = mimeType;
        this.redirectCount = redirectCount;
        this.browsingContext = browsingContext;
        this.duration = duration == null ? Duration.ZERO : duration;
        this.headers = headers == null ? Map.of() : Map.copyOf(headers);
        this.requestBody = requestBody;
        this.body = body;
        this.context = context;
    }

    /** The WebDriver BiDi request id; it stays the same across the redirects of one request. */
    public String requestId() { return requestId; }

    public String method() { return method; }

    /** The URL of the response, redacted by the central policy. */
    public String url() { return url; }

    /** The HTTP status code. */
    public int status() { return status; }

    public String statusText() { return statusText; }

    /** The media type of the response. */
    public String mimeType() { return mimeType; }

    /** How many redirects the request followed before this response. */
    public long redirectCount() { return redirectCount; }

    /** The browsing context the request belongs to; empty when the browser did not report one. */
    public String browsingContext() { return browsingContext; }

    /** The duration the browser reported; zero when it reported none. */
    public Duration duration() { return duration; }

    /** The response headers, redacted; empty unless {@link NetworkDiagnosticsOptions#includeHeaders()} is on. */
    public Map<String, String> headers() { return headers; }

    /** Whether the HTTP status is in the 2xx range. */
    public boolean isSuccessful() { return status >= 200 && status <= 299; }

    /** The response body. */
    public NetworkBody body() { return body; }

    /** The body of the request that produced this response. */
    public NetworkBody requestBody() { return requestBody; }

    /**
     * The response body as JSON.
     *
     * @throws NetworkAssertionError when the body is not known, is empty, or is not valid JSON
     */
    public NetworkJsonBody json() { return body.json(); }

    /** Asserts the HTTP status code. */
    public NetworkObservedResponse assertStatus(int expected) {
        if (status != expected) {
            throw context.failed(context.subject() + ": expected HTTP status " + expected + " but was " + status);
        }
        context.passed(context.subject() + ": HTTP status is " + expected);
        return this;
    }

    /** Asserts that the HTTP status code is within the range, both ends included. */
    public NetworkObservedResponse assertStatusBetween(int minimum, int maximum) {
        if (status < minimum || status > maximum) {
            throw context.failed(context.subject() + ": expected HTTP status " + minimum + "-" + maximum
                    + " but was " + status);
        }
        context.passed(context.subject() + ": HTTP status " + status + " is within " + minimum + "-" + maximum);
        return this;
    }

    /** Asserts a 2xx HTTP status code. */
    public NetworkObservedResponse assertSuccessful() {
        return assertStatusBetween(200, 299);
    }

    /** Drops the request and response content held for assertions. */
    public void release() {
        requestBody.release();
        body.release();
    }

    /** Names the exchange and the state of its bodies, never their content. */
    @Override
    public String toString() {
        return "NetworkObservedResponse[" + context.subject() + " -> " + status + ", body=" + body.status()
                + ", requestBody=" + requestBody.status() + "]";
    }
}
