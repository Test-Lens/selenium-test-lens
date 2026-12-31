# Network bodies and response assertions

Available since **Test Lens 0.8.0**.

Package: `io.github.testlens.selenium.network`<br>
Module: `selenium-test-lens-selenium`<br>
API level: **Advanced**

A test can wait for the response to the request that a UI action sends, and assert on its HTTP status and on its
content. A response with HTTP 200 can still carry a business error, so the two are asserted separately. Request and
response bodies can also be shown in the report, in a redacted form.

Body capture is **off by default**. It uses WebDriver BiDi data collectors on the BiDi connection the driver already
has. Test Lens does not use CDP, Selenium DevTools, performance logs or a proxy, does not replace `fetch` or
`XMLHttpRequest`, and never sends a request again. Where the browser does not offer data collectors, Test Lens says
so and reads nothing; there is no fallback to another technology.

## Example

```java
NetworkDiagnostics network = lens.network().start(NetworkDiagnosticsOptions.builder()
        .captureMode(NetworkCaptureMode.BIDI)
        .bodyCapture(NetworkBodyCaptureOptions.builder()
                .captureResponseBodies(true)
                .observedRequestsOnly(true)
                .build())
        .build());

// Before an action that cannot be repeated: can a body be read in this browser?
network.bodyCapture().requireResponseBodies();

try (NetworkResponseObservation observation = network.observeResponse(
        NetworkRequestCriteria.of("POST", "/api/orders"))) {
    lens.locator(submitButton).click();

    NetworkObservedResponse response = observation.await(Duration.ofSeconds(10));
    response.assertStatus(200);
    response.json()
            .assertValue("result", "OK")
            .assertEmpty("validationErrors")
            .assertPresent("operationReference");
}
```

Create the observation **before** the action. It selects only requests that start after it was created, so a request
that was already in flight cannot be taken for the one the click sends. The wait never repeats the action.

## Enabling body capture

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder -->
```java
NetworkDiagnosticsOptions.Builder bodyCapture(NetworkBodyCaptureOptions bodyCapture)
NetworkDiagnosticsOptions.Builder includeQueryParameters(boolean includeQueryParameters)
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkBodyCaptureOptions -->
```java
static NetworkBodyCaptureOptions disabled()
static NetworkBodyCaptureOptions.Builder builder()
boolean enabled()
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder -->
```java
NetworkBodyCaptureOptions.Builder captureRequestBodies(boolean value)
NetworkBodyCaptureOptions.Builder captureResponseBodies(boolean value)
NetworkBodyCaptureOptions.Builder observedRequestsOnly(boolean value)
NetworkBodyCaptureOptions.Builder exportBodies(boolean value)
NetworkBodyCaptureOptions.Builder urlContains(String value)
NetworkBodyCaptureOptions.Builder urlRegex(String regex)
NetworkBodyCaptureOptions.Builder methods(String... values)
NetworkBodyCaptureOptions.Builder contentTypes(String... values)
NetworkBodyCaptureOptions.Builder browsingContexts(String... values)
NetworkBodyCaptureOptions.Builder maxBodyBytes(long value)
NetworkBodyCaptureOptions.Builder maxExportedBodyChars(int value)
NetworkBodyCaptureOptions.Builder maxTotalExportedChars(long value)
NetworkBodyCaptureOptions.Builder redaction(PayloadRedactionRules value)
NetworkBodyCaptureOptions build()
```

| Option | Default | Meaning |
|---|---|---|
| `captureRequestBodies` | `false` | Read request bodies. |
| `captureResponseBodies` | `false` | Read response bodies. |
| `observedRequestsOnly` | `false` | Read only the exchanges an observation selected. |
| `exportBodies` | `true` | Publish the redacted body in reports and logs. With `false` a body is available to assertions only. |
| `urlContains`, `urlRegex` | none | Read only exchanges whose URL matches. |
| `methods` | all | Read only exchanges with these HTTP methods. |
| `contentTypes` | `application/json`, `+json` types, `text/plain`, `application/x-www-form-urlencoded` | Media types that are read as text. |
| `browsingContexts` | all | Collect only in these windows or tabs. |
| `maxBodyBytes` | 256 KiB | Largest body that is read. The protocol allows up to 200 000 000. |
| `maxExportedBodyChars` | 65 536 | Largest redacted body in a report. A longer one is cut and marked as truncated. |
| `maxTotalExportedChars` | 8 388 608 | Total of all redacted bodies of one capture. |
| `redaction` | personal-data defaults | See [payload redaction](../security/redaction.md#request-and-response-bodies). |

An observation always reads the exchange it selected, whatever the URL and method filters say, because it states the
intent to assert on that exchange. The size limit and the content types apply to it as well.

Body capture works the same in `ObservabilityMode.DEFAULT` and in `FAST`, and does not depend on the HUD.

### What the browser holds

WebDriver BiDi has no URL filter for a data collector. While capture is running, the browser keeps the body of every
request and response of the selected browsing contexts, up to `maxBodyBytes` each. Test Lens decides after the
response event what to do with it:

- A body that passes the filters is read once and released in the browser with the same command.
- A body that the filters exclude is released without being transferred to the test.
- A body over the limit is not stored by the browser at all.
- `stop()`, a restart and the end of the session remove the collector, which releases whatever is left.

Without a URL filter this includes requests the browser makes for itself, for example the `data:,` document that
Firefox loads into a new window.

Use `browsingContexts` and a small `maxBodyBytes` to narrow what the browser holds. A filter on export would not be
such a limit, and Test Lens does not present it as one.

## Checking availability

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkDiagnostics -->
```java
NetworkBodyCaptureState bodyCapture()
List<NetworkCapturedBody> capturedBodies()
NetworkResponseObservation observeResponse(NetworkRequestCriteria criteria)
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkBodyCaptureState -->
```java
NetworkBodyCaptureAvailability requestBodies()
NetworkBodyCaptureAvailability responseBodies()
NetworkBodyCaptureAvailability of(NetworkBodyDirection direction)
String reason()
NetworkBodyCaptureState requireResponseBodies()
NetworkBodyCaptureState requireRequestBodies()
```

| `NetworkBodyCaptureAvailability` | Meaning |
|---|---|
| `AVAILABLE` | A data collector is installed for this direction. |
| `DISABLED` | The direction is not enabled in the options. |
| `NOT_STARTED` | Network capture is not running in BiDi mode, or was lost. |
| `UNSUPPORTED` | The browser, the remote end or the Selenium version did not accept a data collector. `reason()` holds the answer. |

`requireResponseBodies()` and `requireRequestBodies()` throw `NetworkDiagnosticsException` with the reason. Call them
before an operation that cannot be undone, so the test stops before the click and not after it.

When the browser accepts a collector for responses and refuses one for requests, Test Lens captures responses and
reports request bodies as `UNSUPPORTED`.

## Observing a response

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkRequestCriteria -->
```java
static NetworkRequestCriteria of(String method, String urlContains)
static NetworkRequestCriteria.Builder builder()
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkRequestCriteria$Builder -->
```java
NetworkRequestCriteria.Builder method(String value)
NetworkRequestCriteria.Builder urlContains(String value)
NetworkRequestCriteria.Builder exactUrl(String value)
NetworkRequestCriteria.Builder urlRegex(String regex)
NetworkRequestCriteria.Builder browsingContext(String value)
NetworkRequestCriteria build()
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkResponseObservation -->
```java
NetworkRequestCriteria criteria()
NetworkObservedResponse await(Duration timeout)
NetworkObservationOutcome outcome(Duration timeout)
List<NetworkObservedResponse> awaitAll(int count, Duration timeout)
void close()
```

`await(timeout)` returns the response to the first matching request, or throws `NetworkAssertionError`.
`outcome(timeout)` returns the same result without throwing. `awaitAll(count, timeout)` returns the responses to
the first `count` matching requests, in the order the requests were sent.

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkObservationOutcome -->
```java
NetworkObservationStatus status()
Optional<NetworkObservedResponse> response()
String message()
Duration elapsed()
NetworkObservedResponse requireResponse()
```

| `NetworkObservationStatus` | Meaning |
|---|---|
| `RESPONSE` | The server answered. The status can be 4xx or 5xx; that is for the test to assert. |
| `TRANSPORT_ERROR` | The request failed without a response, for example a refused connection. |
| `TIMED_OUT` | No matching request produced a response in time. The message says whether a matching request was sent. |
| `CAPTURE_UNAVAILABLE` | Capture is not running, was restarted or stopped, or the BiDi connection was lost. |
| `CLOSED` | The observation was closed or the waiting thread was interrupted. |

Correlation rules:

- Requests are matched by the BiDi request id. Parallel requests to the same endpoint are separate exchanges, each with
  its own bodies.
- A redirected request keeps its id. The observation follows it and returns the final response, with
  `redirectCount()` greater than zero. WebDriver BiDi exposes only the body of the final response, so a redirect hop
  is never read and never shown with the body of the response that followed it.
- Events can arrive in any order. A response that arrives before its request event is bound to the observation
  before its body is handled, so the body is read and not released as unwanted.
- An observation takes only requests that were sent after it was created. Test Lens remembers the ids of the last
  16 384 requests of the capture for this, independently of how many events it retains; a request it no longer
  remembers is treated as old.
- `browsingContext(...)` limits an observation to one window or tab.
- A session can have up to 64 open observations. Close an observation when its assertions are done; `close()`
  releases the content it holds and leaves the capture and the BiDi connection running.
- `stop()` and a restart end every observation of the capture. A wait on such an observation still returns a
  response that had arrived, with bodies in the state `UNAVAILABLE`; a new observation is needed after a restart.

## Asserting on the response

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkObservedResponse -->
```java
String requestId()
String method()
String url()
int status()
String statusText()
String mimeType()
long redirectCount()
String browsingContext()
Duration duration()
Map<String, String> headers()
boolean isSuccessful()
NetworkBody body()
NetworkBody requestBody()
NetworkJsonBody json()
NetworkObservedResponse assertStatus(int expected)
NetworkObservedResponse assertStatusBetween(int minimum, int maximum)
NetworkObservedResponse assertSuccessful()
void release()
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkBody -->
```java
NetworkBodyDirection direction()
NetworkBodyStatus status()
String reason()
String contentType()
long sizeBytes()
boolean isAvailable()
boolean isEmpty()
String text()
NetworkJsonBody json()
NetworkBody assertAvailable()
NetworkBody assertEmpty()
NetworkBody assertContains(String fragment)
void release()
```

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkJsonBody -->
```java
boolean has(String path)
Object value(String path)
String string(String path)
BigDecimal number(String path)
boolean bool(String path)
int size(String path)
NetworkJsonBody assertValue(String path, Object expected)
NetworkJsonBody assertPresent(String path)
NetworkJsonBody assertAbsent(String path)
NetworkJsonBody assertEmpty(String path)
NetworkJsonBody assertNotEmpty(String path)
NetworkJsonBody assertSize(String path, int expected)
```

A path names a field with dots and an array element with an index, for example `customer.cards[0].brand`. An empty
path is the document itself. `assertValue` compares numbers by value, so `100` equals `100.0`, and accepts a `List`
or a `Map` for arrays and objects. `assertEmpty` accepts an empty array, an empty object, an empty string and `null`.

```java
// HTTP 200 with a business error
response.assertStatus(200);
response.json()
        .assertValue("result", "REJECTED")
        .assertSize("validationErrors", 2)
        .assertValue("validationErrors[0].code", "MISSING_CONSENT");

// HTTP 400 with a JSON body
response.assertStatus(400);
response.json().assertValue("error", "VALIDATION");

// The body the page sent
response.requestBody().json().assertValue("amount", 100);
```

### Body states

| `NetworkBodyStatus` | Meaning | `text()` and `json()` |
|---|---|---|
| `AVAILABLE` | The body was read. | Return the content. |
| `REDACTED` | Only for `NetworkCapturedBody`: the published copy has masked values. | — |
| `EMPTY` | The body was read and has zero bytes, or HTTP rules a body out. | `text()` returns `""`; `json()` throws. |
| `DISABLED` | Capture is not enabled for this direction. | Throw. |
| `FILTERED` | A filter of body capture excludes this exchange. | Throw. |
| `UNAVAILABLE` | The browser, the protocol or the connection could not provide the body. | Throw. |
| `TOO_LARGE` | The body is over `maxBodyBytes` and was not read. | Throw. |
| `UNSUPPORTED_FORMAT` | The content type is not read as text, or the bytes are not valid text in the declared charset. | Throw. |
| `WITHHELD` | Only for `NetworkCapturedBody`: the content could not be made safe for publication. | — |

`EMPTY` is stated without a read only where a body cannot exist: a response with status 204, 205 or 304, a
response to `HEAD`, a request that declares `Content-Length: 0`, and a `GET` or `HEAD` request that declares
neither a length nor a content type. In every other case the body is read, and it is `EMPTY` only when the browser
returned zero bytes. A size of zero announced by the browser is not taken as proof.

A body that is missing for any reason other than `EMPTY` never satisfies an assertion. `assertEmpty()` passes only
for `EMPTY`, and every read of a body that is not available throws `NetworkAssertionError` with the state and its
reason. A body announced as JSON that is not valid JSON is `AVAILABLE` as text, and `json()` throws.

For diagnostics that must not fail the test, read `status()` and `reason()` instead of asserting.

## Content for assertions and content for artifacts

Test Lens keeps two forms of a body apart.

1. **For assertions.** The content as the browser received it, in memory, for the observation that asked for it. It
   is not written anywhere. `close()` on the observation, `release()`, `stop()`, a restart and the end of the
   session drop it, including a parsed `NetworkJsonBody` the test still refers to; reading it afterwards throws.
2. **For artifacts.** A redacted copy, `NetworkCapturedBody`. Only this form reaches `report.html`, the trace JSON,
   the network log, log sinks, Allure attachments made from them, and the Failure Bundle.

<!-- API SIGNATURES: io.github.testlens.selenium.network.NetworkCapturedBody -->
```java
String requestId()
long redirectCount()
NetworkBodyDirection direction()
NetworkBodyStatus status()
String reason()
String text()
boolean truncated()
long sizeBytes()
String contentType()
```

The redacted copy is produced by `RedactionPolicy.redactPayload(...)` with the rules of
`NetworkBodyCaptureOptions.redaction(...)`; see [payload redaction](../security/redaction.md#request-and-response-bodies).
If the content cannot be made safe, it is not published: the copy has the status `WITHHELD`, an empty text and the
reason. That is the case when redaction is disabled, when a body announced as JSON cannot be parsed, when text
that begins like JSON is neither one JSON document nor one document a line, and when an allow-list is configured for
content without structure.

An assertion can use a protected value and still not reveal it. When `assertValue` fails on a field that the
redaction rules protect, the message names the field and shows the replacement of the redaction policy in place of
both the actual and the expected value. `toString()` of the response and of its bodies never contains content.
Values of fields that are not protected are shown, so the message of an ordinary business assertion stays useful:

```text
... field 'result' expected "OK" but was "REJECTED"
... field 'customer.personalId' expected [REDACTED] but was [REDACTED]
```

Set `exportBodies(false)` when assertions need a body that must not appear in any artifact, even redacted.

## In the report

Each request in the **Network** part of a step, and in the list of requests outside steps, has expandable details:

- **Request headers** and **Response headers**, when `includeHeaders(true)` is set; sensitive headers are masked.
- **Query parameters**: names only by default; values, redacted, with `includeQueryParameters(true)`.
- **Request body** and **Response body**: the redacted text, JSON laid out for reading, with its content type, size
  and whether it was cut.
- **Network timing**: DNS, connect, TLS, waiting and download where the browser reports them.
- **Capture status**: for each body one of available, values redacted, empty, capture disabled, not captured,
  unavailable, skipped over the size limit, skipped as unsupported format, withheld for security, not read before
  the capture ended.

A body is written once, at its request. The session telemetry table links to it, the event table refers to it, and
the embedded raw JSON of the report leaves it out. A part without data is not shown as an empty field; the capture
status says why it is missing.

`trace.json` holds the same redacted text in the attributes of the `NETWORK_BODY_RECORDED` event;
`TraceJsonExportOptions.Builder.includeNetworkBodies(false)` leaves the text out and keeps the status. The network
log of `exportJson()` has `requestBodyCapture`, `responseBodyCapture` and a `bodies` array. On a response event
these two attributes say what was decided when the response arrived; `PENDING` means that the body was to be read,
and its final state is in `bodies` and in the `NETWORK_BODY_RECORDED` event. The Failure Bundle's
`network-summary.json` holds the availability and a count per body state, never content.

## Performance

- With body capture off, Test Lens sends no additional command and installs no collector.
- BiDi commands are never sent from the thread that delivers browser events. One daemon thread per capture reads
  bodies, from a queue of 256 entries. When the queue is full a body is reported as `UNAVAILABLE` instead of
  delaying events.
- Reading a body is one BiDi command on the existing connection. It is not an HTTP request to the application and
  not a WebDriver HTTP command, so it does not appear in the WebDriver command history.
- A read that an observation waits for goes before the reads of other traffic, also when the queue is full: the
  last piece of background work then gives way and is reported as `UNAVAILABLE`. The observation gets the content
  before the copy for artifacts is prepared, so an assertion does not wait for redaction. `capturedBodies()` lists
  that copy a moment later.
- JSON is parsed for redaction once per exported body, and for assertions only when `json()` is called.
- `stop()` and the end of the session wait up to 1.5 seconds for reads that are in progress, so that the bodies of
  the last exchanges before a failure reach the report. A body that is not read by then is reported as not read.

Measured values are in the [performance audit](../performance-audit.md#network-body-capture).

## Compatibility

| Environment | Result | How it was established |
|---|---|---|
| Chrome 159, local, headless and headed | Request and response bodies work | Browser integration tests |
| Firefox 162, local, headless and headed | Request and response bodies work | Browser integration tests |
| Chrome 159 through Selenium Grid 4.53.0 | Request and response bodies work | Browser integration tests |
| Selenium Java 4.39.0 to 4.55.0 | The command API used is unchanged in all ten tested versions | Selenium runtime matrix |
| A remote end without data collectors | Events are captured; bodies are `UNSUPPORTED` with the reason | Unit tests with scripted protocol answers, not a real browser |
| BrowserStack | **Not verified** | No run against BrowserStack was made |

The minimum Selenium version is unchanged: 4.39.0.

## Limitations

- The browser holds every body of the selected browsing contexts up to `maxBodyBytes` until Test Lens releases it;
  see [What the browser holds](#what-the-browser-holds).
- Only the body of the final response of a redirect chain is available.
- A request body is recognised by its `Content-Length` and `Content-Type` headers. A request other than `GET` or
  `HEAD` that declares neither is reported as `UNSUPPORTED_FORMAT`, not as empty.
- A request that was already in flight when the capture started has no request event. If its response arrives after
  an observation was created, it cannot be told from a new request and is bound when it matches the criteria. Start
  the capture before the page sends the requests a test will observe.
- Binary content is not read. Add a media type to `contentTypes` only if it is text.
- A body over `maxBodyBytes` is not read in part; it is reported as `TOO_LARGE`.
- Bodies of requests that the browser serves from its cache, and of responses to navigations that replace the
  document while they load, can be unavailable in the browser. They are reported as `UNAVAILABLE`.
- Firefox can answer a release that directly follows a response with `no such network data` and store the body a
  moment later. Test Lens repeats such a release once; a body that is still held after that is released when the
  collector is removed.
- With `ManualEvent` capture (`MANUAL` mode) observations work on the supplied events and bodies are `DISABLED`.
