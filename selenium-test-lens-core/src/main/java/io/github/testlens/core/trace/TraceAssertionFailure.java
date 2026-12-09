package io.github.testlens.core.trace;

/**
 * Diagnostic bridge implemented by Lens assertion errors. An identifier alone is not evidence:
 * the session must also retain the corresponding terminal assertion event. No exception message is used.
 * This interface is infrastructure for assertion producers, not an exception-classification heuristic.
 *
 * @since 0.7.0
 */
public interface TraceAssertionFailure {
    /** Opaque identity of this physical assertion invocation, or empty when no correlation was recorded. */
    String assertionOperationId();
}
