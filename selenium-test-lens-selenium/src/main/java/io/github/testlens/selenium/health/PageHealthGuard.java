package io.github.testlens.selenium.health;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.redaction.RedactionPolicy;
import org.openqa.selenium.WebDriver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;

/**
 * Per-session runtime of the automatic Page Health Guard. Lens creates one guard for each {@code TestLens} or
 * {@code JsOverlayDebug} instance and calls it only when an operation is already failing to find an element or to
 * satisfy a condition, so the success path issues no additional WebDriver commands.
 *
 * <p>This type is an internal integration surface between Lens runtime packages. Tests and applications should use
 * {@link PageHealth} instead.
 *
 * @since 0.6.0
 */
public final class PageHealthGuard {
    private static final int MAX_REPORTED_KEYS = 128;
    private static final int MAX_TITLE = 120;

    private final WebDriver driver;
    private final PageHealthOptions baseOptions;
    private final OverlayLogger logger;
    private final RedactionPolicy redaction;
    private final LongSupplier nanoTicker;
    private final Object lock = new Object();
    private final List<PageHealthScope> scopes = new ArrayList<>();
    private final Map<String, Boolean> reportedKeys = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > MAX_REPORTED_KEYS;
        }
    };
    private final ThreadLocal<Boolean> probing = ThreadLocal.withInitial(() -> Boolean.FALSE);
    private final PageHealth facade;
    private final AtomicLong probes = new AtomicLong();
    private final AtomicLong throttledChecks = new AtomicLong();
    private final AtomicLong reports = new AtomicLong();
    private long lastProbeNanos;
    private boolean probedBefore;
    private volatile PageHealthDiagnosis lastDiagnosis;
    private volatile boolean closed;

    /**
     * Creates a guard for one Lens session.
     *
     * @param driver session driver
     * @param options configured options, or {@code null} for defaults
     * @param logger Lens logger that feeds trace, HUD and reports
     * @param redaction redaction policy for URLs and titles
     */
    public PageHealthGuard(WebDriver driver, PageHealthOptions options, OverlayLogger logger, RedactionPolicy redaction) {
        this(driver, options, logger, redaction, System::nanoTime);
    }

    PageHealthGuard(WebDriver driver, PageHealthOptions options, OverlayLogger logger, RedactionPolicy redaction,
                    LongSupplier nanoTicker) {
        this.driver = Objects.requireNonNull(driver, "driver must not be null");
        this.baseOptions = options == null ? PageHealthOptions.defaults() : options;
        this.logger = logger == null ? OverlayLogger.noop() : logger;
        this.redaction = redaction == null ? RedactionPolicy.defaults() : redaction;
        this.nanoTicker = nanoTicker == null ? System::nanoTime : nanoTicker;
        this.facade = new PageHealth(this);
    }

    /**
     * Returns the runtime guard behind a facade, for Lens runtime packages.
     *
     * @param health facade, or {@code null}
     * @return the guard, or {@code null} when {@code health} is {@code null}
     */
    public static PageHealthGuard of(PageHealth health) {
        return health == null ? null : health.guard();
    }

    /** @return the public facade of this guard */
    public PageHealth facade() {
        return facade;
    }

    /**
     * Starts the page health context of one Lens operation.
     *
     * @param operation operation name, for example {@code locator.click}
     * @param target locator or target description
     * @param deadlineNanos {@link System#nanoTime()} deadline of the operation, or 0 when unbounded
     * @return a checkpoint for the operation
     */
    public Checkpoint checkpoint(String operation, String target, long deadlineNanos) {
        return new Checkpoint(this, operation, target, deadlineNanos, nanoTicker.getAsLong());
    }

    /** Ends the guard. Later checks do nothing, so a session closed during cleanup is not reported as a failure. */
    public void close() {
        closed = true;
        synchronized (lock) {
            scopes.clear();
            reportedKeys.clear();
        }
    }

    /** @return whether the guard was closed */
    public boolean isClosed() {
        return closed;
    }

    long probeCount() { return probes.get(); }

    long throttledCount() { return throttledChecks.get(); }

    long reportCount() { return reports.get(); }

    PageHealthOptions effectiveOptions() {
        PageHealthOptions effective = baseOptions;
        synchronized (lock) {
            for (PageHealthScope scope : scopes) effective = scope.applyTo(effective);
        }
        return effective;
    }

    Optional<PageHealthDiagnosis> lastDiagnosis() {
        return Optional.ofNullable(lastDiagnosis);
    }

    PageHealthScope addScope(PageHealthScope scope) {
        synchronized (lock) {
            if (!closed) scopes.add(scope);
        }
        return scope;
    }

    void removeScope(PageHealthScope scope) {
        synchronized (lock) {
            scopes.removeIf(candidate -> candidate == scope);
        }
    }

    /** Runs one probe now, without throttling, and returns the diagnosis without applying policies. */
    PageHealthDiagnosis inspectNow() {
        Inspection inspection = inspect(effectiveOptions(), null);
        lastDiagnosis = inspection.diagnosis();
        return inspection.diagnosis();
    }

    /** Explicit check: like an automatic check, but it ignores the global mode and the throttling interval. */
    PageHealthDiagnosis checkNow(String operation) {
        PageHealthOptions options = effectiveOptions();
        long started = nanoTicker.getAsLong();
        Inspection inspection = inspect(options, null);
        lastDiagnosis = inspection.diagnosis();
        if (!inspection.diagnosis().isUnhealthy()) return inspection.diagnosis();
        Decision decision = decide(inspection.diagnosis(), options, inspection.rawUrl(), true);
        if (decision != Decision.IGNORE) report(inspection.diagnosis(), decision, operation, "");
        if (decision == Decision.FAIL_FAST) {
            throw new PageHealthException(inspection.diagnosis(), operation, "",
                    Duration.ofNanos(Math.max(0, nanoTicker.getAsLong() - started)), null);
        }
        return inspection.diagnosis();
    }

    private void automaticCheck(Checkpoint checkpoint, RuntimeException cause) {
        if (closed || probing.get() || Thread.currentThread().isInterrupted()) return;
        PageHealthOptions options = effectiveOptions();
        if (options.mode() == PageHealthMode.DISABLED) return;
        if (checkpoint.probes >= options.maxProbesPerOperation()) return;
        long now = nanoTicker.getAsLong();
        synchronized (lock) {
            if (probedBefore && now - lastProbeNanos < options.probeInterval().toNanos()) {
                throttledChecks.incrementAndGet();
                return;
            }
            probedBefore = true;
            lastProbeNanos = now;
        }
        checkpoint.probes++;
        Inspection inspection = inspect(options, cause);
        lastDiagnosis = inspection.diagnosis();
        if (!inspection.diagnosis().isUnhealthy()) return;
        if (inspection.failure() != null) {
            // The probe itself failed with a classified WebDriver failure; the operation fails with its own exception.
            classifyWithoutReplacing(inspection.diagnosis(), options, checkpoint, inspection.failure());
            return;
        }
        Decision decision = decide(inspection.diagnosis(), options, inspection.rawUrl(), false);
        if (decision == Decision.IGNORE) return;
        report(inspection.diagnosis(), decision, checkpoint.operation, checkpoint.target);
        if (decision == Decision.FAIL_FAST) {
            throw new PageHealthException(inspection.diagnosis(), checkpoint.operation, checkpoint.target,
                    checkpoint.elapsed(), inspection.failure() != null ? inspection.failure() : cause);
        }
    }

    private RuntimeException translate(Checkpoint checkpoint, RuntimeException failure) {
        if (failure == null || failure instanceof PageHealthException || closed) return failure;
        PageHealthOptions options = effectiveOptions();
        if (options.mode() == PageHealthMode.DISABLED) return failure;
        Optional<PageHealthDiagnosis> classified;
        try {
            classified = PageHealthClassifier.classifyFailure(failure);
        } catch (RuntimeException ignored) {
            return failure;
        }
        if (classified.isEmpty()) return failure;
        PageHealthDiagnosis diagnosis = classified.get();
        lastDiagnosis = diagnosis;
        classifyWithoutReplacing(diagnosis, options, checkpoint, failure);
        return failure;
    }

    /**
     * WebDriver already ends the operation immediately for a lost session, a crashed tab or a Firefox navigation error
     * page, so replacing that exception would save no time and would break existing exception contracts. The
     * classification is reported and attached as a suppressed {@link PageHealthException} instead.
     */
    private void classifyWithoutReplacing(PageHealthDiagnosis diagnosis, PageHealthOptions options, Checkpoint checkpoint,
                                          RuntimeException failure) {
        Decision decision = decide(diagnosis, options, "", false);
        if (decision == Decision.IGNORE) return;
        report(diagnosis, decision == Decision.EXPECTED ? decision : Decision.CLASSIFIED, checkpoint.operation, checkpoint.target);
        if (failure == null) return;
        for (Throwable suppressed : failure.getSuppressed()) {
            if (suppressed instanceof PageHealthException) return;
        }
        try {
            failure.addSuppressed(new PageHealthException(diagnosis, checkpoint.operation, checkpoint.target,
                    checkpoint.elapsed(), null));
        } catch (RuntimeException ignored) {
            // Some exceptions disable suppression; the trace event still carries the classification.
        }
    }

    private Inspection inspect(PageHealthOptions options, RuntimeException cause) {
        probing.set(Boolean.TRUE);
        probes.incrementAndGet();
        try {
            PageHealthSnapshot snapshot;
            try {
                snapshot = PageHealthProbe.read(driver, options.signatures());
            } catch (RuntimeException probeFailure) {
                Optional<PageHealthDiagnosis> classified = PageHealthClassifier.classifyFailure(probeFailure);
                if (classified.isPresent()) return new Inspection(classified.get(), "", probeFailure);
                return new Inspection(PageHealthDiagnosis.unknown(
                        "Page health probe failed: " + probeFailure.getClass().getSimpleName()), "", null);
            }
            if (snapshot == null) {
                return new Inspection(PageHealthDiagnosis.unknown("The driver cannot run the page health probe"), "", null);
            }
            PageHealthDiagnosis diagnosis = PageHealthClassifier.classify(snapshot, options);
            String rawUrl = snapshot.documentUrl();
            if (diagnosis.isUnhealthy() && snapshot.browserErrorPage()) {
                rawUrl = currentUrlOr(rawUrl);
            }
            PageHealthDiagnosis.Builder contextual = diagnosis.toBuilder()
                    .url(sanitizeUrl(rawUrl))
                    .title(sanitizeTitle(snapshot.title()))
                    .documentId(snapshot.documentId())
                    .frameContext(snapshot.frameContext());
            if (cause != null) contextual.supportingSignal("operation failure: " + cause.getClass().getSimpleName());
            return new Inspection(contextual.build(), rawUrl, null);
        } finally {
            probing.remove();
        }
    }

    private String currentUrlOr(String fallback) {
        try {
            String current = driver.getCurrentUrl();
            return current == null || current.isBlank() ? fallback : current;
        } catch (RuntimeException unavailable) {
            return fallback;
        }
    }

    private Decision decide(PageHealthDiagnosis diagnosis, PageHealthOptions options, String rawUrl, boolean explicit) {
        synchronized (lock) {
            for (PageHealthScope scope : scopes) {
                if (scope.expects(diagnosis)) return Decision.EXPECTED;
            }
        }
        if (rawUrl != null && !rawUrl.isEmpty()) {
            for (String ignored : options.ignoredUrls()) {
                if (rawUrl.contains(ignored)) return Decision.IGNORE;
            }
        }
        PageHealthPolicy policy = options.policyFor(diagnosis.category(), diagnosis.httpStatus().orElse(-1));
        if (policy == PageHealthPolicy.IGNORE) return Decision.IGNORE;
        if (policy == PageHealthPolicy.REPORT_ONLY) return Decision.REPORT_ONLY;
        if (!diagnosis.confidence().isAtLeast(options.failFastConfidence())) return Decision.REPORT_ONLY;
        if (!explicit && options.mode() != PageHealthMode.FAIL_FAST) return Decision.REPORT_ONLY;
        return Decision.FAIL_FAST;
    }

    private void report(PageHealthDiagnosis diagnosis, Decision decision, String operation, String target) {
        String key = (diagnosis.documentId().isEmpty() ? "session" : diagnosis.documentId())
                + "|" + diagnosis.category() + "|" + diagnosis.httpStatus().orElse(-1) + "|" + decision;
        synchronized (lock) {
            if (reportedKeys.put(key, Boolean.TRUE) != null) return;
        }
        reports.incrementAndGet();
        String headline = PageHealthException.headline(diagnosis);
        String prefix = switch (decision) {
            case FAIL_FAST -> "PAGE HEALTH FAILURE: ";
            case EXPECTED -> "PAGE HEALTH EXPECTED: ";
            case CLASSIFIED -> "PAGE HEALTH FAILURE: ";
            default -> "PAGE HEALTH WARNING: ";
        };
        String explanation = switch (decision) {
            case FAIL_FAST -> " | The operation was ended because the active document is unhealthy, not because an element is missing.";
            case EXPECTED -> " | Observed inside an expectation scope; the operation continues.";
            case CLASSIFIED -> " | Classified from the WebDriver failure, which is preserved unchanged.";
            default -> " | Reported only; the operation continues unchanged.";
        };
        try {
            UiTestLensLogEntry.Builder entry = UiTestLensLogEntry.builder()
                    .level(decision == Decision.EXPECTED ? UiTestLensLogLevel.INFO : UiTestLensLogLevel.WARN)
                    .eventType(UiTestLensEventType.GENERAL)
                    .status(decision == Decision.EXPECTED ? UiTestLensStatus.INFO : UiTestLensStatus.WARN)
                    .action("pageHealth")
                    .message(prefix + headline + " | Confidence: " + diagnosis.confidence() + explanation)
                    .metadata("pageHealth", "true")
                    .metadata("pageHealthDecision", decision.name())
                    .metadata("pageHealthCategory", String.valueOf(diagnosis.category()))
                    .metadata("pageHealthConfidence", String.valueOf(diagnosis.confidence()))
                    .metadata("pageHealthSource", String.valueOf(diagnosis.source()))
                    .metadata("pageHealthState", diagnosis.state().name());
            diagnosis.httpStatus().ifPresent(status -> entry.metadata("pageHealthHttpStatus", String.valueOf(status)));
            putIfPresent(entry, "pageHealthBrowserErrorCode", diagnosis.browserErrorCode());
            putIfPresent(entry, "pageHealthSignature", redaction.redact(diagnosis.signature()));
            putIfPresent(entry, "pageHealthUrl", diagnosis.url());
            putIfPresent(entry, "pageHealthTitle", diagnosis.title());
            putIfPresent(entry, "pageHealthDocumentId", diagnosis.documentId());
            putIfPresent(entry, "pageHealthOperation", operation);
            putIfPresent(entry, "pageHealthTarget", redaction.redact(target));
            if (diagnosis.frameContext()) entry.metadata("pageHealthScope", "frame");
            logger.emit(entry.build());
        } catch (RuntimeException ignored) {
            // Reporting must never replace the page health decision or the original failure.
        }
    }

    private static void putIfPresent(UiTestLensLogEntry.Builder entry, String key, String value) {
        if (value != null && !value.isBlank()) entry.metadata(key, value);
    }

    private String sanitizeUrl(String url) {
        if (url == null || url.isBlank()) return "";
        String withoutFragment = url.replaceFirst("#.*$", "");
        int query = withoutFragment.indexOf('?');
        String base = query < 0 ? withoutFragment : withoutFragment.substring(0, query);
        String safe = redaction.redactUrl(base);
        return query < 0 ? safe : safe + "?[query removed]";
    }

    private String sanitizeTitle(String title) {
        if (title == null || title.isBlank()) return "";
        String trimmed = title.strip();
        String bounded = trimmed.length() <= MAX_TITLE ? trimmed : trimmed.substring(0, MAX_TITLE - 3) + "...";
        return redaction.redact(bounded);
    }

    private enum Decision { FAIL_FAST, REPORT_ONLY, EXPECTED, CLASSIFIED, IGNORE }

    private record Inspection(PageHealthDiagnosis diagnosis, String rawUrl, RuntimeException failure) {}

    /**
     * Page health context of one Lens operation. It limits the number of probes per operation and keeps the
     * operation name, target and start time for exceptions and reports. It never extends the operation deadline.
     *
     * @since 0.6.0
     */
    public static final class Checkpoint {
        private final PageHealthGuard guard;
        private final String operation;
        private final String target;
        private final long deadlineNanos;
        private final long startedNanos;
        private int probes;

        private Checkpoint(PageHealthGuard guard, String operation, String target, long deadlineNanos, long startedNanos) {
            this.guard = guard;
            this.operation = operation == null ? "" : operation;
            this.target = target == null ? "" : target;
            this.deadlineNanos = deadlineNanos;
            this.startedNanos = startedNanos;
        }

        /**
         * Called after a lookup or condition miss. May probe the page, subject to throttling and the per-operation
         * budget, and throws when the page is unhealthy and the policy is fail-fast.
         *
         * @throws PageHealthException when the page is unhealthy and the effective policy is fail-fast
         */
        public void afterMiss() {
            if (deadlineNanos != 0 && guard.nanoTicker.getAsLong() - deadlineNanos >= 0) return;
            guard.automaticCheck(this, null);
        }

        /**
         * Called once before a timeout or other final failure is reported. Probes when no recent result exists
         * and replaces the failure with a {@link PageHealthException} when the page is unhealthy.
         *
         * @param failure the failure about to be reported
         * @return the exception to throw: the page health exception or the original failure
         */
        public RuntimeException beforeFailure(RuntimeException failure) {
            RuntimeException translated = guard.translate(this, failure);
            if (translated != failure) return translated;
            try {
                guard.automaticCheck(this, failure);
            } catch (PageHealthException unhealthy) {
                return unhealthy;
            } catch (RuntimeException diagnosticFailure) {
                // Diagnostics never replace the original failure.
            }
            return failure;
        }

        /**
         * Classifies a WebDriver failure that already ended the operation, such as a lost session or crashed tab.
         *
         * @param failure the failure
         * @return a page health exception for a fail-fast diagnosis, otherwise the original failure
         */
        public RuntimeException translate(RuntimeException failure) {
            return guard.translate(this, failure);
        }

        Duration elapsed() {
            return Duration.ofNanos(Math.max(0, guard.nanoTicker.getAsLong() - startedNanos));
        }
    }
}
