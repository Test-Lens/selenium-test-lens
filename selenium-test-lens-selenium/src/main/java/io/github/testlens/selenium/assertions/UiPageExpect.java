package io.github.testlens.selenium.assertions;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.redaction.RedactionPolicy;
import org.openqa.selenium.TimeoutException;
import io.github.testlens.selenium.health.PageHealth;
import io.github.testlens.selenium.health.PageHealthException;
import io.github.testlens.selenium.health.PageHealthGuard;
import org.openqa.selenium.WebDriver;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Supplier;

/** Polling assertions for the page in the WebDriver's current window. */
public final class UiPageExpect {
    private static final String PAGE_DESCRIPTION = "active page";

    private final WebDriver driver;
    private final UiAssertionOptions options;
    private final UiAssertionReporter reporter;
    private final RedactionPolicy redactionPolicy;
    private final PageHealthGuard pageHealth;

    public UiPageExpect(WebDriver driver, UiAssertionOptions options, OverlayLogger logger) {
        this(driver, options, logger, (PageHealth) null);
    }

    /**
     * Creates page assertions that consult the Page Health Guard when the page does not reach the expected state.
     *
     * @param driver session driver
     * @param options assertion options
     * @param logger Lens logger
     * @param pageHealth Page Health facade of the session (for example {@code lens.pageHealth()}), or {@code null} to
     *     disable page health checks for these assertions
     * @since 0.6.0
     */
    public UiPageExpect(WebDriver driver, UiAssertionOptions options, OverlayLogger logger, PageHealth pageHealth) {
        this.pageHealth = PageHealthGuard.of(pageHealth);
        this.driver = Objects.requireNonNull(driver, "driver must not be null");
        this.options = options != null ? options : UiAssertionOptions.defaults();
        this.reporter = new UiAssertionReporter(logger);
        this.redactionPolicy = logger == null ? RedactionPolicy.defaults() : logger.redactionPolicy();
    }

    public UiAssertionResult toHaveUrl(String expected) {
        Objects.requireNonNull(expected, "expected URL must not be null");
        String expectedPreview = safeUrlPreview(expected, options.actualTextPreviewLimit());
        return assertUntil("toHaveUrl", UiAssertionFailureReason.URL_MISMATCH, expectedPreview, () -> {
            String actual = driver.getCurrentUrl();
            String actualPreview = safeUrlPreview(actual, options.actualTextPreviewLimit());
            return expected.equals(actual)
                    ? Evaluation.passed(actualPreview, "Page URL matched")
                    : Evaluation.notReady(actualPreview, "Page URL did not match");
        });
    }

    public UiAssertionResult toContainUrl(String expectedSubstring) {
        Objects.requireNonNull(expectedSubstring, "expected URL substring must not be null");
        String expectedPreview = "substring[length=" + expectedSubstring.length() + "]";
        return assertUntil("toContainUrl", UiAssertionFailureReason.URL_MISMATCH, expectedPreview, () -> {
            String actual = driver.getCurrentUrl();
            String actualPreview = safeUrlPreview(actual, options.actualTextPreviewLimit());
            return actual != null && actual.contains(expectedSubstring)
                    ? Evaluation.passed(actualPreview, "Page URL contained expected substring")
                    : Evaluation.notReady(actualPreview, "Page URL did not contain expected substring");
        });
    }

    public UiAssertionResult toHaveTitle(String expected) {
        Objects.requireNonNull(expected, "expected title must not be null");
        String normalizedExpected = UiAssertionText.normalize(expected, options);
        String expectedPreview = UiAssertionText.preview(normalizedExpected, options.actualTextPreviewLimit());
        return assertUntil("toHaveTitle", UiAssertionFailureReason.TITLE_MISMATCH, expectedPreview, () -> {
            String actual = UiAssertionText.normalize(driver.getTitle(), options);
            String actualPreview = UiAssertionText.preview(actual, options.actualTextPreviewLimit());
            return normalizedExpected.equals(actual)
                    ? Evaluation.passed(actualPreview, "Page title matched")
                    : Evaluation.notReady(actualPreview, "Page title did not match");
        });
    }

    public UiAssertionResult toContainTitle(String expectedSubstring) {
        Objects.requireNonNull(expectedSubstring, "expected title substring must not be null");
        String normalizedExpected = UiAssertionText.normalize(expectedSubstring, options);
        String expectedPreview = UiAssertionText.preview(normalizedExpected, options.actualTextPreviewLimit());
        return assertUntil("toContainTitle", UiAssertionFailureReason.TITLE_MISMATCH, expectedPreview, () -> {
            String actual = UiAssertionText.normalize(driver.getTitle(), options);
            String actualPreview = UiAssertionText.preview(actual, options.actualTextPreviewLimit());
            return actual.contains(normalizedExpected)
                    ? Evaluation.passed(actualPreview, "Page title contained expected substring")
                    : Evaluation.notReady(actualPreview, "Page title did not contain expected substring");
        });
    }

    private UiAssertionResult assertUntil(String assertionName,
                                          UiAssertionFailureReason mismatchReason,
                                          String expectedPreview,
                                          Supplier<Evaluation> observation) {
        final long started = System.nanoTime();
        final long timeoutNanos = Math.max(0L, options.timeout().toNanos());
        final long deadline = started + timeoutNanos < started ? Long.MAX_VALUE : started + timeoutNanos;
        reporter.started(assertionName, PAGE_DESCRIPTION);
        int attempts = 0;
        Evaluation last = Evaluation.notReady("", "Page assertion has not run yet");
        PageHealthGuard.Checkpoint health = pageHealth == null ? null
                : pageHealth.checkpoint("expectPage." + assertionName, PAGE_DESCRIPTION, deadline);

        while (true) {
            if (Thread.currentThread().isInterrupted()) {
                // parkNanos returns immediately while interrupted; stop before another browser read.
                reportCanceled(assertionName, expectedPreview, last, attempts, started);
            }
            attempts++;
            try {
                last = observation.get();
            } catch (RuntimeException failure) {
                RuntimeException translated = health == null ? failure : health.translate(failure);
                if (translated instanceof PageHealthException unhealthy) {
                    throw reportUnhealthy(unhealthy, assertionName, expectedPreview, last, attempts, started);
                }
                UiAssertionResult result = safe(UiAssertionResult.failed(assertionName,
                        UiAssertionFailureReason.UNKNOWN, PAGE_DESCRIPTION, expectedPreview, "", attempts,
                        elapsedSince(started), "Page state could not be read"));
                reporter.failed(result);
                UiAssertionError error = new UiAssertionError(result);
                error.initCause(failure);
                throw error;
            }

            if (last.passed()) {
                UiAssertionResult result = safe(UiAssertionResult.passed(assertionName, PAGE_DESCRIPTION,
                        expectedPreview, last.actualPreview(), attempts, elapsedSince(started),
                        last.message()));
                reporter.passed(result);
                return result;
            }

            if (System.nanoTime() + options.pollInterval().toNanos() - deadline >= 0) {
                RuntimeException translated = health == null ? null : health.beforeFailure(null);
                if (translated instanceof PageHealthException unhealthy) {
                    throw reportUnhealthy(unhealthy, assertionName, expectedPreview, last, attempts, started);
                }
                UiAssertionResult result = safe(UiAssertionResult.timedOut(assertionName, mismatchReason,
                        PAGE_DESCRIPTION, expectedPreview, last.actualPreview(), attempts,
                        elapsedSince(started), last.message()));
                reporter.failed(result);
                UiAssertionError error = new UiAssertionError(result);
                error.initCause(new TimeoutException(last.message()));
                throw error;
            }

            if (health != null) {
                try {
                    health.afterMiss();
                } catch (PageHealthException unhealthy) {
                    throw reportUnhealthy(unhealthy, assertionName, expectedPreview, last, attempts, started);
                }
            }
            reporter.retry(assertionName, PAGE_DESCRIPTION, attempts, expectedPreview, last.actualPreview());
            LockSupport.parkNanos(options.pollInterval().toNanos());
        }
    }

    private PageHealthException reportUnhealthy(PageHealthException unhealthy, String assertionName,
                                                String expectedPreview, Evaluation last, int attempts, long started) {
        UiAssertionResult result = safe(UiAssertionResult.failed(assertionName, UiAssertionFailureReason.UNKNOWN,
                PAGE_DESCRIPTION, expectedPreview, last.actualPreview(), attempts, elapsedSince(started),
                "Page assertion ended by Page Health Guard: " + unhealthy.getMessage().lines().findFirst().orElse("")));
        try {
            reporter.failed(result);
        } catch (RuntimeException ignored) {
            // Reporting cannot replace the page health failure.
        }
        return unhealthy;
    }

    private void reportCanceled(String assertionName, String expectedPreview, Evaluation last, int attempts,
                                long started) {
        UiAssertionResult result = safe(UiAssertionResult.failed(assertionName, UiAssertionFailureReason.UNKNOWN,
                PAGE_DESCRIPTION, expectedPreview, last.actualPreview(), attempts, elapsedSince(started),
                "Page assertion canceled by thread interruption"));
        try {
            reporter.failed(result);
        } catch (RuntimeException ignored) {
            // Reporting cannot replace the cancellation.
        }
        throw new org.openqa.selenium.WebDriverException("Page assertion interrupted: " + assertionName,
                new InterruptedException("Page assertion cancellation"));
    }

    private static Duration elapsedSince(long startedNanos) {
        return Duration.ofNanos(Math.max(0L, System.nanoTime() - startedNanos));
    }

    private UiAssertionResult safe(UiAssertionResult result) {
        return result.redacted(redactionPolicy);
    }

    private static String safeUrlPreview(String value, int limit) {
        String raw = value == null ? "" : value;
        try {
            URI uri = new URI(raw);
            String scheme = uri.getScheme();
            String path = uri.getRawPath() == null ? "" : uri.getRawPath();
            String preview;
            if (scheme == null) {
                if (uri.getRawAuthority() != null || uri.getUserInfo() != null) return lengthOnly(raw);
                preview = path;
            } else if (uri.getHost() != null) {
                preview = scheme + "://" + hostForPreview(uri.getHost())
                        + (uri.getPort() >= 0 ? ":" + uri.getPort() : "") + path;
            } else if ("file".equalsIgnoreCase(scheme) && uri.getRawAuthority() == null) {
                preview = scheme + ":" + path;
            } else {
                return lengthOnly(raw);
            }
            return UiAssertionText.preview(preview, limit);
        } catch (URISyntaxException | RuntimeException ignored) {
            return lengthOnly(raw);
        }
    }

    private static String hostForPreview(String host) {
        return host.indexOf(':') >= 0 ? "[" + host + "]" : host;
    }

    private static String lengthOnly(String value) {
        return "url[length=" + value.length() + "]";
    }

    private record Evaluation(boolean passed, String actualPreview, String message) {
        private static Evaluation passed(String actualPreview, String message) {
            return new Evaluation(true, actualPreview, message);
        }

        private static Evaluation notReady(String actualPreview, String message) {
            return new Evaluation(false, actualPreview, message);
        }
    }
}
