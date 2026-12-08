package io.github.testlens.core.trace;

import java.util.Map;

/**
 * Caller-assigned identity and descriptive metadata for a sensor scenario.
 * The stable ID is independent of the display name and of a session's generated ID.
 * Optional fields are represented by empty strings. Do not put secrets in sensor metadata.
 *
 * @since 0.7.0
 */
public final class SensorMetadata {
    static final String PREFIX = "testlens.sensor.";
    private final String id;
    private final String name;
    private final String category;
    private final String description;
    private final String environment;

    private SensorMetadata(String id, String name, String category, String description, String environment) {
        this.id = id;
        this.name = name;
        this.category = category;
        this.description = description;
        this.environment = environment;
    }

    /** Creates a builder requiring an explicit stable ID and a human-readable name. */
    public static Builder builder(String id, String name) { return new Builder(id, name); }

    public String id() { return id; }
    public String name() { return name; }
    public String category() { return category; }
    public String description() { return description; }
    public String environment() { return environment; }

    // Read the already-redacted diagnostic snapshot, without revalidating redaction placeholders as IDs.
    static SensorMetadata fromMetadata(TraceMetadata metadata) {
        Map<String, String> labels = metadata.labels();
        return new SensorMetadata(labels.get(PREFIX + "id"), labels.get(PREFIX + "name"),
                labels.getOrDefault(PREFIX + "category", ""), labels.getOrDefault(PREFIX + "description", ""),
                metadata.environment());
    }

    /**
     * Builds an immutable sensor definition.
     * @since 0.7.0
     */
    public static final class Builder {
        private final String id;
        private final String name;
        private String category;
        private String description;
        private String environment;

        private Builder(String id, String name) {
            this.id = id;
            this.name = name;
        }

        public Builder category(String category) { this.category = category; return this; }
        public Builder description(String description) { this.description = description; return this; }
        public Builder environment(String environment) { this.environment = environment; return this; }

        public SensorMetadata build() {
            String stableId = text(id, "id", 128, false);
            if (!stableId.matches("[A-Za-z0-9][A-Za-z0-9._:-]{0,127}")) {
                throw new IllegalArgumentException("Sensor id must start with an ASCII letter or digit and contain only letters, digits, '.', '_', ':' or '-'");
            }
            String displayName = text(name, "name", 256, false);
            if (displayName.isEmpty()) throw new IllegalArgumentException("Sensor name must not be blank");
            return new SensorMetadata(stableId, displayName, text(category, "category", 128, false),
                    text(description, "description", 2048, true), text(environment, "environment", 128, false));
        }
    }

    private static String text(String input, String field, int limit, boolean multiline) {
        String value = input == null ? "" : input.strip();
        if (value.length() > limit || value.codePoints().anyMatch(c -> Character.isISOControl(c)
                && !(multiline && (c == '\n' || c == '\r' || c == '\t')))) {
            // Never echo a rejected user value into an exception or diagnostic log.
            throw new IllegalArgumentException("Invalid sensor " + field + ": maximum length " + limit + ", no control characters");
        }
        return value;
    }
}
