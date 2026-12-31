package io.github.testlens.core.trace.export;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Text formatting shared by the single-test and suite report renderers. */
final class ReportFormat {
    private static final DateTimeFormatter DISPLAY_TIME =
            DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm:ss 'UTC'", Locale.ROOT).withZone(ZoneOffset.UTC);

    private ReportFormat() {}

    static String escape(String value) {
        return TraceHtmlEscaper.escape(value);
    }

    /** {@code 340 ms} under one second, {@code 1.2 s} under one minute, {@code 2 min 05 s} above. */
    static String duration(Duration duration) {
        if (duration == null) return "";
        long millis = Math.max(0L, duration.toMillis());
        if (millis < 1_000L) return millis + " ms";
        if (millis < 60_000L) return String.format(Locale.ROOT, "%.1f s", millis / 1_000.0d);
        long seconds = millis / 1_000L;
        return String.format(Locale.ROOT, "%d min %02d s", seconds / 60L, seconds % 60L);
    }

    /** Axis tick label: whole seconds when possible, otherwise one decimal. */
    static String axisTick(Duration duration) {
        long millis = Math.max(0L, duration.toMillis());
        if (millis == 0L) return "0 s";
        if (millis < 1_000L) return millis + " ms";
        if (millis % 1_000L == 0L) return (millis / 1_000L) + " s";
        return String.format(Locale.ROOT, "%.1f s", millis / 1_000.0d);
    }

    static String offset(Duration offset) {
        return "+" + duration(offset);
    }

    static String displayInstant(Instant instant) {
        return instant == null ? "" : DISPLAY_TIME.format(instant);
    }

    /** A {@code <time>} element; the inline script rewrites the text to the reader's local time. */
    static String time(Instant instant) {
        if (instant == null) return "";
        return "<time datetime=\"" + escape(instant.toString()) + "\" data-local-time>"
                + escape(displayInstant(instant)) + "</time>";
    }

    static String preview(String value, int maxLength) {
        String safe = value == null ? "" : value;
        int limit = Math.max(0, maxLength);
        return safe.length() <= limit ? safe : safe.substring(0, limit) + "...";
    }

    static String percent(double value) {
        double bounded = Math.max(0.0d, Math.min(100.0d, value));
        return String.format(Locale.ROOT, "%.3f%%", bounded);
    }

    /**
     * Breaks JSON into lines for reading. It moves through the text once and changes only white space outside
     * strings, so text that was cut short, or is not JSON after all, comes out as readable as it went in.
     */
    static String indentJson(String text) {
        StringBuilder out = new StringBuilder(text.length() + text.length() / 4);
        int depth = 0;
        boolean inString = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                out.append(c);
                if (c == '\\' && i + 1 < text.length()) out.append(text.charAt(++i));
                else if (c == '"') inString = false;
                continue;
            }
            switch (c) {
                case '"' -> {
                    inString = true;
                    out.append(c);
                }
                case '{', '[' -> {
                    int next = nextSignificant(text, i + 1);
                    if (next < text.length() && text.charAt(next) == (c == '{' ? '}' : ']')) {
                        out.append(c).append(text.charAt(next));
                        i = next;
                    } else {
                        out.append(c);
                        newline(out, ++depth);
                    }
                }
                case '}', ']' -> {
                    depth = Math.max(0, depth - 1);
                    newline(out, depth);
                    out.append(c);
                }
                case ',' -> {
                    out.append(c);
                    newline(out, depth);
                }
                case ':' -> out.append(": ");
                case ' ', '\t', '\r', '\n' -> { }
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static int nextSignificant(String text, int from) {
        int index = from;
        while (index < text.length() && Character.isWhitespace(text.charAt(index))) index++;
        return index;
    }

    private static void newline(StringBuilder out, int depth) {
        out.append('\n');
        for (int i = 0; i < Math.min(depth, 40); i++) out.append("  ");
    }

    static String plural(long count, String singular, String plural) {
        return count + " " + (count == 1 ? singular : plural);
    }

    static String lower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }

    static boolean isImagePath(String value) {
        String lower = lower(value);
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".gif") || lower.endsWith(".webp");
    }

    static String fileName(String path) {
        if (path == null) return "";
        String normalized = path.replace('\\', '/');
        int slash = normalized.lastIndexOf('/');
        return slash < 0 ? normalized : normalized.substring(slash + 1);
    }
}
