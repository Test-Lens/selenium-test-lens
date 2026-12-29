package io.github.testlens.core.trace.export;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Verifies every {@code href} and {@code src} of a generated report: a local link must be relative, stay inside the
 * report directory and point to an existing file; a fragment must name an element of the document.
 */
final class ReportLinkChecker {
    private static final Pattern LINK = Pattern.compile("\\s(?:href|src)=\"([^\"]*)\"");
    private static final Pattern ID = Pattern.compile("\\sid=\"([^\"]*)\"");

    private ReportLinkChecker() {}

    /** Local files the report links, relative to its directory, after decoding. */
    static List<String> localLinks(String html) {
        List<String> links = new ArrayList<>();
        Matcher matcher = LINK.matcher(html);
        while (matcher.find()) {
            String link = unescape(matcher.group(1));
            if (link.isEmpty() || link.startsWith("#") || link.startsWith("data:")
                    || link.startsWith("http://") || link.startsWith("https://")) continue;
            links.add(link);
        }
        return links;
    }

    /** Returns one message per broken or non-portable link; an empty list means the report is intact. */
    static List<String> problems(String html, Path reportDirectory) {
        List<String> problems = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Matcher id = ID.matcher(html);
        while (id.find()) {
            if (!ids.add(unescape(id.group(1)))) problems.add("duplicate id: " + id.group(1));
        }
        Matcher matcher = LINK.matcher(html);
        while (matcher.find()) {
            String link = unescape(matcher.group(1));
            if (link.startsWith("#")) {
                if (link.length() > 1 && !ids.contains(decode(link.substring(1)))) problems.add("dangling fragment: " + link);
                continue;
            }
            if (link.isEmpty() || link.startsWith("data:") || link.startsWith("http://") || link.startsWith("https://")) {
                continue;
            }
            String lower = link.toLowerCase(java.util.Locale.ROOT);
            if (lower.startsWith("file:") || link.startsWith("/") || link.startsWith("\\") || link.matches("^[A-Za-z]:.*")
                    || link.contains("\\")) {
                problems.add("absolute or machine-specific link: " + link);
                continue;
            }
            if (lower.matches("^[a-z][a-z0-9+.-]*:.*")) {
                problems.add("unexpected scheme: " + link);
                continue;
            }
            String path = decode(link.contains("#") ? link.substring(0, link.indexOf('#')) : link);
            Path target = reportDirectory.resolve(path).normalize();
            if (!target.startsWith(reportDirectory.normalize())) problems.add("link leaves the report directory: " + link);
            else if (!Files.isRegularFile(target)) problems.add("missing file: " + link);
        }
        return problems;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value.replace("+", "%2B"), StandardCharsets.UTF_8);
    }

    private static String unescape(String value) {
        return value.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&amp;", "&");
    }
}
