package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static io.github.testlens.core.trace.export.ReportFormat.escape;

/** Markup shared by the single-test and suite reports: document head, top bar, status pills, icons and links. */
final class ReportParts {
    static final String DEFAULT_TITLE = "Test Lens Trace";
    static final String ICON_CHECK = "<svg viewBox=\"0 0 16 16\" aria-hidden=\"true\" focusable=\"false\"><path d=\"M3.5 8.5l3 3 6-7\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/></svg>";
    static final String ICON_CROSS = "<svg viewBox=\"0 0 16 16\" aria-hidden=\"true\" focusable=\"false\"><path d=\"M4.5 4.5l7 7M11.5 4.5l-7 7\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"/></svg>";
    static final String ICON_DASH = "<svg viewBox=\"0 0 16 16\" aria-hidden=\"true\" focusable=\"false\"><path d=\"M4 8h8\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"2\" stroke-linecap=\"round\"/></svg>";
    static final String ICON_CLOCK = "<svg viewBox=\"0 0 16 16\" aria-hidden=\"true\" focusable=\"false\"><circle cx=\"8\" cy=\"8\" r=\"5.5\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.6\"/><path d=\"M8 5v3.2l2 1.3\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.6\" stroke-linecap=\"round\"/></svg>";
    static final String ICON_CHEVRON = "<svg class=\"tl-chev\" viewBox=\"0 0 12 12\" aria-hidden=\"true\" focusable=\"false\"><path d=\"M3 4.5l3 3 3-3\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.6\" stroke-linecap=\"round\" stroke-linejoin=\"round\"/></svg>";
    static final String ICON_CAMERA = "<svg class=\"tl-icon\" viewBox=\"0 0 16 16\" aria-hidden=\"true\" focusable=\"false\"><path d=\"M2.5 5.5h2.2l1.1-1.6h4.4l1.1 1.6h2.2v7h-11z\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.3\" stroke-linejoin=\"round\"/><circle cx=\"8\" cy=\"9\" r=\"2.2\" fill=\"none\" stroke=\"currentColor\" stroke-width=\"1.3\"/></svg>";

    private ReportParts() {}

    static void head(StringBuilder out, TraceHtmlExportOptions options) {
        out.append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
                .append("<meta name=\"color-scheme\" content=\"")
                .append(switch (options.theme() == null ? HtmlReportTheme.AUTO : options.theme()) {
                    case LIGHT -> "light";
                    case DARK -> "dark";
                    case AUTO -> "light dark";
                })
                .append("\"><title>").append(escape(options.title())).append("</title>")
                .append(ReportBranding.FAVICON_LINK)
                .append("<style>").append(ReportStyles.css(options.theme())).append("</style></head>");
    }

    /** Top bar: logo, suite name (the report title unless it is the default) and the test name. */
    static void topbarStart(StringBuilder out, TraceHtmlExportOptions options, String testName) {
        out.append("<header class=\"tl-topbar\"><div class=\"tl-topbar-inner\"><nav class=\"tl-crumbs\" aria-label=\"Report\">")
                .append(ReportBranding.brand());
        String title = options.title() == null ? "" : options.title().trim();
        if (!title.isEmpty() && !title.equals(DEFAULT_TITLE)) {
            out.append("<span class=\"tl-sep\" aria-hidden=\"true\">/</span><span class=\"tl-crumb")
                    .append(testName == null ? "" : " tl-crumb-suite").append("\">").append(escape(title)).append("</span>");
        }
        if (testName != null && !testName.isBlank()) {
            out.append("<span class=\"tl-sep\" aria-hidden=\"true\">/</span><span class=\"tl-crumb\" aria-current=\"page\">")
                    .append(escape(testName)).append("</span>");
        }
        out.append("</nav><div class=\"tl-actions\">");
    }

    static void topbarEnd(StringBuilder out) {
        out.append("</div></div></header>");
    }

    static String statusKey(TraceStatus status) {
        if (status == null) return "started";
        return switch (status) {
            case PASSED -> "passed";
            case FAILED, ERROR -> "failed";
            case SKIPPED -> "skipped";
            case WARNING -> "warning";
            case INFO -> "info";
            case STARTED -> "started";
        };
    }

    static String statusWord(TraceStatus status) {
        if (status == null) return "Incomplete";
        return switch (status) {
            case PASSED -> "Passed";
            case FAILED, ERROR -> "Failed";
            case SKIPPED -> "Skipped";
            case WARNING -> "Warning";
            case INFO -> "Info";
            case STARTED -> "Incomplete";
        };
    }

    static String pill(TraceStatus status) {
        String key = statusKey(status);
        String icon = switch (key) {
            case "passed" -> ICON_CHECK;
            case "failed" -> ICON_CROSS;
            case "started" -> ICON_CLOCK;
            default -> ICON_DASH;
        };
        return "<span class=\"tl-pill " + key + "\">" + icon + "<span>" + escape(statusWord(status)) + "</span></span>";
    }

    /** Browser, Selenium and runner recorded at session start; empty strings when not recorded. */
    static List<String> runtimeLabels(UiTestLensSession session) {
        Map<String, String> runtime = Map.of();
        for (TraceEvent event : session.events()) {
            if (event.attributes().containsKey("runtime.seleniumVersion") || event.attributes().containsKey("runtime.browserName")
                    || event.attributes().containsKey("runtime.testRunner")) {
                runtime = event.attributes();
                break;
            }
        }
        List<String> labels = new ArrayList<>();
        String browser = browserName(runtime.getOrDefault("runtime.browserName", ""));
        String version = runtime.getOrDefault("runtime.browserVersion", "");
        int dot = version.indexOf('.');
        String major = dot > 0 ? version.substring(0, dot) : version;
        String selenium = runtime.getOrDefault("runtime.seleniumVersion", "");
        List<String> stack = new ArrayList<>();
        if (!browser.isEmpty()) stack.add((browser + " " + major).trim());
        if (!selenium.isEmpty()) stack.add("Selenium " + selenium);
        if (!stack.isEmpty()) labels.add(String.join(" · ", stack));
        String runner = runtime.getOrDefault("runtime.testRunner", "");
        if (!runner.isEmpty()) labels.add(runner);
        return labels;
    }

    static String browserName(String raw) {
        String value = raw == null ? "" : raw.trim();
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "" -> "";
            case "chrome", "chrome-headless-shell" -> "Chrome";
            case "firefox" -> "Firefox";
            case "microsoftedge", "msedge", "edge" -> "Edge";
            case "safari" -> "Safari";
            case "chromium" -> "Chromium";
            default -> Character.toUpperCase(value.charAt(0)) + value.substring(1);
        };
    }

    /** A resolved artifact link; {@code exists} is false when the file is not on disk where the report expects it. */
    record Link(String href, boolean exists) {}

    /** Mirrors the legacy artifact link rules: relative to the report, overrides first, executable schemes rejected. */
    static Link artifactLink(String value, Path base, Map<String, String> overrides) {
        if (value == null || value.isBlank()) return null;
        Path path;
        try {
            path = Path.of(value);
        } catch (RuntimeException invalid) {
            return LegacyReportSections.safeArtifactLink(value) ? new Link(value, false) : null;
        }
        String override = overrides == null ? "" : overrides.getOrDefault(value, "");
        Path absolute = path.isAbsolute() ? path.normalize() : Path.of("").toAbsolutePath().resolve(path).normalize();
        boolean exists = Files.exists(absolute);
        String href = override == null || override.isBlank() ? value : override;
        if ((override == null || override.isBlank()) && base != null) {
            try {
                href = base.toAbsolutePath().normalize().relativize(absolute).toString();
            } catch (IllegalArgumentException ignored) {
                href = value;
            }
        }
        href = href.replace('\\', '/');
        if (!LegacyReportSections.safeArtifactLink(href)) return null;
        return new Link(href, exists || override != null && !override.isBlank());
    }

    /** A failure-bundle component path, relative to the session directory that holds the report. */
    static Link componentLink(String relativePath, Path base) {
        if (relativePath == null || relativePath.isBlank() || base == null) return null;
        try {
            Path resolved = base.toAbsolutePath().normalize().resolve(relativePath).normalize();
            if (!Files.exists(resolved)) return null;
        } catch (RuntimeException invalid) {
            return null;
        }
        String href = relativePath.replace('\\', '/');
        return LegacyReportSections.safeArtifactLink(href) ? new Link(href, true) : null;
    }
}
