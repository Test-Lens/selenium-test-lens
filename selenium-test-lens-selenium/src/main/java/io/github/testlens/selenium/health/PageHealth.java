package io.github.testlens.selenium.health;

import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Page health API of one Lens session, available through {@code lens.pageHealth()}.
 *
 * <p>The guard runs automatically inside Lens element lookups, waits and assertions; these methods are only needed
 * for manual inspection, expected error pages and temporary configuration changes. Every inspection method issues
 * exactly one {@code executeScript} command (plus one {@code getCurrentUrl} when an internal browser error page is
 * found) and never switches windows or frames.
 *
 * @since 0.6.0
 */
public final class PageHealth {
    private final PageHealthGuard guard;

    PageHealth(PageHealthGuard guard) {
        this.guard = guard;
    }

    PageHealthGuard guard() {
        return guard;
    }

    /**
     * Inspects the current browsing context now and returns the diagnosis without applying policies or reporting.
     * This also works when the automatic guard is {@link PageHealthMode#DISABLED}.
     *
     * @return the diagnosis; {@link PageHealthState#UNKNOWN} when the page could not be inspected
     */
    public PageHealthDiagnosis inspect() {
        return guard.inspectNow();
    }

    /**
     * Inspects the page and applies the configured policies, ignoring the global mode: an unhealthy page whose policy
     * is fail-fast with sufficient confidence ends the call with an exception; report-only diagnoses are recorded.
     *
     * @return the diagnosis when it does not require fail-fast
     * @throws PageHealthException when the page is unhealthy and the policy is fail-fast
     */
    public PageHealthDiagnosis check() {
        return guard.checkNow("pageHealth.check");
    }

    /**
     * Inspects the page and returns whether it was positively found healthy. {@link PageHealthState#UNKNOWN}
     * returns {@code false}, because missing evidence is not proof of health.
     *
     * @return {@code true} only for a healthy diagnosis
     */
    public boolean isHealthy() {
        return inspect().isHealthy();
    }

    /**
     * Asserts that the page is healthy.
     *
     * @return the healthy diagnosis
     * @throws PageHealthException when the page is unhealthy, whatever the configured policy
     * @throws AssertionError when the page could not be inspected
     */
    public PageHealthDiagnosis assertHealthy() {
        PageHealthDiagnosis diagnosis = inspect();
        if (diagnosis.isUnhealthy()) {
            throw new PageHealthException(diagnosis, "pageHealth.assertHealthy", "", null, null);
        }
        if (!diagnosis.isHealthy()) {
            throw new AssertionError("Page health could not be confirmed: " + diagnosis.summary());
        }
        return diagnosis;
    }

    /**
     * Asserts that the page is unhealthy with the given category, for tests of expected error pages.
     *
     * @param expected expected category
     * @return the matching diagnosis
     * @throws AssertionError when the page is healthy, unknown or unhealthy with another category
     */
    public PageHealthDiagnosis assertUnhealthy(PageHealthCategory expected) {
        Objects.requireNonNull(expected, "expected category must not be null");
        PageHealthDiagnosis diagnosis = inspect();
        if (!diagnosis.isUnhealthy() || diagnosis.category() != expected) {
            throw new AssertionError("Expected an unhealthy page with category " + expected + " but found:\n"
                    + diagnosis.describe());
        }
        return diagnosis;
    }

    /**
     * Asserts the HTTP status of the current main document as reported by the browser. The status is never derived
     * from page text, so the assertion fails when the browser does not report it.
     *
     * @param expected expected status
     * @return the diagnosis
     * @throws AssertionError when the reported status differs or is unavailable
     */
    public PageHealthDiagnosis assertHttpStatus(int expected) {
        PageHealthDiagnosis diagnosis = inspect();
        if (diagnosis.httpStatus().orElse(-1) == expected) return diagnosis;
        if (diagnosis.isHealthy() && diagnosis.httpStatus().isEmpty() && expected >= 200 && expected < 400) {
            throw new AssertionError("Expected HTTP " + expected
                    + " but the browser did not report the main document status");
        }
        throw new AssertionError("Expected HTTP " + expected + " for the main document but found:\n" + diagnosis.describe());
    }

    /**
     * Returns the most recent diagnosis of this session, from automatic or manual inspection.
     *
     * @return the last diagnosis, or empty before the first inspection
     */
    public Optional<PageHealthDiagnosis> lastDiagnosis() {
        return guard.lastDiagnosis();
    }

    /** @return the options in effect, including active scopes */
    public PageHealthOptions options() {
        return guard.effectiveOptions();
    }

    /**
     * Expects unhealthy pages of the given categories until the scope is closed. They are recorded as expected and do
     * not end operations. Other categories, a lost session and a crashed browser keep their policies.
     *
     * @param category expected category
     * @param more further expected categories
     * @return scope to close, preferably with try-with-resources
     */
    public PageHealthScope expect(PageHealthCategory category, PageHealthCategory... more) {
        Set<PageHealthCategory> categories = EnumSet.of(Objects.requireNonNull(category, "category must not be null"));
        if (more != null) for (PageHealthCategory value : more) categories.add(Objects.requireNonNull(value));
        return guard.addScope(PageHealthScope.expectCategories(guard, categories));
    }

    /**
     * Expects the given HTTP statuses of the main document until the scope is closed.
     *
     * @param status expected status
     * @param more further expected statuses
     * @return scope to close, preferably with try-with-resources
     */
    public PageHealthScope expectHttpStatus(int status, int... more) {
        Set<Integer> statuses = new LinkedHashSet<>();
        statuses.add(requireStatus(status));
        if (more != null) for (int value : more) statuses.add(requireStatus(value));
        return guard.addScope(PageHealthScope.expectStatuses(guard, statuses));
    }

    /**
     * Uses another global mode until the scope is closed.
     *
     * @param mode temporary mode
     * @return scope to close, preferably with try-with-resources
     */
    public PageHealthScope withMode(PageHealthMode mode) {
        return guard.addScope(PageHealthScope.mode(guard, Objects.requireNonNull(mode, "mode must not be null")));
    }

    /**
     * Uses another policy for one category until the scope is closed.
     *
     * @param category category
     * @param policy temporary policy
     * @return scope to close, preferably with try-with-resources
     */
    public PageHealthScope withPolicy(PageHealthCategory category, PageHealthPolicy policy) {
        return guard.addScope(PageHealthScope.policy(guard, Objects.requireNonNull(category, "category must not be null"),
                Objects.requireNonNull(policy, "policy must not be null")));
    }

    /**
     * Disables one built-in or custom detector until the scope is closed.
     *
     * @param detectorName detector name, for example {@link PageHealthOptions#MAIN_DOCUMENT_STATUS_DETECTOR}
     * @return scope to close, preferably with try-with-resources
     */
    public PageHealthScope withoutDetector(String detectorName) {
        if (detectorName == null || detectorName.isBlank()) throw new IllegalArgumentException("detector name must not be blank");
        return guard.addScope(PageHealthScope.withoutDetector(guard, detectorName.trim()));
    }

    private static int requireStatus(int status) {
        if (status < 100 || status > 599) throw new IllegalArgumentException("HTTP status must be between 100 and 599");
        return status;
    }
}
