package io.github.testlens.selenium.steps;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.TraceFailureDetails;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The exception of a failed step in the form that leaves the step for the log, the trace and the reports.
 *
 * <p>The step options bound it here, before any sink can retain it. Every message of the cause chain and of the
 * suppressed exceptions is redacted first and shortened to {@link UiStepOptions#messagePreviewLimit()} afterwards,
 * so a cut never leaves part of a secret behind. Stack frames travel only with
 * {@link UiStepOptions#includeStackTrace()} and are bounded by the same limit. The type and the structured
 * diagnostics of each exception are kept; the exception thrown to the test is not touched.
 */
final class StepFailureThrowable extends RuntimeException implements TraceFailureDetails {
    /** The depth the trace records for a cause chain. */
    static final int MAX_CAUSE_DEPTH = 12;
    static final int MAX_SUPPRESSED = 4;
    /** Upper bound for every exception copied for one step, causes and suppressed exceptions together. */
    static final int MAX_EXCEPTIONS = 24;
    private static final String REDACTION_FAILED = "[REDACTION_FAILED]";
    private static final StackTraceElement[] NO_FRAMES = new StackTraceElement[0];

    private final String originalType;
    private final Map<String, String> details;

    private StepFailureThrowable(String originalType, String message, Throwable cause, Map<String, String> details) {
        super(message, cause, true, true);
        this.originalType = originalType;
        this.details = details;
    }

    static Throwable of(Throwable failure, UiStepOptions options, RedactionPolicy policy) {
        if (failure == null) return null;
        UiStepOptions effective = options == null ? UiStepOptions.defaults() : options;
        RedactionPolicy redaction = policy == null ? RedactionPolicy.defaults() : policy;
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        return copy(failure, effective, redaction, seen, new int[]{MAX_EXCEPTIONS}, 0);
    }

    /** The text recorded for a step failure: redacted as a whole and only then shortened. */
    static String message(Throwable failure, UiStepOptions options, RedactionPolicy policy) {
        if (failure == null) return "";
        UiStepOptions effective = options == null ? UiStepOptions.defaults() : options;
        return bounded(UiStepFailure.messageFor(failure), effective, policy == null ? RedactionPolicy.defaults() : policy);
    }

    private static StepFailureThrowable copy(Throwable source, UiStepOptions options, RedactionPolicy policy,
                                             Set<Throwable> seen, int[] budget, int depth) {
        if (source == null || depth > MAX_CAUSE_DEPTH || budget[0] <= 0 || !seen.add(source)) return null;
        budget[0]--;
        StepFailureThrowable cause = copy(source.getCause(), options, policy, seen, budget, depth + 1);
        String message = source.getMessage() == null ? null : bounded(source.getMessage(), options, policy);
        StepFailureThrowable copy = new StepFailureThrowable(typeOf(source), message, cause, details(source, options, policy));
        copy.setStackTrace(options.includeStackTrace() ? frames(source, options.messagePreviewLimit()) : NO_FRAMES);
        int suppressedCount = 0;
        for (Throwable suppressed : suppressedOf(source)) {
            if (suppressedCount == MAX_SUPPRESSED) break;
            StepFailureThrowable bounded = copy(suppressed, options, policy, seen, budget, depth + 1);
            if (bounded == null) continue;
            copy.addSuppressed(bounded);
            suppressedCount++;
        }
        return copy;
    }

    private static String bounded(String value, UiStepOptions options, RedactionPolicy policy) {
        String redacted;
        try {
            redacted = policy.redact(value);
        } catch (RuntimeException failure) {
            // Without a working redaction the text is not recorded at all.
            return REDACTION_FAILED;
        }
        return UiStepFailure.preview(redacted, options.messagePreviewLimit());
    }

    /** Leading frames whose printed form fits the preview limit, as the stack trace text of a step failure does. */
    private static StackTraceElement[] frames(Throwable source, int limit) {
        StackTraceElement[] all;
        try {
            all = source.getStackTrace();
        } catch (RuntimeException failure) {
            return NO_FRAMES;
        }
        List<StackTraceElement> kept = new ArrayList<>();
        long used = 0;
        for (StackTraceElement frame : all) {
            if (frame == null) continue;
            used += frame.toString().length() + 5L;
            if (used > limit) break;
            kept.add(frame);
        }
        return kept.toArray(NO_FRAMES);
    }

    private static Throwable[] suppressedOf(Throwable source) {
        try {
            return source.getSuppressed();
        } catch (RuntimeException failure) {
            return new Throwable[0];
        }
    }

    private static Map<String, String> details(Throwable source, UiStepOptions options, RedactionPolicy policy) {
        if (!(source instanceof TraceFailureDetails provider)) return Map.of();
        Map<String, String> provided;
        try {
            provided = provider.traceFailureDetails();
        } catch (RuntimeException | LinkageError failure) {
            return Map.of();
        }
        if (provided == null || provided.isEmpty()) return Map.of();
        Map<String, String> safe = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : provided.entrySet()) {
            if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) continue;
            String value;
            try {
                value = policy.redact(entry.getKey(), entry.getValue());
            } catch (RuntimeException failure) {
                value = REDACTION_FAILED;
            }
            safe.put(entry.getKey(), UiStepFailure.preview(value, options.messagePreviewLimit()));
        }
        return Collections.unmodifiableMap(safe);
    }

    private static String typeOf(Throwable source) {
        if (source instanceof TraceFailureDetails provider) {
            try {
                String type = provider.traceFailureType();
                if (type != null && !type.isBlank()) return type;
            } catch (RuntimeException | LinkageError failure) {
                // Fall back to the runtime class.
            }
        }
        return source.getClass().getName();
    }

    @Override
    public Map<String, String> traceFailureDetails() {
        return details;
    }

    @Override
    public String traceFailureType() {
        return originalType;
    }

    @Override
    public String toString() {
        return originalType + (getMessage() == null ? "" : ": " + getMessage());
    }
}
