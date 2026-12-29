package io.github.testlens.core.trace;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Reference to evidence produced or attached during a trace session.
 *
 * <p>The artifact stores paths or URLs only; binary content is not embedded. Integrity facts (identifier, status,
 * size, checksum, purpose and the operation that produced it) are stored in {@link #metadata()} under the
 * {@code testlens.artifact.*} keys and exposed through typed accessors.
 */
public final class TraceArtifact {
    /** Metadata key of the unique artifact identifier. @since 0.7.1 */
    public static final String ID = "testlens.artifact.id";
    /** Metadata key of the {@link TraceArtifactStatus} name. @since 0.7.1 */
    public static final String STATUS = "testlens.artifact.status";
    /** Metadata key of the human-readable status reason. @since 0.7.1 */
    public static final String STATUS_REASON = "testlens.artifact.statusReason";
    /** Metadata key of the artifact purpose, for example {@code failure} or {@code step-failure}. @since 0.7.1 */
    public static final String PURPOSE = "testlens.artifact.purpose";
    /** Metadata key of the identifier of the operation or step that produced the artifact. @since 0.7.1 */
    public static final String OPERATION_ID = "testlens.artifact.operationId";
    /** Metadata key of the owning session identifier. @since 0.7.1 */
    public static final String SESSION_ID = "testlens.artifact.sessionId";
    /** Metadata key of the file size in bytes. @since 0.7.1 */
    public static final String SIZE_BYTES = "testlens.artifact.sizeBytes";
    /** Metadata key of the lowercase hexadecimal SHA-256 checksum. @since 0.7.1 */
    public static final String SHA256 = "testlens.artifact.sha256";

    private final String name;
    private final TraceArtifactType type;
    private final String path;
    private final String url;
    private final String mediaType;
    private final Instant createdAt;
    private final Map<String, String> metadata;

    private TraceArtifact(String name,
                          TraceArtifactType type,
                          String path,
                          String url,
                          String mediaType,
                          Instant createdAt,
                          Map<String, String> metadata) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("artifact name must not be blank");
        }
        this.name = name.trim();
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.path = safe(path);
        this.url = safe(url);
        this.mediaType = safe(mediaType);
        this.createdAt = createdAt == null ? Instant.now() : createdAt;
        this.metadata = immutableCopy(metadata);
    }

    public static TraceArtifact screenshot(String name, Path path) {
        return customPath(name, TraceArtifactType.SCREENSHOT, path, "image/png");
    }

    public static TraceArtifact video(String name, Path path) {
        return customPath(name, TraceArtifactType.VIDEO, path, "video/mp4");
    }

    public static TraceArtifact url(String name, TraceArtifactType type, String url) {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        TraceArtifactType effectiveType = type == null ? TraceArtifactType.CUSTOM_URL : type;
        return new TraceArtifact(name, effectiveType, "", url, "", Instant.now(), Map.of());
    }

    public static TraceArtifact customFile(String name, Path path, String mediaType) {
        return customPath(name, TraceArtifactType.CUSTOM_FILE, path, mediaType);
    }

    public static TraceArtifact networkLog(String name, Path path) {
        return customPath(name, TraceArtifactType.NETWORK_LOG, path, "application/json");
    }

    /**
     * Records evidence that was expected but is not available, so reports can explain why instead of linking to a
     * file that does not exist.
     *
     * @param name report-safe artifact name
     * @param type artifact type; {@code null} means {@link TraceArtifactType#CUSTOM_FILE}
     * @param status any status other than {@link TraceArtifactStatus#CAPTURED}
     * @param reason secret-safe explanation; may be blank
     * @return an artifact record without a path
     * @since 0.7.1
     */
    public static TraceArtifact unavailable(String name, TraceArtifactType type, TraceArtifactStatus status,
                                            String reason) {
        Objects.requireNonNull(status, "status must not be null");
        if (status == TraceArtifactStatus.CAPTURED) {
            throw new IllegalArgumentException("an unavailable artifact must not be CAPTURED");
        }
        TraceArtifactType effectiveType = type == null ? TraceArtifactType.CUSTOM_FILE : type;
        Map<String, String> metadata = new LinkedHashMap<>();
        metadata.put(STATUS, status.name());
        if (reason != null && !reason.isBlank()) metadata.put(STATUS_REASON, reason);
        return new TraceArtifact(name, effectiveType, "", "",
                effectiveType == TraceArtifactType.SCREENSHOT ? "image/png" : "", Instant.now(), metadata);
    }

    static TraceArtifact of(String name,
                            TraceArtifactType type,
                            String path,
                            String url,
                            String mediaType,
                            Instant createdAt,
                            Map<String, String> metadata) {
        return new TraceArtifact(name, type, path, url, mediaType, createdAt, metadata);
    }

    private static TraceArtifact customPath(String name, TraceArtifactType type, Path path, String mediaType) {
        if (path == null) {
            throw new IllegalArgumentException("path must not be null");
        }
        return new TraceArtifact(name, type, path.toString(), "", mediaType, Instant.now(), Map.of());
    }

    public TraceArtifact withMetadata(String key, String value) {
        if (key == null || key.isBlank() || value == null) {
            return this;
        }
        Map<String, String> copy = new LinkedHashMap<>(metadata);
        copy.put(key, value);
        return new TraceArtifact(name, type, path, url, mediaType, createdAt, copy);
    }

    /**
     * Returns a copy with the given publication status and reason.
     *
     * @since 0.7.1
     */
    public TraceArtifact withStatus(TraceArtifactStatus status, String reason) {
        Objects.requireNonNull(status, "status must not be null");
        Map<String, String> copy = new LinkedHashMap<>(metadata);
        copy.put(STATUS, status.name());
        if (reason == null || reason.isBlank()) copy.remove(STATUS_REASON);
        else copy.put(STATUS_REASON, reason);
        return new TraceArtifact(name, type, path, url, mediaType, createdAt, copy);
    }

    /**
     * Returns the unique artifact identifier, or an empty string before the artifact is attached to a session.
     *
     * @since 0.7.1
     */
    public String id() {
        return metadata.getOrDefault(ID, "");
    }

    /**
     * Returns the publication status. Artifacts recorded without a status are {@link TraceArtifactStatus#CAPTURED}.
     *
     * @since 0.7.1
     */
    public TraceArtifactStatus status() {
        String value = metadata.get(STATUS);
        if (value == null || value.isBlank()) return TraceArtifactStatus.CAPTURED;
        try {
            return TraceArtifactStatus.valueOf(value);
        } catch (IllegalArgumentException unknown) {
            return TraceArtifactStatus.MISSING;
        }
    }

    /**
     * Returns the explanation of a non-captured status, or an empty string.
     *
     * @since 0.7.1
     */
    public String statusReason() {
        return metadata.getOrDefault(STATUS_REASON, "");
    }

    /**
     * Returns the artifact purpose, or an empty string when none was recorded.
     *
     * @since 0.7.1
     */
    public String purpose() {
        return metadata.getOrDefault(PURPOSE, "");
    }

    /**
     * Returns the identifier of the operation or step that produced the artifact, or an empty string.
     *
     * @since 0.7.1
     */
    public String operationId() {
        return metadata.getOrDefault(OPERATION_ID, "");
    }

    /**
     * Returns the recorded file size in bytes, or {@code -1} when it was not measured.
     *
     * @since 0.7.1
     */
    public long sizeBytes() {
        try {
            return Long.parseLong(metadata.getOrDefault(SIZE_BYTES, "-1"));
        } catch (NumberFormatException invalid) {
            return -1L;
        }
    }

    /**
     * Returns the recorded SHA-256 checksum, or an empty string when it was not computed.
     *
     * @since 0.7.1
     */
    public String sha256() {
        return metadata.getOrDefault(SHA256, "");
    }

    public String name() {
        return name;
    }

    public TraceArtifactType type() {
        return type;
    }

    public String path() {
        return path;
    }

    public String url() {
        return url;
    }

    public String mediaType() {
        return mediaType;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Map<String, String> metadata() {
        return metadata;
    }

    private static Map<String, String> immutableCopy(Map<String, String> input) {
        if (input == null || input.isEmpty()) {
            return Map.of();
        }
        Map<String, String> copy = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : input.entrySet()) {
            if (entry.getKey() != null && entry.getValue() != null) {
                copy.put(entry.getKey(), entry.getValue());
            }
        }
        return copy.isEmpty() ? Map.of() : Collections.unmodifiableMap(copy);
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}

