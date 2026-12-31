package io.github.testlens.selenium.health;

import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

/**
 * Reads a bounded snapshot of the current browsing context with exactly one {@code executeScript} command. It never
 * switches windows or frames, never reads the page source and never issues HTTP requests to the application.
 */
final class PageHealthProbe {
    static final String SCRIPT = String.join("\n",
            "var sigs = arguments[0] || [];",
            "var r = {matched: []};",
            "try {",
            "  var d = document, l = window.location;",
            "  r.href = String((l && l.href) || '');",
            "  r.uri = String(d.documentURI || '');",
            "  r.title = String(d.title || '').slice(0, 300);",
            "  r.readyState = String(d.readyState || '');",
            "  try { r.frame = window.top !== window.self; } catch (e) { r.frame = true; }",
            "  r.timeOrigin = (window.performance && performance.timeOrigin) ? String(performance.timeOrigin) : '';",
            "  r.status = -1;",
            "  try {",
            "    var n = performance.getEntriesByType('navigation');",
            "    if (n && n.length && typeof n[0].responseStatus === 'number') r.status = n[0].responseStatus;",
            "  } catch (e) {}",
            "  r.text = '';",
            "  try { r.text = d.body ? String(d.body.innerText || '').slice(0, " + PageHealthSnapshot.MAX_VISIBLE_TEXT + ") : ''; } catch (e) {}",
            "  r.internal = r.href.indexOf('chrome-error:') === 0",
            "      || /^about:(neterror|certerror|tabcrashed|blocked|httpsonlyerror)/.test(r.uri);",
            "  r.code = '';",
            "  if (r.internal) {",
            "    try { var c = d.querySelector('.error-code'); if (c) r.code = String(c.textContent || '').trim().slice(0, 120); } catch (e) {}",
            "    try { if (!r.code && window.loadTimeDataRaw && loadTimeDataRaw.errorCode) r.code = String(loadTimeDataRaw.errorCode).slice(0, 120); } catch (e) {}",
            "  }",
            "  for (var i = 0; i < sigs.length; i++) {",
            "    try {",
            "      var els = d.querySelectorAll(sigs[i][1]);",
            "      for (var j = 0; j < els.length && j < 20; j++) {",
            "        var st = window.getComputedStyle(els[j]);",
            "        if (els[j].getClientRects().length && st.visibility !== 'hidden' && st.display !== 'none') {",
            "          r.matched.push(sigs[i][0]); break;",
            "        }",
            "      }",
            "    } catch (e) {}",
            "  }",
            "} catch (e) { r.error = String((e && e.name) || 'error'); }",
            "return r;");

    private PageHealthProbe() {
    }

    /**
     * Runs the probe.
     *
     * @return the snapshot, or {@code null} when the driver cannot execute scripts or returned no usable result
     * @throws RuntimeException the WebDriver failure of the script command, for classification by the caller
     */
    static PageHealthSnapshot read(WebDriver driver, List<PageHealthSignature> signatures) {
        if (!(driver instanceof JavascriptExecutor executor)) return null;
        List<List<String>> selectors = new ArrayList<>();
        for (PageHealthSignature signature : signatures) {
            if (!signature.visibleSelector().isEmpty()) selectors.add(List.of(signature.name(), signature.visibleSelector()));
        }
        Object raw;
        try (io.github.testlens.core.trace.command.CommandContext.Mark ignoredMark =
                     io.github.testlens.core.trace.command.CommandContext.diagnostic("page health")) {
            raw = executor.executeScript(SCRIPT, selectors);
        }
        return raw instanceof Map<?, ?> map ? snapshot(map) : null;
    }

    static PageHealthSnapshot snapshot(Map<?, ?> map) {
        String href = string(map.get("href"));
        String uri = string(map.get("uri"));
        boolean internal = Boolean.TRUE.equals(map.get("internal"))
                || BrowserErrorCodes.isInternalErrorAddress(href) || BrowserErrorCodes.isInternalErrorAddress(uri);
        String documentUrl = uri.startsWith("about:") && internal ? uri : href;
        String code = "";
        if (internal) {
            code = documentUrl.startsWith("about:")
                    ? BrowserErrorCodes.firefoxCode(documentUrl)
                    : BrowserErrorCodes.chromeCode(string(map.get("code")));
        }
        PageHealthSnapshot.Builder builder = PageHealthSnapshot.builder()
                .documentUrl(documentUrl)
                .title(string(map.get("title")))
                .readyState(string(map.get("readyState")))
                .httpStatus(number(map.get("status")))
                .browserErrorPage(internal)
                .browserErrorCode(code)
                .visibleText(string(map.get("text")))
                .frameContext(Boolean.TRUE.equals(map.get("frame")))
                .documentId(documentId(string(map.get("timeOrigin")), href, uri));
        if (map.get("matched") instanceof List<?> matched) {
            for (Object name : matched) builder.matchedSignature(string(name));
        }
        return builder.build();
    }

    private static String documentId(String timeOrigin, String href, String uri) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest((timeOrigin + "|" + href + "|" + uri).getBytes(StandardCharsets.UTF_8));
            return "doc-" + HexFormat.of().formatHex(digest, 0, 6);
        } catch (NoSuchAlgorithmException impossible) {
            return "doc-" + Integer.toHexString((timeOrigin + "|" + href + "|" + uri).hashCode());
        }
    }

    private static String string(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static int number(Object value) {
        if (value instanceof Number number) return number.intValue();
        try {
            return value == null ? -1 : (int) Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException invalid) {
            return -1;
        }
    }
}
