package io.github.testlens.core.trace.export;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Bounded names for packaged files. Browsers on Windows open paths of at most 259 characters, and a CI agent already
 * spends many of them on its work directory, so a name taken from a test or an artifact must not grow without limit.
 */
final class PackagedNames {
    static final int MAX_DIRECTORY = 48;
    static final int MAX_FILE_STEM = 60;
    private static final Pattern RANDOM_UUID = Pattern.compile("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");

    private PackagedNames() {}

    /** A name within the limit is kept. A longer one ends with a digest of the full name, so equal prefixes stay apart. */
    static String bounded(String safeName, int limit) {
        if (safeName.length() <= limit) return safeName;
        return safeName.substring(0, limit - 9).replaceAll("[-._]+$", "") + "-" + digest(safeName).substring(0, 8);
    }

    /** Bounds the name of a file and keeps its extension. */
    static String boundedFile(String safeName) {
        int dot = safeName.lastIndexOf('.');
        boolean extension = dot > 0 && safeName.length() - dot <= 9;
        String stem = extension ? safeName.substring(0, dot) : safeName;
        return bounded(stem, MAX_FILE_STEM) + (extension ? safeName.substring(dot) : "");
    }

    /** 16 hex digits that identify an artifact: the start of its UUID, or a digest when the id has another form. */
    static String shortId(String artifactId) {
        return RANDOM_UUID.matcher(artifactId).matches() ? artifactId.replace("-", "").substring(0, 16)
                : digest(artifactId).substring(0, 16);
    }

    private static String digest(String value) {
        return UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)).toString().replace("-", "");
    }
}
