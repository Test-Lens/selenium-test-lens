package io.github.testlens.core.trace.export;

import io.github.testlens.core.logging.UiTestLensEventType;
import io.github.testlens.core.logging.UiTestLensLogEntry;
import io.github.testlens.core.logging.UiTestLensStatus;
import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public final class TraceReportSupport {
    public static final String SCHEMA_VERSION = "1.0";
    public static final Path DEFAULT_REPORT_DIRECTORY = Path.of("target", "ui-test-lens-report");
    public static final Path DEFAULT_SUITE_JSON_PATH = DEFAULT_REPORT_DIRECTORY.resolve("report.json");
    public static final Path DEFAULT_BUNDLE_PATH = DEFAULT_REPORT_DIRECTORY.resolve("ui-test-lens-report.zip");

    private TraceReportSupport() {
    }

    public static List<UiTestLensSession> safeSessions(List<UiTestLensSession> sessions) {
        return sessions == null ? List.of() : sessions.stream().filter(Objects::nonNull).toList();
    }

    public static TraceStatus suiteStatus(List<UiTestLensSession> sessions) {
        List<UiTestLensSession> safeSessions = safeSessions(sessions);
        if (safeSessions.stream().anyMatch(session -> isFailedOrErrorStatus(sessionStatus(session)))) {
            return TraceStatus.FAILED;
        }
        if (safeSessions.stream().anyMatch(TraceReportSupport::hasWarning)) {
            return TraceStatus.WARNING;
        }
        if (safeSessions.stream().anyMatch(session -> sessionStatus(session) == TraceStatus.STARTED)) {
            return TraceStatus.STARTED;
        }
        if (safeSessions.isEmpty()) {
            return TraceStatus.INFO;
        }
        if (safeSessions.stream().allMatch(session -> sessionStatus(session) == TraceStatus.SKIPPED)) {
            return TraceStatus.SKIPPED;
        }
        if (safeSessions.stream().anyMatch(session -> sessionStatus(session) == TraceStatus.PASSED)) {
            return TraceStatus.PASSED;
        }
        return TraceStatus.INFO;
    }

    public static TraceStatus sessionStatus(UiTestLensSession session) {
        if (session == null) {
            return TraceStatus.INFO;
        }
        TraceStatus status = session.metadata().status();
        if (status == TraceStatus.STARTED && failureCount(session) > 0) {
            return TraceStatus.FAILED;
        }
        return status == null ? TraceStatus.INFO : status;
    }

    public static boolean hasWarning(UiTestLensSession session) {
        return session != null && session.events().stream().anyMatch(event -> event.status() == TraceStatus.WARNING);
    }

    public static boolean isFailedOrError(TraceEvent event) {
        return event != null && isFailedOrErrorStatus(event.status());
    }

    public static boolean isFailedOrErrorStatus(TraceStatus status) {
        return status == TraceStatus.FAILED || status == TraceStatus.ERROR;
    }

    public static long failureCount(UiTestLensSession session) {
        if (session == null) {
            return 0;
        }
        return session.events().stream()
                .filter(event -> event.failure() != null || isFailedOrError(event))
                .count();
    }

    public static Duration sessionDuration(UiTestLensSession session) {
        if (session == null) {
            return Duration.ZERO;
        }
        Instant startedAt = session.metadata().startedAt();
        Instant finishedAt = session.metadata().finishedAt();
        if (startedAt == null || finishedAt == null) {
            return Duration.ZERO;
        }
        return Duration.between(startedAt, finishedAt);
    }

    public static Duration totalSessionDuration(List<UiTestLensSession> sessions) {
        Duration total = Duration.ZERO;
        for (UiTestLensSession session : safeSessions(sessions)) {
            total = total.plus(sessionDuration(session));
        }
        return total;
    }

    public static long screenshotCount(UiTestLensSession session) {
        if (session == null) {
            return 0;
        }
        // A record of a screenshot that was not produced is not a screenshot.
        return session.artifacts().stream().filter(artifact -> artifact.type() == TraceArtifactType.SCREENSHOT
                && artifact.status() == io.github.testlens.core.trace.TraceArtifactStatus.CAPTURED).count();
    }

    public static long screenshotCount(List<UiTestLensSession> sessions) {
        return safeSessions(sessions).stream().mapToLong(TraceReportSupport::screenshotCount).sum();
    }

    public static long artifactCount(List<UiTestLensSession> sessions) {
        return safeSessions(sessions).stream().mapToLong(session -> session.artifacts().size()).sum();
    }

    public static long eventCount(List<UiTestLensSession> sessions) {
        return safeSessions(sessions).stream().mapToLong(session -> session.events().size()).sum();
    }

    public static String safeFileName(String value, String fallback) {
        String base = value == null || value.isBlank() ? fallback : value.trim();
        String safe = base.replaceAll("[^A-Za-z0-9._-]+", "-")
                .replaceAll("^-+", "")
                .replaceAll("-+$", "");
        return safe.isBlank() ? fallback : safe;
    }

    public static String sessionAnchor(UiTestLensSession session) {
        return "session-" + safeFileName(session == null ? "" : session.id(), "unknown");
    }

    public static Path artifactPath(TraceArtifact artifact) {
        if (artifact == null || artifact.path() == null || artifact.path().isBlank()) {
            return null;
        }
        try {
            return Path.of(artifact.path());
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static Path absoluteArtifactPath(TraceArtifact artifact) {
        Path path = artifactPath(artifact);
        if (path == null) {
            return null;
        }
        return path.isAbsolute()
                ? path.normalize()
                : Path.of("").toAbsolutePath().resolve(path).normalize();
    }

    public static boolean artifactExists(TraceArtifact artifact) {
        Path path = absoluteArtifactPath(artifact);
        return path != null && Files.exists(path);
    }

    public static long artifactSizeBytes(TraceArtifact artifact) {
        Path path = absoluteArtifactPath(artifact);
        if (path == null || !Files.exists(path)) {
            return -1;
        }
        try {
            return Files.size(path);
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * Returns the measured duration carried by one structured log entry, or empty when the entry has no
     * measurement. This is the single duration rule shared by {@code TraceLogSink}, {@code HtmlLogExporter}
     * and the HTML report: only terminal (PASSED or FAILED) entries of a measured operation are measured.
     * An operation is measured when it has an operation ID, is a screenshot capture, or is a wait that
     * carries {@code durationNanos}. Non-terminal entries and descriptive values such as animation
     * settings are never treated as elapsed time. An empty result is not the same as a measured 0 ms.
     *
     * @param entry structured log entry, may be null
     * @return the measured duration, or empty when the entry carries no measurement
     * @since 0.7.0
     */
    public static Optional<Duration> measuredDuration(UiTestLensLogEntry entry) {
        if (entry == null) return Optional.empty();
        return measuredDuration(entry.eventType(), entry.status(), entry.metadata());
    }

    /**
     * Reports whether an event's duration is a real measurement. A positive duration is always measured.
     * Events projected from structured log entries follow {@link #measuredDuration(UiTestLensLogEntry)};
     * other events are measured when they are terminal (PASSED, FAILED, ERROR or SKIPPED). Reports show
     * a missing measurement as {@code -} instead of a misleading {@code 0 ms}.
     *
     * @param event trace event, may be null
     * @return whether the event carries a measured duration, including a measured 0 ms
     * @since 0.7.0
     */
    public static boolean hasMeasuredDuration(TraceEvent event) {
        if (event == null) return false;
        if (event.duration() != null && !event.duration().isZero() && !event.duration().isNegative()) return true;
        Map<String, String> attributes = event.attributes();
        String explicit = attributes.get(DURATION_MEASURED_ATTRIBUTE);
        if (explicit != null) return Boolean.parseBoolean(explicit);
        String logType = attributes.get("uiEventType");
        if (logType != null) {
            Map<String, String> metadata = new java.util.HashMap<>();
            attributes.forEach((key, value) -> {
                if (key != null && key.startsWith("metadata.")) metadata.put(key.substring("metadata.".length()), value);
            });
            return measuredDuration(enumValue(UiTestLensEventType.class, logType),
                    enumValue(UiTestLensStatus.class, attributes.get("logStatus")), metadata).isPresent();
        }
        if (attributes.containsKey("eventType") && attributes.containsKey("semanticCategory")) {
            // A log-file projection without an explicit measurement marker carries no measurement.
            return false;
        }
        TraceStatus status = event.status();
        return status == TraceStatus.PASSED || status == TraceStatus.FAILED
                || status == TraceStatus.ERROR || status == TraceStatus.SKIPPED;
    }

    /**
     * Attribute written by log-file projections to record whether the entry carried a measurement.
     *
     * @since 0.7.0
     */
    public static final String DURATION_MEASURED_ATTRIBUTE = "durationMeasured";

    private static Optional<Duration> measuredDuration(UiTestLensEventType type, UiTestLensStatus status,
                                                       Map<String, String> metadata) {
        if (status != UiTestLensStatus.PASSED && status != UiTestLensStatus.FAILED) return Optional.empty();
        Map<String, String> values = metadata == null ? Map.of() : metadata;
        String nanos = values.get("durationNanos");
        boolean measuredOperation = !values.getOrDefault("operationId", "").isBlank()
                || type == UiTestLensEventType.SCREENSHOT_CAPTURE_PASSED
                || type == UiTestLensEventType.SCREENSHOT_CAPTURE_FAILED
                || (type == UiTestLensEventType.WAIT && nanos != null);
        if (!measuredOperation) return Optional.empty();
        if (nanos != null) return nonNegative(nanos, false);
        return nonNegative(values.get("durationMs"), true);
    }

    private static Optional<Duration> nonNegative(String value, boolean millis) {
        if (value == null || value.isBlank() || value.length() > 19) return Optional.empty();
        try {
            long amount = Long.parseLong(value.trim());
            if (amount < 0) return Optional.of(Duration.ZERO);
            return Optional.of(millis ? Duration.ofMillis(amount) : Duration.ofNanos(amount));
        } catch (NumberFormatException ignored) {
            return Optional.empty();
        }
    }

    private static <E extends Enum<E>> E enumValue(Class<E> type, String value) {
        if (value == null || value.isBlank()) return null;
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    public static String relativeArtifactPath(TraceArtifact artifact, Path baseDirectory) {
        if (artifact == null || artifact.path() == null || artifact.path().isBlank() || baseDirectory == null) {
            return "";
        }
        Path absolutePath = absoluteArtifactPath(artifact);
        if (absolutePath == null) {
            return "";
        }
        try {
            return baseDirectory.toAbsolutePath().normalize().relativize(absolutePath).toString().replace('\\', '/');
        } catch (IllegalArgumentException e) {
            return "";
        }
    }
}

