package io.github.testlens.core.trace;

import java.nio.file.Path;

/**
 * Options for machine-readable JSON trace report export.
 */
public final class TraceJsonExportOptions {
    private final boolean includeStackTraces;
    private final boolean includeArtifactMetadata;
    private final boolean includeMissingArtifacts;
    private final boolean includeCommandHistory;
    private final boolean includeNetworkBodies;
    private final Path artifactBaseDirectory;

    private TraceJsonExportOptions(Builder builder) {
        this.includeStackTraces = builder.includeStackTraces;
        this.includeArtifactMetadata = builder.includeArtifactMetadata;
        this.includeMissingArtifacts = builder.includeMissingArtifacts;
        this.includeCommandHistory = builder.includeCommandHistory;
        this.includeNetworkBodies = builder.includeNetworkBodies;
        this.artifactBaseDirectory = builder.artifactBaseDirectory;
    }

    public static TraceJsonExportOptions defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    public boolean includeStackTraces() {
        return includeStackTraces;
    }

    public boolean includeArtifactMetadata() {
        return includeArtifactMetadata;
    }

    public boolean includeMissingArtifacts() {
        return includeMissingArtifacts;
    }

    /**
     * Returns whether the recorded WebDriver commands are exported. Enabled by default.
     *
     * @return {@code true} when the JSON holds the command history
     * @since 0.8.0
     */
    public boolean includeCommandHistory() {
        return includeCommandHistory;
    }

    /**
     * Returns whether the redacted text of captured request and response bodies is exported. Enabled by default.
     * The capture status of each body is exported either way.
     *
     * @return {@code true} when the JSON holds the redacted body text
     * @since 0.8.0
     */
    public boolean includeNetworkBodies() {
        return includeNetworkBodies;
    }

    public Path artifactBaseDirectory() {
        return artifactBaseDirectory;
    }

    public Builder toBuilder() {
        return builder()
                .includeStackTraces(includeStackTraces)
                .includeArtifactMetadata(includeArtifactMetadata)
                .includeMissingArtifacts(includeMissingArtifacts)
                .includeCommandHistory(includeCommandHistory)
                .artifactBaseDirectory(artifactBaseDirectory);
    }

    public static final class Builder {
        private boolean includeStackTraces = true;
        private boolean includeArtifactMetadata = true;
        private boolean includeMissingArtifacts = true;
        private boolean includeCommandHistory = true;
        private boolean includeNetworkBodies = true;
        private Path artifactBaseDirectory;

        private Builder() {
        }

        public Builder includeStackTraces(boolean includeStackTraces) {
            this.includeStackTraces = includeStackTraces;
            return this;
        }

        public Builder includeArtifactMetadata(boolean includeArtifactMetadata) {
            this.includeArtifactMetadata = includeArtifactMetadata;
            return this;
        }

        public Builder includeMissingArtifacts(boolean includeMissingArtifacts) {
            this.includeMissingArtifacts = includeMissingArtifacts;
            return this;
        }

        /**
         * Sets whether the recorded WebDriver commands are exported.
         *
         * @param includeCommandHistory {@code false} to leave the command history out
         * @return this builder
         * @since 0.8.0
         */
        public Builder includeCommandHistory(boolean includeCommandHistory) {
            this.includeCommandHistory = includeCommandHistory;
            return this;
        }

        /**
         * Sets whether the redacted text of captured request and response bodies is exported.
         *
         * @param includeNetworkBodies {@code false} to leave the body text out and keep only its capture status
         * @return this builder
         * @since 0.8.0
         */
        public Builder includeNetworkBodies(boolean includeNetworkBodies) {
            this.includeNetworkBodies = includeNetworkBodies;
            return this;
        }

        public Builder artifactBaseDirectory(Path artifactBaseDirectory) {
            this.artifactBaseDirectory = artifactBaseDirectory;
            return this;
        }

        public TraceJsonExportOptions build() {
            return new TraceJsonExportOptions(this);
        }
    }
}

