---
search:
  exclude: true
---

# selenium-test-lens-core: `io.github.testlens.core.trace`

Generated binary-surface details. For behavior and examples, return to the [functional reference](../index.md) or follow the mapped documentation link.

## `io.github.testlens.core.trace.PassedTraceRetention` {#io-github-testlens-core-trace-passedtraceretention}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/trace.md](../../observability/trace.md)

```java
public static final io.github.testlens.core.trace.PassedTraceRetention RETAIN_TRACE
public static final io.github.testlens.core.trace.PassedTraceRetention SUMMARY_ONLY
public static io.github.testlens.core.trace.PassedTraceRetention[] values()
public static io.github.testlens.core.trace.PassedTraceRetention valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.RetryOutcomePolicy` {#io-github-testlens-core-trace-retryoutcomepolicy}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/flakiness.md](../../observability/flakiness.md)

```java
public static final io.github.testlens.core.trace.RetryOutcomePolicy REPORT_ONLY
public static final io.github.testlens.core.trace.RetryOutcomePolicy WARN
public static final io.github.testlens.core.trace.RetryOutcomePolicy FAIL_AFTER_N
public static final io.github.testlens.core.trace.RetryOutcomePolicy FAIL_ON_ANY_RETRY
public static io.github.testlens.core.trace.RetryOutcomePolicy[] values()
public static io.github.testlens.core.trace.RetryOutcomePolicy valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.RetryPolicyViolationException` {#io-github-testlens-core-trace-retrypolicyviolationexception}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/observability/flakiness.md](../../observability/flakiness.md)

```java
public io.github.testlens.core.trace.RetryPolicyViolationException(io.github.testlens.core.trace.RetryOutcomePolicy, io.github.testlens.core.trace.RetrySummary)
public io.github.testlens.core.trace.RetryOutcomePolicy policy()
public io.github.testlens.core.trace.RetrySummary retrySummary()
```

## `io.github.testlens.core.trace.RetrySummary` {#io-github-testlens-core-trace-retrysummary}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/flakiness.md](../../observability/flakiness.md)

```java
public io.github.testlens.core.trace.RetrySummary(long, java.time.Duration, boolean, io.github.testlens.core.trace.RetryOutcomePolicy, boolean, java.util.Map<java.lang.String, java.lang.Long>, java.util.Map<java.lang.String, java.lang.Long>, java.util.Map<java.lang.String, java.lang.Long>)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public long totalRetries()
public java.time.Duration timeLost()
public boolean flakyCandidate()
public io.github.testlens.core.trace.RetryOutcomePolicy policy()
public boolean policyTriggered()
public java.util.Map<java.lang.String, java.lang.Long> byAction()
public java.util.Map<java.lang.String, java.lang.Long> byLocator()
public java.util.Map<java.lang.String, java.lang.Long> byException()
```

## `io.github.testlens.core.trace.SensorDiagnostics$Evidence` {#io-github-testlens-core-trace-sensordiagnostics-evidence}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `record`

```java
public io.github.testlens.core.trace.SensorDiagnostics$Evidence(int, int, int, int, int, java.util.Map<io.github.testlens.core.trace.TraceStatus, java.lang.Integer>)
public io.github.testlens.core.trace.SensorDiagnostics$Observation presence()
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public int recordedEvents()
public int namedEvents()
public int missingNameEvents()
public int unknownNameEvents()
public int eventsWithTiming()
public java.util.Map<io.github.testlens.core.trace.TraceStatus, java.lang.Integer> recordedStatuses()
```

## `io.github.testlens.core.trace.SensorDiagnostics$Kind` {#io-github-testlens-core-trace-sensordiagnostics-kind}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind STEPS
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind LOCATOR_OPERATIONS
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind NATIVE_OPERATIONS
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind ASSERTIONS
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind TECHNICAL_OBSERVATIONS
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind ASSERTION_POLLING
public static final io.github.testlens.core.trace.SensorDiagnostics$Kind RECOVERY_RETRIES
public static io.github.testlens.core.trace.SensorDiagnostics$Kind[] values()
public static io.github.testlens.core.trace.SensorDiagnostics$Kind valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorDiagnostics$Observation` {#io-github-testlens-core-trace-sensordiagnostics-observation}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorDiagnostics$Observation CONFIRMED
public static final io.github.testlens.core.trace.SensorDiagnostics$Observation UNKNOWN
public static io.github.testlens.core.trace.SensorDiagnostics$Observation[] values()
public static io.github.testlens.core.trace.SensorDiagnostics$Observation valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability` {#io-github-testlens-core-trace-sensordiagnostics-traceavailability}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability IN_PROGRESS
public static final io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability NO_RECORDED_LOSS
public static final io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability INCOMPLETE
public static final io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability SUMMARY_ONLY
public static final io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability UNKNOWN
public static io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability[] values()
public static io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorDiagnostics` {#io-github-testlens-core-trace-sensordiagnostics}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public java.lang.String sessionId()
public io.github.testlens.core.trace.TraceStatus sessionStatus()
public io.github.testlens.core.trace.SensorDiagnostics$TraceAvailability traceAvailability()
public int retainedEventCount()
public int otherRetainedEventCount()
public java.util.Map<io.github.testlens.core.trace.SensorDiagnostics$Kind, io.github.testlens.core.trace.SensorDiagnostics$Evidence> evidence()
public io.github.testlens.core.trace.SensorDiagnostics$Evidence evidence(io.github.testlens.core.trace.SensorDiagnostics$Kind)
public java.lang.String toString()
```

## `io.github.testlens.core.trace.SensorFailure$AssertionDetails` {#io-github-testlens-core-trace-sensorfailure-assertiondetails}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `record`

```java
public io.github.testlens.core.trace.SensorFailure$AssertionDetails(java.lang.String, io.github.testlens.core.trace.SensorFailure$Outcome, java.util.Optional<java.lang.String>, io.github.testlens.core.trace.SensorFailure$TargetOrigin, java.util.Optional<java.time.Duration>)
public java.util.Optional<java.lang.String> stepName()
public java.util.Optional<java.time.Duration> configuredTimeout()
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String operation()
public io.github.testlens.core.trace.SensorFailure$Outcome outcome()
public java.util.Optional<java.lang.String> targetLabel()
public io.github.testlens.core.trace.SensorFailure$TargetOrigin targetOrigin()
public java.util.Optional<java.time.Duration> elapsed()
```

## `io.github.testlens.core.trace.SensorFailure$Correlation` {#io-github-testlens-core-trace-sensorfailure-correlation}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorFailure$Correlation CONFIRMED
public static final io.github.testlens.core.trace.SensorFailure$Correlation UNKNOWN
public static io.github.testlens.core.trace.SensorFailure$Correlation[] values()
public static io.github.testlens.core.trace.SensorFailure$Correlation valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorFailure$Outcome` {#io-github-testlens-core-trace-sensorfailure-outcome}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorFailure$Outcome FAILED
public static final io.github.testlens.core.trace.SensorFailure$Outcome TIMED_OUT
public static io.github.testlens.core.trace.SensorFailure$Outcome[] values()
public static io.github.testlens.core.trace.SensorFailure$Outcome valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorFailure$Reason` {#io-github-testlens-core-trace-sensorfailure-reason}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorFailure$Reason MATCHED_ASSERTION
public static final io.github.testlens.core.trace.SensorFailure$Reason NO_FINAL_THROWABLE
public static final io.github.testlens.core.trace.SensorFailure$Reason NO_ASSERTION_REFERENCE
public static final io.github.testlens.core.trace.SensorFailure$Reason AMBIGUOUS_CAUSE_CHAIN
public static final io.github.testlens.core.trace.SensorFailure$Reason INCOMPLETE_CAUSE_CHAIN
public static final io.github.testlens.core.trace.SensorFailure$Reason NO_RETAINED_ASSERTION
public static final io.github.testlens.core.trace.SensorFailure$Reason AMBIGUOUS_RETAINED_ASSERTION
public static final io.github.testlens.core.trace.SensorFailure$Reason DIAGNOSTIC_UNAVAILABLE
public static io.github.testlens.core.trace.SensorFailure$Reason[] values()
public static io.github.testlens.core.trace.SensorFailure$Reason valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorFailure$StepExecution` {#io-github-testlens-core-trace-sensorfailure-stepexecution}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `record`

```java
public io.github.testlens.core.trace.SensorFailure$StepExecution(java.lang.String, java.lang.String)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String executionId()
public java.lang.String name()
```

## `io.github.testlens.core.trace.SensorFailure$TargetOrigin` {#io-github-testlens-core-trace-sensorfailure-targetorigin}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.SensorFailure$TargetOrigin EXPLICIT_USER
public static final io.github.testlens.core.trace.SensorFailure$TargetOrigin INHERITED_USER
public static final io.github.testlens.core.trace.SensorFailure$TargetOrigin UNKNOWN
public static io.github.testlens.core.trace.SensorFailure$TargetOrigin[] values()
public static io.github.testlens.core.trace.SensorFailure$TargetOrigin valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.SensorFailure` {#io-github-testlens-core-trace-sensorfailure}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceStatus sessionStatus()
public io.github.testlens.core.trace.SensorFailure$Correlation correlation()
public io.github.testlens.core.trace.SensorFailure$Reason reason()
public java.util.Optional<io.github.testlens.core.trace.SensorFailure$AssertionDetails> assertion()
public java.util.Optional<java.time.Duration> configuredTimeout()
public java.util.Optional<io.github.testlens.core.trace.SensorFailure$StepExecution> step()
public java.util.List<io.github.testlens.core.trace.SensorFailure$StepExecution> stepPath()
public boolean stepPathComplete()
```

## `io.github.testlens.core.trace.SensorMetadata$Builder` {#io-github-testlens-core-trace-sensormetadata-builder}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.SensorMetadata$Builder category(java.lang.String)
public io.github.testlens.core.trace.SensorMetadata$Builder description(java.lang.String)
public io.github.testlens.core.trace.SensorMetadata$Builder environment(java.lang.String)
public io.github.testlens.core.trace.SensorMetadata build()
```

## `io.github.testlens.core.trace.SensorMetadata` {#io-github-testlens-core-trace-sensormetadata}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.core.trace.SensorMetadata$Builder builder(java.lang.String, java.lang.String)
public java.lang.String id()
public java.lang.String name()
public java.lang.String category()
public java.lang.String description()
public java.lang.String environment()
```

## `io.github.testlens.core.trace.TraceArtifact` {#io-github-testlens-core-trace-traceartifact}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static final java.lang.String ID
public static final java.lang.String STATUS
public static final java.lang.String STATUS_REASON
public static final java.lang.String PURPOSE
public static final java.lang.String OPERATION_ID
public static final java.lang.String SESSION_ID
public static final java.lang.String SIZE_BYTES
public static final java.lang.String SHA256
public static io.github.testlens.core.trace.TraceArtifact screenshot(java.lang.String, java.nio.file.Path)
public static io.github.testlens.core.trace.TraceArtifact video(java.lang.String, java.nio.file.Path)
public static io.github.testlens.core.trace.TraceArtifact url(java.lang.String, io.github.testlens.core.trace.TraceArtifactType, java.lang.String)
public static io.github.testlens.core.trace.TraceArtifact customFile(java.lang.String, java.nio.file.Path, java.lang.String)
public static io.github.testlens.core.trace.TraceArtifact networkLog(java.lang.String, java.nio.file.Path)
public static io.github.testlens.core.trace.TraceArtifact unavailable(java.lang.String, io.github.testlens.core.trace.TraceArtifactType, io.github.testlens.core.trace.TraceArtifactStatus, java.lang.String)
public io.github.testlens.core.trace.TraceArtifact withMetadata(java.lang.String, java.lang.String)
public io.github.testlens.core.trace.TraceArtifact withStatus(io.github.testlens.core.trace.TraceArtifactStatus, java.lang.String)
public java.lang.String id()
public io.github.testlens.core.trace.TraceArtifactStatus status()
public java.lang.String statusReason()
public java.lang.String purpose()
public java.lang.String operationId()
public long sizeBytes()
public java.lang.String sha256()
public java.lang.String name()
public io.github.testlens.core.trace.TraceArtifactType type()
public java.lang.String path()
public java.lang.String url()
public java.lang.String mediaType()
public java.time.Instant createdAt()
public java.util.Map<java.lang.String, java.lang.String> metadata()
```

## `io.github.testlens.core.trace.TraceArtifactStatus` {#io-github-testlens-core-trace-traceartifactstatus}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.TraceArtifactStatus CAPTURED
public static final io.github.testlens.core.trace.TraceArtifactStatus CAPTURE_FAILED
public static final io.github.testlens.core.trace.TraceArtifactStatus REDACTION_FAILED
public static final io.github.testlens.core.trace.TraceArtifactStatus WRITE_FAILED
public static final io.github.testlens.core.trace.TraceArtifactStatus MISSING
public static final io.github.testlens.core.trace.TraceArtifactStatus SKIPPED_BY_CONFIGURATION
public static io.github.testlens.core.trace.TraceArtifactStatus[] values()
public static io.github.testlens.core.trace.TraceArtifactStatus valueOf(java.lang.String)
public boolean published()
```

## `io.github.testlens.core.trace.TraceArtifactType` {#io-github-testlens-core-trace-traceartifacttype}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.TraceArtifactType SCREENSHOT
public static final io.github.testlens.core.trace.TraceArtifactType VIDEO
public static final io.github.testlens.core.trace.TraceArtifactType HTML
public static final io.github.testlens.core.trace.TraceArtifactType JSON
public static final io.github.testlens.core.trace.TraceArtifactType TEXT_LOG
public static final io.github.testlens.core.trace.TraceArtifactType BROWSER_LOG
public static final io.github.testlens.core.trace.TraceArtifactType NETWORK_LOG
public static final io.github.testlens.core.trace.TraceArtifactType CUSTOM_FILE
public static final io.github.testlens.core.trace.TraceArtifactType CUSTOM_URL
public static io.github.testlens.core.trace.TraceArtifactType[] values()
public static io.github.testlens.core.trace.TraceArtifactType valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.TraceAssertionFailure` {#io-github-testlens-core-trace-traceassertionfailure}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `INTERNAL_STYLE_PUBLIC`
- Type kind: `interface`

```java
public abstract java.lang.String assertionOperationId()
```

## `io.github.testlens.core.trace.TraceEvent$Builder` {#io-github-testlens-core-trace-traceevent-builder}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceEvent$Builder id(java.lang.String)
public io.github.testlens.core.trace.TraceEvent$Builder type(io.github.testlens.core.trace.TraceEventType)
public io.github.testlens.core.trace.TraceEvent$Builder status(io.github.testlens.core.trace.TraceStatus)
public io.github.testlens.core.trace.TraceEvent$Builder name(java.lang.String)
public io.github.testlens.core.trace.TraceEvent$Builder message(java.lang.String)
public io.github.testlens.core.trace.TraceEvent$Builder timestamp(java.time.Instant)
public io.github.testlens.core.trace.TraceEvent$Builder duration(java.time.Duration)
public io.github.testlens.core.trace.TraceEvent$Builder parentId(java.lang.String)
public io.github.testlens.core.trace.TraceEvent$Builder failure(io.github.testlens.core.trace.TraceFailure)
public io.github.testlens.core.trace.TraceEvent$Builder artifact(io.github.testlens.core.trace.TraceArtifact)
public io.github.testlens.core.trace.TraceEvent$Builder artifacts(java.util.List<io.github.testlens.core.trace.TraceArtifact>)
public io.github.testlens.core.trace.TraceEvent$Builder attribute(java.lang.String, java.lang.String)
public io.github.testlens.core.trace.TraceEvent$Builder attributes(java.util.Map<java.lang.String, java.lang.String>)
public io.github.testlens.core.trace.TraceEvent build()
```

## `io.github.testlens.core.trace.TraceEvent` {#io-github-testlens-core-trace-traceevent}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static final java.lang.String CONTEXT_THREAD
public static io.github.testlens.core.trace.TraceEvent$Builder builder(io.github.testlens.core.trace.TraceEventType, io.github.testlens.core.trace.TraceStatus, java.lang.String)
public static io.github.testlens.core.trace.TraceEvent started(io.github.testlens.core.trace.TraceEventType, java.lang.String)
public static io.github.testlens.core.trace.TraceEvent passed(io.github.testlens.core.trace.TraceEventType, java.lang.String, java.time.Duration)
public static io.github.testlens.core.trace.TraceEvent failed(io.github.testlens.core.trace.TraceEventType, java.lang.String, java.lang.Throwable, java.time.Duration)
public static io.github.testlens.core.trace.TraceEvent info(java.lang.String, java.lang.String)
public static io.github.testlens.core.trace.TraceEvent custom(java.lang.String, java.lang.String)
public io.github.testlens.core.trace.TraceEvent$Builder toBuilder()
public java.lang.String id()
public io.github.testlens.core.trace.TraceEventType type()
public io.github.testlens.core.trace.TraceStatus status()
public java.lang.String name()
public java.lang.String message()
public java.time.Instant timestamp()
public java.time.Duration duration()
public java.lang.String parentId()
public io.github.testlens.core.trace.TraceFailure failure()
public java.util.List<io.github.testlens.core.trace.TraceArtifact> artifacts()
public java.util.Map<java.lang.String, java.lang.String> attributes()
```

## `io.github.testlens.core.trace.TraceEventType` {#io-github-testlens-core-trace-traceeventtype}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.TraceEventType SESSION_STARTED
public static final io.github.testlens.core.trace.TraceEventType SESSION_FINISHED
public static final io.github.testlens.core.trace.TraceEventType STEP_STARTED
public static final io.github.testlens.core.trace.TraceEventType STEP_PASSED
public static final io.github.testlens.core.trace.TraceEventType STEP_FAILED
public static final io.github.testlens.core.trace.TraceEventType ACTION_STARTED
public static final io.github.testlens.core.trace.TraceEventType ACTION_PASSED
public static final io.github.testlens.core.trace.TraceEventType ACTION_FAILED
public static final io.github.testlens.core.trace.TraceEventType ASSERTION_STARTED
public static final io.github.testlens.core.trace.TraceEventType ASSERTION_PASSED
public static final io.github.testlens.core.trace.TraceEventType ASSERTION_FAILED
public static final io.github.testlens.core.trace.TraceEventType BUSINESS_ASSERTION_STARTED
public static final io.github.testlens.core.trace.TraceEventType BUSINESS_ASSERTION_PASSED
public static final io.github.testlens.core.trace.TraceEventType BUSINESS_ASSERTION_FAILED
public static final io.github.testlens.core.trace.TraceEventType OVERLAY_DETECTED
public static final io.github.testlens.core.trace.TraceEventType OVERLAY_HANDLED
public static final io.github.testlens.core.trace.TraceEventType ACTIONABILITY_CHECK
public static final io.github.testlens.core.trace.TraceEventType LOCATOR_RESOLVE
public static final io.github.testlens.core.trace.TraceEventType LOCATOR_ACTION
public static final io.github.testlens.core.trace.TraceEventType RETRY
public static final io.github.testlens.core.trace.TraceEventType RETRY_SUMMARY
public static final io.github.testlens.core.trace.TraceEventType FAILURE_BUNDLE
public static final io.github.testlens.core.trace.TraceEventType NETWORK_EVENT
public static final io.github.testlens.core.trace.TraceEventType NETWORK_WAIT
public static final io.github.testlens.core.trace.TraceEventType SCREENSHOT
public static final io.github.testlens.core.trace.TraceEventType VIDEO
public static final io.github.testlens.core.trace.TraceEventType ARTIFACT_ATTACHED
public static final io.github.testlens.core.trace.TraceEventType CUSTOM
public static io.github.testlens.core.trace.TraceEventType[] values()
public static io.github.testlens.core.trace.TraceEventType valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.TraceFailure$Cause` {#io-github-testlens-core-trace-tracefailure-cause}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `record`

```java
public io.github.testlens.core.trace.TraceFailure$Cause(java.lang.String, java.lang.String)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String exceptionType()
public java.lang.String message()
```

## `io.github.testlens.core.trace.TraceFailure` {#io-github-testlens-core-trace-tracefailure}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceFailure(java.lang.String, java.lang.String, java.lang.String, java.util.Map<java.lang.String, java.lang.String>)
public io.github.testlens.core.trace.TraceFailure(java.lang.String, java.lang.String, java.lang.String, java.util.Map<java.lang.String, java.lang.String>, java.util.List<io.github.testlens.core.trace.TraceFailure$Cause>)
public static io.github.testlens.core.trace.TraceFailure from(java.lang.Throwable, boolean)
public io.github.testlens.core.trace.TraceFailure withDetail(java.lang.String, java.lang.String)
public java.lang.String message()
public java.lang.String exceptionType()
public java.lang.String stackTrace()
public java.util.Map<java.lang.String, java.lang.String> details()
public java.util.List<io.github.testlens.core.trace.TraceFailure$Cause> causes()
public java.util.Optional<io.github.testlens.core.trace.TraceFailure$Cause> rootCause()
```

## `io.github.testlens.core.trace.TraceFailureDetails` {#io-github-testlens-core-trace-tracefailuredetails}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `interface`

```java
public abstract java.util.Map<java.lang.String, java.lang.String> traceFailureDetails()
public default java.lang.String traceFailureType()
```

## `io.github.testlens.core.trace.TraceJsonExportOptions$Builder` {#io-github-testlens-core-trace-tracejsonexportoptions-builder}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder includeStackTraces(boolean)
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder includeArtifactMetadata(boolean)
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder includeMissingArtifacts(boolean)
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder includeCommandHistory(boolean)
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder includeNetworkBodies(boolean)
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder artifactBaseDirectory(java.nio.file.Path)
public io.github.testlens.core.trace.TraceJsonExportOptions build()
```

## `io.github.testlens.core.trace.TraceJsonExportOptions` {#io-github-testlens-core-trace-tracejsonexportoptions}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.core.trace.TraceJsonExportOptions defaults()
public static io.github.testlens.core.trace.TraceJsonExportOptions$Builder builder()
public boolean includeStackTraces()
public boolean includeArtifactMetadata()
public boolean includeMissingArtifacts()
public boolean includeCommandHistory()
public boolean includeNetworkBodies()
public java.nio.file.Path artifactBaseDirectory()
public io.github.testlens.core.trace.TraceJsonExportOptions$Builder toBuilder()
```

## `io.github.testlens.core.trace.TraceJsonExporter` {#io-github-testlens-core-trace-tracejsonexporter}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static final java.nio.file.Path DEFAULT_SUITE_OUTPUT_PATH
public io.github.testlens.core.trace.TraceJsonExporter()
public java.lang.String export(io.github.testlens.core.trace.UiTestLensSession)
public java.lang.String export(io.github.testlens.core.trace.UiTestLensSession, boolean)
public java.lang.String export(io.github.testlens.core.trace.UiTestLensSession, io.github.testlens.core.trace.TraceJsonExportOptions)
public java.nio.file.Path exportTo(io.github.testlens.core.trace.UiTestLensSession, java.nio.file.Path)
public java.nio.file.Path exportTo(io.github.testlens.core.trace.UiTestLensSession, java.nio.file.Path, io.github.testlens.core.trace.TraceJsonExportOptions)
public java.nio.file.Path exportToDefault(io.github.testlens.core.trace.UiTestLensSession)
public java.nio.file.Path exportToDefault(io.github.testlens.core.trace.UiTestLensSession, io.github.testlens.core.trace.TraceJsonExportOptions)
public java.lang.String exportSuite(java.util.List<io.github.testlens.core.trace.UiTestLensSession>)
public java.lang.String exportSuite(java.util.List<io.github.testlens.core.trace.UiTestLensSession>, io.github.testlens.core.trace.TraceJsonExportOptions)
public java.nio.file.Path exportSuiteTo(java.util.List<io.github.testlens.core.trace.UiTestLensSession>, java.nio.file.Path)
public java.nio.file.Path exportSuiteTo(java.util.List<io.github.testlens.core.trace.UiTestLensSession>, java.nio.file.Path, io.github.testlens.core.trace.TraceJsonExportOptions)
public java.nio.file.Path exportSuiteToDefault(java.util.List<io.github.testlens.core.trace.UiTestLensSession>)
public java.nio.file.Path exportSuiteToDefault(java.util.List<io.github.testlens.core.trace.UiTestLensSession>, io.github.testlens.core.trace.TraceJsonExportOptions)
```

## `io.github.testlens.core.trace.TraceLogSink` {#io-github-testlens-core-trace-tracelogsink}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceLogSink(io.github.testlens.core.trace.UiTestLensSession)
public void accept(io.github.testlens.core.logging.UiTestLensLogEntry)
```

## `io.github.testlens.core.trace.TraceMetadata$Builder` {#io-github-testlens-core-trace-tracemetadata-builder}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceMetadata$Builder startedAt(java.time.Instant)
public io.github.testlens.core.trace.TraceMetadata$Builder finishedAt(java.time.Instant)
public io.github.testlens.core.trace.TraceMetadata$Builder status(io.github.testlens.core.trace.TraceStatus)
public io.github.testlens.core.trace.TraceMetadata$Builder environment(java.lang.String)
public io.github.testlens.core.trace.TraceMetadata$Builder label(java.lang.String, java.lang.String)
public io.github.testlens.core.trace.TraceMetadata$Builder labels(java.util.Map<java.lang.String, java.lang.String>)
public io.github.testlens.core.trace.TraceMetadata build()
```

## `io.github.testlens.core.trace.TraceMetadata` {#io-github-testlens-core-trace-tracemetadata}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static io.github.testlens.core.trace.TraceMetadata$Builder builder(java.lang.String, java.lang.String)
public io.github.testlens.core.trace.TraceMetadata$Builder toBuilder()
public java.lang.String sessionId()
public java.lang.String name()
public java.time.Instant startedAt()
public java.time.Instant finishedAt()
public io.github.testlens.core.trace.TraceStatus status()
public java.lang.String environment()
public java.util.Map<java.lang.String, java.lang.String> labels()
```

## `io.github.testlens.core.trace.TraceRetentionOptions$Builder` {#io-github-testlens-core-trace-traceretentionoptions-builder}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/observability/trace.md](../../observability/trace.md)

```java
public io.github.testlens.core.trace.TraceRetentionOptions$Builder maxEvents(int)
public io.github.testlens.core.trace.TraceRetentionOptions$Builder maxBytes(long)
public io.github.testlens.core.trace.TraceRetentionOptions$Builder maxEventBytes(long)
public io.github.testlens.core.trace.TraceRetentionOptions$Builder passedSessionRetention(io.github.testlens.core.trace.PassedTraceRetention)
public io.github.testlens.core.trace.TraceRetentionOptions build()
```

## `io.github.testlens.core.trace.TraceRetentionOptions` {#io-github-testlens-core-trace-traceretentionoptions}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/observability/trace.md](../../observability/trace.md)

```java
public static io.github.testlens.core.trace.TraceRetentionOptions defaults()
public static io.github.testlens.core.trace.TraceRetentionOptions$Builder builder()
public int maxEvents()
public long maxBytes()
public long maxEventBytes()
public io.github.testlens.core.trace.PassedTraceRetention passedSessionRetention()
```

## `io.github.testlens.core.trace.TraceStatus` {#io-github-testlens-core-trace-tracestatus}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `enum`

```java
public static final io.github.testlens.core.trace.TraceStatus STARTED
public static final io.github.testlens.core.trace.TraceStatus PASSED
public static final io.github.testlens.core.trace.TraceStatus FAILED
public static final io.github.testlens.core.trace.TraceStatus SKIPPED
public static final io.github.testlens.core.trace.TraceStatus INFO
public static final io.github.testlens.core.trace.TraceStatus WARNING
public static final io.github.testlens.core.trace.TraceStatus ERROR
public static io.github.testlens.core.trace.TraceStatus[] values()
public static io.github.testlens.core.trace.TraceStatus valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.TraceStep` {#io-github-testlens-core-trace-tracestep}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `record`

```java
public io.github.testlens.core.trace.TraceStep(java.lang.String, java.lang.String, io.github.testlens.core.trace.TraceStatus, java.time.Instant, java.time.Instant, java.time.Duration, io.github.testlens.core.trace.TraceFailure)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String id()
public java.lang.String name()
public io.github.testlens.core.trace.TraceStatus status()
public java.time.Instant startedAt()
public java.time.Instant endedAt()
public java.time.Duration duration()
public io.github.testlens.core.trace.TraceFailure failure()
```

## `io.github.testlens.core.trace.TraceTimeline` {#io-github-testlens-core-trace-tracetimeline}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public io.github.testlens.core.trace.TraceTimeline()
public synchronized io.github.testlens.core.trace.TraceEvent add(io.github.testlens.core.trace.TraceEvent)
public synchronized java.util.List<io.github.testlens.core.trace.TraceEvent> events()
```

## `io.github.testlens.core.trace.UiTestLensSession$DiagnosticStepScope` {#io-github-testlens-core-trace-uitestlenssession-diagnosticstepscope}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `INTERNAL_STYLE_PUBLIC`
- Type kind: `class`

```java
public void bodyStarted()
public void close()
```

## `io.github.testlens.core.trace.UiTestLensSession` {#io-github-testlens-core-trace-uitestlenssession}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace`
- Classification: `ADVANCED_API`
- Type kind: `class`

```java
public static final java.lang.String TEST_ID_LABEL
public static final java.lang.String TEST_ATTEMPT_LABEL
public static io.github.testlens.core.trace.UiTestLensSession start(java.lang.String)
public static io.github.testlens.core.trace.UiTestLensSession start(java.lang.String, io.github.testlens.core.trace.RetryOutcomePolicy, int)
public static io.github.testlens.core.trace.UiTestLensSession start(java.lang.String, io.github.testlens.core.trace.RetryOutcomePolicy, int, io.github.testlens.core.redaction.RedactionPolicy)
public static io.github.testlens.core.trace.UiTestLensSession start(java.lang.String, io.github.testlens.core.trace.RetryOutcomePolicy, int, io.github.testlens.core.redaction.RedactionPolicy, io.github.testlens.core.trace.TraceRetentionOptions)
public static io.github.testlens.core.trace.UiTestLensSession start(java.lang.String, io.github.testlens.core.trace.RetryOutcomePolicy, int, io.github.testlens.core.redaction.RedactionPolicy, io.github.testlens.core.trace.TraceRetentionOptions, io.github.testlens.core.trace.command.CommandHistoryOptions)
public io.github.testlens.core.trace.command.CommandTimeline commandTimeline()
public io.github.testlens.core.trace.command.CommandHistory commandHistory()
public java.lang.String id()
public synchronized io.github.testlens.core.trace.TraceMetadata metadata()
public synchronized void markSensor(io.github.testlens.core.trace.SensorMetadata)
public synchronized java.util.Optional<io.github.testlens.core.trace.SensorMetadata> sensor()
public synchronized java.util.Optional<io.github.testlens.core.trace.SensorDiagnostics> sensorDiagnostics()
public synchronized java.util.Optional<io.github.testlens.core.trace.SensorFailure> sensorFailure()
public synchronized io.github.testlens.core.trace.UiTestLensSession$DiagnosticStepScope openDiagnosticStepScope()
public synchronized java.util.List<io.github.testlens.core.trace.TraceEvent> events()
public synchronized java.util.List<io.github.testlens.core.trace.TraceArtifact> artifacts()
public synchronized io.github.testlens.core.trace.RetrySummary retrySummary()
public synchronized io.github.testlens.core.trace.TraceEvent addEvent(io.github.testlens.core.trace.TraceEvent)
public synchronized io.github.testlens.core.trace.TraceArtifact attachArtifact(io.github.testlens.core.trace.TraceArtifact)
public synchronized java.util.Optional<java.nio.file.Path> artifactFile(io.github.testlens.core.trace.TraceArtifact)
public synchronized void describeAttempt(java.lang.String, int)
public io.github.testlens.core.trace.TraceArtifact attachScreenshot(java.lang.String, java.nio.file.Path)
public io.github.testlens.core.trace.TraceArtifact attachVideo(java.lang.String, java.nio.file.Path)
public io.github.testlens.core.trace.TraceArtifact attachUrl(java.lang.String, io.github.testlens.core.trace.TraceArtifactType, java.lang.String)
public synchronized void finishPassed()
public synchronized void finishFailed(java.lang.Throwable)
public synchronized void finishSkipped(java.lang.String)
public java.lang.String exportJson()
public java.lang.String exportJson(io.github.testlens.core.trace.TraceJsonExportOptions)
public java.nio.file.Path exportJson(java.nio.file.Path)
public java.nio.file.Path exportJson(java.nio.file.Path, io.github.testlens.core.trace.TraceJsonExportOptions)
public java.nio.file.Path exportJsonReport()
public java.nio.file.Path exportJsonReport(io.github.testlens.core.trace.TraceJsonExportOptions)
public java.lang.String exportHtml()
public java.lang.String exportHtml(io.github.testlens.core.trace.export.TraceHtmlExportOptions)
public java.nio.file.Path exportHtml(java.nio.file.Path)
public java.nio.file.Path exportHtml(java.nio.file.Path, io.github.testlens.core.trace.export.TraceHtmlExportOptions)
public java.nio.file.Path exportHtmlReport()
public java.nio.file.Path exportHtmlReport(io.github.testlens.core.trace.export.TraceHtmlExportOptions)
```
