# Steps and business assertions

## Named steps

<!-- API SIGNATURES: io.github.testlens.TestLens -->
```java
UiStepResult step(String name, Runnable body)
UiStepResult step(String name, UiStepOptions options, Runnable body)
```

Steps record start/pass/failure and can display the name in the HUD, capture nested events, include a stack trace, and capture a screenshot on failure. `failFast=true` rethrows the exception of the body unchanged; otherwise the returned result carries failure state. `UiStepScope`/`UiStepReporter` are lower-level composition hooks.

`UiStepResult` has public `passed(...)`, `failed(...)`, and `skipped(...)` factories. Consumers read `name()`, `status()`, `startedAt()`, `endedAt()`, `elapsed()`, nullable `failure()`, immutable `children()`, `isPassed()`, and `summary()`. `UiStepFailure.from(Throwable, UiStepOptions)` captures bounded failure information and exposes `message()`, `cause()`, `causeType()`, and `stackTrace()`. `UiStepError.result()` retrieves the failed step result.

### What a failed step records (0.7.1)

A failed step carries its exception into the log, the trace and the reports. `UiStepOptions` bounds what leaves the
step, before any sink or the trace stores it:

| Option | Default | Applies to |
| --- | --- | --- |
| `messagePreviewLimit` | 500 | The message of the exception, of every exception in its cause chain (including the root cause) and of every suppressed exception; every value of its structured details; the `failure` metadata of the step event. |
| `includeStackTrace` | `false` | Stack frames of the exception, its causes and its suppressed exceptions. Without it no frame is attached. With it the leading frames that fit into `messagePreviewLimit` characters are kept for each exception. |

- **Redaction first.** Each text passes through the central `RedactionPolicy` as a whole and is shortened afterwards,
  so a cut can never leave the first characters of a secret behind. When the policy fails, the text is replaced by
  `[REDACTION_FAILED]`.
- **Bounded shape.** At most 12 causes, 4 suppressed exceptions per exception and 24 exceptions in total are attached.
  A cyclic cause chain ends at the first repetition.
- **Retention still applies.** The step event is subject to `TraceRetentionOptions.maxEventBytes` like every event.
  An event that is still too large is compacted by the trace, which then drops the cause chain and the details.
- **The test's exception is untouched.** The limits apply to what Lens records. The exception that `failFast`
  rethrows and `UiStepResult.failure().cause()` are the original objects with their full message and stack trace.

`UiStepResult.failure().message()`, `UiStepResult.failure().stackTrace()` and the message of a `UiStepError` built
from a result are made for the caller, not for an artifact: they are shortened to `messagePreviewLimit` but not
redacted, as in earlier versions. Do not write them to a shared log without passing them through your own redaction.

## BusinessAssertions

`BusinessAssertions` records assertions such as pass/fail checks with a business-facing description and returns/collects `BusinessAssertionResult` values. `BusinessAssertionOptions` selects collection, fail-fast behavior, stack inclusion, and message preview length. `BusinessAssertionError` carries the failed result. This supplements rather than replaces JUnit/TestNG assertions; decide which layer owns the final test failure.

`BusinessAssertionStatus` is `PASSED`, `FAILED`, or `SKIPPED`. A `BusinessAssertionFailure` carries the stored failure details used by a result/error; it is diagnostic data, not a separate assertion entry point.

Exact reporter, factory, result, and error signatures are in the [public API catalog](../reference/public-api-catalog.md).
