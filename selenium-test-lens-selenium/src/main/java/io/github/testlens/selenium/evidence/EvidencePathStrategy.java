package io.github.testlens.selenium.evidence;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.UUID;

final class EvidencePathStrategy {
    private static final DateTimeFormatter FILE_TIMESTAMP = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH-mm-ss-SSS")
            .withZone(ZoneOffset.UTC);

    private static final int MAX_LABEL = 60;

    private EvidencePathStrategy() {
    }

    static Path screenshotPath(String name, ScreenshotCaptureOptions options) {
        ScreenshotCaptureOptions effectiveOptions = options == null ? ScreenshotCaptureOptions.defaults() : options;
        String prefix = sanitize(effectiveOptions.fileNamePrefix());
        String label = sanitize(name);
        StringBuilder fileName = new StringBuilder();
        if (effectiveOptions.includeTimestamp()) {
            fileName.append(FILE_TIMESTAMP.format(Instant.now())).append('_');
        }
        fileName.append(bounded(label.isBlank() ? prefix : prefix + "_" + label));
        fileName.append(".png");
        Path candidate = effectiveOptions.outputDirectory().resolve(fileName.toString());
        if (effectiveOptions.overwriteExisting() || !Files.exists(candidate)) {
            return candidate;
        }
        String base = fileName.substring(0, fileName.length() - 4);
        return effectiveOptions.outputDirectory().resolve(base + "_" + UUID.randomUUID() + ".png");
    }

    /** A long label ends with a digest of the full one: the file can be created and equal prefixes stay apart. */
    private static String bounded(String label) {
        if (label.length() <= MAX_LABEL) return label;
        String digest = UUID.nameUUIDFromBytes(label.getBytes(StandardCharsets.UTF_8)).toString();
        return label.substring(0, MAX_LABEL - 9).replaceAll("[-._]+$", "") + "-" + digest.substring(0, 8);
    }

    static String sanitize(String value) {
        String safe = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        safe = safe.replaceAll("[^a-z0-9._-]+", "-");
        safe = safe.replaceAll("-+", "-");
        safe = safe.replaceAll("(^[-.]+|[-.]+$)", "");
        return safe.isBlank() ? "screenshot" : safe;
    }
}

