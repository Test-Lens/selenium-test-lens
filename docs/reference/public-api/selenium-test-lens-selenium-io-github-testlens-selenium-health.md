---
search:
  exclude: true
---

# selenium-test-lens-selenium: `io.github.testlens.selenium.health`

Generated binary-surface details. For behavior and examples, return to the [functional reference](../index.md) or follow the mapped documentation link.

## `io.github.testlens.selenium.health.PageHealth` {#io-github-testlens-selenium-health-pagehealth}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public io.github.testlens.selenium.health.PageHealthDiagnosis inspect()
public io.github.testlens.selenium.health.PageHealthDiagnosis check()
public boolean isHealthy()
public io.github.testlens.selenium.health.PageHealthDiagnosis assertHealthy()
public io.github.testlens.selenium.health.PageHealthDiagnosis assertUnhealthy(io.github.testlens.selenium.health.PageHealthCategory)
public io.github.testlens.selenium.health.PageHealthDiagnosis assertHttpStatus(int)
public java.util.Optional<io.github.testlens.selenium.health.PageHealthDiagnosis> lastDiagnosis()
public io.github.testlens.selenium.health.PageHealthOptions options()
public io.github.testlens.selenium.health.PageHealthScope expect(io.github.testlens.selenium.health.PageHealthCategory, io.github.testlens.selenium.health.PageHealthCategory...)
public io.github.testlens.selenium.health.PageHealthScope expectHttpStatus(int, int...)
public io.github.testlens.selenium.health.PageHealthScope withMode(io.github.testlens.selenium.health.PageHealthMode)
public io.github.testlens.selenium.health.PageHealthScope withPolicy(io.github.testlens.selenium.health.PageHealthCategory, io.github.testlens.selenium.health.PageHealthPolicy)
public io.github.testlens.selenium.health.PageHealthScope withoutDetector(java.lang.String)
```

## `io.github.testlens.selenium.health.PageHealthCategory` {#io-github-testlens-selenium-health-pagehealthcategory}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final io.github.testlens.selenium.health.PageHealthCategory DNS_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory NETWORK_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory CONNECTION_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory CONNECTION_TIMEOUT
public static final io.github.testlens.selenium.health.PageHealthCategory TLS_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory CERTIFICATE_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory PROXY_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory GATEWAY_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory HTTP_SERVER_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory SERVICE_UNAVAILABLE
public static final io.github.testlens.selenium.health.PageHealthCategory HTTP_CLIENT_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory RATE_LIMITED
public static final io.github.testlens.selenium.health.PageHealthCategory BROWSER_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory BROWSER_CRASH
public static final io.github.testlens.selenium.health.PageHealthCategory SESSION_LOST
public static final io.github.testlens.selenium.health.PageHealthCategory APPLICATION_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory CUSTOM_ERROR
public static final io.github.testlens.selenium.health.PageHealthCategory UNKNOWN_PAGE_ERROR
public static io.github.testlens.selenium.health.PageHealthCategory[] values()
public static io.github.testlens.selenium.health.PageHealthCategory valueOf(java.lang.String)
public io.github.testlens.selenium.health.PageHealthPolicy defaultPolicy()
```

## `io.github.testlens.selenium.health.PageHealthConfidence` {#io-github-testlens-selenium-health-pagehealthconfidence}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final io.github.testlens.selenium.health.PageHealthConfidence CONFIRMED
public static final io.github.testlens.selenium.health.PageHealthConfidence HIGH
public static final io.github.testlens.selenium.health.PageHealthConfidence SUSPECTED
public static io.github.testlens.selenium.health.PageHealthConfidence[] values()
public static io.github.testlens.selenium.health.PageHealthConfidence valueOf(java.lang.String)
public boolean isAtLeast(io.github.testlens.selenium.health.PageHealthConfidence)
```

## `io.github.testlens.selenium.health.PageHealthDetector` {#io-github-testlens-selenium-health-pagehealthdetector}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `ADVANCED_API`
- Type kind: `interface`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public abstract java.util.Optional<io.github.testlens.selenium.health.PageHealthDiagnosis> detect(io.github.testlens.selenium.health.PageHealthSnapshot)
public default java.lang.String name()
```

## `io.github.testlens.selenium.health.PageHealthDiagnosis$Builder` {#io-github-testlens-selenium-health-pagehealthdiagnosis-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public io.github.testlens.selenium.health.PageHealthDiagnosis$Builder httpStatus(int)
public io.github.testlens.selenium.health.PageHealthDiagnosis$Builder browserErrorCode(java.lang.String)
public io.github.testlens.selenium.health.PageHealthDiagnosis$Builder signature(java.lang.String)
public io.github.testlens.selenium.health.PageHealthDiagnosis$Builder summary(java.lang.String)
public io.github.testlens.selenium.health.PageHealthDiagnosis$Builder supportingSignal(java.lang.String)
public io.github.testlens.selenium.health.PageHealthDiagnosis build()
```

## `io.github.testlens.selenium.health.PageHealthDiagnosis` {#io-github-testlens-selenium-health-pagehealthdiagnosis}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static io.github.testlens.selenium.health.PageHealthDiagnosis$Builder unhealthy(io.github.testlens.selenium.health.PageHealthCategory, io.github.testlens.selenium.health.PageHealthConfidence, io.github.testlens.selenium.health.PageHealthSource)
public static io.github.testlens.selenium.health.PageHealthDiagnosis healthy()
public static io.github.testlens.selenium.health.PageHealthDiagnosis unknown(java.lang.String)
public io.github.testlens.selenium.health.PageHealthState state()
public boolean isHealthy()
public boolean isUnhealthy()
public io.github.testlens.selenium.health.PageHealthCategory category()
public io.github.testlens.selenium.health.PageHealthConfidence confidence()
public io.github.testlens.selenium.health.PageHealthSource source()
public java.util.OptionalInt httpStatus()
public java.lang.String browserErrorCode()
public java.lang.String signature()
public java.lang.String summary()
public java.lang.String url()
public java.lang.String title()
public java.lang.String documentId()
public boolean frameContext()
public java.lang.String detector()
public java.time.Instant detectedAt()
public java.util.List<java.lang.String> supportingSignals()
public io.github.testlens.selenium.health.PageHealthDiagnosis$Builder toBuilder()
public java.lang.String describe()
public java.lang.String toString()
```

## `io.github.testlens.selenium.health.PageHealthException` {#io-github-testlens-selenium-health-pagehealthexception}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public io.github.testlens.selenium.health.PageHealthException(io.github.testlens.selenium.health.PageHealthDiagnosis, java.lang.String, java.lang.String, java.time.Duration, java.lang.Throwable)
public io.github.testlens.selenium.health.PageHealthDiagnosis diagnosis()
public io.github.testlens.selenium.health.PageHealthCategory category()
public java.lang.String operation()
public java.lang.String target()
public java.time.Duration elapsed()
```

## `io.github.testlens.selenium.health.PageHealthGuard$Checkpoint` {#io-github-testlens-selenium-health-pagehealthguard-checkpoint}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `INTERNAL_STYLE_PUBLIC`
- Type kind: `class`

```java
public void afterMiss()
public java.lang.RuntimeException beforeFailure(java.lang.RuntimeException)
public java.lang.RuntimeException translate(java.lang.RuntimeException)
```

## `io.github.testlens.selenium.health.PageHealthGuard` {#io-github-testlens-selenium-health-pagehealthguard}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `INTERNAL_STYLE_PUBLIC`
- Type kind: `class`

```java
public io.github.testlens.selenium.health.PageHealthGuard(org.openqa.selenium.WebDriver, io.github.testlens.selenium.health.PageHealthOptions, io.github.testlens.core.OverlayLogger, io.github.testlens.core.redaction.RedactionPolicy)
public static io.github.testlens.selenium.health.PageHealthGuard of(io.github.testlens.selenium.health.PageHealth)
public io.github.testlens.selenium.health.PageHealth facade()
public io.github.testlens.selenium.health.PageHealthGuard$Checkpoint checkpoint(java.lang.String, java.lang.String, long)
public void close()
public boolean isClosed()
```

## `io.github.testlens.selenium.health.PageHealthMode` {#io-github-testlens-selenium-health-pagehealthmode}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final io.github.testlens.selenium.health.PageHealthMode FAIL_FAST
public static final io.github.testlens.selenium.health.PageHealthMode REPORT_ONLY
public static final io.github.testlens.selenium.health.PageHealthMode DISABLED
public static io.github.testlens.selenium.health.PageHealthMode[] values()
public static io.github.testlens.selenium.health.PageHealthMode valueOf(java.lang.String)
```

## `io.github.testlens.selenium.health.PageHealthOptions$Builder` {#io-github-testlens-selenium-health-pagehealthoptions-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public io.github.testlens.selenium.health.PageHealthOptions$Builder mode(io.github.testlens.selenium.health.PageHealthMode)
public io.github.testlens.selenium.health.PageHealthOptions$Builder policy(io.github.testlens.selenium.health.PageHealthCategory, io.github.testlens.selenium.health.PageHealthPolicy)
public io.github.testlens.selenium.health.PageHealthOptions$Builder httpStatusPolicy(int, io.github.testlens.selenium.health.PageHealthPolicy)
public io.github.testlens.selenium.health.PageHealthOptions$Builder failFastConfidence(io.github.testlens.selenium.health.PageHealthConfidence)
public io.github.testlens.selenium.health.PageHealthOptions$Builder probeInterval(java.time.Duration)
public io.github.testlens.selenium.health.PageHealthOptions$Builder maxProbesPerOperation(int)
public io.github.testlens.selenium.health.PageHealthOptions$Builder ignoreUrl(java.lang.String)
public io.github.testlens.selenium.health.PageHealthOptions$Builder signature(io.github.testlens.selenium.health.PageHealthSignature)
public io.github.testlens.selenium.health.PageHealthOptions$Builder detector(io.github.testlens.selenium.health.PageHealthDetector)
public io.github.testlens.selenium.health.PageHealthOptions$Builder disableDetector(java.lang.String)
public io.github.testlens.selenium.health.PageHealthOptions$Builder applicationErrorSignatures(boolean)
public io.github.testlens.selenium.health.PageHealthOptions build()
```

## `io.github.testlens.selenium.health.PageHealthOptions` {#io-github-testlens-selenium-health-pagehealthoptions}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final java.lang.String BROWSER_ERROR_PAGE_DETECTOR
public static final java.lang.String MAIN_DOCUMENT_STATUS_DETECTOR
public static final java.lang.String INFRASTRUCTURE_SIGNATURES_DETECTOR
public static final java.lang.String APPLICATION_SIGNATURES_DETECTOR
public static io.github.testlens.selenium.health.PageHealthOptions defaults()
public static io.github.testlens.selenium.health.PageHealthOptions disabled()
public static io.github.testlens.selenium.health.PageHealthOptions$Builder builder()
public io.github.testlens.selenium.health.PageHealthOptions$Builder toBuilder()
public io.github.testlens.selenium.health.PageHealthMode mode()
public java.util.Map<io.github.testlens.selenium.health.PageHealthCategory, io.github.testlens.selenium.health.PageHealthPolicy> categoryPolicies()
public java.util.Map<java.lang.Integer, io.github.testlens.selenium.health.PageHealthPolicy> statusPolicies()
public io.github.testlens.selenium.health.PageHealthConfidence failFastConfidence()
public java.time.Duration probeInterval()
public int maxProbesPerOperation()
public java.util.List<java.lang.String> ignoredUrls()
public java.util.List<io.github.testlens.selenium.health.PageHealthSignature> signatures()
public java.util.List<io.github.testlens.selenium.health.PageHealthDetector> detectors()
public java.util.Set<java.lang.String> disabledDetectors()
public boolean applicationErrorSignatures()
public io.github.testlens.selenium.health.PageHealthPolicy policyFor(io.github.testlens.selenium.health.PageHealthCategory, int)
```

## `io.github.testlens.selenium.health.PageHealthPolicy` {#io-github-testlens-selenium-health-pagehealthpolicy}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final io.github.testlens.selenium.health.PageHealthPolicy FAIL_FAST
public static final io.github.testlens.selenium.health.PageHealthPolicy REPORT_ONLY
public static final io.github.testlens.selenium.health.PageHealthPolicy IGNORE
public static io.github.testlens.selenium.health.PageHealthPolicy[] values()
public static io.github.testlens.selenium.health.PageHealthPolicy valueOf(java.lang.String)
```

## `io.github.testlens.selenium.health.PageHealthScope` {#io-github-testlens-selenium-health-pagehealthscope}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public boolean isClosed()
public void close()
```

## `io.github.testlens.selenium.health.PageHealthSignature$Builder` {#io-github-testlens-selenium-health-pagehealthsignature-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public io.github.testlens.selenium.health.PageHealthSignature$Builder category(io.github.testlens.selenium.health.PageHealthCategory)
public io.github.testlens.selenium.health.PageHealthSignature$Builder confidence(io.github.testlens.selenium.health.PageHealthConfidence)
public io.github.testlens.selenium.health.PageHealthSignature$Builder visibleSelector(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSignature$Builder titleContains(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSignature$Builder textContains(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSignature$Builder urlContains(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSignature$Builder httpStatus(int)
public io.github.testlens.selenium.health.PageHealthSignature build()
```

## `io.github.testlens.selenium.health.PageHealthSignature` {#io-github-testlens-selenium-health-pagehealthsignature}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static io.github.testlens.selenium.health.PageHealthSignature$Builder builder(java.lang.String)
public java.lang.String name()
public io.github.testlens.selenium.health.PageHealthCategory category()
public io.github.testlens.selenium.health.PageHealthConfidence confidence()
public java.lang.String visibleSelector()
```

## `io.github.testlens.selenium.health.PageHealthSnapshot$Builder` {#io-github-testlens-selenium-health-pagehealthsnapshot-builder}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `ADVANCED_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder documentUrl(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder title(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder readyState(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder httpStatus(int)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder browserErrorPage(boolean)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder browserErrorCode(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder visibleText(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder frameContext(boolean)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder documentId(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot$Builder matchedSignature(java.lang.String)
public io.github.testlens.selenium.health.PageHealthSnapshot build()
```

## `io.github.testlens.selenium.health.PageHealthSnapshot` {#io-github-testlens-selenium-health-pagehealthsnapshot}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `ADVANCED_API`
- Type kind: `class`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final int MAX_VISIBLE_TEXT
public static io.github.testlens.selenium.health.PageHealthSnapshot$Builder builder()
public java.lang.String documentUrl()
public java.lang.String title()
public java.lang.String readyState()
public java.util.OptionalInt httpStatus()
public boolean browserErrorPage()
public java.lang.String browserErrorCode()
public java.lang.String visibleText()
public boolean frameContext()
public java.lang.String documentId()
public java.util.Set<java.lang.String> matchedSignatures()
```

## `io.github.testlens.selenium.health.PageHealthSource` {#io-github-testlens-selenium-health-pagehealthsource}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final io.github.testlens.selenium.health.PageHealthSource WEBDRIVER_EXCEPTION
public static final io.github.testlens.selenium.health.PageHealthSource BROWSER_INTERNAL_URL
public static final io.github.testlens.selenium.health.PageHealthSource BROWSER_ERROR_CODE
public static final io.github.testlens.selenium.health.PageHealthSource DOM_SIGNATURE
public static final io.github.testlens.selenium.health.PageHealthSource PAGE_TITLE
public static final io.github.testlens.selenium.health.PageHealthSource VISIBLE_TEXT
public static final io.github.testlens.selenium.health.PageHealthSource MAIN_DOCUMENT_HTTP_STATUS
public static final io.github.testlens.selenium.health.PageHealthSource CUSTOM_DETECTOR
public static io.github.testlens.selenium.health.PageHealthSource[] values()
public static io.github.testlens.selenium.health.PageHealthSource valueOf(java.lang.String)
```

## `io.github.testlens.selenium.health.PageHealthState` {#io-github-testlens-selenium-health-pagehealthstate}

- Artifact/module: `selenium-test-lens-selenium`
- Package: `io.github.testlens.selenium.health`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/features/page-health-guard.md](../../features/page-health-guard.md)

```java
public static final io.github.testlens.selenium.health.PageHealthState HEALTHY
public static final io.github.testlens.selenium.health.PageHealthState UNHEALTHY
public static final io.github.testlens.selenium.health.PageHealthState UNKNOWN
public static io.github.testlens.selenium.health.PageHealthState[] values()
public static io.github.testlens.selenium.health.PageHealthState valueOf(java.lang.String)
```
