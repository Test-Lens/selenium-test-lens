package io.github.testlens.selenium.health;

import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.remote.UnreachableBrowserException;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns a snapshot or a WebDriver failure into a diagnosis.
 *
 * <p>Evidence priority: an internal browser error page decides alone. Otherwise every enabled detector proposes a
 * candidate; the strongest confidence wins and, for equal confidence, user-defined signatures and detectors win over
 * the main-document status, which wins over built-in text signatures. The remaining candidates become supporting
 * signals of the chosen diagnosis, so one failure always yields one diagnosis. Text signatures never set an HTTP
 * status and are ignored when the browser reported a successful main-document status.
 */
final class PageHealthClassifier {
    private static final Pattern STATUS_TITLE = Pattern.compile("^\\s*(?:error\\s*)?([45]\\d\\d)\\s*[-:]?\\s*[A-Za-z][A-Za-z '-]{2,40}\\s*$",
            Pattern.CASE_INSENSITIVE);
    private static final int SHORT_PAGE = 1200;
    private static final int DOMINANT_PREFIX = 120;
    private static final List<String[]> INFRASTRUCTURE_TEXT = List.of(
            new String[] {"no healthy upstream", "upstream: no healthy upstream"},
            new String[] {"upstream connect error or disconnect/reset before headers", "upstream connect error"},
            new String[] {"the request could not be satisfied", "CDN: request could not be satisfied"},
            new String[] {"the proxy server received an invalid response from an upstream server", "reverse proxy error"},
            new String[] {"the service is unavailable.", "web server: service unavailable"});
    private static final List<String[]> APPLICATION_TEXT = List.of(
            new String[] {"whitelabel error page", "Whitelabel Error Page"},
            new String[] {"an unexpected error occurred", "unexpected error"},
            new String[] {"something went wrong", "something went wrong"},
            new String[] {"application temporarily unavailable", "application temporarily unavailable"},
            new String[] {"unexpected error", "unexpected error"});
    private static final List<String> CRASH_MESSAGES = List.of(
            "tab crashed", "page crash", "renderer crash", "target crashed");
    private static final List<String> SESSION_MESSAGES = List.of(
            "invalid session id", "session deleted", "chrome not reachable", "disconnected: not connected to devtools",
            "failed to decode response from marionette", "tried to run command without establishing a connection",
            "session not found", "browser has closed the connection", "unable to connect to renderer");
    private static final Pattern NETERROR = Pattern.compile("about:(neterror|certerror)[^\\s]*");

    private PageHealthClassifier() {
    }

    static PageHealthDiagnosis classify(PageHealthSnapshot snapshot, PageHealthOptions options) {
        if (snapshot.browserErrorPage() && options.detectorEnabled(PageHealthOptions.BROWSER_ERROR_PAGE_DETECTOR)) {
            return browserErrorPage(snapshot);
        }
        List<PageHealthDiagnosis> candidates = new ArrayList<>();
        for (PageHealthSignature signature : options.signatures()) {
            if (!options.detectorEnabled(signature.name())) continue;
            signature.match(snapshot).map(diagnosis -> diagnosis.toBuilder().detector(signature.name()).build())
                    .ifPresent(candidates::add);
        }
        for (PageHealthDetector detector : options.detectors()) {
            String name = safeName(detector);
            if (!options.detectorEnabled(name)) continue;
            try {
                Optional<PageHealthDiagnosis> result = detector.detect(snapshot);
                if (result != null && result.isPresent() && result.get().isUnhealthy()) {
                    candidates.add(result.get().toBuilder().detector(name).build());
                }
            } catch (RuntimeException ignored) {
                // A failing custom detector is skipped; it must never replace the original problem.
            }
        }
        int status = snapshot.httpStatus().orElse(-1);
        if (status >= 400 && options.detectorEnabled(PageHealthOptions.MAIN_DOCUMENT_STATUS_DETECTOR)) {
            PageHealthCategory category = HttpStatusCategories.categoryFor(status);
            if (category != null) {
                candidates.add(PageHealthDiagnosis.unhealthy(category, PageHealthConfidence.CONFIRMED,
                                PageHealthSource.MAIN_DOCUMENT_HTTP_STATUS)
                        .httpStatus(status)
                        .signature("HTTP " + status)
                        .summary("The current main document returned HTTP " + status)
                        .detector(PageHealthOptions.MAIN_DOCUMENT_STATUS_DETECTOR)
                        .build());
            }
        }
        boolean statusSucceeded = status > 0 && status < 400;
        if (!statusSucceeded && options.detectorEnabled(PageHealthOptions.INFRASTRUCTURE_SIGNATURES_DETECTOR)) {
            infrastructure(snapshot).ifPresent(candidates::add);
        }
        if (options.applicationErrorSignatures() && options.detectorEnabled(PageHealthOptions.APPLICATION_SIGNATURES_DETECTOR)) {
            application(snapshot).ifPresent(candidates::add);
        }
        if (candidates.isEmpty()) {
            PageHealthDiagnosis healthy = PageHealthDiagnosis.healthy();
            return status > 0 ? healthy.toBuilder().httpStatus(status).build() : healthy;
        }
        PageHealthDiagnosis chosen = candidates.get(0);
        for (PageHealthDiagnosis candidate : candidates) {
            if (candidate.confidence().ordinal() < chosen.confidence().ordinal()) chosen = candidate;
        }
        PageHealthDiagnosis.Builder result = chosen.toBuilder();
        if (status > 0 && chosen.httpStatus().isEmpty()) result.httpStatus(status);
        for (PageHealthDiagnosis candidate : candidates) {
            if (candidate != chosen) result.supportingSignal(candidate.source() + ": " + candidate.signature());
        }
        return result.build();
    }

    static Optional<PageHealthDiagnosis> classifyFailure(Throwable failure) {
        int depth = 0;
        for (Throwable current = failure; current != null && depth < 8; current = current.getCause(), depth++) {
            if (current instanceof NoSuchSessionException) {
                return Optional.of(webDriver(PageHealthCategory.SESSION_LOST, "NoSuchSessionException",
                        "The WebDriver session no longer exists"));
            }
            if (current instanceof UnreachableBrowserException) {
                return Optional.of(webDriver(PageHealthCategory.SESSION_LOST, "UnreachableBrowserException",
                        "The browser or remote WebDriver endpoint is unreachable"));
            }
            String message = current.getMessage() == null ? "" : firstLine(current.getMessage());
            String lower = message.toLowerCase(Locale.ROOT);
            Matcher neterror = NETERROR.matcher(message);
            if (lower.contains("reached error page") && neterror.find()) {
                String address = neterror.group();
                String code = BrowserErrorCodes.firefoxCode(address);
                PageHealthCategory category = BrowserErrorCodes.firefoxCategory(address, code);
                PageHealthDiagnosis.Builder builder = PageHealthDiagnosis.unhealthy(
                                category == null ? PageHealthCategory.UNKNOWN_PAGE_ERROR : category,
                                category == null ? PageHealthConfidence.HIGH : PageHealthConfidence.CONFIRMED,
                                PageHealthSource.WEBDRIVER_EXCEPTION)
                        .browserErrorCode(code)
                        .signature("about:" + neterror.group(1) + (code.isEmpty() ? "" : " " + code))
                        .summary("Navigation reached the browser error page" + (code.isEmpty() ? "" : " (" + code + ")"));
                return Optional.of(builder.build());
            }
            for (String crash : CRASH_MESSAGES) {
                if (lower.contains(crash)) {
                    return Optional.of(webDriver(PageHealthCategory.BROWSER_CRASH, crash, "The browser tab or renderer crashed"));
                }
            }
            for (String lost : SESSION_MESSAGES) {
                if (lower.contains(lost)) {
                    return Optional.of(webDriver(PageHealthCategory.SESSION_LOST, lost,
                            "The WebDriver session or the connection to the browser was lost"));
                }
            }
        }
        return Optional.empty();
    }

    private static PageHealthDiagnosis browserErrorPage(PageHealthSnapshot snapshot) {
        String address = snapshot.documentUrl();
        String code = snapshot.browserErrorCode();
        boolean firefox = address.startsWith("about:");
        PageHealthCategory category = firefox
                ? BrowserErrorCodes.firefoxCategory(address, code)
                : BrowserErrorCodes.chromeCategory(code);
        int status = firefox ? -1 : BrowserErrorCodes.chromeHttpStatus(code);
        PageHealthDiagnosis.Builder builder;
        if (category != null) {
            builder = PageHealthDiagnosis.unhealthy(category, PageHealthConfidence.CONFIRMED,
                    code.isEmpty() ? PageHealthSource.BROWSER_INTERNAL_URL : PageHealthSource.BROWSER_ERROR_CODE);
        } else {
            builder = PageHealthDiagnosis.unhealthy(
                    code.isEmpty() ? PageHealthCategory.UNKNOWN_PAGE_ERROR : PageHealthCategory.BROWSER_ERROR,
                    PageHealthConfidence.HIGH, PageHealthSource.BROWSER_INTERNAL_URL);
        }
        String page = firefox ? address.replaceAll("[?#].*$", "") : "chrome-error://chromewebdata/";
        return builder.httpStatus(status)
                .browserErrorCode(code)
                .signature(page + (code.isEmpty() ? "" : " " + code))
                .summary("The browser displays its internal error page" + (code.isEmpty() ? "" : " (" + code + ")"))
                .detector(PageHealthOptions.BROWSER_ERROR_PAGE_DETECTOR)
                .build();
    }

    private static Optional<PageHealthDiagnosis> infrastructure(PageHealthSnapshot snapshot) {
        String text = snapshot.visibleText();
        if (text.length() > SHORT_PAGE) return Optional.empty();
        Matcher title = STATUS_TITLE.matcher(snapshot.title());
        if (title.matches()) {
            int code = Integer.parseInt(title.group(1));
            PageHealthCategory category = HttpStatusCategories.categoryFor(code);
            if (category != null && text.toLowerCase(Locale.ROOT).contains(title.group(1))) {
                return Optional.of(PageHealthDiagnosis.unhealthy(category, PageHealthConfidence.SUSPECTED, PageHealthSource.PAGE_TITLE)
                        .signature("title '" + snapshot.title().trim() + "'")
                        .summary("The page looks like a standard HTTP " + code + " error page; the browser did not report the status")
                        .detector(PageHealthOptions.INFRASTRUCTURE_SIGNATURES_DETECTOR)
                        .build());
            }
        }
        String lower = text.toLowerCase(Locale.ROOT).trim();
        for (String[] signature : INFRASTRUCTURE_TEXT) {
            int position = lower.indexOf(signature[0]);
            if (position >= 0 && position < DOMINANT_PREFIX && lower.length() < 600) {
                return Optional.of(PageHealthDiagnosis.unhealthy(PageHealthCategory.GATEWAY_ERROR,
                                PageHealthConfidence.SUSPECTED, PageHealthSource.VISIBLE_TEXT)
                        .signature(signature[1])
                        .summary("The page looks like an infrastructure error page")
                        .detector(PageHealthOptions.INFRASTRUCTURE_SIGNATURES_DETECTOR)
                        .build());
            }
        }
        return Optional.empty();
    }

    private static Optional<PageHealthDiagnosis> application(PageHealthSnapshot snapshot) {
        String text = snapshot.visibleText();
        if (text.length() > SHORT_PAGE) return Optional.empty();
        String title = snapshot.title().toLowerCase(Locale.ROOT);
        String lower = text.toLowerCase(Locale.ROOT).trim();
        for (String[] signature : APPLICATION_TEXT) {
            // Application phrases also appear in validation messages, so they must be the title or open a short page.
            boolean dominant = title.contains(signature[0]) || (lower.startsWith(signature[0]) && lower.length() < 600);
            if (dominant) {
                return Optional.of(PageHealthDiagnosis.unhealthy(PageHealthCategory.APPLICATION_ERROR,
                                PageHealthConfidence.SUSPECTED,
                                title.contains(signature[0]) ? PageHealthSource.PAGE_TITLE : PageHealthSource.VISIBLE_TEXT)
                        .signature(signature[1])
                        .summary("The page looks like a generic application error page")
                        .detector(PageHealthOptions.APPLICATION_SIGNATURES_DETECTOR)
                        .build());
            }
        }
        return Optional.empty();
    }

    private static PageHealthDiagnosis webDriver(PageHealthCategory category, String signature, String summary) {
        return PageHealthDiagnosis.unhealthy(category, PageHealthConfidence.CONFIRMED, PageHealthSource.WEBDRIVER_EXCEPTION)
                .signature(signature)
                .summary(summary)
                .detector("webdriver-exception")
                .build();
    }

    static String safeName(PageHealthDetector detector) {
        try {
            String name = detector.name();
            return name == null || name.isBlank() ? "custom-detector" : name;
        } catch (RuntimeException failure) {
            return "custom-detector";
        }
    }

    private static String firstLine(String message) {
        int newline = message.indexOf('\n');
        return newline < 0 ? message : message.substring(0, newline);
    }
}
