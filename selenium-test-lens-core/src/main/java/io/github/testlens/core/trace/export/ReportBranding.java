package io.github.testlens.core.trace.export;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * The Test Lens mark as inline SVG, shared by every HTML report. Runtime branding never reads the documentation
 * PNGs; the mark is drawn from simple shapes so it stays legible at favicon size.
 */
final class ReportBranding {
    private static final String SHAPES =
            "<path class=\"tl-logo-navy\" d=\"M5 11V7.5A2.5 2.5 0 0 1 7.5 5H11\"/>"
            + "<path class=\"tl-logo-navy\" d=\"M5 21v3.5A2.5 2.5 0 0 0 7.5 27H11\"/>"
            + "<path class=\"tl-logo-blue\" d=\"M21 5h3.5A2.5 2.5 0 0 1 27 7.5V11\"/>"
            + "<path class=\"tl-logo-blue\" d=\"M27 21v3.5A2.5 2.5 0 0 1 24.5 27H21\"/>"
            + "<circle class=\"tl-logo-ring\" cx=\"16\" cy=\"16\" r=\"7.4\"/>"
            + "<path class=\"tl-logo-arc\" d=\"M16 8.6A7.4 7.4 0 0 1 16 23.4\"/>"
            + "<circle class=\"tl-logo-iris\" cx=\"16\" cy=\"16\" r=\"4.8\"/>"
            + "<circle class=\"tl-logo-pupil\" cx=\"16\" cy=\"16\" r=\"2.5\"/>"
            + "<circle class=\"tl-logo-glint\" cx=\"18\" cy=\"14\" r=\"1.05\"/>";

    /** Decorative mark for the top bar; the adjacent wordmark text carries the accessible name. */
    static final String LOGO_SVG =
            "<svg class=\"tl-logo\" viewBox=\"0 0 32 32\" width=\"28\" height=\"28\" aria-hidden=\"true\" focusable=\"false\">"
            + SHAPES + "</svg>";

    /** Standalone colors for the favicon, which cannot use the report's CSS. */
    private static final String FAVICON_SVG =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 32 32\"><style>"
            + ".tl-logo-navy,.tl-logo-blue{fill:none;stroke-width:2.6;stroke-linecap:round}"
            + ".tl-logo-navy{stroke:#18202E}.tl-logo-blue{stroke:#1A6BF5}"
            + ".tl-logo-ring{fill:none;stroke:#D5DAE1;stroke-width:2.2}"
            + ".tl-logo-arc{fill:none;stroke:#1A6BF5;stroke-width:2.2}"
            + ".tl-logo-iris{fill:#2B3445}.tl-logo-pupil{fill:#0B1018}.tl-logo-glint{fill:#FFFFFF}"
            + "</style>" + SHAPES + "</svg>";

    /** Base64 keeps the data URI free of characters that would need escaping inside an attribute. */
    static final String FAVICON_DATA_URI = "data:image/svg+xml;base64,"
            + Base64.getEncoder().encodeToString(FAVICON_SVG.getBytes(StandardCharsets.UTF_8));

    static final String FAVICON_LINK = "<link rel=\"icon\" type=\"image/svg+xml\" href=\"" + FAVICON_DATA_URI + "\">";

    private ReportBranding() {}

    /** Logo and wordmark; a link to {@code href} when one is given (the suite report in a bundle). */
    static String brand() {
        return "<span class=\"tl-brand\">" + LOGO_SVG
                + "<span class=\"tl-wordmark\"><span class=\"tl-word-test\">Test</span> <span class=\"tl-word-lens\">Lens</span></span></span>";
    }
}
