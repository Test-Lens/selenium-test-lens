package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactStatus;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.UiTestLensSession;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The single place that decides how a report refers to evidence. An artifact is linked only after its file was
 * verified inside the report package; everything else is reported with a status and a reason. Links are always
 * relative to the report, or embedded, so a report never contains a path of the machine that produced it.
 */
final class ReportArtifacts {
    private static final String NOT_PACKAGED = "Stored outside the report package";

    /** How one artifact appears in a report. {@code href} is null unless the file was verified or embedded. */
    record Entry(TraceArtifact artifact, String sessionId, String sessionName, String testId, String attempt,
                 TraceArtifactStatus status, String reason, String href, String packagePath, long sizeBytes,
                 String sha256, boolean image, boolean embedded) {
        boolean linkable() {
            return href != null && !href.isEmpty();
        }

        /** Short status text for the report, for example {@code Captured} or {@code Capture failed}. */
        String statusLabel() {
            if (status == TraceArtifactStatus.CAPTURED && !linkable()) return "Captured, not packaged";
            String lower = status.name().toLowerCase(Locale.ROOT).replace('_', ' ');
            return Character.toUpperCase(lower.charAt(0)) + lower.substring(1);
        }
    }

    private enum Mode { PACKAGE, RELOCATED, EMBED, OVERRIDES, NONE }

    private final Mode mode;
    private final Path directory;
    private final boolean copyExternal;
    private final long maxBytes;
    private final Map<String, String> overrides;
    /** Maps a path inside {@code directory} to its path inside the package, or to null when it is left out. */
    private java.util.function.UnaryOperator<String> layout = path -> path;
    private final Map<TraceArtifact, Entry> entries = new IdentityHashMap<>();
    private final List<Entry> ordered = new ArrayList<>();
    private final Map<String, String> replacements = new LinkedHashMap<>();
    private final java.util.Set<String> machineDirectories = new java.util.LinkedHashSet<>();

    private ReportArtifacts(Mode mode, Path directory, boolean copyExternal, long maxBytes,
                            Map<String, String> overrides) {
        this.mode = mode;
        this.directory = directory == null ? null : directory.toAbsolutePath().normalize();
        this.copyExternal = copyExternal;
        this.maxBytes = maxBytes;
        this.overrides = overrides == null ? Map.of() : overrides;
    }

    /** A report written into {@code directory}: files inside it are linked in place, the others are copied in. */
    static ReportArtifacts packaged(Path directory, TraceHtmlExportOptions options) {
        return new ReportArtifacts(Mode.PACKAGE, directory, options.packageArtifacts() && options.includeArtifacts(),
                options.maxPackagedArtifactBytes(), Map.of());
    }

    /**
     * A report for a package that stores the files of {@code directory} under other names, such as an archive that
     * flattens a sub-directory. Nothing is copied: a file is linked when it exists in {@code directory} and the
     * layout keeps it.
     */
    static ReportArtifacts relocated(Path directory, java.util.function.UnaryOperator<String> layout,
                                     TraceHtmlExportOptions options) {
        ReportArtifacts artifacts = new ReportArtifacts(Mode.RELOCATED, directory, false,
                options.maxPackagedArtifactBytes(), Map.of());
        artifacts.layout = layout == null ? path -> path : layout;
        return artifacts;
    }

    /** A self-contained report: images are embedded as data URIs, nothing is linked. */
    static ReportArtifacts embedded(TraceHtmlExportOptions options) {
        return new ReportArtifacts(Mode.EMBED, null, false, options.maxPackagedArtifactBytes(), Map.of());
    }

    /** A report whose files were placed by the caller, for example ZIP entries keyed by the recorded path. */
    static ReportArtifacts overrides(Map<String, String> overrides) {
        return new ReportArtifacts(Mode.OVERRIDES, null, false, Long.MAX_VALUE, overrides);
    }

    /** A report returned as a string without a directory: no local file can be linked. */
    static ReportArtifacts unpackaged() {
        return new ReportArtifacts(Mode.NONE, null, false, 0L, Map.of());
    }

    static ReportArtifacts forExport(Path directory, Map<String, String> overrides, TraceHtmlExportOptions options) {
        if (overrides != null && !overrides.isEmpty()) return overrides(overrides);
        if (options.embedArtifacts() && options.includeArtifacts()) return embedded(options);
        return directory == null ? unpackaged() : packaged(directory, options);
    }

    Path directory() {
        return directory;
    }

    List<Entry> entries() {
        return List.copyOf(ordered);
    }

    /** Resolves, verifies and if necessary packages one artifact. The result is computed once per artifact. */
    Entry entry(UiTestLensSession session, TraceArtifact artifact) {
        Entry known = entries.get(artifact);
        if (known != null) return known;
        Entry resolved = resolve(session, artifact);
        entries.put(artifact, resolved);
        ordered.add(resolved);
        return resolved;
    }

    void resolveAll(UiTestLensSession session) {
        for (TraceArtifact artifact : session.artifacts()) {
            if (artifact != null) entry(session, artifact);
        }
        // Capture events record the directory a screenshot was written to on the producing machine.
        for (io.github.testlens.core.trace.TraceEvent event : session.events()) {
            String recorded = event.attributes().get("metadata.outputDirectory");
            if (recorded == null || recorded.isBlank()) continue;
            try {
                Path absolute = Path.of(recorded).toAbsolutePath().normalize();
                if (absolute.getNameCount() == 0) continue;
                // A relative directory names no machine and stays readable.
                if (Path.of(recorded).isAbsolute()) machineDirectories.add(recorded);
                machineDirectories.add(absolute.toString());
            } catch (RuntimeException invalid) {
                // Not a path: nothing to remove.
            }
        }
    }

    /**
     * Resolves a file that the producer stored inside the report directory, such as a failure-bundle component.
     * Returns a relative link only when the file exists there.
     */
    String component(String relativePath) {
        if (relativePath == null || relativePath.isBlank()) return null;
        String normalized = relativePath.replace('\\', '/');
        if (mode == Mode.OVERRIDES) {
            String mapped = overrides.get(normalized);
            return mapped == null || mapped.isBlank() ? null : encode(mapped);
        }
        if ((mode != Mode.PACKAGE && mode != Mode.RELOCATED) || unsafeRelative(normalized)) return null;
        try {
            Path resolved = directory.resolve(normalized).normalize();
            if (!resolved.startsWith(directory) || !Files.isRegularFile(resolved, LinkOption.NOFOLLOW_LINKS)) return null;
        } catch (RuntimeException invalid) {
            return null;
        }
        if (mode == Mode.RELOCATED) {
            String mapped = placed(normalized);
            return mapped == null ? null : encode(mapped);
        }
        return encode(normalized);
    }

    /**
     * Removes machine-specific paths from generated markup: every recorded artifact path becomes its package path
     * (or its file name when it is not packaged) and the report directory itself is dropped. A path is replaced only
     * where it starts a token, in one pass over the document, so the same text inside a URL or a longer name stays.
     */
    String portable(String html) {
        Map<String, String> rules = new LinkedHashMap<>();
        for (Map.Entry<String, String> replacement : replacements.entrySet()) {
            // A relative path names nothing on the producing machine and is left as recorded.
            if (machinePath(replacement.getKey())) pathRules(rules, replacement.getKey(), replacement.getValue());
        }
        if (directory != null) directoryRules(rules, directory.toString(), ".");
        for (String machineDirectory : machineDirectories) {
            if (machinePath(machineDirectory)) directoryRules(rules, machineDirectory, "");
        }
        if (rules.isEmpty()) return html;
        PathTrie trie = new PathTrie();
        rules.forEach(trie::add);
        int length = html.length();
        StringBuilder result = null;
        int copied = 0;
        int index = 0;
        while (index < length) {
            // A path is rewritten only where it starts a token: the same text inside a URL or a longer name stays.
            if (index > 0 && tokenCharacter(html.charAt(index - 1))) {
                index++;
                continue;
            }
            PathTrie node = trie;
            int end = -1;
            String replacement = null;
            for (int cursor = index; cursor < length; cursor++) {
                node = node.next.get(html.charAt(cursor));
                if (node == null) break;
                if (node.replacement != null) {
                    end = cursor + 1;
                    replacement = node.replacement;
                }
            }
            if (end < 0) {
                index++;
                continue;
            }
            if (result == null) result = new StringBuilder(length);
            result.append(html, copied, index).append(replacement);
            copied = end;
            index = end;
        }
        return result == null ? html : result.append(html, copied, length).toString();
    }

    private static boolean tokenCharacter(char character) {
        return Character.isLetterOrDigit(character) || "._~%/\\-".indexOf(character) >= 0;
    }

    /** Longest-match lookup over every spelling of every machine path, so the document is scanned once. */
    private static final class PathTrie {
        private final Map<Character, PathTrie> next = new java.util.HashMap<>();
        private String replacement;

        void add(String literal, String value) {
            PathTrie node = this;
            for (int index = 0; index < literal.length(); index++) {
                node = node.next.computeIfAbsent(literal.charAt(index), ignored -> new PathTrie());
            }
            if (node.replacement == null) node.replacement = value;
        }
    }

    /**
     * Whether the recorded path, which already passed the redaction policy, still ends with this package-relative
     * location. When it does not, the policy removed something from the name and the on-disk name must not be shown.
     */
    static boolean recordedNames(String recorded, String relative) {
        String normalized = recorded.replace('\\', '/');
        return normalized.equals(relative) || normalized.endsWith("/" + relative);
    }

    /** A path that only exists on the producing machine: absolute on POSIX, with a drive letter or a UNC prefix. */
    static boolean machinePath(String path) {
        if (path == null || path.length() < 3) return false;
        return path.startsWith("/") || path.startsWith("\\\\")
                || Character.isLetter(path.charAt(0)) && path.charAt(1) == ':' && (path.charAt(2) == '\\' || path.charAt(2) == '/');
    }

    private static void rule(Map<String, String> rules, String literal, String replacement) {
        if (literal.length() < 3) return;
        rules.putIfAbsent(literal, replacement);
        String escaped = TraceHtmlEscaper.escape(literal);
        if (!escaped.equals(literal)) rules.putIfAbsent(escaped, TraceHtmlEscaper.escape(replacement));
    }

    /** The spellings a path takes in markup, JSON text and file URLs. */
    private static void pathRules(Map<String, String> rules, String path, String replacement) {
        String forward = path.replace('\\', '/');
        rule(rules, path, replacement);
        rule(rules, forward, replacement);
        rule(rules, path.replace("\\", "\\\\"), replacement);
        rule(rules, "file://" + (forward.startsWith("/") ? "" : "/") + forward, replacement);
        if (!forward.startsWith("/")) rule(rules, "file:/" + forward, replacement);
    }

    /** A directory is dropped together with the separator that follows it. */
    private static void directoryRules(Map<String, String> rules, String directory, String alone) {
        for (String separator : new String[] {"\\\\", "\\", "/"}) {
            String forward = directory.replace('\\', '/');
            rule(rules, directory + separator, "");
            rule(rules, forward + separator, "");
            rule(rules, directory.replace("\\", "\\\\") + separator, "");
        }
        pathRules(rules, directory, alone);
    }

    private Entry resolve(UiTestLensSession session, TraceArtifact artifact) {
        String sessionId = session == null ? "" : session.id();
        String sessionName = session == null ? "" : session.metadata().name();
        String testId = session == null ? "" : session.metadata().labels().getOrDefault(UiTestLensSession.TEST_ID_LABEL, "");
        String attempt = session == null ? "" : session.metadata().labels().getOrDefault(UiTestLensSession.TEST_ATTEMPT_LABEL, "");
        boolean image = artifact.type() == TraceArtifactType.SCREENSHOT || ReportFormat.isImagePath(artifact.path());
        Path source = source(session, artifact);
        String recorded = artifact.path();
        if (!recorded.isBlank()) replacements.put(recorded, ReportFormat.fileName(recorded));
        if (source != null) replacements.put(source.toString(), source.getFileName().toString());

        if (artifact.status() != TraceArtifactStatus.CAPTURED) {
            return entry(artifact, sessionId, sessionName, testId, attempt, artifact.status(), artifact.statusReason(),
                    null, "", -1L, "", image, false);
        }
        if (recorded.isBlank()) {
            String url = artifact.url();
            boolean web = url.regionMatches(true, 0, "http://", 0, 7) || url.regionMatches(true, 0, "https://", 0, 8);
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                    web ? "" : "No file was recorded", web ? url : null, "", -1L, "", image, false);
        }
        if (mode == Mode.OVERRIDES) {
            String mapped = overrides.getOrDefault(recorded, "");
            if (mapped.isBlank()) {
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.MISSING,
                        "The file is not part of this report package", null, "", -1L, "", image, false);
            }
            remember(recorded, source, mapped);
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED, "",
                    encode(mapped), mapped, size(source), artifact.sha256(), image, false);
        }
        if (source == null || !Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.MISSING,
                    "The file was not found when the report was generated", null, "", -1L, "", image, false);
        }
        long size = size(source);
        if (size == 0L) {
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.WRITE_FAILED,
                    "The file is empty", null, "", 0L, "", image, false);
        }
        if (mode == Mode.NONE) {
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                    "The report was exported without a directory; export it to a file or enable embedded artifacts",
                    null, "", size, artifact.sha256(), image, false);
        }
        if (mode == Mode.EMBED) {
            if (!image) {
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                        "Only images are embedded in a self-contained report", null, "", size, artifact.sha256(), false, false);
            }
            if (size > maxBytes) {
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                        "Larger than the embedding limit of " + maxBytes + " bytes", null, "", size, artifact.sha256(), true, false);
            }
            try {
                byte[] bytes = Files.readAllBytes(source);
                String data = "data:" + imageMediaType(source) + ";base64," + Base64.getEncoder().encodeToString(bytes);
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED, "",
                        data, "", bytes.length, sha256(bytes), true, true);
            } catch (IOException | RuntimeException unreadable) {
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.MISSING,
                        "The file could not be read: " + unreadable.getClass().getSimpleName(), null, "", size, "", true, false);
            }
        }
        if (mode == Mode.RELOCATED) {
            // The file itself, or the copy an earlier export placed in assets/, when the package keeps it.
            String inPlace = source.startsWith(directory) ? directory.relativize(source).toString().replace('\\', '/') : "";
            String stored = !inPlace.isEmpty() && recordedNames(recorded, inPlace)
                    ? inPlace
                    : "assets/" + (image ? "screenshots" : "diagnostics") + "/" + packagedName(artifact, source);
            Path file = directory.resolve(stored).normalize();
            String mapped = file.startsWith(directory) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    ? placed(stored) : null;
            if (mapped == null) {
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                        "The file is not part of this report package", null, "", size, artifact.sha256(), image, false);
            }
            remember(recorded, source, mapped);
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED, "",
                    encode(mapped), mapped, size, checksum(artifact, file, size), image, false);
        }
        // PACKAGE: link a file that already lives in the report directory, copy any other file into assets/.
        String inPlace = source.startsWith(directory) ? directory.relativize(source).toString().replace('\\', '/') : "";
        // A name the redaction policy rewrote is not linked as it is on disk: the file is packaged under a neutral name.
        if (!inPlace.isEmpty() && recordedNames(recorded, inPlace)) {
            String relative = inPlace;
            remember(recorded, source, relative);
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED, "",
                    encode(relative), relative, size, checksum(artifact, source, size), image, false);
        }
        if (!copyExternal) {
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                    NOT_PACKAGED + "; artifact packaging is disabled", null, "", size, artifact.sha256(), image, false);
        }
        if (size > maxBytes) {
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED,
                    NOT_PACKAGED + "; larger than the packaging limit of " + maxBytes + " bytes",
                    null, "", size, artifact.sha256(), image, false);
        }
        String relative = "assets/" + (image ? "screenshots" : "diagnostics") + "/" + packagedName(artifact, source);
        Path target = directory.resolve(relative).normalize();
        try {
            String checksum = copy(source, target);
            if (!Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) || Files.size(target) != size) {
                return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.WRITE_FAILED,
                        "The packaged copy is incomplete", null, "", size, "", image, false);
            }
            remember(recorded, source, relative);
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.CAPTURED, "",
                    encode(relative), relative, size, checksum, image, false);
        } catch (IOException | RuntimeException copyFailure) {
            return entry(artifact, sessionId, sessionName, testId, attempt, TraceArtifactStatus.WRITE_FAILED,
                    "The file could not be copied into the report package: " + copyFailure.getClass().getSimpleName(),
                    null, "", size, "", image, false);
        }
    }

    private String placed(String relative) {
        try {
            String mapped = layout.apply(relative);
            if (mapped == null || mapped.isBlank()) return null;
            String normalized = mapped.replace('\\', '/');
            return unsafeRelative(normalized) ? null : normalized;
        } catch (RuntimeException rejected) {
            return null;
        }
    }

    /** The recorded checksum, or one computed from the file when it is small enough to read once more. */
    private String checksum(TraceArtifact artifact, Path file, long size) {
        if (!artifact.sha256().isBlank()) return artifact.sha256();
        if (size < 0 || size > maxBytes) return "";
        MessageDigest digest = digest();
        try (InputStream in = Files.newInputStream(file)) {
            byte[] buffer = new byte[8192];
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) digest.update(buffer, 0, read);
            return hex(digest.digest());
        } catch (IOException | RuntimeException unreadable) {
            return "";
        }
    }

    private void remember(String recorded, Path source, String packagePath) {
        if (!recorded.isBlank()) replacements.put(recorded, packagePath);
        if (source != null) replacements.put(source.toString(), packagePath);
    }

    private static Entry entry(TraceArtifact artifact, String sessionId, String sessionName, String testId, String attempt,
                               TraceArtifactStatus status, String reason, String href, String packagePath, long size,
                               String sha256, boolean image, boolean embedded) {
        return new Entry(artifact, sessionId, sessionName, testId, attempt, status, reason == null ? "" : reason, href,
                packagePath == null ? "" : packagePath, size, sha256 == null ? "" : sha256, image, embedded);
    }

    private static Path source(UiTestLensSession session, TraceArtifact artifact) {
        if (session != null) {
            try {
                Path registered = session.artifactFile(artifact).orElse(null);
                if (registered != null) return registered;
            } catch (RuntimeException ignored) {
                // Fall back to the recorded path.
            }
        }
        if (artifact.path().isBlank()) return null;
        try {
            return Path.of(artifact.path()).toAbsolutePath().normalize();
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    private static long size(Path file) {
        if (file == null) return -1L;
        try {
            return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ? Files.size(file) : -1L;
        } catch (IOException | RuntimeException unreadable) {
            return -1L;
        }
    }

    /** {@code <purpose-or-type>-<short artifact id>.<extension>}: short, unique per artifact and stable between exports. */
    private static String packagedName(TraceArtifact artifact, Path source) {
        String purpose = artifact.purpose().isBlank()
                ? artifact.type().name().toLowerCase(Locale.ROOT).replace('_', '-') : artifact.purpose();
        String prefix = purpose.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-+|-+$", "");
        if (prefix.isEmpty()) prefix = "artifact";
        prefix = PackagedNames.bounded(prefix, 18);
        String id = artifact.id().isBlank() ? java.util.UUID.randomUUID().toString() : artifact.id();
        String file = source.getFileName().toString();
        int dot = file.lastIndexOf('.');
        String extension = dot > 0 ? file.substring(dot + 1).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "") : "";
        return prefix + "-" + PackagedNames.shortId(id)
                + (extension.isEmpty() || extension.length() > 8 ? "" : "." + extension);
    }

    /** Copies through a temporary sibling so a reader never sees a partially written file; returns the SHA-256. */
    private static String copy(Path source, Path target) throws IOException {
        Files.createDirectories(target.getParent());
        Path temporary = Files.createTempFile(target.getParent(), target.getFileName().toString(), ".part");
        try {
            MessageDigest digest = digest();
            try (InputStream in = Files.newInputStream(source);
                 OutputStream out = new DigestOutputStream(Files.newOutputStream(temporary), digest)) {
                in.transferTo(out);
            }
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return hex(digest.digest());
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static String sha256(byte[] bytes) {
        return hex(digest().digest(bytes));
    }

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) out.append(Character.forDigit((value >> 4) & 0xf, 16)).append(Character.forDigit(value & 0xf, 16));
        return out.toString();
    }

    private static String imageMediaType(Path file) {
        String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".jpg") || name.endsWith(".jpeg")) return "image/jpeg";
        if (name.endsWith(".gif")) return "image/gif";
        if (name.endsWith(".webp")) return "image/webp";
        return "image/png";
    }

    private static boolean unsafeRelative(String path) {
        return path.startsWith("/") || path.contains(":") || path.equals("..") || path.startsWith("../")
                || path.contains("/../") || path.endsWith("/..");
    }

    /** Percent-encodes every path segment, so spaces, {@code #}, {@code %} and non-ASCII names resolve in a browser. */
    static String encode(String relativePath) {
        StringBuilder out = new StringBuilder();
        for (String segment : relativePath.replace('\\', '/').split("/", -1)) {
            if (out.length() > 0) out.append('/');
            out.append(URLEncoder.encode(segment, StandardCharsets.UTF_8).replace("+", "%20"));
        }
        return out.toString();
    }

    /** Machine-readable index of every artifact a report refers to. */
    Map<String, Object> manifest(String reportFile) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("schemaVersion", 1);
        root.put("generatedAt", java.time.Instant.now().toString());
        root.put("report", reportFile == null ? "" : reportFile);
        List<Map<String, Object>> artifacts = new ArrayList<>();
        for (Entry entry : ordered) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", entry.artifact().id());
            item.put("name", entry.artifact().name());
            item.put("type", entry.artifact().type().name());
            if (!entry.artifact().purpose().isBlank()) item.put("purpose", entry.artifact().purpose());
            item.put("sessionId", entry.sessionId());
            item.put("sessionName", entry.sessionName());
            if (!entry.testId().isBlank()) item.put("testId", entry.testId());
            if (!entry.attempt().isBlank()) item.put("attempt", entry.attempt());
            if (!entry.artifact().operationId().isBlank()) item.put("operationId", entry.artifact().operationId());
            item.put("status", entry.status().name());
            item.put("packaged", entry.linkable() && !entry.embedded() && !entry.packagePath().isEmpty());
            if (!entry.reason().isBlank()) item.put("reason", entry.reason());
            if (!entry.packagePath().isBlank()) item.put("path", entry.packagePath());
            if (entry.embedded()) item.put("embedded", true);
            if (entry.sizeBytes() >= 0) item.put("sizeBytes", entry.sizeBytes());
            if (!entry.sha256().isBlank()) item.put("sha256", entry.sha256());
            if (!entry.artifact().mediaType().isBlank()) item.put("mediaType", entry.artifact().mediaType());
            artifacts.add(item);
        }
        root.put("artifacts", artifacts);
        return root;
    }
}
