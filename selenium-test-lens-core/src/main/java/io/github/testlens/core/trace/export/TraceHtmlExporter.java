package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.UiTestLensSession;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Exports a {@link UiTestLensSession} as a standalone HTML trace report.
 *
 * <p>The report answers first: a status header, a "Why it failed" panel with the failure screenshot, and a step
 * waterfall with one row per operation, flakiness and failure-bundle evidence. Every section of earlier reports
 * stays available inside a collapsed "Technical details" block. CSS, the Test Lens logo and progressive-enhancement
 * JavaScript are embedded, so the report remains portable over {@code file://} and HTTP, makes no network request
 * and stays readable when JavaScript is disabled.
 */
public final class TraceHtmlExporter {
    public static final Path DEFAULT_OUTPUT_PATH =
            Path.of("target", "ui-test-lens-report", "index.html");

    public String export(UiTestLensSession session) {
        return export(session, TraceHtmlExportOptions.defaults());
    }

    public String export(UiTestLensSession session, TraceHtmlExportOptions options) {
        return export(session, options, null, "");
    }

    private String export(
            UiTestLensSession session, TraceHtmlExportOptions options, Path artifactBaseDirectory, String reportFile) {
        if (session == null) {
            return emptyReport(options);
        }
        TraceHtmlExportOptions effective = options == null ? TraceHtmlExportOptions.defaults() : options;
        ReportArtifacts artifacts = ReportArtifacts.forExport(artifactBaseDirectory, Map.of(), effective);
        String html = new SessionReportRenderer(effective, artifacts).render(session);
        writeManifest(artifacts, artifactBaseDirectory, reportFile);
        return html;
    }

    public Path exportTo(UiTestLensSession session, Path outputPath) {
        return exportTo(session, outputPath, TraceHtmlExportOptions.defaults());
    }

    public Path exportTo(
            UiTestLensSession session, Path outputPath, TraceHtmlExportOptions options) {
        if (outputPath == null) {
            throw new IllegalArgumentException("outputPath must not be null");
        }
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    outputPath,
                    export(session, options, parent, outputPath.getFileName().toString()),
                    java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Writes the report for a package that stores the files of {@code sourceDirectory} under other names — for
     * example an archive that flattens a sub-directory. Nothing is copied. A file is linked only when it exists in
     * {@code sourceDirectory} and {@code layout} returns its path inside the package, relative to the report;
     * returning {@code null} leaves the file out, and the report then states that it is not part of the package
     * instead of linking it. The integrity manifest is written next to the report as
     * {@code <name>.manifest.json}.
     *
     * @param outputPath where to write the report
     * @param sourceDirectory directory that currently holds the report files
     * @param layout maps a {@code /}-separated path relative to {@code sourceDirectory} to its path in the package
     * @since 0.7.1
     */
    public Path exportPackagedTo(UiTestLensSession session, Path outputPath, Path sourceDirectory,
                                 java.util.function.UnaryOperator<String> layout, TraceHtmlExportOptions options) {
        if (outputPath == null) throw new IllegalArgumentException("outputPath must not be null");
        if (sourceDirectory == null) throw new IllegalArgumentException("sourceDirectory must not be null");
        TraceHtmlExportOptions effective = options == null ? TraceHtmlExportOptions.defaults() : options;
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) Files.createDirectories(parent);
            String reportFile = outputPath.getFileName().toString();
            String html;
            if (session == null) {
                html = emptyReport(effective);
            } else {
                ReportArtifacts artifacts = ReportArtifacts.relocated(sourceDirectory, layout, effective);
                html = new SessionReportRenderer(effective, artifacts).render(session);
                writeManifest(artifacts, parent, reportFile);
            }
            Files.writeString(outputPath, html, java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path exportToDefault(UiTestLensSession session) {
        return exportTo(session, DEFAULT_OUTPUT_PATH, TraceHtmlExportOptions.defaults());
    }

    public Path exportToDefault(UiTestLensSession session, TraceHtmlExportOptions options) {
        return exportTo(session, DEFAULT_OUTPUT_PATH, options);
    }

    public String exportSuite(List<UiTestLensSession> sessions) {
        return exportSuite(sessions, TraceHtmlExportOptions.defaults());
    }

    public String exportSuite(List<UiTestLensSession> sessions, TraceHtmlExportOptions options) {
        return exportSuite(sessions, options, (Path) null);
    }

    String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Map<String, String> artifactPathOverrides) {
        return exportSuite(sessions, options, null, artifactPathOverrides);
    }

    private String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory) {
        return exportSuite(sessions, options, artifactBaseDirectory, Map.of(), "");
    }

    private String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides) {
        return exportSuite(sessions, options, artifactBaseDirectory, artifactPathOverrides, "");
    }

    private String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides,
            String reportFile) {
        List<UiTestLensSession> safeSessions =
                sessions == null ? List.of() : sessions.stream().filter(Objects::nonNull).toList();
        TraceHtmlExportOptions effective = options == null ? TraceHtmlExportOptions.defaults() : options;
        ReportArtifacts artifacts = ReportArtifacts.forExport(artifactBaseDirectory, artifactPathOverrides, effective);
        String html = new SuiteReportRenderer(effective, artifacts).render(safeSessions);
        writeManifest(artifacts, artifactBaseDirectory, reportFile);
        return html;
    }

    /**
     * Writes the integrity manifest next to the report: one record per artifact with its status, package-relative
     * path, size and checksum. The report is the source of the links; the manifest lets a pipeline verify them.
     */
    private static void writeManifest(ReportArtifacts artifacts, Path directory, String reportFile) {
        if (directory == null || reportFile == null || reportFile.isBlank()) return;
        String stem = reportFile.contains(".") ? reportFile.substring(0, reportFile.lastIndexOf('.')) : reportFile;
        Path manifest = directory.resolve(stem + ".manifest.json");
        try {
            Path temporary = Files.createTempFile(directory, stem + ".manifest", ".part");
            try {
                Files.writeString(temporary, TraceJsonWriter.write(artifacts.manifest(reportFile)),
                        java.nio.charset.StandardCharsets.UTF_8);
                Files.move(temporary, manifest, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
        } catch (IOException | RuntimeException unwritable) {
            // The manifest describes the report; it must not cost the report itself. A manifest that could not be
            // replaced is removed so that a stale one does not describe a newer report.
            try {
                Files.deleteIfExists(manifest);
            } catch (IOException | RuntimeException ignored) {
                // Nothing more can be done without failing the export.
            }
        }
    }

    public Path exportSuiteTo(List<UiTestLensSession> sessions, Path outputPath) {
        return exportSuiteTo(sessions, outputPath, TraceHtmlExportOptions.defaults());
    }

    public Path exportSuiteTo(
            List<UiTestLensSession> sessions, Path outputPath, TraceHtmlExportOptions options) {
        if (outputPath == null) {
            throw new IllegalArgumentException("outputPath must not be null");
        }
        try {
            Path parent = outputPath.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(
                    outputPath,
                    exportSuite(sessions, options, parent, Map.of(), outputPath.getFileName().toString()),
                    java.nio.charset.StandardCharsets.UTF_8);
            return outputPath;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Path exportSuiteToDefault(List<UiTestLensSession> sessions) {
        return exportSuiteTo(sessions, DEFAULT_OUTPUT_PATH, TraceHtmlExportOptions.defaults());
    }

    public Path exportSuiteToDefault(
            List<UiTestLensSession> sessions, TraceHtmlExportOptions options) {
        return exportSuiteTo(sessions, DEFAULT_OUTPUT_PATH, options);
    }

    private String emptyReport(TraceHtmlExportOptions options) {
        TraceHtmlExportOptions effectiveOptions =
                options == null ? TraceHtmlExportOptions.defaults() : options;
        StringBuilder out = new StringBuilder(24_000);
        ReportParts.head(out, effectiveOptions);
        out.append("<body>");
        ReportParts.topbarStart(out, effectiveOptions, null);
        ReportParts.topbarEnd(out);
        out.append("<main class=\"tl-main\" id=\"main\"><section class=\"tl-header\"><h1>")
                .append(TraceHtmlEscaper.escape(effectiveOptions.title()))
                .append("</h1></section><p>No Test Lens session available.</p></main></body></html>");
        return out.toString();
    }
}
