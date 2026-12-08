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
        return export(session, options, null);
    }

    private String export(
            UiTestLensSession session, TraceHtmlExportOptions options, Path artifactBaseDirectory) {
        if (session == null) {
            return emptyReport(options);
        }
        return new SessionReportRenderer(options, artifactBaseDirectory, Map.of()).render(session);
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
                    export(session, options, parent),
                    java.nio.charset.StandardCharsets.UTF_8);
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
        return exportSuite(sessions, options, artifactBaseDirectory, Map.of());
    }

    private String exportSuite(
            List<UiTestLensSession> sessions,
            TraceHtmlExportOptions options,
            Path artifactBaseDirectory,
            Map<String, String> artifactPathOverrides) {
        List<UiTestLensSession> safeSessions =
                sessions == null ? List.of() : sessions.stream().filter(Objects::nonNull).toList();
        return new SuiteReportRenderer(options, artifactBaseDirectory, artifactPathOverrides).render(safeSessions);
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
                    exportSuite(sessions, options, parent),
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
