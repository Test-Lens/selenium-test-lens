package io.github.testlens.selenium.evidence;

import org.openqa.selenium.WebDriver;

import java.util.List;

/**
 * Supplies masks at the moment a screenshot is taken, for sensitive content that is known only then. The masks are
 * added to the {@link VisualRedactionOptions} of the Lens and work the same way when those options are disabled.
 *
 * <p>The provider is called before every image, before every tile of a full-page screenshot and once more when the
 * page changed while the masks were installed. It gets the driver whose page is photographed and should only read from
 * it. Return an empty list when the page needs no additional mask.
 *
 * <p>Supplied masks are always fail-closed, also with {@link VisualRedactionFailurePolicy#BEST_EFFORT}: when the
 * provider throws or returns {@code null}, or one of its masks cannot be applied, no image is written and the
 * screenshot is recorded with the reason. Use {@link VisualMaskRule#ifPresent} for content that a page may not have.
 * A screenshot also shows the page around the current frame, where masks are not looked up; while the driver is in a
 * frame, no image is written. Switch to the default content first.
 *
 * <pre>{@code
 * VisualMaskProvider customerData = driver -> List.of(
 *         VisualMaskRule.ifPresent(By.cssSelector("[data-pii]"), VisualMaskMode.SOLID).named("customer data"));
 * }</pre>
 *
 * @since 0.7.2
 */
@FunctionalInterface
public interface VisualMaskProvider {
    /**
     * Returns the masks the current page needs.
     *
     * @param driver driver whose page is about to be photographed
     * @return mask rules; empty for none
     * @since 0.7.2
     */
    List<VisualMaskRule> masks(WebDriver driver);
}
