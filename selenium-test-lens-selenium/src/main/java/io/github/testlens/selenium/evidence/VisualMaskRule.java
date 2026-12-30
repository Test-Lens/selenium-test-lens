package io.github.testlens.selenium.evidence;

import org.openqa.selenium.By;

/**
 * An immutable Selenium locator and its screenshot mask mode. The locator is resolved in the
 * current Selenium browsing context immediately before screenshot capture.
 *
 * @since 0.3.0
 */
public final class VisualMaskRule {
    private final By locator;
    private final VisualMaskMode mode;
    private final boolean required;
    private final String name;

    /**
     * Creates a required visual mask rule.
     * @param locator locator resolved for each capture or full-page tile
     * @param mode pixel masking mode
     * @since 0.3.0
     */
    public VisualMaskRule(By locator, VisualMaskMode mode) {
        this(locator, mode, true, "");
    }

    private VisualMaskRule(By locator, VisualMaskMode mode, boolean required, String name) {
        if (locator == null) throw new IllegalArgumentException("locator must not be null");
        if (mode == null) throw new IllegalArgumentException("mode must not be null");
        this.locator = locator;
        this.mode = mode;
        this.required = required;
        this.name = name;
    }

    /**
     * Creates a mask for an element that the page may not contain. A page without a match needs no mask; every match
     * must be masked, and a failed lookup still counts as a mask failure.
     *
     * @param locator locator resolved for each capture or full-page tile
     * @param mode pixel masking mode
     * @return optional mask rule
     * @since 0.7.2
     */
    public static VisualMaskRule ifPresent(By locator, VisualMaskMode mode) {
        return new VisualMaskRule(locator, mode, false, "");
    }

    /**
     * Returns a copy with a name that reports use when the mask fails. Reports never show the locator, because it can
     * contain the sensitive value; do not put such a value in the name either.
     *
     * @param name non-blank name
     * @return named rule
     * @since 0.7.2
     */
    public VisualMaskRule named(String name) {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("name must not be blank");
        return new VisualMaskRule(locator, mode, required, name.trim());
    }

    /**
     * Returns the Selenium locator whose element bounds are masked.
     *
     * @return Selenium locator
     * @since 0.3.0
     */
    public By locator() { return locator; }
    /**
     * Returns the requested mask mode.
     *
     * @return mask mode
     * @since 0.3.0
     */
    public VisualMaskMode mode() { return mode; }
    /**
     * Reports whether a page without a matching element is a mask failure.
     *
     * @return {@code false} for a rule created with {@link #ifPresent}
     * @since 0.7.2
     */
    public boolean required() { return required; }
    /**
     * Returns the name used in reports.
     *
     * @return name, or an empty string
     * @since 0.7.2
     */
    public String name() { return name; }
}
