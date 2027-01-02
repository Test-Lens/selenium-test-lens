package io.github.testlens.selenium.evidence;

import io.github.testlens.core.trace.command.CommandContext;
import io.github.testlens.utils.JsResources;
import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.StaleElementReferenceException;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class VisualRedactionController {
    private static final By PASSWORDS = By.cssSelector("input[type='password']");
    private static final int MAX_BATCH_ATTEMPTS = 2;
    private static final double GEOMETRY_TOLERANCE_CSS_PX = 1.5d;
    private static final int MAX_REPORTED_FAILURES = 5;
    private final WebDriver driver;
    private final VisualRedactionOptions options;
    private final List<VisualMaskProvider> providers;
    private final String batchId = "test-lens-mask-" + UUID.randomUUID();
    private final List<String> warnings = new ArrayList<>();
    private boolean installed;

    VisualRedactionController(WebDriver driver, VisualRedactionOptions options, List<VisualMaskProvider> providers) {
        this.driver = driver;
        this.options = options == null ? VisualRedactionOptions.defaults() : options;
        this.providers = List.copyOf(providers);
    }

    boolean enabled() { return options.hasMasks() || !providers.isEmpty(); }
    List<String> warnings() { return List.copyOf(warnings); }
    void apply() { if (enabled()) refresh(); }

    void refresh() {
        if (!enabled()) return;
        if (!(driver instanceof JavascriptExecutor js)) {
            BatchResult unsupported = new BatchResult(0, 0, 0, 0, List.of(new MaskFailure(BATCH,
                    BatchStatus.INSTALL_FAILED, 1, "WebDriver does not implement JavascriptExecutor")), false);
            if (failClosed()) throw new VisualRedactionException(summary(unsupported));
            addWarning(summary(unsupported));
            return;
        }
        BatchResult last = null;
        RuntimeException lastFailure = null;
        for (int attempt = 1; attempt <= MAX_BATCH_ATTEMPTS; attempt++) {
            if (installed) cleanupBatch(js, null, false);
            ResolvedBatch resolved = resolveAll();
            lastFailure = resolved.failure();
            if (resolved.requested() == 0) return;
            if (resolved.targets().isEmpty()) {
                last = new BatchResult(resolved.requested(), 0, 0, 0, resolved.failures(), false);
                continue;
            }
            try {
                last = installAndVerify(js, resolved, attempt);
            } catch (StaleElementReferenceException failure) {
                installed = true;
                lastFailure = failure;
                last = resolved.failed(BatchStatus.TARGET_DISCONNECTED, failure);
            } catch (RuntimeException failure) {
                installed = true;
                lastFailure = failure;
                last = resolved.failed(BatchStatus.INSTALL_FAILED, failure);
            }
            if (last.blurFallback()) addWarning("BLUR was not supported and safely fell back to SOLID");
            if (last.allVerified()) return;
        }
        String diagnostic = summary(last);
        if (last.failures().stream().anyMatch(failure -> failure.source().failClosed())
                || options.failurePolicy() == VisualRedactionFailurePolicy.STRICT) {
            throw lastFailure == null ? new VisualRedactionException(diagnostic)
                    : new VisualRedactionException(diagnostic, lastFailure);
        }
        addWarning(diagnostic);
    }

    /** An image taken inside a frame also shows the page around it, where no mask was looked up. */
    void insideFrame() {
        if (!providers.isEmpty()) {
            throw new VisualRedactionException("Visual redaction batch not fully verified: the driver is in a frame, so the "
                    + "supplied masks cannot be checked on the page around it; switch to the default content first");
        }
        if (!options.rules().isEmpty()) {
            addWarning("the driver was in a frame, so the configured masks were not looked up on the page around it");
        }
    }

    void remove(Throwable primary) {
        if (installed && driver instanceof JavascriptExecutor js) cleanupBatch(js, primary, true);
    }

    /** Masks supplied at capture time never degrade to an unmasked image, whatever the configured policy is. */
    private boolean failClosed() {
        return options.failurePolicy() == VisualRedactionFailurePolicy.STRICT || !providers.isEmpty();
    }

    /**
     * Looks up every mask. The command history records these lookups, and those a provider makes itself, without
     * their locators: a locator can contain the value the mask is meant to hide.
     */
    private ResolvedBatch resolveAll() {
        try (CommandContext.Mark ignoredMark = CommandContext.withheldLocators("visual mask")) {
            return resolveMasks();
        }
    }

    private ResolvedBatch resolveMasks() {
        ResolvedBatch batch = new ResolvedBatch();
        boolean strict = options.failurePolicy() == VisualRedactionFailurePolicy.STRICT;
        if (options.maskPasswordInputs()) {
            resolve(batch, new VisualMaskRule(PASSWORDS, VisualMaskMode.SOLID), false,
                    new MaskSource("automatic password mask", strict));
        }
        int number = 0;
        for (VisualMaskRule rule : options.rules()) {
            resolve(batch, rule, rule.required(), new MaskSource(describe("configured mask", rule, ++number), strict));
        }
        number = 0;
        for (int index = 0; index < providers.size(); index++) {
            MaskSource source = new MaskSource("mask provider #" + (index + 1), true);
            List<VisualMaskRule> rules;
            try {
                // Copied here because a lazy list can fail while it is read.
                List<VisualMaskRule> supplied = providers.get(index).masks(driver);
                rules = supplied == null ? null : new ArrayList<>(supplied);
            } catch (RuntimeException | Error failure) {
                batch.unresolved(source, BatchStatus.PROVIDER_FAILED, "threw " + typeOf(failure), withoutMessage(failure));
                continue;
            }
            if (rules == null) {
                batch.unresolved(source, BatchStatus.PROVIDER_FAILED, "returned null instead of a list", null);
                continue;
            }
            for (VisualMaskRule rule : rules) {
                if (rule == null) {
                    batch.unresolved(source, BatchStatus.PROVIDER_FAILED, "returned a null mask", null);
                } else {
                    resolve(batch, rule, rule.required(), new MaskSource(describe("dynamic mask", rule, ++number), true));
                }
            }
        }
        return batch;
    }

    private void resolve(ResolvedBatch batch, VisualMaskRule rule, boolean required, MaskSource source) {
        List<WebElement> found;
        try {
            found = driver.findElements(rule.locator());
        } catch (RuntimeException failure) {
            batch.unresolved(source, BatchStatus.LOOKUP_FAILED, "the element lookup threw " + typeOf(failure),
                    withoutMessage(failure));
            return;
        }
        if (found.isEmpty() && required) {
            batch.unresolved(source, BatchStatus.TARGET_MISSING, "no element matched on the current page", null);
        }
        for (WebElement element : found) batch.add(new MaskTarget(element, rule.mode(), source));
    }

    /** Names the rule without its locator, which may contain the value the mask is meant to hide. */
    private static String describe(String kind, VisualMaskRule rule, int number) {
        String label = rule.name().isEmpty() ? "#" + number : "\"" + rule.name() + "\"";
        String strategy = rule.locator() instanceof By.Remotable remotable
                ? remotable.getRemoteParameters().using() : rule.locator().getClass().getSimpleName();
        return kind + " " + label + (strategy.isEmpty() ? "" : " (" + strategy + ")");
    }

    private static String typeOf(Throwable failure) {
        String type = failure.getClass().getSimpleName();
        return type.isEmpty() ? failure.getClass().getName() : type;
    }

    /** Messages of lookups and providers can quote the locator or the sensitive value; the stack trace cannot. */
    private static RuntimeException withoutMessage(Throwable failure) {
        VisualRedactionException safe = new VisualRedactionException(failure.getClass().getName());
        safe.setStackTrace(failure.getStackTrace());
        return safe;
    }

    private BatchResult installAndVerify(JavascriptExecutor js, ResolvedBatch resolved, int attempt) {
        // One command installs the complete batch, crosses the paint barrier, and verifies every mask.
        installed = true;
        ensureVisualTypography(js);
        List<MaskTarget> targets = resolved.targets();
        Object value = js.executeAsyncScript(APPLY_AND_VERIFY_SCRIPT, batchId, attempt,
                targets.stream().map(MaskTarget::element).toList(),
                targets.stream().map(target -> target.mode().name()).toList(),
                options.solidColor(), options.blurRadiusPx(),
                options.paddingPx(), options.maskLabel(), GEOMETRY_TOLERANCE_CSS_PX);
        if (!(value instanceof Map<?, ?> result)) return resolved.failed(BatchStatus.INSTALL_FAILED, null);
        int installedCount = number(result.get("installed"));
        int verifiedCount = number(result.get("verified"));
        List<MaskFailure> failures = new ArrayList<>(resolved.failures());
        MaskFailure unconfirmed = new MaskFailure(new MaskSource(BATCH.description(), resolved.failClosed()),
                BatchStatus.INSTALL_FAILED, 1, "the browser returned an inconsistent confirmation");
        if (!batchId.equals(result.get("batchId")) || installedCount < 0 || installedCount > targets.size()
                || verifiedCount < 0 || verifiedCount > installedCount) {
            failures.add(unconfirmed);
        }
        int notRendered = 0;
        Object rawStatuses = result.get("statuses");
        if (rawStatuses instanceof List<?> statuses) {
            int verifiedStatuses = 0;
            for (int index = 0; index < statuses.size(); index++) {
                if (!(statuses.get(index) instanceof Map<?, ?> status) || index >= targets.size()) {
                    failures.add(unconfirmed);
                    continue;
                }
                BatchStatus category = BatchStatus.from(status.get("status"));
                switch (category) {
                    case VERIFIED -> verifiedStatuses++;
                    case NOT_RENDERED -> notRendered++;
                    case UNSUPPORTED_BLUR_FALLBACK -> { }
                    default -> failures.add(new MaskFailure(targets.get(index).source(), category, 1, category.reason));
                }
            }
            if (statuses.size() != targets.size() || verifiedStatuses != verifiedCount) failures.add(unconfirmed);
        } else {
            failures.add(unconfirmed);
        }
        return new BatchResult(resolved.requested(), installedCount, verifiedCount, notRendered, failures,
                Boolean.TRUE.equals(result.get("blurFallback")));
    }

    private void cleanupBatch(JavascriptExecutor js, Throwable primary, boolean finalCleanup) {
        try {
            Object removed = js.executeScript(REMOVE_SCRIPT, batchId);
            if (!Boolean.TRUE.equals(removed)) throw new IllegalStateException("Browser did not confirm mask cleanup");
            installed = false;
        } catch (RuntimeException failure) {
            if (failClosed()) {
                if (primary != null) primary.addSuppressed(failure);
                else throw new VisualRedactionException("The visual masks could not be removed from the page: "
                        + typeOf(failure), failure);
            } else if (finalCleanup) {
                addWarning("Browser did not confirm visual mask cleanup");
            }
        }
    }

    private void addWarning(String message) { if (!warnings.contains(message)) warnings.add(message); }
    private static int number(Object value) { return value instanceof Number number ? number.intValue() : 0; }

    /** Names every failed mask with its reason first; the counters after it describe the whole batch. */
    private static String summary(BatchResult batch) {
        Map<BatchStatus, Integer> reasons = new LinkedHashMap<>();
        Map<String, Integer> details = new LinkedHashMap<>();
        int failed = 0;
        for (MaskFailure failure : batch.failures()) {
            failed += failure.count();
            reasons.merge(failure.status(), failure.count(), Integer::sum);
            details.merge(failure.source().description() + ": " + failure.reason(), failure.count(), Integer::sum);
        }
        List<String> named = new ArrayList<>();
        details.forEach((detail, count) -> {
            if (named.size() < MAX_REPORTED_FAILURES) named.add(count > 1 ? detail + " (" + count + " elements)" : detail);
        });
        if (details.size() > named.size()) named.add((details.size() - named.size()) + " more");
        return "Visual redaction batch not fully verified: " + String.join("; ", named)
                + " [requested=" + batch.requested() + ", installed=" + batch.installed()
                + ", verified=" + batch.verified() + ", failed=" + failed + ", reasons=" + reasons + "]";
    }

    private enum BatchStatus {
        VERIFIED(""),
        NOT_RENDERED(""),
        TARGET_MISSING("no element matched on the current page"),
        TARGET_DISCONNECTED("the element left the page while it was being masked"),
        INVALID_TARGET_RECT("the element has no area to cover"),
        MASK_MISSING("the page removed the mask or displayed the element later"),
        RECT_MISMATCH("the element moved or changed its size while it was being masked"),
        LOOKUP_FAILED("the element lookup failed"),
        PROVIDER_FAILED("the provider failed"),
        INSTALL_FAILED("the browser did not display the mask"),
        UNSUPPORTED_BLUR_FALLBACK("");

        private final String reason;
        BatchStatus(String reason) { this.reason = reason; }

        private static BatchStatus from(Object value) {
            if (value instanceof String name) {
                try { return valueOf(name); } catch (IllegalArgumentException ignored) { }
            }
            return INSTALL_FAILED;
        }
    }

    private static final MaskSource BATCH = new MaskSource("mask installation", false);

    /** Where a mask comes from, in words that are safe to report, and whether its failure withholds the image. */
    private record MaskSource(String description, boolean failClosed) { }
    private record MaskTarget(WebElement element, VisualMaskMode mode, MaskSource source) { }
    private record MaskFailure(MaskSource source, BatchStatus status, int count, String reason) { }

    private static final class ResolvedBatch {
        private final List<MaskTarget> targets = new ArrayList<>();
        private final List<MaskFailure> failures = new ArrayList<>();
        private RuntimeException failure;

        private void add(MaskTarget target) { targets.add(target); }
        private void unresolved(MaskSource source, BatchStatus status, String reason, RuntimeException cause) {
            failures.add(new MaskFailure(source, status, 1, reason));
            if (failure == null) failure = cause;
        }
        private int requested() { return targets.size() + failures.size(); }
        private List<MaskTarget> targets() { return targets; }
        private List<MaskFailure> failures() { return failures; }
        private RuntimeException failure() { return failure; }
        private boolean failClosed() { return targets.stream().anyMatch(target -> target.source().failClosed()); }

        private BatchResult failed(BatchStatus status, RuntimeException cause) {
            List<MaskFailure> combined = new ArrayList<>(failures);
            combined.add(new MaskFailure(new MaskSource(BATCH.description(), failClosed()), status,
                    Math.max(1, targets.size()), status.reason + (cause == null ? "" : ", " + typeOf(cause))));
            return new BatchResult(requested(), 0, 0, 0, combined, false);
        }
    }

    private record BatchResult(int requested, int installed, int verified, int notRendered,
                               List<MaskFailure> failures, boolean blurFallback) {
        private boolean allVerified() {
            return requested == installed + notRendered && installed == verified && failures.isEmpty();
        }
    }

    private static final String APPLY_AND_VERIFY_SCRIPT = """
            const batchId = arguments[0], attempt = arguments[1], elements = arguments[2], modes = arguments[3];
            const color = arguments[4], blur = arguments[5], padding = arguments[6], label = arguments[7];
            const tolerance = arguments[8], done = arguments[arguments.length - 1];
            const typography = window.__uiTestLens && window.__uiTestLens.modules.visualTypography;
            const uiFont = typography ? typography.uiStack
              : '"Test Lens Sora", system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", sans-serif';
            const selector = '[data-test-lens-visual-mask-batch="' + CSS.escape(batchId) + '"]';
            document.querySelectorAll(selector).forEach(node => node.remove());
            const host = document.body || document.documentElement;
            if (!host) {
              done({installed: 0, verified: 0, statuses: elements.map((_, i) => ({index: i, status: 'INSTALL_FAILED'}))});
              return;
            }
            const container = document.createElement('div');
            container.setAttribute('data-test-lens-visual-mask-batch', batchId);
            container.setAttribute('data-test-lens-visual-mask-attempt', String(attempt));
            container.setAttribute('aria-hidden', 'true');
            container.style.setProperty('pointer-events', 'none', 'important');
            container.style.setProperty('position', 'static', 'important');
            const supportsBlur = !!(window.CSS && (CSS.supports('backdrop-filter', `blur(${blur}px)`)
              || CSS.supports('-webkit-backdrop-filter', `blur(${blur}px)`)));
            // An element in a display:none subtree has no box, so there are no pixels to cover.
            const notRendered = node => {
              for (let current = node; current; current = current.assignedSlot || current.parentElement
                  || (current.getRootNode() instanceof ShadowRoot ? current.getRootNode().host : null)) {
                if (getComputedStyle(current).display === 'none') return true;
              }
              return false;
            };
            const records = [], statuses = [], hidden = [];
            let blurFallback = false;
            for (let i = 0; i < elements.length; i++) {
              const target = elements[i];
              if (!target || !target.isConnected) { statuses[i] = {index: i, status: 'TARGET_DISCONNECTED'}; continue; }
              if (notRendered(target)) { hidden.push({index: i, target}); continue; }
              const rect = target.getBoundingClientRect();
              if (![rect.left, rect.top, rect.width, rect.height].every(Number.isFinite)
                  || rect.width <= 0 || rect.height <= 0) {
                statuses[i] = {index: i, status: 'INVALID_TARGET_RECT'}; continue;
              }
              const mask = document.createElement('div');
              mask.setAttribute('data-test-lens-visual-mask', batchId);
              mask.setAttribute('data-test-lens-visual-mask-index', String(i));
              mask.setAttribute('aria-hidden', 'true');
              const style = mask.style;
              style.setProperty('position', 'absolute', 'important');
              style.setProperty('left', `${rect.left + scrollX - padding}px`, 'important');
              style.setProperty('top', `${rect.top + scrollY - padding}px`, 'important');
              style.setProperty('width', `${rect.width + padding * 2}px`, 'important');
              style.setProperty('height', `${rect.height + padding * 2}px`, 'important');
              style.setProperty('box-sizing', 'border-box', 'important');
              style.setProperty('pointer-events', 'none', 'important');
              style.setProperty('user-select', 'none', 'important');
              style.setProperty('z-index', '2147483647', 'important');
              style.setProperty('display', 'flex', 'important');
              style.setProperty('align-items', 'center', 'important');
              style.setProperty('justify-content', 'center', 'important');
              style.setProperty('overflow', 'hidden', 'important');
              style.setProperty('margin', '0', 'important');
              style.setProperty('padding', '0', 'important');
              const wantsBlur = modes[i] === 'BLUR';
              if (wantsBlur && supportsBlur) {
                mask.dataset.testLensMaskMode = 'BLUR';
                style.setProperty('backdrop-filter', `blur(${blur}px)`, 'important');
                style.setProperty('-webkit-backdrop-filter', `blur(${blur}px)`, 'important');
                style.setProperty('background', 'rgba(255,255,255,0.08)', 'important');
              } else {
                mask.dataset.testLensMaskMode = 'SOLID';
                if (wantsBlur) blurFallback = true;
                style.setProperty('background', color, 'important');
              }
              if (label && (!wantsBlur || !supportsBlur)) {
                mask.textContent = label;
                style.setProperty('color', '#FFFFFF', 'important');
                style.setProperty('font-family', uiFont, 'important');
                style.setProperty('font-size', '11px', 'important');
                style.setProperty('font-weight', '600', 'important');
                style.setProperty('line-height', '1', 'important');
                style.setProperty('letter-spacing', '0.08em', 'important');
              }
              container.appendChild(mask);
              records.push({index: i, target, mask});
            }
            host.appendChild(container);
            requestAnimationFrame(() => requestAnimationFrame(() => {
              let verified = 0;
              for (const {index, target} of hidden) {
                statuses[index] = {index, status: !target.isConnected ? 'TARGET_DISCONNECTED'
                  : notRendered(target) ? 'NOT_RENDERED' : 'MASK_MISSING'};
              }
              for (const record of records) {
                const {index, target, mask} = record;
                if (!target || !target.isConnected) {
                  statuses[index] = {index, status: 'TARGET_DISCONNECTED'}; continue;
                }
                const targetRect = target.getBoundingClientRect();
                if (![targetRect.left, targetRect.top, targetRect.width, targetRect.height].every(Number.isFinite)
                    || targetRect.width <= 0 || targetRect.height <= 0) {
                  statuses[index] = {index, status: 'INVALID_TARGET_RECT'}; continue;
                }
                if (!mask || !mask.isConnected || mask.getAttribute('data-test-lens-visual-mask') !== batchId
                    || mask.parentElement !== container || !container.isConnected) {
                  statuses[index] = {index, status: 'MASK_MISSING'}; continue;
                }
                const maskRect = mask.getBoundingClientRect();
                const expected = {left: targetRect.left - padding, top: targetRect.top - padding,
                  right: targetRect.right + padding, bottom: targetRect.bottom + padding};
                const geometryMatches = Math.abs(maskRect.left - expected.left) <= tolerance
                  && Math.abs(maskRect.top - expected.top) <= tolerance
                  && Math.abs(maskRect.right - expected.right) <= tolerance
                  && Math.abs(maskRect.bottom - expected.bottom) <= tolerance;
                const fullyCovers = maskRect.left <= expected.left + tolerance && maskRect.top <= expected.top + tolerance
                  && maskRect.right >= expected.right - tolerance && maskRect.bottom >= expected.bottom - tolerance;
                if (!geometryMatches || !fullyCovers) {
                  statuses[index] = {index, status: 'RECT_MISMATCH', expectedRect: expected,
                    actualMaskRect: {left: maskRect.left, top: maskRect.top, right: maskRect.right, bottom: maskRect.bottom}};
                  continue;
                }
                const computed = getComputedStyle(mask);
                const rendered = computed.pointerEvents === 'none'
                  && (mask.dataset.testLensMaskMode === 'SOLID'
                    ? computed.backgroundColor !== 'rgba(0, 0, 0, 0)'
                    : computed.backdropFilter !== 'none' || computed.webkitBackdropFilter !== 'none');
                if (!rendered) { statuses[index] = {index, status: 'INSTALL_FAILED'}; continue; }
                statuses[index] = {index, status: 'VERIFIED', expectedRect: expected,
                  actualMaskRect: {left: maskRect.left, top: maskRect.top, right: maskRect.right, bottom: maskRect.bottom}};
                verified++;
              }
              done({batchId, installed: records.length, verified, statuses, blurFallback});
            }));
            """;

    private static final String TYPOGRAPHY_PROBE = """
            return !!(window.__uiTestLens && window.__uiTestLens.modules
              && window.__uiTestLens.modules.visualTypography
              && window.__uiTestLens.state.typography.loadPromise);
            """;

    private static void ensureVisualTypography(JavascriptExecutor js) {
        try {
            if (!Boolean.TRUE.equals(js.executeScript(TYPOGRAPHY_PROBE))) {
                js.executeScript(visualTypographyInit());
            }
        } catch (RuntimeException ignored) {
            // Typography is presentation-only; masking and STRICT verification must still run.
        }
    }

    private static String visualTypographyInit() {
        String fontPath = "uitestlens/runtime/fonts/Sora-wght.woff2";
        try (InputStream input = VisualRedactionController.class.getClassLoader().getResourceAsStream(fontPath)) {
            if (input == null) throw new IllegalArgumentException("Font resource not found: " + fontPath);
            return JsResources.load("uitestlens/runtime/visual-typography.js")
                    + "window.__uiTestLens.modules.visualTypography.installBase64('"
                    + Base64.getEncoder().encodeToString(input.readAllBytes()) + "');";
        } catch (IOException failure) {
            throw new IllegalStateException("Failed to load font resource: " + fontPath, failure);
        }
    }

    private static final String REMOVE_SCRIPT = """
            const batchId = arguments[0];
            const escaped = CSS.escape(batchId);
            document.querySelectorAll('[data-test-lens-visual-mask-batch="' + escaped + '"]').forEach(node => node.remove());
            document.querySelectorAll('[data-test-lens-visual-mask="' + escaped + '"]').forEach(node => node.remove());
            return !document.querySelector('[data-test-lens-visual-mask-batch="' + escaped + '"]')
              && !document.querySelector('[data-test-lens-visual-mask="' + escaped + '"]');
            """;
}
