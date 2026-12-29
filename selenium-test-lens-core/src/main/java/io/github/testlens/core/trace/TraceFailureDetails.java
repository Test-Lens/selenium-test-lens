package io.github.testlens.core.trace;

import java.util.Map;

/**
 * Implemented by exceptions that carry structured, secret-safe diagnostics about the operation that failed.
 *
 * <p>{@link TraceFailure#from(Throwable, boolean)} walks the cause chain and copies the details of every provider
 * into {@link TraceFailure#details()}. Outer exceptions win on a key conflict, so a wrapper can add its own context
 * without hiding the operation recorded by the exception it wraps. Values pass through the session redaction policy
 * before they are stored.
 *
 * @since 0.7.1
 */
public interface TraceFailureDetails {
    /**
     * Returns the diagnostic details of this failure.
     *
     * @return a map without {@code null} keys or values; never {@code null}
     * @since 0.7.1
     */
    Map<String, String> traceFailureDetails();

    /**
     * Returns the exception type reported for this failure. Redacting wrappers override it to keep the type of
     * the exception they stand for.
     *
     * @return a fully qualified class name
     * @since 0.7.1
     */
    default String traceFailureType() {
        return getClass().getName();
    }
}
