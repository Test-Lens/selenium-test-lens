package io.github.testlens.selenium.health;

import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Temporary page health override, restored by {@link #close()}. Use it with try-with-resources so that the previous
 * configuration returns after success, exceptions, failed assertions, timeouts and cancellation. Scopes nest; closing
 * a scope removes only its own changes, even when scopes are closed out of order. A scope belongs to the Lens session
 * that created it and never affects other sessions.
 *
 * <p>An expectation scope only stops the expected failure from ending operations. It is not proof that the failure
 * occurred; use {@link PageHealth#assertUnhealthy(PageHealthCategory)} or {@link PageHealth#assertHttpStatus(int)}
 * for that. Expecting an HTTP status never hides a lost session or crashed browser.
 *
 * @since 0.6.0
 */
public final class PageHealthScope implements AutoCloseable {
    private final PageHealthGuard owner;
    private final PageHealthMode mode;
    private final Map<PageHealthCategory, PageHealthPolicy> policies;
    private final Set<PageHealthCategory> expectedCategories;
    private final Set<Integer> expectedStatuses;
    private final Set<String> disabledDetectors;
    private final AtomicBoolean closed = new AtomicBoolean();

    private PageHealthScope(PageHealthGuard owner, PageHealthMode mode, Map<PageHealthCategory, PageHealthPolicy> policies,
                            Set<PageHealthCategory> expectedCategories, Set<Integer> expectedStatuses,
                            Set<String> disabledDetectors) {
        this.owner = owner;
        this.mode = mode;
        this.policies = Collections.unmodifiableMap(policies);
        this.expectedCategories = Collections.unmodifiableSet(expectedCategories);
        this.expectedStatuses = Collections.unmodifiableSet(expectedStatuses);
        this.disabledDetectors = Collections.unmodifiableSet(disabledDetectors);
    }

    static PageHealthScope mode(PageHealthGuard owner, PageHealthMode mode) {
        return new PageHealthScope(owner, mode, new EnumMap<>(PageHealthCategory.class),
                EnumSet.noneOf(PageHealthCategory.class), new LinkedHashSet<>(), new LinkedHashSet<>());
    }

    static PageHealthScope policy(PageHealthGuard owner, PageHealthCategory category, PageHealthPolicy policy) {
        Map<PageHealthCategory, PageHealthPolicy> policies = new EnumMap<>(PageHealthCategory.class);
        policies.put(category, policy);
        return new PageHealthScope(owner, null, policies, EnumSet.noneOf(PageHealthCategory.class),
                new LinkedHashSet<>(), new LinkedHashSet<>());
    }

    static PageHealthScope expectCategories(PageHealthGuard owner, Set<PageHealthCategory> categories) {
        return new PageHealthScope(owner, null, new EnumMap<>(PageHealthCategory.class),
                EnumSet.copyOf(categories), new LinkedHashSet<>(), new LinkedHashSet<>());
    }

    static PageHealthScope expectStatuses(PageHealthGuard owner, Set<Integer> statuses) {
        return new PageHealthScope(owner, null, new EnumMap<>(PageHealthCategory.class),
                EnumSet.noneOf(PageHealthCategory.class), new TreeSet<>(statuses), new LinkedHashSet<>());
    }

    static PageHealthScope withoutDetector(PageHealthGuard owner, String detector) {
        Set<String> disabled = new LinkedHashSet<>();
        disabled.add(detector);
        return new PageHealthScope(owner, null, new EnumMap<>(PageHealthCategory.class),
                EnumSet.noneOf(PageHealthCategory.class), new LinkedHashSet<>(), disabled);
    }

    PageHealthOptions applyTo(PageHealthOptions options) {
        PageHealthOptions.Builder builder = options.toBuilder();
        if (mode != null) builder.mode(mode);
        policies.forEach(builder::policy);
        disabledDetectors.forEach(builder::disableDetector);
        return builder.build();
    }

    boolean expects(PageHealthDiagnosis diagnosis) {
        if (diagnosis.category() != null && expectedCategories.contains(diagnosis.category())) return true;
        return diagnosis.httpStatus().isPresent() && expectedStatuses.contains(diagnosis.httpStatus().getAsInt());
    }

    /** @return {@code true} once the scope has been closed */
    public boolean isClosed() { return closed.get(); }

    /** Restores the configuration that was active before this scope. Calling it again has no effect. */
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) owner.removeScope(this);
    }
}
