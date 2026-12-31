---
search:
  exclude: true
---

# selenium-test-lens-selenium: `io.github.testlens.selenium.network`

Generated binary-surface details. For behavior and examples, return to the [functional reference](../index.md) or follow the mapped documentation link.

## `io.github.testlens.selenium.network.NetworkAssertionError` {#io-github-testlens-selenium-network-networkassertionerror}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkAssertionError(java.lang.String, io.github.testlens.selenium.network.NetworkSummary)
public io.github.testlens.selenium.network.NetworkAssertionError(java.lang.String, io.github.testlens.selenium.network.NetworkSummary, io.github.testlens.selenium.network.NetworkWaitResult)
public io.github.testlens.selenium.network.NetworkSummary summary()
public io.github.testlens.selenium.network.NetworkWaitResult waitResult()
```

## `io.github.testlens.selenium.network.NetworkBody` {#io-github-testlens-selenium-network-networkbody}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkBodyDirection direction()
public synchronized io.github.testlens.selenium.network.NetworkBodyStatus status()
public synchronized java.lang.String reason()
public java.lang.String contentType()
public long sizeBytes()
public synchronized boolean isAvailable()
public synchronized boolean isEmpty()
public synchronized java.lang.String text()
public synchronized io.github.testlens.selenium.network.NetworkJsonBody json()
public synchronized io.github.testlens.selenium.network.NetworkBody assertAvailable()
public synchronized io.github.testlens.selenium.network.NetworkBody assertEmpty()
public synchronized io.github.testlens.selenium.network.NetworkBody assertContains(java.lang.String)
public synchronized void release()
public synchronized java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkBodyCaptureAvailability` {#io-github-testlens-selenium-network-networkbodycaptureavailability}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkBodyCaptureAvailability AVAILABLE
public static final io.github.testlens.selenium.network.NetworkBodyCaptureAvailability DISABLED
public static final io.github.testlens.selenium.network.NetworkBodyCaptureAvailability NOT_STARTED
public static final io.github.testlens.selenium.network.NetworkBodyCaptureAvailability UNSUPPORTED
public static io.github.testlens.selenium.network.NetworkBodyCaptureAvailability[] values()
public static io.github.testlens.selenium.network.NetworkBodyCaptureAvailability valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder` {#io-github-testlens-selenium-network-networkbodycaptureoptions-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder captureRequestBodies(boolean)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder captureResponseBodies(boolean)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder observedRequestsOnly(boolean)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder exportBodies(boolean)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder urlContains(java.lang.String)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder urlRegex(java.lang.String)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder methods(java.lang.String...)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder contentTypes(java.lang.String...)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder browsingContexts(java.lang.String...)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder maxBodyBytes(long)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder maxTotalExportedChars(long)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder maxExportedBodyChars(int)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder redaction(io.github.testlens.core.redaction.PayloadRedactionRules)
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions build()
```

## `io.github.testlens.selenium.network.NetworkBodyCaptureOptions` {#io-github-testlens-selenium-network-networkbodycaptureoptions}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static final long DEFAULT_MAX_BODY_BYTES
public static final long MAX_BODY_BYTES_LIMIT
public static final long DEFAULT_MAX_TOTAL_EXPORTED_CHARS
public static final int DEFAULT_MAX_EXPORTED_BODY_CHARS
public static io.github.testlens.selenium.network.NetworkBodyCaptureOptions disabled()
public static io.github.testlens.selenium.network.NetworkBodyCaptureOptions$Builder builder()
public boolean requestBodies()
public boolean responseBodies()
public boolean enabled()
public boolean captures(io.github.testlens.selenium.network.NetworkBodyDirection)
public boolean observedRequestsOnly()
public boolean exportBodies()
public java.lang.String urlContains()
public java.util.regex.Pattern urlPattern()
public java.util.Set<java.lang.String> methods()
public java.util.List<java.lang.String> contentTypes()
public java.util.List<java.lang.String> browsingContexts()
public long maxBodyBytes()
public long maxTotalExportedChars()
public int maxExportedBodyChars()
public io.github.testlens.core.redaction.PayloadRedactionRules redaction()
```

## `io.github.testlens.selenium.network.NetworkBodyCaptureState` {#io-github-testlens-selenium-network-networkbodycapturestate}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkBodyCaptureAvailability requestBodies()
public io.github.testlens.selenium.network.NetworkBodyCaptureAvailability responseBodies()
public java.lang.String reason()
public io.github.testlens.selenium.network.NetworkBodyCaptureAvailability of(io.github.testlens.selenium.network.NetworkBodyDirection)
public io.github.testlens.selenium.network.NetworkBodyCaptureState requireResponseBodies()
public io.github.testlens.selenium.network.NetworkBodyCaptureState requireRequestBodies()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkBodyDirection` {#io-github-testlens-selenium-network-networkbodydirection}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkBodyDirection REQUEST
public static final io.github.testlens.selenium.network.NetworkBodyDirection RESPONSE
public static io.github.testlens.selenium.network.NetworkBodyDirection[] values()
public static io.github.testlens.selenium.network.NetworkBodyDirection valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkBodyStatus` {#io-github-testlens-selenium-network-networkbodystatus}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkBodyStatus AVAILABLE
public static final io.github.testlens.selenium.network.NetworkBodyStatus REDACTED
public static final io.github.testlens.selenium.network.NetworkBodyStatus EMPTY
public static final io.github.testlens.selenium.network.NetworkBodyStatus DISABLED
public static final io.github.testlens.selenium.network.NetworkBodyStatus FILTERED
public static final io.github.testlens.selenium.network.NetworkBodyStatus UNAVAILABLE
public static final io.github.testlens.selenium.network.NetworkBodyStatus TOO_LARGE
public static final io.github.testlens.selenium.network.NetworkBodyStatus UNSUPPORTED_FORMAT
public static final io.github.testlens.selenium.network.NetworkBodyStatus WITHHELD
public static io.github.testlens.selenium.network.NetworkBodyStatus[] values()
public static io.github.testlens.selenium.network.NetworkBodyStatus valueOf(java.lang.String)
public boolean known()
```

## `io.github.testlens.selenium.network.NetworkCaptureAvailability` {#io-github-testlens-selenium-network-networkcaptureavailability}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkCaptureAvailability REQUIRED
public static final io.github.testlens.selenium.network.NetworkCaptureAvailability OPTIONAL
public static io.github.testlens.selenium.network.NetworkCaptureAvailability[] values()
public static io.github.testlens.selenium.network.NetworkCaptureAvailability valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkCaptureMode` {#io-github-testlens-selenium-network-networkcapturemode}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkCaptureMode OFF
public static final io.github.testlens.selenium.network.NetworkCaptureMode MANUAL
public static final io.github.testlens.selenium.network.NetworkCaptureMode PERFORMANCE_LOGS
public static final io.github.testlens.selenium.network.NetworkCaptureMode BIDI
public static final io.github.testlens.selenium.network.NetworkCaptureMode AUTO
public static io.github.testlens.selenium.network.NetworkCaptureMode[] values()
public static io.github.testlens.selenium.network.NetworkCaptureMode valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkCaptureState` {#io-github-testlens-selenium-network-networkcapturestate}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkCaptureMode requestedMode()
public java.util.Optional<io.github.testlens.selenium.network.NetworkCaptureMode> activeMode()
public io.github.testlens.selenium.network.NetworkDiagnosticsStatus status()
public io.github.testlens.selenium.network.NetworkCaptureAvailability availability()
public boolean available()
public java.lang.String message()
public java.lang.String failureCategory()
public java.lang.String failureStage()
public int startAttempts()
public java.util.Optional<java.lang.Throwable> failure()
public java.util.Map<java.lang.String, java.lang.String> diagnostics()
public java.lang.String describe()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkCapturedBody` {#io-github-testlens-selenium-network-networkcapturedbody}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public java.lang.String requestId()
public long redirectCount()
public io.github.testlens.selenium.network.NetworkBodyDirection direction()
public io.github.testlens.selenium.network.NetworkBodyStatus status()
public java.lang.String reason()
public java.lang.String text()
public boolean truncated()
public long sizeBytes()
public java.lang.String contentType()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkDiagnostics` {#io-github-testlens-selenium-network-networkdiagnostics}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkDiagnostics(org.openqa.selenium.WebDriver)
public io.github.testlens.selenium.network.NetworkDiagnostics(org.openqa.selenium.WebDriver, io.github.testlens.core.OverlayLogger)
public io.github.testlens.selenium.network.NetworkDiagnostics start(io.github.testlens.selenium.network.NetworkDiagnosticsOptions)
public io.github.testlens.selenium.network.NetworkCaptureState captureState()
public io.github.testlens.selenium.network.NetworkDiagnostics stop()
public boolean isStarted()
public java.util.List<io.github.testlens.selenium.network.NetworkEvent> events()
public io.github.testlens.selenium.network.NetworkSummary summary()
public io.github.testlens.selenium.network.NetworkCaptureMode captureMode()
public java.util.Optional<io.github.testlens.selenium.network.NetworkCaptureMode> activeCaptureMode()
public io.github.testlens.selenium.network.NetworkEvent addManualEvent(io.github.testlens.selenium.network.NetworkEvent)
public io.github.testlens.selenium.network.NetworkDiagnosticsResult assertNoFailedRequests()
public io.github.testlens.selenium.network.NetworkWaitResult waitForResponse(java.lang.String, int)
public io.github.testlens.selenium.network.NetworkWaitResult waitForResponse(io.github.testlens.selenium.network.NetworkWaitCondition)
public io.github.testlens.selenium.network.NetworkResponseExpectation expectResponse()
public java.util.Optional<io.github.testlens.selenium.network.NetworkEvent> findMatchingEvent(io.github.testlens.selenium.network.NetworkWaitCondition)
public io.github.testlens.selenium.network.NetworkDiagnosticsResult attachToSession(io.github.testlens.core.trace.UiTestLensSession)
public io.github.testlens.selenium.network.NetworkDiagnosticsResult attachToSession(io.github.testlens.core.trace.UiTestLensSession, java.nio.file.Path)
public java.lang.String exportJson()
public io.github.testlens.selenium.network.NetworkBodyCaptureState bodyCapture()
public java.util.List<io.github.testlens.selenium.network.NetworkCapturedBody> capturedBodies()
public io.github.testlens.selenium.network.NetworkResponseObservation observeResponse(io.github.testlens.selenium.network.NetworkRequestCriteria)
```

## `io.github.testlens.selenium.network.NetworkDiagnosticsException` {#io-github-testlens-selenium-network-networkdiagnosticsexception}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkDiagnosticsException(java.lang.String)
public io.github.testlens.selenium.network.NetworkDiagnosticsException(java.lang.String, java.lang.Throwable)
public java.util.Optional<io.github.testlens.selenium.network.NetworkCaptureState> captureState()
public java.util.Map<java.lang.String, java.lang.String> traceFailureDetails()
```

## `io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder` {#io-github-testlens-selenium-network-networkdiagnosticsoptions-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder captureMode(io.github.testlens.selenium.network.NetworkCaptureMode)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder includeHeaders(boolean)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder maskSensitiveHeaders(boolean)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder failedStatusThreshold(int)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder ignoreUrlPattern(java.lang.String)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder maxCapturedEvents(int)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder hudFilter(io.github.testlens.selenium.network.NetworkHudFilter)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder availability(io.github.testlens.selenium.network.NetworkCaptureAvailability)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder maxStartAttempts(int)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder bodyCapture(io.github.testlens.selenium.network.NetworkBodyCaptureOptions)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder includeQueryParameters(boolean)
public io.github.testlens.selenium.network.NetworkDiagnosticsOptions build()
```

## `io.github.testlens.selenium.network.NetworkDiagnosticsOptions` {#io-github-testlens-selenium-network-networkdiagnosticsoptions}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static final int DEFAULT_MAX_CAPTURED_EVENTS
public static final int MAX_START_ATTEMPTS
public static io.github.testlens.selenium.network.NetworkDiagnosticsOptions defaults()
public static io.github.testlens.selenium.network.NetworkDiagnosticsOptions$Builder builder()
public io.github.testlens.selenium.network.NetworkCaptureMode captureMode()
public boolean includeHeaders()
public boolean maskSensitiveHeaders()
public int failedStatusThreshold()
public java.util.List<java.util.regex.Pattern> ignoredUrlPatterns()
public int maxCapturedEvents()
public io.github.testlens.selenium.network.NetworkHudFilter hudFilter()
public io.github.testlens.selenium.network.NetworkCaptureAvailability availability()
public int maxStartAttempts()
public io.github.testlens.selenium.network.NetworkBodyCaptureOptions bodyCapture()
public boolean includeQueryParameters()
public boolean isIgnored(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkDiagnosticsResult` {#io-github-testlens-selenium-network-networkdiagnosticsresult}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkDiagnosticsResult(io.github.testlens.selenium.network.NetworkDiagnosticsStatus, java.lang.String, io.github.testlens.selenium.network.NetworkSummary, java.lang.Throwable, java.time.Duration)
public static io.github.testlens.selenium.network.NetworkDiagnosticsResult of(io.github.testlens.selenium.network.NetworkDiagnosticsStatus, java.lang.String, io.github.testlens.selenium.network.NetworkSummary, java.time.Duration)
public static io.github.testlens.selenium.network.NetworkDiagnosticsResult failed(java.lang.String, io.github.testlens.selenium.network.NetworkSummary, java.lang.Throwable, java.time.Duration)
public io.github.testlens.selenium.network.NetworkDiagnosticsStatus status()
public java.lang.String message()
public io.github.testlens.selenium.network.NetworkSummary summary()
public java.lang.Throwable exception()
public java.time.Duration elapsed()
```

## `io.github.testlens.selenium.network.NetworkDiagnosticsStatus` {#io-github-testlens-selenium-network-networkdiagnosticsstatus}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus STARTED
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus STOPPED
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus ATTACHED
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus ASSERTION_PASSED
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus ASSERTION_FAILED
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus UNSUPPORTED
public static final io.github.testlens.selenium.network.NetworkDiagnosticsStatus FAILED
public static io.github.testlens.selenium.network.NetworkDiagnosticsStatus[] values()
public static io.github.testlens.selenium.network.NetworkDiagnosticsStatus valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkEvent` {#io-github-testlens-selenium-network-networkevent}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.selenium.network.NetworkEvent request(io.github.testlens.selenium.network.NetworkRequest)
public static io.github.testlens.selenium.network.NetworkEvent response(io.github.testlens.selenium.network.NetworkResponse)
public static io.github.testlens.selenium.network.NetworkEvent failed(io.github.testlens.selenium.network.NetworkFailure)
public static io.github.testlens.selenium.network.NetworkEvent info(java.lang.String)
public static io.github.testlens.selenium.network.NetworkEvent warning(java.lang.String)
public java.lang.String id()
public io.github.testlens.selenium.network.NetworkEventType type()
public io.github.testlens.selenium.network.NetworkRequest request()
public io.github.testlens.selenium.network.NetworkResponse response()
public io.github.testlens.selenium.network.NetworkFailure failure()
public java.lang.String message()
public java.time.Instant timestamp()
public java.util.Map<java.lang.String, java.lang.String> attributes()
public java.lang.String url()
```

## `io.github.testlens.selenium.network.NetworkEventType` {#io-github-testlens-selenium-network-networkeventtype}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkEventType REQUEST
public static final io.github.testlens.selenium.network.NetworkEventType RESPONSE
public static final io.github.testlens.selenium.network.NetworkEventType FAILED
public static final io.github.testlens.selenium.network.NetworkEventType INFO
public static final io.github.testlens.selenium.network.NetworkEventType WARNING
public static io.github.testlens.selenium.network.NetworkEventType[] values()
public static io.github.testlens.selenium.network.NetworkEventType valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkFailure` {#io-github-testlens-selenium-network-networkfailure}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkFailure(java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.time.Instant)
public static io.github.testlens.selenium.network.NetworkFailure of(java.lang.String, java.lang.String, java.lang.String)
public java.lang.String requestId()
public java.lang.String url()
public java.lang.String message()
public java.lang.String failureType()
public java.time.Instant timestamp()
```

## `io.github.testlens.selenium.network.NetworkHudFilter$Builder` {#io-github-testlens-selenium-network-networkhudfilter-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`
- Functional documentation: [docs/advanced/network.md](../../advanced/network.md)

```java
public io.github.testlens.selenium.network.NetworkHudFilter$Builder showRequests(boolean)
public io.github.testlens.selenium.network.NetworkHudFilter$Builder showResponses(boolean)
public io.github.testlens.selenium.network.NetworkHudFilter$Builder showFailures(boolean)
public io.github.testlens.selenium.network.NetworkHudFilter$Builder showFailedResponses(boolean)
public io.github.testlens.selenium.network.NetworkHudFilter$Builder includeUrlPattern(java.lang.String)
public io.github.testlens.selenium.network.NetworkHudFilter$Builder excludeUrlPattern(java.lang.String)
public io.github.testlens.selenium.network.NetworkHudFilter build()
```

## `io.github.testlens.selenium.network.NetworkHudFilter` {#io-github-testlens-selenium-network-networkhudfilter}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`
- Functional documentation: [docs/advanced/network.md](../../advanced/network.md)

```java
public static io.github.testlens.selenium.network.NetworkHudFilter defaults()
public static io.github.testlens.selenium.network.NetworkHudFilter all()
public static io.github.testlens.selenium.network.NetworkHudFilter none()
public static io.github.testlens.selenium.network.NetworkHudFilter$Builder builder()
public boolean showRequests()
public boolean showResponses()
public boolean showFailures()
public boolean showFailedResponses()
public java.util.List<java.lang.String> includeUrlPatterns()
public java.util.List<java.lang.String> excludeUrlPatterns()
```

## `io.github.testlens.selenium.network.NetworkJsonBody` {#io-github-testlens-selenium-network-networkjsonbody}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public boolean has(java.lang.String)
public java.lang.Object value(java.lang.String)
public java.lang.String string(java.lang.String)
public java.math.BigDecimal number(java.lang.String)
public boolean bool(java.lang.String)
public int size(java.lang.String)
public io.github.testlens.selenium.network.NetworkJsonBody assertValue(java.lang.String, java.lang.Object)
public io.github.testlens.selenium.network.NetworkJsonBody assertPresent(java.lang.String)
public io.github.testlens.selenium.network.NetworkJsonBody assertAbsent(java.lang.String)
public io.github.testlens.selenium.network.NetworkJsonBody assertEmpty(java.lang.String)
public io.github.testlens.selenium.network.NetworkJsonBody assertNotEmpty(java.lang.String)
public io.github.testlens.selenium.network.NetworkJsonBody assertSize(java.lang.String, int)
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkLogExporter` {#io-github-testlens-selenium-network-networklogexporter}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkLogExporter()
public java.lang.String export(io.github.testlens.selenium.network.NetworkDiagnostics)
public java.lang.String export(java.util.List<io.github.testlens.selenium.network.NetworkEvent>)
```

## `io.github.testlens.selenium.network.NetworkObservationOutcome` {#io-github-testlens-selenium-network-networkobservationoutcome}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkObservationStatus status()
public java.util.Optional<io.github.testlens.selenium.network.NetworkObservedResponse> response()
public java.lang.String message()
public java.time.Duration elapsed()
public io.github.testlens.selenium.network.NetworkObservedResponse requireResponse()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkObservationStatus` {#io-github-testlens-selenium-network-networkobservationstatus}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkObservationStatus RESPONSE
public static final io.github.testlens.selenium.network.NetworkObservationStatus TRANSPORT_ERROR
public static final io.github.testlens.selenium.network.NetworkObservationStatus TIMED_OUT
public static final io.github.testlens.selenium.network.NetworkObservationStatus CAPTURE_UNAVAILABLE
public static final io.github.testlens.selenium.network.NetworkObservationStatus CLOSED
public static io.github.testlens.selenium.network.NetworkObservationStatus[] values()
public static io.github.testlens.selenium.network.NetworkObservationStatus valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkObservedResponse` {#io-github-testlens-selenium-network-networkobservedresponse}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public java.lang.String requestId()
public java.lang.String method()
public java.lang.String url()
public int status()
public java.lang.String statusText()
public java.lang.String mimeType()
public long redirectCount()
public java.lang.String browsingContext()
public java.time.Duration duration()
public java.util.Map<java.lang.String, java.lang.String> headers()
public boolean isSuccessful()
public io.github.testlens.selenium.network.NetworkBody body()
public io.github.testlens.selenium.network.NetworkBody requestBody()
public io.github.testlens.selenium.network.NetworkJsonBody json()
public io.github.testlens.selenium.network.NetworkObservedResponse assertStatus(int)
public io.github.testlens.selenium.network.NetworkObservedResponse assertStatusBetween(int, int)
public io.github.testlens.selenium.network.NetworkObservedResponse assertSuccessful()
public void release()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkRequest` {#io-github-testlens-selenium-network-networkrequest}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkRequest(java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.time.Instant, java.util.Map<java.lang.String, java.lang.String>)
public static io.github.testlens.selenium.network.NetworkRequest of(java.lang.String, java.lang.String)
public java.lang.String id()
public java.lang.String method()
public java.lang.String url()
public java.lang.String resourceType()
public java.time.Instant timestamp()
public java.util.Map<java.lang.String, java.lang.String> headers()
```

## `io.github.testlens.selenium.network.NetworkRequestCriteria$Builder` {#io-github-testlens-selenium-network-networkrequestcriteria-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkRequestCriteria$Builder method(java.lang.String)
public io.github.testlens.selenium.network.NetworkRequestCriteria$Builder urlContains(java.lang.String)
public io.github.testlens.selenium.network.NetworkRequestCriteria$Builder exactUrl(java.lang.String)
public io.github.testlens.selenium.network.NetworkRequestCriteria$Builder urlRegex(java.lang.String)
public io.github.testlens.selenium.network.NetworkRequestCriteria$Builder browsingContext(java.lang.String)
public io.github.testlens.selenium.network.NetworkRequestCriteria build()
```

## `io.github.testlens.selenium.network.NetworkRequestCriteria` {#io-github-testlens-selenium-network-networkrequestcriteria}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.selenium.network.NetworkRequestCriteria$Builder builder()
public static io.github.testlens.selenium.network.NetworkRequestCriteria of(java.lang.String, java.lang.String)
public java.lang.String method()
public java.lang.String urlContains()
public java.lang.String exactUrl()
public java.util.regex.Pattern urlPattern()
public java.lang.String browsingContext()
public java.lang.String describe()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkResponse` {#io-github-testlens-selenium-network-networkresponse}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkResponse(java.lang.String, java.lang.String, int, java.lang.String, java.lang.String, java.time.Duration, java.time.Instant, java.util.Map<java.lang.String, java.lang.String>)
public static io.github.testlens.selenium.network.NetworkResponse of(java.lang.String, java.lang.String, int)
public java.lang.String requestId()
public java.lang.String url()
public int status()
public java.lang.String statusText()
public java.lang.String mimeType()
public java.time.Duration duration()
public java.time.Instant timestamp()
public java.util.Map<java.lang.String, java.lang.String> headers()
```

## `io.github.testlens.selenium.network.NetworkResponseExpectation` {#io-github-testlens-selenium-network-networkresponseexpectation}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkResponseExpectation urlContains(java.lang.String)
public io.github.testlens.selenium.network.NetworkResponseExpectation urlRegex(java.lang.String)
public io.github.testlens.selenium.network.NetworkResponseExpectation exactUrl(java.lang.String)
public io.github.testlens.selenium.network.NetworkResponseExpectation method(java.lang.String)
public io.github.testlens.selenium.network.NetworkResponseExpectation status(int)
public io.github.testlens.selenium.network.NetworkResponseExpectation statusBetween(int, int)
public io.github.testlens.selenium.network.NetworkWaitResult within(java.time.Duration)
public io.github.testlens.selenium.network.NetworkWaitResult waitNow()
```

## `io.github.testlens.selenium.network.NetworkResponseObservation` {#io-github-testlens-selenium-network-networkresponseobservation}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkRequestCriteria criteria()
public io.github.testlens.selenium.network.NetworkObservedResponse await(java.time.Duration)
public io.github.testlens.selenium.network.NetworkObservationOutcome outcome(java.time.Duration)
public java.util.List<io.github.testlens.selenium.network.NetworkObservedResponse> awaitAll(int, java.time.Duration)
public void close()
public java.lang.String toString()
```

## `io.github.testlens.selenium.network.NetworkSummary` {#io-github-testlens-selenium-network-networksummary}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkSummary(int, int, int, int, int, io.github.testlens.selenium.network.NetworkEvent, io.github.testlens.selenium.network.NetworkDiagnosticsStatus)
public io.github.testlens.selenium.network.NetworkSummary(int, int, int, int, int, int, io.github.testlens.selenium.network.NetworkEvent, io.github.testlens.selenium.network.NetworkDiagnosticsStatus)
public static io.github.testlens.selenium.network.NetworkSummary from(java.util.List<io.github.testlens.selenium.network.NetworkEvent>, int, int, io.github.testlens.selenium.network.NetworkDiagnosticsStatus)
public int totalRequests()
public int totalResponses()
public int failedResponses()
public int failedRequests()
public int ignoredEvents()
public int droppedEvents()
public java.util.Optional<io.github.testlens.selenium.network.NetworkEvent> firstFailure()
public io.github.testlens.selenium.network.NetworkDiagnosticsStatus status()
public boolean hasFailures()
public java.lang.String failureSummary()
```

## `io.github.testlens.selenium.network.NetworkWaitCondition$Builder` {#io-github-testlens-selenium-network-networkwaitcondition-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder urlContains(java.lang.String)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder urlRegex(java.lang.String)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder exactUrl(java.lang.String)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder method(java.lang.String)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder status(int)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder minStatus(int)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder maxStatus(int)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder statusBetween(int, int)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder timeout(java.time.Duration)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder pollInterval(java.time.Duration)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder includeFailedResponses(boolean)
public io.github.testlens.selenium.network.NetworkWaitCondition$Builder matchRequestOnly(boolean)
public io.github.testlens.selenium.network.NetworkWaitCondition build()
```

## `io.github.testlens.selenium.network.NetworkWaitCondition` {#io-github-testlens-selenium-network-networkwaitcondition}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.selenium.network.NetworkWaitCondition$Builder builder()
public boolean matches(io.github.testlens.selenium.network.NetworkEvent, java.util.List<io.github.testlens.selenium.network.NetworkEvent>)
public java.lang.String summary()
public java.lang.String urlContains()
public java.lang.String urlRegex()
public java.lang.String exactUrl()
public java.lang.String method()
public java.lang.Integer status()
public java.lang.Integer minStatus()
public java.lang.Integer maxStatus()
public java.time.Duration timeout()
public java.time.Duration pollInterval()
public boolean includeFailedResponses()
public boolean matchRequestOnly()
```

## `io.github.testlens.selenium.network.NetworkWaitFailureReason` {#io-github-testlens-selenium-network-networkwaitfailurereason}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason NO_MATCHING_RESPONSE
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason NO_MATCHING_REQUEST
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason FAILED_RESPONSE_MATCHED
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason CAPTURE_NOT_STARTED
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason UNSUPPORTED_CAPTURE_MODE
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason CAPTURE_START_FAILED
public static final io.github.testlens.selenium.network.NetworkWaitFailureReason UNKNOWN
public static io.github.testlens.selenium.network.NetworkWaitFailureReason[] values()
public static io.github.testlens.selenium.network.NetworkWaitFailureReason valueOf(java.lang.String)
```

## `io.github.testlens.selenium.network.NetworkWaitResult` {#io-github-testlens-selenium-network-networkwaitresult}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.selenium.network.NetworkWaitResult matched(io.github.testlens.selenium.network.NetworkWaitCondition, io.github.testlens.selenium.network.NetworkEvent, io.github.testlens.selenium.network.NetworkRequest, int, java.time.Duration)
public static io.github.testlens.selenium.network.NetworkWaitResult timedOut(io.github.testlens.selenium.network.NetworkWaitCondition, int, java.time.Duration, io.github.testlens.selenium.network.NetworkSummary)
public static io.github.testlens.selenium.network.NetworkWaitResult failed(io.github.testlens.selenium.network.NetworkWaitCondition, java.lang.String, io.github.testlens.selenium.network.NetworkWaitFailureReason, java.lang.Throwable, int, java.time.Duration)
public static io.github.testlens.selenium.network.NetworkWaitResult skipped(io.github.testlens.selenium.network.NetworkWaitCondition, java.lang.String, io.github.testlens.selenium.network.NetworkWaitFailureReason, int, java.time.Duration)
public io.github.testlens.selenium.network.NetworkWaitStatus status()
public java.lang.String conditionSummary()
public io.github.testlens.selenium.network.NetworkEvent matchedEvent()
public io.github.testlens.selenium.network.NetworkRequest matchedRequest()
public io.github.testlens.selenium.network.NetworkResponse matchedResponse()
public int attempts()
public java.time.Duration elapsed()
public java.lang.String message()
public io.github.testlens.selenium.network.NetworkWaitFailureReason failureReason()
public java.lang.Throwable exception()
```

## `io.github.testlens.selenium.network.NetworkWaitStatus` {#io-github-testlens-selenium-network-networkwaitstatus}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.network`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.selenium.network.NetworkWaitStatus MATCHED
public static final io.github.testlens.selenium.network.NetworkWaitStatus TIMED_OUT
public static final io.github.testlens.selenium.network.NetworkWaitStatus FAILED
public static final io.github.testlens.selenium.network.NetworkWaitStatus SKIPPED
public static io.github.testlens.selenium.network.NetworkWaitStatus[] values()
public static io.github.testlens.selenium.network.NetworkWaitStatus valueOf(java.lang.String)
```
