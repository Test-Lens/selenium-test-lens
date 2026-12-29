package io.github.testlens;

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

/** Checks that every local link of a generated report resolves inside the directory the report lives in. */
final class ReportLinks {
    private static final Pattern LINK = Pattern.compile("(?:href|src)=\"([^\"]*)\"");

    private ReportLinks() {}

    /** Links to files, without in-page fragments, data URIs and web addresses. */
    static Set<String> local(String html) {
        Set<String> links = new LinkedHashSet<>();
        Matcher matcher = LINK.matcher(html);
        while (matcher.find()) {
            String link = matcher.group(1).replace("&amp;", "&");
            if (link.isEmpty() || link.startsWith("#") || link.startsWith("data:") || link.startsWith("http://")
                    || link.startsWith("https://") || link.startsWith("mailto:") || link.startsWith("javascript:")) continue;
            links.add(link);
        }
        return links;
    }

    /** Returns one message per link that would be broken after the report directory is copied elsewhere. */
    static List<String> problems(Path report) throws Exception {
        String html = Files.readString(report);
        Path directory = report.toAbsolutePath().getParent().normalize();
        List<String> problems = new ArrayList<>();
        for (String link : local(html)) {
            String target = link.contains("#") ? link.substring(0, link.indexOf('#')) : link;
            if (target.startsWith("file:") || target.startsWith("/") || target.contains("\\") || target.matches("^[A-Za-z]:.*")) {
                problems.add("machine-specific link: " + link);
                continue;
            }
            Path resolved = directory.resolve(URLDecoder.decode(target.replace("+", "%2B"), StandardCharsets.UTF_8)).normalize();
            if (!resolved.startsWith(directory)) {
                problems.add("link leaves the report directory: " + link);
            } else if (!Files.isRegularFile(resolved)) {
                problems.add("missing file: " + link);
            } else if (Files.size(resolved) == 0) {
                problems.add("empty file: " + link);
            }
        }
        return problems;
    }
}
