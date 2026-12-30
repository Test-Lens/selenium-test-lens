package io.github.testlens.selenium.evidence;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Configures naming, publication, attachment, mode, and resource limits for screenshot evidence. */
public final class ScreenshotCaptureOptions {
    /** Default maximum number of pixels allocated for a stitched full-page image. */
    public static final long DEFAULT_MAX_PIXEL_COUNT = 40_000_000L;
    /** Default maximum number of viewport PNG tiles used by one full-page capture. */
    public static final int DEFAULT_MAX_TILE_COUNT = 200;
    private final Path outputDirectory;
    private final String fileNamePrefix;
    private final boolean includeTimestamp;
    private final boolean overwriteExisting;
    private final boolean attachToSession;
    private final ScreenshotCaptureMode captureMode;
    private final long maxPixelCount;
    private final int maxTileCount;
    private final String purpose;
    private final String operationId;
    private final List<VisualMaskProvider> maskProviders;
    private final boolean viewportFallback;

    private ScreenshotCaptureOptions(Builder builder) {
        this.outputDirectory = builder.outputDirectory == null
                ? Path.of("target/ui-test-lens/screenshots")
                : builder.outputDirectory;
        this.fileNamePrefix = builder.fileNamePrefix == null || builder.fileNamePrefix.isBlank()
                ? "screenshot"
                : builder.fileNamePrefix.trim();
        this.includeTimestamp = builder.includeTimestamp;
        this.overwriteExisting = builder.overwriteExisting;
        this.attachToSession = builder.attachToSession;
        this.captureMode = builder.captureMode;
        this.maxPixelCount = builder.maxPixelCount;
        this.maxTileCount = builder.maxTileCount;
        this.purpose = builder.purpose == null ? "" : builder.purpose.trim();
        this.operationId = builder.operationId == null ? "" : builder.operationId.trim();
        this.maskProviders = List.copyOf(builder.maskProviders);
        this.viewportFallback = builder.viewportFallback;
    }

    public static ScreenshotCaptureOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public Path outputDirectory() {
        return outputDirectory;
    }

    public String fileNamePrefix() {
        return fileNamePrefix;
    }

    public boolean includeTimestamp() {
        return includeTimestamp;
    }

    public boolean overwriteExisting() {
        return overwriteExisting;
    }

    public boolean attachToSession() {
        return attachToSession;
    }

    /** Returns the requested screenshot area; the default is {@link ScreenshotCaptureMode#VIEWPORT}. */
    public ScreenshotCaptureMode captureMode() { return captureMode; }

    /** Returns the maximum number of pixels allowed in a stitched image. */
    public long maxPixelCount() { return maxPixelCount; }

    /** Returns the maximum number of viewport tiles allowed for one capture. */
    public int maxTileCount() { return maxTileCount; }

    /**
     * Returns the short label that tells a reader why the screenshot was taken, or an empty string.
     *
     * @since 0.7.1
     */
    public String purpose() { return purpose; }

    /**
     * Returns the trace operation the screenshot belongs to, or an empty string when it is placed by capture time.
     *
     * @since 0.7.1
     */
    public String operationId() { return operationId; }

    /**
     * Returns the providers asked for additional masks when the screenshot is taken.
     *
     * @return immutable provider list
     * @since 0.7.2
     */
    public List<VisualMaskProvider> maskProviders() { return maskProviders; }

    /**
     * Reports whether a failed full-page capture may be replaced by an image of the viewport.
     *
     * @return fallback state; {@code false} by default
     * @since 0.7.2
     */
    public boolean viewportFallback() { return viewportFallback; }

    /**
     * Returns a builder initialized with these options.
     *
     * @since 0.7.1
     */
    public Builder toBuilder() {
        Builder builder = new Builder();
        builder.outputDirectory = outputDirectory;
        builder.fileNamePrefix = fileNamePrefix;
        builder.includeTimestamp = includeTimestamp;
        builder.overwriteExisting = overwriteExisting;
        builder.attachToSession = attachToSession;
        builder.captureMode = captureMode;
        builder.maxPixelCount = maxPixelCount;
        builder.maxTileCount = maxTileCount;
        builder.purpose = purpose;
        builder.operationId = operationId;
        builder.maskProviders.addAll(maskProviders);
        builder.viewportFallback = viewportFallback;
        return builder;
    }

    public static final class Builder {
        private Path outputDirectory = Path.of("target/ui-test-lens/screenshots");
        private String fileNamePrefix = "screenshot";
        private boolean includeTimestamp = true;
        private boolean overwriteExisting = false;
        private boolean attachToSession = true;
        private ScreenshotCaptureMode captureMode = ScreenshotCaptureMode.VIEWPORT;
        private long maxPixelCount = DEFAULT_MAX_PIXEL_COUNT;
        private int maxTileCount = DEFAULT_MAX_TILE_COUNT;
        private String purpose = "";
        private String operationId = "";
        private final List<VisualMaskProvider> maskProviders = new ArrayList<>();
        private boolean viewportFallback;

        private Builder() {
        }

        public Builder outputDirectory(Path outputDirectory) {
            this.outputDirectory = outputDirectory;
            return this;
        }

        public Builder fileNamePrefix(String fileNamePrefix) {
            this.fileNamePrefix = fileNamePrefix;
            return this;
        }

        public Builder includeTimestamp(boolean includeTimestamp) {
            this.includeTimestamp = includeTimestamp;
            return this;
        }

        public Builder overwriteExisting(boolean overwriteExisting) {
            this.overwriteExisting = overwriteExisting;
            return this;
        }

        public Builder attachToSession(boolean attachToSession) {
            this.attachToSession = attachToSession;
            return this;
        }

        /**
         * Selects viewport or portable full-page capture.
         * Screenshot pixels are not transformed by central text redaction.
         *
         * @param captureMode non-null capture mode
         * @return this builder
         */
        public Builder captureMode(ScreenshotCaptureMode captureMode) {
            if (captureMode == null) throw new IllegalArgumentException("captureMode must not be null");
            this.captureMode = captureMode;
            return this;
        }

        /**
         * Sets the maximum number of pixels allocated for a stitched result.
         *
         * @param maxPixelCount positive pixel limit
         * @return this builder
         */
        public Builder maxPixelCount(long maxPixelCount) {
            if (maxPixelCount < 1) throw new IllegalArgumentException("maxPixelCount must be positive");
            this.maxPixelCount = maxPixelCount;
            return this;
        }

        /**
         * Sets the maximum number of viewport tiles captured for one full-page result.
         *
         * @param maxTileCount positive tile limit
         * @return this builder
         */
        public Builder maxTileCount(int maxTileCount) {
            if (maxTileCount < 1) throw new IllegalArgumentException("maxTileCount must be positive");
            this.maxTileCount = maxTileCount;
            return this;
        }

        /**
         * Labels why the screenshot is taken, for example {@code "before-submit"}. Reports show the label next to
         * the image so several screenshots of one test can be told apart. Do not put secrets or personal data in it.
         *
         * @param purpose short label, or {@code null} for none
         * @return this builder
         * @since 0.7.1
         */
        public Builder purpose(String purpose) {
            this.purpose = purpose;
            return this;
        }

        /**
         * Links the screenshot to one trace operation, such as the step that failed. Without it a report places the
         * screenshot by the operation that was running when it was captured.
         *
         * @param operationId operation id recorded in the trace, or {@code null} for none
         * @return this builder
         * @since 0.7.1
         */
        public Builder operationId(String operationId) {
            this.operationId = operationId;
            return this;
        }

        /**
         * Adds a provider of masks that are determined when the screenshot is taken. Providers accumulate and add to
         * the masks configured for the Lens; they never replace one.
         *
         * @param value mask provider
         * @return this builder
         * @since 0.7.2
         */
        public Builder maskProvider(VisualMaskProvider value) {
            if (value == null) throw new IllegalArgumentException("maskProvider must not be null");
            maskProviders.add(value);
            return this;
        }

        /**
         * Allows an image of the viewport when a {@link ScreenshotCaptureMode#FULL_PAGE} capture fails. It is taken only
         * if the original document is still open, and with newly resolved and verified masks. After a navigation the
         * first part of the original page is used if it had already been captured; the new page never is. The result keeps
         * {@code FULL_PAGE} as the requested mode and the failure in {@link ScreenshotCaptureResult#exception()}. There
         * is no fallback after a failed mask. Failure bundles always allow it.
         *
         * @param value fallback state
         * @return this builder
         * @since 0.7.2
         */
        public Builder viewportFallback(boolean value) {
            viewportFallback = value;
            return this;
        }

        public ScreenshotCaptureOptions build() {
            return new ScreenshotCaptureOptions(this);
        }
    }
}

