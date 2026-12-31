package io.github.testlens.core.trace.export;

public final class TraceHtmlExportOptions {
    private final String title;
    private final boolean includeJsonPayload;
    private final boolean includeArtifacts;
    private final boolean includeStackTraces;
    private final boolean includeAttributes;
    private final boolean collapsePassedEvents;
    private final boolean groupTimelineByCategory;
    private final boolean includeEventTypeSummary;
    private final boolean includeFailureSummary;
    private final boolean includeArtifactPreview;
    private final boolean includeDurationSummary;
    private final boolean compactTimeline;
    private final HtmlReportTheme theme;
    private final int maxMessageLength;
    private final boolean packageArtifacts;
    private final boolean embedArtifacts;
    private final long maxPackagedArtifactBytes;
    private final int maxCommandRows;

    private TraceHtmlExportOptions(Builder builder) {
        this.title = builder.title == null || builder.title.isBlank() ? "Test Lens Trace" : builder.title.trim();
        this.includeJsonPayload = builder.includeJsonPayload;
        this.includeArtifacts = builder.includeArtifacts;
        this.includeStackTraces = builder.includeStackTraces;
        this.includeAttributes = builder.includeAttributes;
        this.collapsePassedEvents = builder.collapsePassedEvents;
        this.groupTimelineByCategory = builder.groupTimelineByCategory;
        this.includeEventTypeSummary = builder.includeEventTypeSummary;
        this.includeFailureSummary = builder.includeFailureSummary;
        this.includeArtifactPreview = builder.includeArtifactPreview;
        this.includeDurationSummary = builder.includeDurationSummary;
        this.compactTimeline = builder.compactTimeline;
        this.theme = builder.theme == null ? HtmlReportTheme.AUTO : builder.theme;
        if (builder.maxMessageLength < 0) {
            throw new IllegalArgumentException("maxMessageLength must not be negative");
        }
        this.maxMessageLength = builder.maxMessageLength;
        if (builder.maxPackagedArtifactBytes < 0) {
            throw new IllegalArgumentException("maxPackagedArtifactBytes must not be negative");
        }
        this.packageArtifacts = builder.packageArtifacts;
        this.embedArtifacts = builder.embedArtifacts;
        this.maxPackagedArtifactBytes = builder.maxPackagedArtifactBytes;
        if (builder.maxCommandRows < 0) {
            throw new IllegalArgumentException("maxCommandRows must not be negative");
        }
        this.maxCommandRows = builder.maxCommandRows;
    }

    public static TraceHtmlExportOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public String title() {
        return title;
    }

    public boolean includeJsonPayload() {
        return includeJsonPayload;
    }

    public boolean includeArtifacts() {
        return includeArtifacts;
    }

    public boolean includeStackTraces() {
        return includeStackTraces;
    }

    public boolean includeAttributes() {
        return includeAttributes;
    }

    public boolean collapsePassedEvents() {
        return collapsePassedEvents;
    }

    public boolean groupTimelineByCategory() {
        return groupTimelineByCategory;
    }

    public boolean includeEventTypeSummary() {
        return includeEventTypeSummary;
    }

    public boolean includeFailureSummary() {
        return includeFailureSummary;
    }

    public boolean includeArtifactPreview() {
        return includeArtifactPreview;
    }

    public boolean includeDurationSummary() {
        return includeDurationSummary;
    }

    public boolean compactTimeline() {
        return compactTimeline;
    }

    public HtmlReportTheme theme() {
        return theme;
    }

    public int maxMessageLength() {
        return maxMessageLength;
    }

    /**
     * Returns whether artifacts stored outside the report directory are copied into {@code assets/} when the report
     * is written to a file. Enabled by default, so the report directory can be moved, zipped or published as a unit.
     *
     * @return {@code true} when external artifacts are copied into the report package
     * @since 0.7.1
     */
    public boolean packageArtifacts() {
        return packageArtifacts;
    }

    /**
     * Returns whether images are embedded into the HTML as data URIs instead of being linked. An embedded report is
     * one self-contained file.
     *
     * @return {@code true} for a self-contained report
     * @since 0.7.1
     */
    public boolean embedArtifacts() {
        return embedArtifacts;
    }

    /**
     * Returns the largest artifact, in bytes, that is copied into the report package or embedded.
     *
     * @return the size limit in bytes
     * @since 0.7.1
     */
    public long maxPackagedArtifactBytes() {
        return maxPackagedArtifactBytes;
    }

    /**
     * Returns how many WebDriver commands and browser events the time axis of the page lists. A suite report divides
     * the number between its sessions. The page states how many entries it leaves out; the JSON trace holds them all.
     *
     * @return the row limit, 20,000 by default
     * @since 0.8.0
     */
    public int maxCommandRows() {
        return maxCommandRows;
    }

    public static final class Builder {
        private String title = "Test Lens Trace";
        private boolean includeJsonPayload = true;
        private boolean includeArtifacts = true;
        private boolean includeStackTraces = false;
        private boolean includeAttributes = true;
        private boolean collapsePassedEvents = false;
        private boolean groupTimelineByCategory = true;
        private boolean includeEventTypeSummary = true;
        private boolean includeFailureSummary = true;
        private boolean includeArtifactPreview = true;
        private boolean includeDurationSummary = true;
        private boolean compactTimeline = false;
        private HtmlReportTheme theme = HtmlReportTheme.AUTO;
        private int maxMessageLength = 1000;
        private boolean packageArtifacts = true;
        private boolean embedArtifacts = false;
        private long maxPackagedArtifactBytes = 64L * 1024L * 1024L;
        private int maxCommandRows = 20_000;

        private Builder() {
        }

        public Builder title(String title) {
            this.title = title;
            return this;
        }

        public Builder includeJsonPayload(boolean includeJsonPayload) {
            this.includeJsonPayload = includeJsonPayload;
            return this;
        }

        public Builder includeArtifacts(boolean includeArtifacts) {
            this.includeArtifacts = includeArtifacts;
            return this;
        }

        public Builder includeStackTraces(boolean includeStackTraces) {
            this.includeStackTraces = includeStackTraces;
            return this;
        }

        public Builder includeAttributes(boolean includeAttributes) {
            this.includeAttributes = includeAttributes;
            return this;
        }

        public Builder collapsePassedEvents(boolean collapsePassedEvents) {
            this.collapsePassedEvents = collapsePassedEvents;
            return this;
        }

        public Builder groupTimelineByCategory(boolean groupTimelineByCategory) {
            this.groupTimelineByCategory = groupTimelineByCategory;
            return this;
        }

        public Builder includeEventTypeSummary(boolean includeEventTypeSummary) {
            this.includeEventTypeSummary = includeEventTypeSummary;
            return this;
        }

        public Builder includeFailureSummary(boolean includeFailureSummary) {
            this.includeFailureSummary = includeFailureSummary;
            return this;
        }

        public Builder includeArtifactPreview(boolean includeArtifactPreview) {
            this.includeArtifactPreview = includeArtifactPreview;
            return this;
        }

        public Builder includeDurationSummary(boolean includeDurationSummary) {
            this.includeDurationSummary = includeDurationSummary;
            return this;
        }

        public Builder compactTimeline(boolean compactTimeline) {
            this.compactTimeline = compactTimeline;
            return this;
        }

        public Builder theme(HtmlReportTheme theme) {
            this.theme = theme;
            return this;
        }

        public Builder maxMessageLength(int maxMessageLength) {
            this.maxMessageLength = maxMessageLength;
            return this;
        }

        /**
         * Controls whether artifacts stored outside the report directory are copied into {@code assets/}.
         * When disabled, such artifacts are listed with their status and are not linked.
         *
         * @param packageArtifacts {@code true} to copy external artifacts into the report package
         * @return this builder
         * @since 0.7.1
         */
        public Builder packageArtifacts(boolean packageArtifacts) {
            this.packageArtifacts = packageArtifacts;
            return this;
        }

        /**
         * Produces a self-contained report: images up to {@link #maxPackagedArtifactBytes(long)} are embedded as
         * data URIs and no local file is linked.
         *
         * @param embedArtifacts {@code true} for a self-contained report
         * @return this builder
         * @since 0.7.1
         */
        public Builder embedArtifacts(boolean embedArtifacts) {
            this.embedArtifacts = embedArtifacts;
            return this;
        }

        /**
         * Sets the largest artifact that is copied into the report package or embedded. Larger artifacts are
         * listed with their status and are not linked.
         *
         * @param maxPackagedArtifactBytes size limit in bytes; must not be negative
         * @return this builder
         * @since 0.7.1
         */
        public Builder maxPackagedArtifactBytes(long maxPackagedArtifactBytes) {
            this.maxPackagedArtifactBytes = maxPackagedArtifactBytes;
            return this;
        }

        /**
         * Sets how many WebDriver commands and browser events the time axis of the page lists. It limits the size of
         * the page only, not the recorded history.
         *
         * @param maxCommandRows row limit; must not be negative
         * @return this builder
         * @since 0.8.0
         */
        public Builder maxCommandRows(int maxCommandRows) {
            this.maxCommandRows = maxCommandRows;
            return this;
        }

        public TraceHtmlExportOptions build() {
            return new TraceHtmlExportOptions(this);
        }
    }
}

