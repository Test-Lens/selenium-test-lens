package io.github.testlens.selenium.network;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.bidi.BiDi;
import org.openqa.selenium.bidi.Command;
import org.openqa.selenium.bidi.Event;
import org.openqa.selenium.bidi.HasBiDi;
import org.openqa.selenium.bidi.network.BaseParameters;
import org.openqa.selenium.bidi.network.BeforeRequestSent;
import org.openqa.selenium.bidi.network.BytesValue;
import org.openqa.selenium.bidi.network.FetchError;
import org.openqa.selenium.bidi.network.FetchTimingInfo;
import org.openqa.selenium.bidi.network.Header;
import org.openqa.selenium.bidi.network.RequestData;
import org.openqa.selenium.bidi.network.ResponseData;
import org.openqa.selenium.bidi.network.ResponseDetails;
import org.openqa.selenium.json.Json;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** WebDriver BiDi network adapter using Selenium's public event and listener APIs. */
final class SeleniumBiDiNetworkCaptureSource implements NetworkCaptureSource {
    private final Module network;
    private final Map<String, String> diagnostics;
    private boolean closed;
    private boolean callbackFailed;
    private final Set<RequestHop> observedRedirectRequests = new LinkedHashSet<>();
    private volatile CollectorChannel bodies;

    private SeleniumBiDiNetworkCaptureSource(Module network, Map<String, String> diagnostics) {
        this.network = network;
        this.diagnostics = diagnostics == null ? Map.of() : Map.copyOf(diagnostics);
    }

    static NetworkCaptureSource open(WebDriver driver, NetworkDiagnosticsOptions options, NetworkCaptureSink sink) {
        BiDiDriverResolver.ResolvedBiDiDriver resolved;
        try { resolved = BiDiDriverResolver.resolve(driver); }
        catch (LinkageError failure) {
            throw SeleniumBiDiCompatibility.incompatible("Selenium BiDi driver initialization is incompatible", failure);
        }
        Module network;
        try {
            network = new OfficialModule(((HasBiDi) resolved.driver()).getBiDi(), resolved.ownedConnection());
        } catch (LinkageError failure) {
            closeOwned(resolved.ownedConnection(), failure);
            throw SeleniumBiDiCompatibility.incompatible("Selenium BiDi module creation is incompatible", failure);
        } catch (RuntimeException failure) {
            closeOwned(resolved.ownedConnection(), failure);
            throw captureFailure(BiDiFailureCategory.CAPTURE_START_FAILED,
                    "Unable to create Selenium's BiDi Network module", resolved.diagnostics(),
                    "CREATE_NETWORK_MODULE", failure);
        }
        RegistrationProgress progress = new RegistrationProgress();
        try {
            return subscribe(network, options, sink, resolved.diagnostics(), progress);
        } catch (BiDiCaptureException failure) {
            throw failure;
        } catch (RuntimeException failure) {
            // The module, its listeners and a connection created for it are already released by subscribe().
            Map<String, String> diagnostics = new LinkedHashMap<>(resolved.diagnostics());
            diagnostics.put("failedListener", progress.current);
            diagnostics.put("registeredListeners", String.valueOf(progress.registered));
            diagnostics.put("listenerCount", String.valueOf(LISTENER_COUNT));
            throw captureFailure(registrationCategory(failure),
                    "BiDi connection was created but network listener registration failed",
                    diagnostics, "REGISTER_LISTENERS", failure);
        }
    }

    /**
     * A command that got no answer or a broken connection is a transport failure and may succeed when it is tried
     * again; an answer that rejects the subscription is a protocol failure and will not.
     */
    static BiDiFailureCategory registrationCategory(RuntimeException failure) {
        int depth = 0;
        for (Throwable current = failure; current != null && depth < MAX_CAUSE_DEPTH; current = current.getCause(), depth++) {
            if (current instanceof org.openqa.selenium.NoSuchSessionException) return BiDiFailureCategory.SESSION_CLOSED;
            if (current instanceof org.openqa.selenium.TimeoutException
                    || current instanceof java.util.concurrent.TimeoutException
                    || current instanceof java.io.UncheckedIOException
                    || current instanceof java.io.IOException
                    || current instanceof org.openqa.selenium.remote.http.ConnectionFailedException) {
                return BiDiFailureCategory.TRANSPORT_ERROR;
            }
        }
        return BiDiFailureCategory.PROTOCOL_ERROR;
    }

    static NetworkCaptureSource subscribe(Module network, NetworkDiagnosticsOptions options, NetworkCaptureSink sink) {
        return subscribe(network, options, sink, Map.of(), new RegistrationProgress());
    }

    private static NetworkCaptureSource subscribe(Module network, NetworkDiagnosticsOptions options,
                                                   NetworkCaptureSink sink, Map<String, String> diagnostics,
                                                   RegistrationProgress progress) {
        SeleniumBiDiNetworkCaptureSource created = null;
        try {
            SeleniumBiDiNetworkCaptureSource source = new SeleniumBiDiNetworkCaptureSource(network, diagnostics);
            created = source;
            network.onFailure(failure -> source.callback(() -> { throw failure; }, sink));
            progress.next("network.beforeRequestSent");
            network.onBeforeRequestSent(event -> source.callback(() ->
                    source.observeRequest(event, event.getRequest(), "beforeRequestSent", options, sink, true), sink));
            progress.next("network.responseStarted");
            network.onResponseStarted(event -> source.callback(() ->
                    source.observeRequest(event, event.getRequest(), "responseStarted", options, sink, false), sink));
            progress.next("network.responseCompleted");
            network.onResponseCompleted(event -> source.callback(() -> {
                source.observeRequest(event, event.getRequest(), "responseCompleted", options, sink, false);
                responseCompleted(event, options, sink);
            }, sink));
            progress.next("network.fetchError");
            network.onFetchError(event -> source.callback(() -> fetchError(event, options, sink), sink));
            progress.done();
            // The collector is added last: a browser without data collectors still delivers every event above.
            if (options.bodyCapture().enabled()) source.bodies = CollectorChannel.install(network, options.bodyCapture());
            return source;
        } catch (RuntimeException | LinkageError failure) {
            // A callback of the listeners that did register can still be in flight; it must not reach the sink, which
            // the next start attempt shares.
            if (created != null) created.abandon();
            closeAfterFailure(network, failure);
            if (failure instanceof LinkageError) throw SeleniumBiDiCompatibility.incompatible("Selenium BiDi registration incompatible", failure);
            throw (RuntimeException) failure;
        }
    }

    private static final int LISTENER_COUNT = 4;
    /** Bounds the walk over a cause chain, which an exception can close into a cycle. */
    private static final int MAX_CAUSE_DEPTH = 16;

    /** Which listener a registration was working on, so a failure names the command that did not complete. */
    private static final class RegistrationProgress {
        private String current = "";
        private int registered = -1;

        void next(String listener) {
            registered++;
            current = listener;
        }

        void done() {
            registered++;
            current = "";
        }
    }

    private static BiDiCaptureException captureFailure(BiDiFailureCategory category,
                                                        String message,
                                                        Map<String, String> sourceDiagnostics,
                                                        String stage,
                                                        Throwable cause) {
        Map<String, String> diagnostics = new LinkedHashMap<>(sourceDiagnostics);
        diagnostics.put("failureCategory", category.name());
        diagnostics.put("initializationStage", stage);
        return new BiDiCaptureException(category, message, diagnostics, cause);
    }

    private static void closeOwned(BiDi connection, Throwable failure) {
        if (connection == null) return;
        try {
            connection.close();
        } catch (RuntimeException | LinkageError closeFailure) {
            failure.addSuppressed(closeFailure);
        }
    }

    private synchronized void abandon() {
        closed = true;
    }

    private static void closeAfterFailure(Module network, Throwable failure) {
        if (network == null) return;
        try {
            network.close();
        } catch (RuntimeException | LinkageError closeFailure) {
            failure.addSuppressed(closeFailure);
        }
    }

    @Override
    public Map<String, String> diagnostics() {
        return diagnostics;
    }

    @Override public void verifyHealth() { network.verifyHealth(); }

    @Override public NetworkBodyChannel bodies() {
        CollectorChannel channel = bodies;
        return channel == null ? NetworkBodyChannel.NONE : channel;
    }

    private void observeRequest(BaseParameters event, RequestData request, String observationSource,
                                NetworkDiagnosticsOptions options, NetworkCaptureSink sink, boolean before) {
        // Only redirect response events can supply a missing standalone request observation.
        // Their timestamp identifies when this metadata was observed, not a reconstructed request start.
        if (!before && (event.getRedirectCount() <= 0 || request == null || safe(request.getRequestId()).isBlank())) return;
        String url = request == null ? "" : safe(request.getUrl());
        if (options.isIgnored(url)) {
            if (before) sink.ignored();
            return;
        }
        if (event.getRedirectCount() > 0 && request != null && !safe(request.getRequestId()).isBlank()) {
            RequestHop key = new RequestHop(request.getRequestId(), event.getRedirectCount());
            if (observedRedirectRequests.contains(key)) return;
            if (observedRedirectRequests.size() < options.maxCapturedEvents()) observedRedirectRequests.add(key);
            else if (!before) return;
        }
        Map<String, String> attributes = baseAttributes(event);
        attributes.put("requestObservationSource", observationSource);
        attributes.put("resourceTypeAvailable", "false");
        if (request != null) sizeAttribute(attributes, "requestHeadersSize", request, "getHeadersSize");
        NetworkRequest mapped = new NetworkRequest(
                request == null ? "" : request.getRequestId(),
                request == null ? "" : request.getMethod(),
                url,
                "",
                timestamp(event.getTimestamp()),
                headers(request == null ? List.of() : request.getHeaders(), options));
        sink.recorded(NetworkEvent.request(mapped, timestamp(event.getTimestamp()), attributes));
    }

    private static void responseCompleted(ResponseDetails event, NetworkDiagnosticsOptions options, NetworkCaptureSink sink) {
        RequestData request = event.getRequest();
        ResponseData response = event.getResponseData();
        String url = responseUrl(request, response);
        if (options.isIgnored(url)) {
            sink.ignored();
            return;
        }
        DurationValue duration = duration(request == null ? null : request.getTimings());
        Map<String, String> attributes = baseAttributes(event);
        attributes.put("durationAvailable", String.valueOf(duration.available));
        if (response != null) {
            attributes.put("fromCache", String.valueOf(response.isFromCache()));
            attributes.put("protocol", safe(response.getProtocol()));
            sizeAttribute(attributes, "bytesReceived", response, "getBytesReceived");
            sizeAttribute(attributes, "headersSize", response, "getHeadersSize");
            sizeAttribute(attributes, "bodySize", response, "getBodySize");
            // Tells a redirect from a 3xx answer that is the final one. Read here, whatever includeHeaders says.
            if (!header(response.getHeaders(), "location").isEmpty()) attributes.put("redirectsOn", "true");
            // The header names the character set, which the MIME type of the response does not.
            String responseContentType = header(response.getHeaders(), "content-type");
            if (!responseContentType.isEmpty()) attributes.put("responseContentType", responseContentType);
        }
        if (request != null) {
            String contentType = header(request.getHeaders(), "content-type");
            if (!contentType.isEmpty()) attributes.put("requestContentType", contentType);
            String contentLength = header(request.getHeaders(), "content-length");
            if (!contentLength.isEmpty() && contentLength.length() <= 18
                    && contentLength.chars().allMatch(Character::isDigit)) {
                attributes.put("requestBodySize", contentLength);
            }
            timingAttributes(attributes, request.getTimings());
        }
        NetworkResponse mapped = new NetworkResponse(
                request == null ? "" : request.getRequestId(),
                url,
                response == null ? 0 : response.getStatus(),
                response == null ? "" : response.getStatusText(),
                response == null ? "" : response.getMimeType(),
                duration.value,
                timestamp(event.getTimestamp()),
                headers(response == null ? List.of() : response.getHeaders(), options));
        NetworkRequest correlatedRequest = correlatedRequest(request, event.getTimestamp(), options);
        sink.recorded(NetworkEvent.response(mapped, correlatedRequest, timestamp(event.getTimestamp()), attributes));
    }

    private static void sizeAttribute(Map<String, String> attributes, String name, Object value, String getter) {
        Object size = SeleniumBiDiCompatibility.size(value, getter);
        if (size instanceof Number number && number.longValue() >= 0) attributes.put(name, String.valueOf(size));
    }

    private synchronized void callback(Runnable mapping, NetworkCaptureSink sink) {
        if (closed || callbackFailed) return;
        try { mapping.run(); }
        catch (RuntimeException | LinkageError failure) {
            callbackFailed = true;
            BiDiCaptureException reported = failure instanceof BiDiCaptureException bidi ? bidi
                    : captureFailure(failure instanceof LinkageError ? BiDiFailureCategory.BINARY_INCOMPATIBILITY
                            : BiDiFailureCategory.CAPTURE_CALLBACK_FAILED,
                            "WebDriver BiDi event processing failed", diagnostics, "PROCESS_EVENT", failure);
            sink.failed(reported);
        }
    }

    private static String responseUrl(RequestData request, ResponseData response) {
        String requestUrl = request == null ? "" : safe(request.getUrl());
        if (!requestUrl.isBlank()) {
            // RequestData is local to this responseCompleted event and identifies the redirect hop.
            // Chromium can expose the preceding hop in ResponseData.url while the event-local request
            // already contains the URL whose response completed.
            return requestUrl;
        }
        return response == null ? "" : safe(response.getUrl());
    }

    private static NetworkRequest correlatedRequest(RequestData request, long timestamp,
                                                    NetworkDiagnosticsOptions options) {
        if (request == null || safe(request.getRequestId()).isBlank()) return null;
        return new NetworkRequest(request.getRequestId(), safe(request.getMethod()), safe(request.getUrl()), "",
                timestamp(timestamp), headers(request.getHeaders(), options));
    }

    private static void fetchError(FetchError event, NetworkDiagnosticsOptions options, NetworkCaptureSink sink) {
        RequestData request = event.getRequest();
        String url = request == null ? "" : safe(request.getUrl());
        if (options.isIgnored(url)) {
            sink.ignored();
            return;
        }
        NetworkFailure mapped = new NetworkFailure(
                request == null ? "" : request.getRequestId(),
                url,
                normalizeErrorText(event.getErrorText()),
                "FETCH_ERROR",
                timestamp(event.getTimestamp()));
        sink.recorded(NetworkEvent.failed(mapped, timestamp(event.getTimestamp()), baseAttributes(event)));
    }

    private static Map<String, String> baseAttributes(BaseParameters event) {
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("browsingContext", safe(event.getBrowsingContextId()));
        attributes.put("navigationId", safe(event.getNavigationId()));
        attributes.put("redirectCount", String.valueOf(event.getRedirectCount()));
        attributes.put("blocked", String.valueOf(event.isBlocked()));
        attributes.put("timestampSource", event.getTimestamp() > 0 ? "BIDI" : "UNAVAILABLE");
        return attributes;
    }

    private static Map<String, String> headers(List<Header> input, NetworkDiagnosticsOptions options) {
        if (!options.includeHeaders() || input == null || input.isEmpty()) return Map.of();
        Map<String, String> result = new LinkedHashMap<>();
        for (Header header : input) {
            if (header == null || header.getName() == null || header.getValue() == null) continue;
            String name = header.getName();
            String value = headerValue(header.getValue());
            String existingKey = result.keySet().stream()
                    .filter(key -> key.equalsIgnoreCase(name)).findFirst().orElse(name);
            if (isSensitive(existingKey) && options.maskSensitiveHeaders()) {
                result.put(existingKey, "***");
            } else {
                result.merge(existingKey, value, (left, right) -> left + "\n" + right);
            }
        }
        return result;
    }

    /** The first value of a header, whatever {@code includeHeaders} says: it steers capture and is not published. */
    private static String header(List<Header> headers, String name) {
        if (headers == null) return "";
        for (Header header : headers) {
            if (header == null || header.getName() == null || header.getValue() == null) continue;
            if (name.equalsIgnoreCase(header.getName()) && header.getValue().getType() != BytesValue.Type.BASE64) {
                return safe(header.getValue().getValue()).trim();
            }
        }
        return "";
    }

    /** The phases the browser timed, in milliseconds. A phase it did not time, or that took no time, is left out. */
    private static void timingAttributes(Map<String, String> attributes, FetchTimingInfo timings) {
        if (timings == null) return;
        phase(attributes, "timingDnsMs", timings.getDnsStart(), timings.getDnsEnd());
        phase(attributes, "timingConnectMs", timings.getConnectStart(), timings.getConnectEnd());
        phase(attributes, "timingTlsMs", timings.getTlsStart(), timings.getConnectEnd());
        phase(attributes, "timingWaitMs", timings.getRequestStart(), timings.getResponseStart());
        phase(attributes, "timingDownloadMs", timings.getResponseStart(), timings.getResponseEnd());
    }

    private static void phase(Map<String, String> attributes, String name, double start, double end) {
        if (!Double.isFinite(start) || !Double.isFinite(end) || start <= 0 || end <= start) return;
        attributes.put(name, String.format(Locale.ROOT, "%.1f", end - start));
    }

    private static String headerValue(BytesValue value) {
        String raw = safe(value.getValue());
        return value.getType() == BytesValue.Type.BASE64 ? "base64:" + raw : raw;
    }

    static boolean isSensitive(String name) {
        String lower = safe(name).toLowerCase(Locale.ROOT);
        return lower.equals("authorization")
                || lower.equals("proxy-authorization")
                || lower.equals("cookie")
                || lower.equals("set-cookie")
                || lower.equals("x-api-key")
                || lower.equals("x-auth-token");
    }

    private static DurationValue duration(FetchTimingInfo timings) {
        if (timings == null) return new DurationValue(Duration.ZERO, false);
        double start = timings.getRequestTime();
        double end = timings.getResponseEnd();
        if (!Double.isFinite(start) || !Double.isFinite(end) || start < 0 || end < start) {
            return new DurationValue(Duration.ZERO, false);
        }
        double millis = end - start;
        if (millis == 0) return new DurationValue(Duration.ZERO, false);
        return new DurationValue(Duration.ofNanos(Math.max(0L, Math.round(millis * 1_000_000d))), true);
    }

    private static Instant timestamp(long epochMillis) {
        return epochMillis > 0 ? Instant.ofEpochMilli(epochMillis) : Instant.EPOCH;
    }

    private static String normalizeErrorText(String text) {
        String value = safe(text);
        return value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")
                ? value.substring(1, value.length() - 1) : value;
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }

    @Override
    public void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            observedRedirectRequests.clear();
        }
        CollectorChannel channel = bodies;
        RuntimeException collectorFailure = channel == null ? null : channel.close();
        try {
            network.close();
        } catch (RuntimeException failure) {
            if (collectorFailure != null) failure.addSuppressed(collectorFailure);
            throw failure;
        }
        if (collectorFailure != null) throw collectorFailure;
    }

    /**
     * One WebDriver BiDi data collector of this source and the thread that reads from it. Commands are sent on that
     * thread only, never on the thread that delivers events. The collector is the only one this class removes.
     */
    static final class CollectorChannel implements NetworkBodyChannel {
        private static final int QUEUE = 256;
        /** A release only frees browser memory early, so it gives way to reads when the queue fills up. */
        private static final int RELEASE_BACKLOG = QUEUE / 2;
        private static final long RELEASE_RETRY_MILLIS = 400;
        private static final int RELEASE_RETRIES = 64;
        private final Module network;
        private final String collector;
        private final boolean requests;
        private final boolean responses;
        private final String requestReason;
        private final String responseReason;
        private final ThreadPoolExecutor reader;
        private final ScheduledThreadPoolExecutor retries;
        private final AtomicInteger pendingRetries = new AtomicInteger();
        private final AtomicInteger pendingReads = new AtomicInteger();
        private final Object idle = new Object();
        private volatile boolean closed;

        private CollectorChannel(Module network, String collector, boolean requests, boolean responses,
                                 String requestReason, String responseReason) {
            this.network = network;
            this.collector = collector;
            this.requests = requests;
            this.responses = responses;
            this.requestReason = requestReason;
            this.responseReason = responseReason;
            this.reader = new ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, new ReadQueue(QUEUE), task -> {
                Thread thread = new Thread(task, "test-lens-network-bodies");
                thread.setDaemon(true);
                return thread;
            });
            this.reader.allowCoreThreadTimeOut(true);
            // Its thread exists only while a release waits for its second attempt.
            this.retries = new ScheduledThreadPoolExecutor(1, task -> {
                Thread thread = new Thread(task, "test-lens-network-bodies-release");
                thread.setDaemon(true);
                return thread;
            });
            this.retries.setKeepAliveTime(10, TimeUnit.SECONDS);
            this.retries.allowCoreThreadTimeOut(true);
            this.retries.setRemoveOnCancelPolicy(true);
        }

        static CollectorChannel install(Module network, NetworkBodyCaptureOptions options) {
            boolean requests = options.requestBodies();
            boolean responses = options.responseBodies();
            String disabled = "Body capture is not enabled for this direction";
            Installed both = add(network, options, requests, responses);
            if (both.collector != null) {
                return new CollectorChannel(network, both.collector, requests, responses,
                        requests ? "" : disabled, responses ? "" : disabled);
            }
            if (requests && responses) {
                // A remote end can collect responses and not requests. That is a smaller capture, reported as such.
                Installed responsesOnly = add(network, options, false, true);
                if (responsesOnly.collector != null) {
                    return new CollectorChannel(network, responsesOnly.collector, false, true,
                            "The browser did not accept a data collector for requests: " + both.failure, "");
                }
            }
            String reason = "The browser did not accept a WebDriver BiDi data collector: " + both.failure;
            return new CollectorChannel(network, null, false, false, requests ? reason : disabled,
                    responses ? reason : disabled);
        }

        private static Installed add(Module network, NetworkBodyCaptureOptions options, boolean requests,
                                     boolean responses) {
            List<String> types = new ArrayList<>();
            if (requests) types.add("request");
            if (responses) types.add("response");
            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("dataTypes", types);
            parameters.put("maxEncodedDataSize", options.maxBodyBytes());
            if (!options.browsingContexts().isEmpty()) parameters.put("contexts", options.browsingContexts());
            try {
                Map<String, Object> answer = network.command("network.addDataCollector", parameters);
                Object id = answer == null ? null : answer.get("collector");
                if (id instanceof String text && !text.isBlank()) return new Installed(text, "");
                return new Installed(null, "the answer named no collector");
            } catch (RuntimeException | LinkageError failure) {
                return new Installed(null, describe(failure));
            }
        }

        private record Installed(String collector, String failure) {}

        @Override public String unavailableReason(NetworkBodyDirection direction) {
            if (closed) return "Network capture is stopped";
            return direction == NetworkBodyDirection.REQUEST ? requestReason : responseReason;
        }

        private boolean collects(NetworkBodyDirection direction) {
            return collector != null && (direction == NetworkBodyDirection.REQUEST ? requests : responses);
        }

        @Override public void read(NetworkBodyDirection direction, String requestId, Consumer<BodyRead> callback) {
            read(direction, requestId, false, callback);
        }

        @Override public void read(NetworkBodyDirection direction, String requestId, boolean urgent,
                                   Consumer<BodyRead> callback) {
            if (closed || !collects(direction)) {
                callback.accept(BodyRead.failed(unavailableReason(direction)));
                return;
            }
            ReadTask task = new ReadTask(direction, requestId, urgent, callback);
            pendingReads.incrementAndGet();
            try {
                reader.execute(task);
            } catch (RejectedExecutionException rejected) {
                task.cancel(closed ? "Network capture stopped before the body was read"
                        : "The body reader is busy; the body was not read");
            }
        }

        @Override public void release(NetworkBodyDirection direction, String requestId) {
            release(direction, requestId, true);
        }

        private void release(NetworkBodyDirection direction, String requestId, boolean firstAttempt) {
            if (closed || !collects(direction) || reader.getQueue().size() >= RELEASE_BACKLOG) return;
            try {
                reader.execute(() -> {
                    try {
                        network.command("network.disownData", parameters(direction, requestId));
                    } catch (RuntimeException | LinkageError refused) {
                        // Nothing was collected for this request, or the collector is gone with the session. Or, as
                        // measured in Firefox for about one response in a hundred, the browser reported the response
                        // before it stored the body: a release sent at once is refused and the body arrives after it.
                        // A read does not have this gap, because network.getData waits for the body.
                        if (firstAttempt && direction == NetworkBodyDirection.RESPONSE && noSuchData(refused)) {
                            releaseLater(direction, requestId);
                        }
                    }
                });
            } catch (RejectedExecutionException ignored) {
                // The collector is removed when capture stops, which releases whatever is left.
            }
        }

        private static boolean noSuchData(Throwable refused) {
            return describe(refused).toLowerCase(Locale.ROOT).contains("no such network data");
        }

        /** One more attempt, a moment later. More than that is left to the removal of the collector. */
        private void releaseLater(NetworkBodyDirection direction, String requestId) {
            if (closed) return;
            if (pendingRetries.incrementAndGet() > RELEASE_RETRIES) {
                pendingRetries.decrementAndGet();
                return;
            }
            try {
                retries.schedule(() -> {
                    pendingRetries.decrementAndGet();
                    release(direction, requestId, false);
                }, RELEASE_RETRY_MILLIS, TimeUnit.MILLISECONDS);
            } catch (RejectedExecutionException stopped) {
                pendingRetries.decrementAndGet();
            }
        }

        @Override public void awaitIdle(java.time.Duration timeout) {
            long deadline = System.nanoTime() + timeout.toNanos();
            synchronized (idle) {
                while (pendingReads.get() > 0) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0) return;
                    try {
                        idle.wait(Math.max(1, remaining / 1_000_000));
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }

        private void readAnswered() {
            if (pendingReads.decrementAndGet() > 0) return;
            synchronized (idle) {
                idle.notifyAll();
            }
        }

        private Map<String, Object> parameters(NetworkBodyDirection direction, String requestId) {
            Map<String, Object> parameters = new LinkedHashMap<>();
            parameters.put("dataType", direction == NetworkBodyDirection.REQUEST ? "request" : "response");
            parameters.put("collector", collector);
            parameters.put("request", requestId);
            return parameters;
        }

        private BodyRead fetch(NetworkBodyDirection direction, String requestId) {
            Map<String, Object> parameters = parameters(direction, requestId);
            parameters.put("disown", true);
            try {
                Map<String, Object> answer = network.command("network.getData", parameters);
                Object bytes = answer == null ? null : answer.get("bytes");
                if (!(bytes instanceof Map<?, ?> value) || !(value.get("value") instanceof String content)) {
                    return BodyRead.failed("The browser answered network.getData without data");
                }
                if (!"base64".equals(value.get("type"))) return BodyRead.text(content);
                try {
                    return BodyRead.bytes(java.util.Base64.getDecoder().decode(content));
                } catch (IllegalArgumentException malformed) {
                    return BodyRead.failed("The browser returned data that is not valid base64");
                }
            } catch (RuntimeException | LinkageError failure) {
                String text = describe(failure);
                String lower = text.toLowerCase(Locale.ROOT);
                if (lower.contains("no such network data") || lower.contains("no post data")
                        || lower.contains("no collected")) {
                    return BodyRead.noData("The browser holds no collected data for this request");
                }
                return BodyRead.failed("network.getData failed: " + text);
            }
        }

        /** Stops reading and removes the collector. Returns a failure the caller should report, or {@code null}. */
        RuntimeException close() {
            closed = true;
            retries.shutdownNow();
            for (Runnable pending : reader.shutdownNow()) {
                if (pending instanceof ReadTask task) task.cancel("Network capture stopped before the body was read");
            }
            if (collector == null) return null;
            try {
                reader.awaitTermination(500, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            try {
                network.command("network.removeDataCollector", Map.of("collector", collector));
                return null;
            } catch (RuntimeException failure) {
                // A session that is already gone took its collectors with it; only a refusal is worth reporting.
                boolean gone = registrationCategory(failure) != BiDiFailureCategory.PROTOCOL_ERROR
                        || describe(failure).toLowerCase(Locale.ROOT).contains("no such");
                return gone ? null : failure;
            } catch (LinkageError failure) {
                return SeleniumBiDiCompatibility.incompatible("Selenium BiDi command API is incompatible", failure);
            }
        }

        /**
         * Reads that an observation waits for go first: an assertion must not wait for the bodies of background
         * traffic to be read and prepared for the report. When the queue is full, such a read takes the place of the
         * last piece of background work, which is then reported as not read.
         */
        private static final class ReadQueue extends java.util.concurrent.LinkedBlockingDeque<Runnable> {
            private ReadQueue(int capacity) {
                super(capacity);
            }

            @Override public boolean offer(Runnable task) {
                if (!(task instanceof ReadTask read) || !read.urgent) return offerLast(task);
                for (int attempt = 0; attempt < 4; attempt++) {
                    if (offerFirst(task)) return true;
                    Runnable last = pollLast();
                    if (last instanceof ReadTask other) {
                        if (other.urgent) {
                            // Only observed reads are waiting. This one is refused like any other.
                            offerLast(last);
                            return false;
                        }
                        other.cancel("The body reader is busy; the body was not read");
                    }
                }
                return offerFirst(task);
            }
        }

        /** The protocol error and the first line of its message; a stack trace of the remote end is left out. */
        private static String describe(Throwable failure) {
            String message = failure.getMessage() == null ? "" : failure.getMessage();
            int line = message.indexOf('\n');
            if (line >= 0) message = message.substring(0, line);
            int stack = message.indexOf("\"stacktrace\"");
            if (stack >= 0) message = message.substring(0, stack);
            message = message.trim();
            if (message.length() > 240) message = message.substring(0, 240);
            return message.isEmpty() ? failure.getClass().getSimpleName() : message;
        }

        private final class ReadTask implements Runnable {
            private final NetworkBodyDirection direction;
            private final String requestId;
            private final boolean urgent;
            private final Consumer<BodyRead> callback;
            private final AtomicBoolean delivered = new AtomicBoolean();

            private ReadTask(NetworkBodyDirection direction, String requestId, boolean urgent,
                             Consumer<BodyRead> callback) {
                this.direction = direction;
                this.requestId = requestId;
                this.urgent = urgent;
                this.callback = callback;
            }

            private void answer(BodyRead read) {
                if (!delivered.compareAndSet(false, true)) return;
                try {
                    callback.accept(read);
                } finally {
                    readAnswered();
                }
            }

            @Override public void run() {
                if (closed) {
                    cancel("Network capture stopped before the body was read");
                    return;
                }
                BodyRead read = fetch(direction, requestId);
                answer(read);
            }

            void cancel(String reason) {
                answer(BodyRead.failed(reason));
            }
        }
    }

    private record DurationValue(Duration value, boolean available) {}
    private record RequestHop(String requestId, long redirectCount) {}

    interface Module extends AutoCloseable {
        default void verifyHealth() {}
        default void onFailure(Consumer<RuntimeException> consumer) {}
        /** Sends a WebDriver BiDi command on the connection of this module and returns its result. */
        default Map<String, Object> command(String method, Map<String, Object> parameters) {
            throw new UnsupportedOperationException("This capture source cannot send WebDriver BiDi commands");
        }
        void onBeforeRequestSent(Consumer<BeforeRequestSent> consumer);
        default void onResponseStarted(Consumer<ResponseDetails> consumer) {}
        void onResponseCompleted(Consumer<ResponseDetails> consumer);
        void onFetchError(Consumer<FetchError> consumer);
        @Override void close();
    }

    static final class OfficialModule implements Module {
        private final BiDi connection;
        private final BiDi ownedConnection;
        private final List<Object> listeners = new ArrayList<>();
        private Consumer<RuntimeException> failureConsumer = failure -> {};
        private boolean closed;

        OfficialModule(BiDi connection, BiDi ownedConnection) {
            this.connection = connection;
            this.ownedConnection = ownedConnection;
        }
        @Override public synchronized void onFailure(Consumer<RuntimeException> consumer) {
            failureConsumer = consumer;
        }
        @Override public Map<String, Object> command(String method, Map<String, Object> parameters) {
            return connection.send(new Command<Map<String, Object>>(method, parameters, Json.MAP_TYPE));
        }
        @Override public void verifyHealth() {
            try { connection.getBidiSessionStatus(); }
            catch (LinkageError failure) {
                throw SeleniumBiDiCompatibility.incompatible("Selenium BiDi health verification is incompatible", failure);
            } catch (RuntimeException failure) {
                BiDiFailureCategory category = failure instanceof org.openqa.selenium.TimeoutException
                        || failure instanceof org.openqa.selenium.NoSuchSessionException
                        || failure instanceof java.io.UncheckedIOException
                        ? BiDiFailureCategory.TRANSPORT_ERROR : BiDiFailureCategory.PROTOCOL_ERROR;
                throw captureFailure(category, "Unable to verify WebDriver BiDi capture health",
                        Map.of(), "VERIFY_CONNECTION", failure);
            }
        }
        private synchronized <T> void listen(String name, java.util.function.Function<Map<String, Object>, T> mapper,
                                             Consumer<T> consumer) {
            if (closed) throw new IllegalStateException("BiDi network capture is closed");
            Event<T> event = new Event<>(name, payload -> {
                try { return mapper.apply(SeleniumBiDiCompatibility.normalizeSizes(payload)); }
                catch (RuntimeException | LinkageError failure) {
                    RuntimeException reported = failure instanceof RuntimeException runtime ? runtime
                            : SeleniumBiDiCompatibility.incompatible("Selenium BiDi event decoding is incompatible", failure);
                    failureConsumer.accept(reported);
                    return null;
                }
            });
            listeners.add(SeleniumBiDiCompatibility.addListener(connection, event, value -> {
                if (value != null) consumer.accept(value);
            }));
        }
        @Override public void onBeforeRequestSent(Consumer<BeforeRequestSent> consumer) {
            listen("network.beforeRequestSent", BeforeRequestSent::fromJsonMap, consumer);
        }
        @Override public void onResponseStarted(Consumer<ResponseDetails> consumer) {
            listen("network.responseStarted", ResponseDetails::fromJsonMap, consumer);
        }
        @Override public void onResponseCompleted(Consumer<ResponseDetails> consumer) {
            listen("network.responseCompleted", ResponseDetails::fromJsonMap, consumer);
        }
        @Override public void onFetchError(Consumer<FetchError> consumer) {
            listen("network.fetchError", FetchError::fromJsonMap, consumer);
        }
        @Override public synchronized void close() {
            if (closed) return;
            closed = true;
            RuntimeException failure = null;
            for (Object listener : listeners) {
                try { SeleniumBiDiCompatibility.removeListener(connection, listener); }
                catch (RuntimeException closeFailure) {
                    if (failure == null) failure = closeFailure;
                    else failure.addSuppressed(closeFailure);
                }
            }
            listeners.clear();
            if (ownedConnection != null) {
                try { ownedConnection.close(); }
                catch (RuntimeException | LinkageError closeFailure) {
                    RuntimeException reported = closeFailure instanceof RuntimeException runtime ? runtime
                            : SeleniumBiDiCompatibility.incompatible("Selenium BiDi close incompatible", closeFailure);
                    if (failure == null) failure = reported;
                    else failure.addSuppressed(reported);
                }
            }
            if (failure != null) throw failure;
        }
    }
}
