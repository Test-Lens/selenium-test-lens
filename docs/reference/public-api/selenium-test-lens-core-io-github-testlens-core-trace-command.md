---
search:
  exclude: true
---

# selenium-test-lens-core: `io.github.testlens.core.trace.command`

Generated binary-surface details. For behavior and examples, return to the [functional reference](../index.md) or follow the mapped documentation link.

## `io.github.testlens.core.trace.command.CommandCallSite` {#io-github-testlens-core-trace-command-commandcallsite}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `ADVANCED_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.CommandCallSite UNKNOWN
public io.github.testlens.core.trace.command.CommandCallSite(java.lang.String, java.lang.String, java.lang.String, long, long)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String api()
public java.lang.String via()
public java.lang.String caller()
public long waitId()
public long path()
```

## `io.github.testlens.core.trace.command.CommandCaptureMode` {#io-github-testlens-core-trace-command-commandcapturemode}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.CommandCaptureMode SESSION
public static final io.github.testlens.core.trace.command.CommandCaptureMode FACADE
public static final io.github.testlens.core.trace.command.CommandCaptureMode OFF
public static io.github.testlens.core.trace.command.CommandCaptureMode[] values()
public static io.github.testlens.core.trace.command.CommandCaptureMode valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.command.CommandCategory` {#io-github-testlens-core-trace-command-commandcategory}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.CommandCategory ACTION
public static final io.github.testlens.core.trace.command.CommandCategory NAVIGATION
public static final io.github.testlens.core.trace.command.CommandCategory FIND
public static final io.github.testlens.core.trace.command.CommandCategory READ
public static final io.github.testlens.core.trace.command.CommandCategory SCRIPT
public static final io.github.testlens.core.trace.command.CommandCategory CONTEXT
public static final io.github.testlens.core.trace.command.CommandCategory COOKIE
public static final io.github.testlens.core.trace.command.CommandCategory ALERT
public static final io.github.testlens.core.trace.command.CommandCategory CAPTURE
public static final io.github.testlens.core.trace.command.CommandCategory SESSION
public static final io.github.testlens.core.trace.command.CommandCategory EVENT
public static final io.github.testlens.core.trace.command.CommandCategory OTHER
public static io.github.testlens.core.trace.command.CommandCategory[] values()
public static io.github.testlens.core.trace.command.CommandCategory valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.command.CommandContext$Mark` {#io-github-testlens-core-trace-command-commandcontext-mark}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `LOW_LEVEL_API`
- Type kind: `class`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public void close()
```

## `io.github.testlens.core.trace.command.CommandContext` {#io-github-testlens-core-trace-command-commandcontext}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `LOW_LEVEL_API`
- Type kind: `class`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static io.github.testlens.core.trace.command.CommandContext$Mark diagnostic(java.lang.String)
public static io.github.testlens.core.trace.command.CommandContext$Mark withheldLocators(java.lang.String)
public static boolean locatorsWithheld()
public static io.github.testlens.core.trace.command.CommandContext$Mark operation(java.lang.String)
```

## `io.github.testlens.core.trace.command.CommandCoverage` {#io-github-testlens-core-trace-command-commandcoverage}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandCoverage(io.github.testlens.core.trace.command.CommandCaptureMode, io.github.testlens.core.trace.command.CommandCaptureMode, java.lang.String)
public boolean complete()
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public io.github.testlens.core.trace.command.CommandCaptureMode requested()
public io.github.testlens.core.trace.command.CommandCaptureMode effective()
public java.lang.String reason()
```

## `io.github.testlens.core.trace.command.CommandDescription` {#io-github-testlens-core-trace-command-commanddescription}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `LOW_LEVEL_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandDescription(java.lang.String, io.github.testlens.core.trace.command.CommandCategory, java.lang.String, java.lang.String)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String name()
public io.github.testlens.core.trace.command.CommandCategory category()
public java.lang.String target()
public java.lang.String detail()
```

## `io.github.testlens.core.trace.command.CommandEntry` {#io-github-testlens-core-trace-command-commandentry}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandEntry(long, io.github.testlens.core.trace.command.CommandOrigin, java.lang.String, io.github.testlens.core.trace.command.CommandCategory, java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.lang.String, long, java.lang.String, java.time.Instant, java.time.Duration, java.time.Duration, io.github.testlens.core.trace.command.CommandOutcome, java.lang.String, java.lang.String)
public boolean event()
public boolean failed()
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public long sequence()
public io.github.testlens.core.trace.command.CommandOrigin origin()
public java.lang.String name()
public io.github.testlens.core.trace.command.CommandCategory category()
public java.lang.String target()
public java.lang.String detail()
public java.lang.String via()
public java.lang.String api()
public java.lang.String caller()
public java.lang.String scopeId()
public long threadId()
public java.lang.String threadName()
public java.time.Instant startedAt()
public java.time.Duration offset()
public java.time.Duration duration()
public io.github.testlens.core.trace.command.CommandOutcome outcome()
public java.lang.String error()
public java.lang.String resultType()
```

## `io.github.testlens.core.trace.command.CommandHistory` {#io-github-testlens-core-trace-command-commandhistory}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandHistory(io.github.testlens.core.trace.command.CommandCoverage, io.github.testlens.core.trace.command.CommandTiming, io.github.testlens.core.trace.command.CommandLoss, java.util.List<io.github.testlens.core.trace.command.CommandScope>, java.util.List<io.github.testlens.core.trace.command.CommandEntry>)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public io.github.testlens.core.trace.command.CommandCoverage coverage()
public io.github.testlens.core.trace.command.CommandTiming timing()
public io.github.testlens.core.trace.command.CommandLoss loss()
public java.util.List<io.github.testlens.core.trace.command.CommandScope> scopes()
public java.util.List<io.github.testlens.core.trace.command.CommandEntry> entries()
```

## `io.github.testlens.core.trace.command.CommandHistoryOptions$Builder` {#io-github-testlens-core-trace-command-commandhistoryoptions-builder}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandHistoryOptions$Builder captureMode(io.github.testlens.core.trace.command.CommandCaptureMode)
public io.github.testlens.core.trace.command.CommandHistoryOptions$Builder maxEntries(int)
public io.github.testlens.core.trace.command.CommandHistoryOptions$Builder maxBytes(long)
public io.github.testlens.core.trace.command.CommandHistoryOptions$Builder passedSessionRetention(io.github.testlens.core.trace.PassedTraceRetention)
public io.github.testlens.core.trace.command.CommandHistoryOptions$Builder callSites(boolean)
public io.github.testlens.core.trace.command.CommandHistoryOptions build()
```

## `io.github.testlens.core.trace.command.CommandHistoryOptions` {#io-github-testlens-core-trace-command-commandhistoryoptions}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `class`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static io.github.testlens.core.trace.command.CommandHistoryOptions defaults()
public static io.github.testlens.core.trace.command.CommandHistoryOptions$Builder builder()
public io.github.testlens.core.trace.command.CommandCaptureMode captureMode()
public int maxEntries()
public long maxBytes()
public io.github.testlens.core.trace.PassedTraceRetention passedSessionRetention()
public boolean callSites()
```

## `io.github.testlens.core.trace.command.CommandLoss` {#io-github-testlens-core-trace-command-commandloss}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandLoss(long, long, long, long, long, long)
public long lostEntries()
public boolean none()
public java.util.List<java.lang.String> issues()
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public long evictedByCount()
public long evictedByBytes()
public long discardedByPolicy()
public long afterClose()
public long scopesNotRecorded()
public long recorderFailures()
```

## `io.github.testlens.core.trace.command.CommandOrigin` {#io-github-testlens-core-trace-command-commandorigin}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.CommandOrigin TEST
public static final io.github.testlens.core.trace.command.CommandOrigin LENS_OPERATION
public static final io.github.testlens.core.trace.command.CommandOrigin LENS_DIAGNOSTIC
public static final io.github.testlens.core.trace.command.CommandOrigin BROWSER
public static io.github.testlens.core.trace.command.CommandOrigin[] values()
public static io.github.testlens.core.trace.command.CommandOrigin valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.command.CommandOutcome` {#io-github-testlens-core-trace-command-commandoutcome}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.CommandOutcome SUCCEEDED
public static final io.github.testlens.core.trace.command.CommandOutcome FAILED
public static final io.github.testlens.core.trace.command.CommandOutcome UNFINISHED
public static io.github.testlens.core.trace.command.CommandOutcome[] values()
public static io.github.testlens.core.trace.command.CommandOutcome valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.command.CommandScope` {#io-github-testlens-core-trace-command-commandscope}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandScope(java.lang.String, java.lang.String, io.github.testlens.core.trace.command.CommandScopeKind, io.github.testlens.core.trace.command.TestPhase, boolean, java.lang.String, long, java.time.Instant, java.time.Duration, java.time.Duration, io.github.testlens.core.trace.TraceStatus, long, long, java.time.Duration, long)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.lang.String id()
public java.lang.String parentId()
public io.github.testlens.core.trace.command.CommandScopeKind kind()
public io.github.testlens.core.trace.command.TestPhase phase()
public boolean shared()
public java.lang.String name()
public long threadId()
public java.time.Instant startedAt()
public java.time.Duration offset()
public java.time.Duration duration()
public io.github.testlens.core.trace.TraceStatus status()
public long commands()
public long failedCommands()
public java.time.Duration commandTime()
public long polls()
```

## `io.github.testlens.core.trace.command.CommandScopeKind` {#io-github-testlens-core-trace-command-commandscopekind}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.CommandScopeKind PHASE
public static final io.github.testlens.core.trace.command.CommandScopeKind STEP
public static final io.github.testlens.core.trace.command.CommandScopeKind STAGE
public static final io.github.testlens.core.trace.command.CommandScopeKind OPERATION
public static final io.github.testlens.core.trace.command.CommandScopeKind WAIT
public static io.github.testlens.core.trace.command.CommandScopeKind[] values()
public static io.github.testlens.core.trace.command.CommandScopeKind valueOf(java.lang.String)
```

## `io.github.testlens.core.trace.command.CommandTimeline$Pending` {#io-github-testlens-core-trace-command-commandtimeline-pending}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `LOW_LEVEL_API`
- Type kind: `class`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
```

## `io.github.testlens.core.trace.command.CommandTimeline` {#io-github-testlens-core-trace-command-commandtimeline}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `LOW_LEVEL_API`
- Type kind: `class`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandTimeline(java.time.Instant, io.github.testlens.core.redaction.RedactionPolicy, io.github.testlens.core.trace.command.CommandHistoryOptions)
public io.github.testlens.core.trace.command.CommandHistoryOptions options()
public synchronized void coverage(io.github.testlens.core.trace.command.CommandCaptureMode, java.lang.String)
public synchronized io.github.testlens.core.trace.command.CommandCoverage coverage()
public void onClose(java.lang.Runnable)
public boolean wantsCallSite()
public io.github.testlens.core.trace.command.CommandTimeline$Pending begin(io.github.testlens.core.trace.command.CommandDescription)
public io.github.testlens.core.trace.command.CommandTimeline$Pending begin(io.github.testlens.core.trace.command.CommandDescription, io.github.testlens.core.trace.command.CommandCallSite)
public void finish(io.github.testlens.core.trace.command.CommandTimeline$Pending, long, io.github.testlens.core.trace.command.CommandOutcome, java.lang.String, java.lang.String)
public synchronized void describeTarget(io.github.testlens.core.trace.command.CommandTimeline$Pending, java.lang.String)
public void event(java.lang.String, java.lang.String, java.lang.String, java.time.Instant, boolean)
public void openScope(java.lang.String, io.github.testlens.core.trace.command.CommandScopeKind, java.lang.String, boolean)
public java.lang.String openPhase(io.github.testlens.core.trace.command.TestPhase, java.lang.String)
public synchronized void addPhase(io.github.testlens.core.trace.command.TestPhase, java.lang.String, java.time.Instant, java.time.Instant, io.github.testlens.core.trace.TraceStatus, boolean)
public void closeScope(java.lang.String, io.github.testlens.core.trace.TraceStatus)
public void closeScope(java.lang.String, io.github.testlens.core.trace.TraceStatus, java.time.Duration)
public void close(io.github.testlens.core.trace.TraceStatus)
public synchronized io.github.testlens.core.trace.command.CommandHistory history()
public void lost()
```

## `io.github.testlens.core.trace.command.CommandTiming` {#io-github-testlens-core-trace-command-commandtiming}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `record`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public io.github.testlens.core.trace.command.CommandTiming(java.time.Duration, java.time.Duration, java.time.Duration, java.time.Duration, java.time.Duration, java.time.Duration, java.time.Duration, java.time.Duration, long, long, long, long, long, long)
public final java.lang.String toString()
public final int hashCode()
public final boolean equals(java.lang.Object)
public java.time.Duration total()
public java.time.Duration setup()
public java.time.Duration test()
public java.time.Duration teardown()
public java.time.Duration commandTime()
public java.time.Duration testCommandTime()
public java.time.Duration lensOperationTime()
public java.time.Duration lensDiagnosticTime()
public long commands()
public long testCommands()
public long lensOperationCommands()
public long lensDiagnosticCommands()
public long failedCommands()
public long events()
```

## `io.github.testlens.core.trace.command.TestPhase` {#io-github-testlens-core-trace-command-testphase}

- Artifact/module: `selenium-test-lens-core`
- Package: `io.github.testlens.core.trace.command`
- Classification: `USER_API`
- Type kind: `enum`
- Functional documentation: [docs/observability/command-history.md](../../observability/command-history.md)

```java
public static final io.github.testlens.core.trace.command.TestPhase SETUP
public static final io.github.testlens.core.trace.command.TestPhase TEST
public static final io.github.testlens.core.trace.command.TestPhase TEARDOWN
public static io.github.testlens.core.trace.command.TestPhase[] values()
public static io.github.testlens.core.trace.command.TestPhase valueOf(java.lang.String)
```
