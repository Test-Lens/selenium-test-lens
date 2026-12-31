package io.github.testlens.core.trace;

import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.export.TraceJsonWriter;
import io.github.testlens.core.trace.export.TraceReportSupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Exports Test Lens trace sessions as machine-readable JSON reports.
 */
public final class TraceJsonExporter {
    private static final String SELECTOR_PREFIX = "metadata.testlens.selector.";
    private static final String DIRECT_SELECTOR_PREFIX = "testlens.selector.";
    public static final Path DEFAULT_SUITE_OUTPUT_PATH = TraceReportSupport.DEFAULT_SUITE_JSON_PATH;

    public String export(UiTestLensSession session) {
        return export(session, TraceJsonExportOptions.defaults());
    }

    public String export(UiTestLensSession session, boolean includeStackTraces) {
        return export(session, TraceJsonExportOptions.builder()
                .includeStackTraces(includeStackTraces)
                .build());
    }

    public String export(UiTestLensSession session, TraceJsonExportOptions options) {
        TraceJsonExportOptions effectiveOptions = options == null ? TraceJsonExportOptions.defaults() : options;
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", TraceReportSupport.SCHEMA_VERSION);
        root.put("generatedAt", Instant.now().toString());
        root.put("reportType", "session");
        if (session != null) {
            root.put("session", sessionMap(session, effectiveOptions, false));
            root.put("metadata", metadataMap(session.metadata()));
            root.put("flakiness", flakinessMap(session.retrySummary()));
            root.put("retention", retentionMap(session.metadata()));
            putCommands(root, session, effectiveOptions);
            root.put("events", session.events().stream()
                    .map(event -> eventMap(event, effectiveOptions))
                    .toList());
            root.put("artifacts", session.artifacts().stream()
                    .map(artifact -> artifactMap(artifact, effectiveOptions))
                    .filter(map -> effectiveOptions.includeMissingArtifacts() || !Boolean.FALSE.equals(map.get("exists")))
                    .toList());
        }
        return TraceJsonWriter.write(root);
    }

    public Path exportTo(UiTestLensSession session, Path outputPath) {
        return exportTo(session, outputPath, TraceJsonExportOptions.defaults());
    }

    public Path exportTo(UiTestLensSession session, Path outputPath, TraceJsonExportOptions options) {
        if (outputPath == null) {
            throw new IllegalArgumentException("outputPath must not be null");
        }
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            TraceJsonExportOptions effectiveOptions = (options == null ? TraceJsonExportOptions.defaults() : options)
                    .toBuilder()
                    .artifactBaseDirectory(parent)
                    .build();
            Files.writeString(outputPath, export(session, effectiveOptions), java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path exportToDefault(UiTestLensSession session) {
        return exportToDefault(session, TraceJsonExportOptions.defaults());
    }

    public Path exportToDefault(UiTestLensSession session, TraceJsonExportOptions options) {
        String name = session == null ? "session" : session.metadata().name();
        Path outputPath = TraceReportSupport.DEFAULT_REPORT_DIRECTORY
                .resolve(TraceReportSupport.safeFileName(name, "session") + ".json");
        return exportTo(session, outputPath, options);
    }

    public String exportSuite(List<UiTestLensSession> sessions) {
        return exportSuite(sessions, TraceJsonExportOptions.defaults());
    }

    public String exportSuite(List<UiTestLensSession> sessions, TraceJsonExportOptions options) {
        TraceJsonExportOptions effectiveOptions = options == null ? TraceJsonExportOptions.defaults() : options;
        List<UiTestLensSession> safeSessions = TraceReportSupport.safeSessions(sessions);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", TraceReportSupport.SCHEMA_VERSION);
        root.put("generatedAt", Instant.now().toString());
        root.put("reportType", "suite");
        root.put("name", "Test Lens Report");
        root.put("status", TraceReportSupport.suiteStatus(safeSessions).name());
        root.put("summary", suiteSummary(safeSessions));
        root.put("sessions", safeSessions.stream()
                .map(session -> sessionMap(session, effectiveOptions, true))
                .toList());
        return TraceJsonWriter.write(root);
    }

    public Path exportSuiteTo(List<UiTestLensSession> sessions, Path outputPath) {
        return exportSuiteTo(sessions, outputPath, TraceJsonExportOptions.defaults());
    }

    public Path exportSuiteTo(List<UiTestLensSession> sessions, Path outputPath, TraceJsonExportOptions options) {
        if (outputPath == null) {
            throw new IllegalArgumentException("outputPath must not be null");
        }
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            TraceJsonExportOptions effectiveOptions = (options == null ? TraceJsonExportOptions.defaults() : options)
                    .toBuilder()
                    .artifactBaseDirectory(parent)
                    .build();
            Files.writeString(outputPath, exportSuite(sessions, effectiveOptions), java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path exportSuiteToDefault(List<UiTestLensSession> sessions) {
        return exportSuiteTo(sessions, DEFAULT_SUITE_OUTPUT_PATH, TraceJsonExportOptions.defaults());
    }

    public Path exportSuiteToDefault(List<UiTestLensSession> sessions, TraceJsonExportOptions options) {
        return exportSuiteTo(sessions, DEFAULT_SUITE_OUTPUT_PATH, options);
    }

    /** A session report holds the command history once, at its root; a suite report holds it with each session. */
    private Map<String, Object> sessionMap(UiTestLensSession session, TraceJsonExportOptions options, boolean suite) {
        TraceMetadata metadata = session.metadata();
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "id", metadata.sessionId());
        put(out, "name", metadata.name());
        out.put("status", TraceReportSupport.sessionStatus(session).name());
        put(out, "startedAt", metadata.startedAt());
        put(out, "endedAt", metadata.finishedAt());
        if (metadata.finishedAt() != null) {
            out.put("durationMs", TraceReportSupport.sessionDuration(session).toMillis());
        }
        put(out, "environment", metadata.environment());
        if (!metadata.labels().isEmpty()) {
            out.put("labels", sortedMap(metadata.labels()));
        }
        out.put("summary", sessionSummary(session));
        out.put("flakiness", flakinessMap(session.retrySummary()));
        out.put("retention", retentionMap(metadata));
        if (suite) putCommands(out, session, options);
        out.put("events", session.events().stream()
                .map(event -> eventMap(event, options))
                .toList());
        out.put("artifacts", session.artifacts().stream()
                .map(artifact -> artifactMap(artifact, options))
                .filter(map -> options.includeMissingArtifacts() || !Boolean.FALSE.equals(map.get("exists")))
                .toList());
        return out;
    }

    private Map<String, Object> metadataMap(TraceMetadata metadata) {
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "sessionId", metadata.sessionId());
        put(out, "name", metadata.name());
        put(out, "startedAt", metadata.startedAt());
        put(out, "finishedAt", metadata.finishedAt());
        out.put("status", metadata.status().name());
        put(out, "environment", metadata.environment());
        if (!metadata.labels().isEmpty()) {
            out.put("labels", sortedMap(metadata.labels()));
        }
        return out;
    }

    private Map<String, Object> sessionSummary(UiTestLensSession session) {
        List<TraceEvent> events = session.events();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalEvents", events.size());
        out.put("passed", events.stream().filter(event -> event.status() == TraceStatus.PASSED).count());
        out.put("failed", events.stream().filter(TraceReportSupport::isFailedOrError).count());
        out.put("warnings", events.stream().filter(event -> event.status() == TraceStatus.WARNING).count());
        out.put("info", events.stream().filter(event -> event.status() == TraceStatus.INFO).count());
        out.put("skipped", events.stream().filter(event -> event.status() == TraceStatus.SKIPPED).count());
        out.put("failures", TraceReportSupport.failureCount(session));
        out.put("totalArtifacts", session.artifacts().size());
        out.put("screenshots", TraceReportSupport.screenshotCount(session));
        if (session.metadata().finishedAt() != null) {
            out.put("durationMs", TraceReportSupport.sessionDuration(session).toMillis());
        }
        return out;
    }

    private Map<String, Object> suiteSummary(List<UiTestLensSession> sessions) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalSessions", sessions.size());
        out.put("passed", sessions.stream().filter(session -> TraceReportSupport.sessionStatus(session) == TraceStatus.PASSED).count());
        out.put("failed", sessions.stream().filter(session -> TraceReportSupport.isFailedOrErrorStatus(TraceReportSupport.sessionStatus(session))).count());
        out.put("started", sessions.stream().filter(session -> session.metadata().status() == TraceStatus.STARTED).count());
        out.put("warnings", sessions.stream().filter(TraceReportSupport::hasWarning).count());
        out.put("totalEvents", TraceReportSupport.eventCount(sessions));
        out.put("totalArtifacts", TraceReportSupport.artifactCount(sessions));
        out.put("screenshots", TraceReportSupport.screenshotCount(sessions));
        out.put("durationMs", TraceReportSupport.totalSessionDuration(sessions).toMillis());
        return out;
    }

    private Map<String, Object> flakinessMap(RetrySummary summary) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("flakyCandidate", summary.flakyCandidate());
        out.put("totalRetries", summary.totalRetries());
        out.put("timeLostMs", summary.timeLost().toMillis());
        out.put("policy", summary.policy().name());
        out.put("policyTriggered", summary.policyTriggered());
        out.put("byAction", new TreeMap<>(summary.byAction()));
        out.put("byLocator", new TreeMap<>(summary.byLocator()));
        out.put("byException", new TreeMap<>(summary.byException()));
        return out;
    }

    private static void putCommands(Map<String, Object> out, UiTestLensSession session, TraceJsonExportOptions options) {
        if (!options.includeCommandHistory()
                || session.commandTimeline().options().captureMode() == CommandCaptureMode.OFF) return;
        out.put("commandHistory", CommandHistoryJson.map(session.commandHistory(), session.commandTimeline().options()));
    }

    private Map<String, Object> retentionMap(TraceMetadata metadata) {
        Map<String, String> labels = metadata.labels();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", number(labels.get("testlens.retention.schemaVersion"), 1));
        out.put("complete", Boolean.parseBoolean(labels.getOrDefault("testlens.retention.complete", "true")));
        out.put("retainedEvents", number(labels.get("testlens.retention.retainedEvents"), 0));
        out.put("retainedEstimatedBytes", number(labels.get("testlens.retention.retainedEstimatedBytes"), 0));
        out.put("evictedEvents", number(labels.get("testlens.retention.evictedEvents"), 0));
        out.put("evictedEstimatedBytes", number(labels.get("testlens.retention.evictedEstimatedBytes"), 0));
        out.put("oversizedEvents", number(labels.get("testlens.retention.oversizedEvents"), 0));
        out.put("truncatedEvents", number(labels.get("testlens.retention.truncatedEvents"), 0));
        out.put("lateEventsDropped", number(labels.get("testlens.retention.lateEventsDropped"), 0));
        put(out, "snapshotClosedAt", labels.get("testlens.retention.snapshotClosedAt"));
        String issues = labels.getOrDefault("testlens.retention.issues", "");
        out.put("issues", issues.isBlank() ? List.of() : List.of(issues.split(",")));
        put(out, "passedSessionRetention", labels.get("testlens.retention.passedSessionRetention"));
        return out;
    }

    private static long number(String value, long fallback) {
        if (value == null || value.isBlank()) return fallback;
        try { return Long.parseLong(value); }
        catch (NumberFormatException ignored) { return fallback; }
    }

    private Map<String, Object> eventMap(TraceEvent event, TraceJsonExportOptions options) {
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "id", event.id());
        put(out, "parentId", event.parentId());
        out.put("type", event.type().name());
        out.put("status", event.status().name());
        put(out, "name", event.name());
        put(out, "message", event.message());
        put(out, "timestamp", event.timestamp());
        out.put("durationMs", event.duration() == null ? 0 : event.duration().toMillis());
        if (event.failure() != null) {
            out.put("failure", failureMap(event.failure(), options));
        }
        Map<String, String> publicAttributes = publicAttributes(event.attributes(), options);
        if (!publicAttributes.isEmpty()) {
            out.put("attributes", sortedMap(publicAttributes));
            // "metadata" repeats "attributes" for older readers. A body text is large and is written once.
            Map<String, String> alias = new LinkedHashMap<>(publicAttributes);
            alias.keySet().removeIf(TraceJsonExporter::networkBodyText);
            out.put("metadata", sortedMap(alias));
        }
        Map<String, Object> locatorObservation = locatorObservation(event.attributes());
        if (!locatorObservation.isEmpty()) out.put("locatorObservation", locatorObservation);
        if (!event.artifacts().isEmpty()) {
            out.put("artifacts", event.artifacts().stream()
                    .map(artifact -> artifactMap(artifact, options))
                    .filter(map -> options.includeMissingArtifacts() || !Boolean.FALSE.equals(map.get("exists")))
                    .toList());
        }
        return out;
    }

    private Map<String, String> publicAttributes(Map<String, String> attributes, TraceJsonExportOptions options) {
        Map<String, String> safe = new LinkedHashMap<>();
        attributes.forEach((key, value) -> {
            if (selectorKey(key)) return;
            if (!options.includeNetworkBodies() && networkBodyText(key)) return;
            safe.put(key, value);
        });
        return safe;
    }

    private static boolean networkBodyText(String key) {
        return "metadata.requestBodyText".equals(key) || "metadata.responseBodyText".equals(key);
    }

    private Map<String, Object> locatorObservation(Map<String, String> attributes) {
        String version = selector(attributes, "schemaVersion");
        if (version == null || version.isBlank()) return Map.of();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", number(version, 1));
        out.put("locator", locatorMap(attributes, "locator."));
        out.put("context", contextMap(attributes));
        put(out, "usageIntent", selector(attributes, "usageIntent"));
        put(out, "outcome", selector(attributes, "outcome"));
        Map<String, Object> count = new LinkedHashMap<>();
        put(count, "knowledge", selector(attributes, "matchCount.knowledge"));
        String countValue = selector(attributes, "matchCount.value");
        if (countValue != null && !countValue.isBlank()) count.put("value", number(countValue, 0));
        out.put("matchCount", count);
        put(out, "operationId", attributes.get("metadata.operationId"));
        String duration = selector(attributes, "resolutionDurationNanos");
        if (duration != null && !duration.isBlank()) out.put("resolutionDurationNanos", number(duration, 0));
        out.put("usageSource", sourceMap(attributes));
        out.put("declarationSource", Map.of("knowledge", "UNKNOWN"));
        return out;
    }

    private Map<String, Object> locatorMap(Map<String, String> attributes, String prefix) {
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "strategy", selector(attributes, prefix + "strategy"));
        put(out, "value", selector(attributes, prefix + "value"));
        put(out, "valueState", selector(attributes, prefix + "valueState"));
        put(out, "display", selector(attributes, prefix + "display"));
        put(out, "supportKind", selector(attributes, prefix + "supportKind"));
        put(out, "label", selector(attributes, prefix + "label"));
        put(out, "implementationClass", selector(attributes, prefix + "implementationClass"));
        return out;
    }

    private Map<String, Object> contextMap(Map<String, String> attributes) {
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "knowledge", selector(attributes, "context.knowledge"));
        int count = (int) number(selector(attributes, "context.segmentCount"), 0);
        List<Map<String, Object>> segments = new java.util.ArrayList<>();
        for (int index = 0; index < count; index++) {
            String prefix = "context.segment." + index + ".";
            Map<String, Object> segment = new LinkedHashMap<>();
            put(segment, "kind", selector(attributes, prefix + "kind"));
            put(segment, "knowledge", selector(attributes, prefix + "knowledge"));
            Map<String, Object> locator = locatorMap(attributes, prefix + "locator.");
            if (!locator.isEmpty()) segment.put("locator", locator);
            put(segment, "label", selector(attributes, prefix + "label"));
            String referenceKind = selector(attributes, prefix + "reference.kind");
            String referenceValue = selector(attributes, prefix + "reference.value");
            if (referenceKind != null && !referenceKind.isBlank()) {
                Map<String, Object> reference = new LinkedHashMap<>();
                reference.put("kind", referenceKind);
                reference.put("value", "INDEX".equals(referenceKind)
                        ? number(referenceValue, 0) : referenceValue);
                segment.put("reference", reference);
            }
            segments.add(segment);
        }
        out.put("segments", segments);
        return out;
    }

    private Map<String, Object> sourceMap(Map<String, String> attributes) {
        Map<String, Object> out = new LinkedHashMap<>();
        String file = attributes.get("metadata." + io.github.testlens.core.logging.UiTestLensLogEntry.SOURCE_FILE);
        out.put("knowledge", file == null || file.isBlank() ? "UNKNOWN" : "KNOWN");
        if (file == null || file.isBlank()) return out;
        put(out, "className", attributes.get("metadata." + io.github.testlens.core.logging.UiTestLensLogEntry.SOURCE_CLASS));
        put(out, "methodName", attributes.get("metadata." + io.github.testlens.core.logging.UiTestLensLogEntry.SOURCE_METHOD));
        put(out, "fileName", file);
        out.put("line", number(attributes.get("metadata." + io.github.testlens.core.logging.UiTestLensLogEntry.SOURCE_LINE), 0));
        return out;
    }

    private static boolean selectorKey(String key) {
        return key != null && (key.startsWith(SELECTOR_PREFIX) || key.startsWith(DIRECT_SELECTOR_PREFIX));
    }

    private static String selector(Map<String, String> attributes, String suffix) {
        String value = attributes.get(SELECTOR_PREFIX + suffix);
        return value != null ? value : attributes.get(DIRECT_SELECTOR_PREFIX + suffix);
    }

    private Map<String, Object> artifactMap(TraceArtifact artifact, TraceJsonExportOptions options) {
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "name", artifact.name());
        out.put("type", artifact.type().name());
        put(out, "mediaType", artifact.mediaType());
        put(out, "path", artifact.path());
        String relativePath = TraceReportSupport.relativeArtifactPath(artifact, options.artifactBaseDirectory());
        put(out, "relativePath", relativePath);
        put(out, "url", artifact.url());
        put(out, "createdAt", artifact.createdAt());
        if (artifact.path() != null && !artifact.path().isBlank()) {
            boolean exists = TraceReportSupport.artifactExists(artifact);
            out.put("exists", exists);
            long sizeBytes = TraceReportSupport.artifactSizeBytes(artifact);
            if (sizeBytes >= 0) {
                out.put("sizeBytes", sizeBytes);
            }
        }
        if (options.includeArtifactMetadata() && !artifact.metadata().isEmpty()) {
            out.put("metadata", sortedMap(artifact.metadata()));
        }
        return out;
    }

    private Map<String, Object> failureMap(TraceFailure failure, TraceJsonExportOptions options) {
        Map<String, Object> out = new LinkedHashMap<>();
        put(out, "message", failure.message());
        put(out, "exceptionType", failure.exceptionType());
        if (options.includeStackTraces()) {
            put(out, "stackTrace", failure.stackTrace());
        }
        if (!failure.details().isEmpty()) {
            out.put("details", sortedMap(failure.details()));
        }
        if (!failure.causes().isEmpty()) {
            out.put("causes", failure.causes().stream().map(cause -> {
                Map<String, Object> item = new LinkedHashMap<>();
                put(item, "exceptionType", cause.exceptionType());
                put(item, "message", cause.message());
                return item;
            }).toList());
        }
        return out;
    }

    private Map<String, String> sortedMap(Map<String, String> input) {
        return new TreeMap<>(input == null ? Map.of() : input);
    }

    private void put(Map<String, Object> out, String name, Instant value) {
        if (value != null) {
            out.put(name, value.toString());
        }
    }

    private void put(Map<String, Object> out, String name, String value) {
        if (value != null && !value.isBlank()) {
            out.put(name, value);
        }
    }

    static String escape(String value) {
        return TraceJsonWriter.escape(value);
    }
}

