package io.github.testlens.selenium.assertions;

public final class UiAssertionError extends AssertionError implements io.github.testlens.core.trace.TraceAssertionFailure {
    private final UiAssertionResult result;
    private final String operationId;

    public UiAssertionError(UiAssertionResult result) {
        this(result, "");
    }

    UiAssertionError(UiAssertionResult result, String operationId) {
        super(result == null ? "UI assertion failed" : result.summary());
        this.result = result;
        this.operationId = operationId == null ? "" : operationId;
    }

    /** Diagnostic invocation identity; empty for manually constructed errors. @since 0.7.0 */
    @Override public String assertionOperationId() { return operationId; }

    public UiAssertionResult result() {
        return result;
    }
}

