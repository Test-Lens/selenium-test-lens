package io.github.testlens.selenium.steps;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;

final class UiStepReporter {
    private final OverlayLogger logger;

    public UiStepReporter(OverlayLogger logger) {
        this.logger = logger != null ? logger : OverlayLogger.noop();
    }

    public void started(String name, UiStepOptions options) {
        started(name, options, "");
    }

    /** Reports a started step; the operation id correlates it with its terminal event. */
    void started(String name, UiStepOptions options, String operationId) {
        emit(UiTestLensEventType.STEP_STARTED, UiTestLensStatus.STARTED, UiTestLensLogLevel.INFO,
                "Step started: " + name, name, UiStepStatus.RUNNING, 0, "", options, operationId, -1L, null);
    }

    public void finished(UiStepResult result, UiStepOptions options) {
        finished(result, options, "");
    }

    /**
     * Reports a finished step with its measured duration. With an operation id the trace records the duration
     * of the step event instead of zero.
     */
    void finished(UiStepResult result, UiStepOptions options, String operationId) {
        UiTestLensEventType eventType = switch (result.status()) {
            case PASSED -> UiTestLensEventType.STEP_PASSED;
            case SKIPPED -> UiTestLensEventType.STEP_SKIPPED;
            case FAILED -> UiTestLensEventType.STEP_FAILED;
            case RUNNING -> UiTestLensEventType.STEP_STARTED;
        };
        UiTestLensStatus status = switch (result.status()) {
            case PASSED -> UiTestLensStatus.PASSED;
            case SKIPPED -> UiTestLensStatus.SKIPPED;
            case FAILED -> UiTestLensStatus.FAILED;
            case RUNNING -> UiTestLensStatus.STARTED;
        };
        UiTestLensLogLevel level = result.status() == UiStepStatus.FAILED ? UiTestLensLogLevel.ERROR : UiTestLensLogLevel.INFO;
        Throwable cause = result.failure() == null ? null : result.failure().cause();
        // Redacted as a whole before it is shortened: a cut through a secret would hide it from the redaction policy.
        String failure = result.failure() == null ? ""
                : cause == null ? result.failure().message()
                : StepFailureThrowable.message(cause, options, logger.redactionPolicy());
        emit(eventType, status, level, "Step " + result.status() + ": " + result.name(),
                result.name(), result.status(), result.elapsed().toMillis(), failure, options, operationId,
                Math.max(0L, result.elapsed().toNanos()),
                result.status() == UiStepStatus.FAILED ? cause : null);
    }

    public static String formatFailure(UiStepResult result) {
        if (result == null) {
            return "Step failed";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Step failed: ").append(result.name()).append("\n");
        if (result.failure() != null && !result.failure().message().isBlank()) {
            sb.append("Cause: ").append(result.failure().message()).append("\n");
        }
        sb.append("Elapsed: ").append(result.elapsed().toMillis()).append(" ms");
        return sb.toString();
    }

    private void emit(UiTestLensEventType eventType,
                      UiTestLensStatus status,
                      UiTestLensLogLevel level,
                      String message,
                      String name,
                      UiStepStatus stepStatus,
                      long elapsedMs,
                      String failure,
                      UiStepOptions options,
                      String operationId,
                      long durationNanos,
                      Throwable cause) {
        try {
            UiTestLensLogEntry.Builder builder = UiTestLensLogEntry.builder()
                    .level(level)
                    .eventType(eventType)
                    .status(status)
                    .message(message)
                    .step(name)
                    .action("step")
                    .metadata("stepName", safe(name))
                    .metadata("stepStatus", stepStatus == null ? "" : stepStatus.name())
                    .metadata("elapsedMs", String.valueOf(elapsedMs))
                    .metadata("failure", safe(failure))
                    .metadata("captureNestedEvents", String.valueOf(options == null || options.captureNestedEvents()));
            if (operationId != null && !operationId.isBlank()) builder.metadata("operationId", operationId);
            if (durationNanos >= 0) {
                builder.metadata("durationNanos", String.valueOf(durationNanos))
                        .metadata("durationMs", String.valueOf(durationNanos / 1_000_000L));
            }
            // The type and the cause chain of the exception travel with the failed step, bounded by the step options:
            // sinks and the trace never hold more of it than the options allow.
            if (cause != null) builder.throwable(StepFailureThrowable.of(cause, options, logger.redactionPolicy()));
            logger.emit(builder.build());
        } catch (Exception ignored) {
        }
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

