package io.github.testlens.core.trace;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Failure details attached to a trace event.
 *
 * <p>Stack traces are optional so callers can choose compact or detailed reports. The cause chain is always
 * retained as exception types and messages, so a wrapping exception never hides the failure it wraps.
 */
public final class TraceFailure {
    /** Maximum number of causes retained below the top-level exception. */
    static final int MAX_CAUSES = 12;
    private static final int MAX_CAUSE_MESSAGE_LENGTH = 2_000;

    /**
     * One exception below the top-level failure, in cause order.
     *
     * @param exceptionType fully qualified exception class name
     * @param message exception message, or the simple class name when the exception has none
     * @since 0.7.1
     */
    public record Cause(String exceptionType, String message) {
        public Cause {
            exceptionType = safe(exceptionType);
            message = safe(message);
        }
    }

    private final String message;
    private final String exceptionType;
    private final String stackTrace;
    private final Map<String, String> details;
    private final List<Cause> causes;

    public TraceFailure(String message, String exceptionType, String stackTrace, Map<String, String> details) {
        this(message, exceptionType, stackTrace, details, List.of());
    }

    /**
     * Creates a failure with an explicit cause chain.
     *
     * @param causes exceptions below the top-level failure, outermost first; {@code null} means none
     * @since 0.7.1
     */
    public TraceFailure(String message, String exceptionType, String stackTrace, Map<String, String> details,
                        List<Cause> causes) {
        this.message = safe(message);
        this.exceptionType = safe(exceptionType);
        this.stackTrace = safe(stackTrace);
        this.details = immutableCopy(details);
        this.causes = causes == null ? List.of()
                : List.copyOf(causes.stream().filter(java.util.Objects::nonNull).limit(MAX_CAUSES).toList());
    }

    public static TraceFailure from(Throwable throwable, boolean includeStackTrace) {
        if (throwable == null) {
            return new TraceFailure("", "", "", Map.of());
        }
        Map<String, String> details = new LinkedHashMap<>();
        List<Cause> causes = new ArrayList<>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        int depth = 0;
        for (Throwable current = throwable; current != null && seen.add(current); current = current.getCause()) {
            collectDetails(current, details);
            if (depth > 0 && causes.size() < MAX_CAUSES) {
                // Not shortened here: the redaction policy must see the whole message before it is bounded.
                causes.add(new Cause(typeOf(current), messageFor(current)));
            }
            depth++;
        }
        return new TraceFailure(
                messageFor(throwable),
                typeOf(throwable),
                includeStackTrace ? stackTrace(throwable) : "",
                details,
                causes
        );
    }

    public TraceFailure withDetail(String key, String value) {
        if (key == null || key.isBlank() || value == null) {
            return this;
        }
        Map<String, String> copy = new LinkedHashMap<>(details);
        copy.put(key, value);
        return new TraceFailure(message, exceptionType, stackTrace, copy, causes);
    }

    public String message() {
        return message;
    }

    public String exceptionType() {
        return exceptionType;
    }

    public String stackTrace() {
        return stackTrace;
    }

    public Map<String, String> details() {
        return details;
    }

    /**
     * Returns the exceptions below the top-level failure, outermost first. The list is bounded and empty when the
     * failure has no cause.
     *
     * @return an immutable cause chain
     * @since 0.7.1
     */
    public List<Cause> causes() {
        return causes;
    }

    /**
     * Returns the innermost recorded cause, or empty when the failure has no cause.
     *
     * @return the root cause of the recorded chain
     * @since 0.7.1
     */
    public java.util.Optional<Cause> rootCause() {
        return causes.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(causes.get(causes.size() - 1));
    }

    private static void collectDetails(Throwable throwable, Map<String, String> target) {
        if (!(throwable instanceof TraceFailureDetails provider)) return;
        Map<String, String> provided;
        try {
            provided = provider.traceFailureDetails();
        } catch (RuntimeException | LinkageError ignored) {
            // A diagnostic provider must never replace the failure it describes.
            return;
        }
        if (provided == null) return;
        for (Map.Entry<String, String> entry : provided.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) continue;
            target.putIfAbsent(entry.getKey(), entry.getValue());
        }
    }

    /** Bounds a cause message that has already been redacted. */
    static String preview(String value) {
        return value.length() <= MAX_CAUSE_MESSAGE_LENGTH ? value : value.substring(0, MAX_CAUSE_MESSAGE_LENGTH) + "...";
    }

    private static String messageFor(Throwable throwable) {
        String message = throwable.getMessage();
        if (message != null && !message.isBlank()) return message;
        String type = typeOf(throwable);
        return type.substring(type.lastIndexOf('.') + 1);
    }

    private static String typeOf(Throwable throwable) {
        if (throwable instanceof TraceFailureDetails provider) {
            try {
                String type = provider.traceFailureType();
                if (type != null && !type.isBlank()) return type;
            } catch (RuntimeException | LinkageError ignored) {
                // Fall back to the runtime class.
            }
        }
        return throwable.getClass().getName();
    }

    private static String stackTrace(Throwable throwable) {
        StringWriter writer = new StringWriter();
        throwable.printStackTrace(new PrintWriter(writer));
        return writer.toString();
    }

    private static Map<String, String> immutableCopy(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : input.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
