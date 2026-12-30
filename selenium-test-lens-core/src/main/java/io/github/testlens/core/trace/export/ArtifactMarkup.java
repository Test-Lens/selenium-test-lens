package io.github.testlens.core.trace.export;

import static io.github.testlens.core.trace.export.TraceHtmlEscaper.escape;

import java.util.ArrayList;
import java.util.List;

/**
 * Markup for evidence. A file is linked or shown only when {@link ReportArtifacts} verified it; otherwise the
 * artifact is rendered as a status with its reason, never as a link.
 */
final class ArtifactMarkup {
    private ArtifactMarkup() {}

    /** What a screenshot was taken for, in words a reader can match to the failure. */
    static String purposeLabel(ReportArtifacts.Entry entry) {
        String purpose = entry.artifact().purpose();
        if (purpose.equals("failure-diagnostic") || !purpose.equals("failure-clean")
                && StepTimelineModel.isFailureScreenshot(entry.artifact())
                && !StepTimelineModel.isCleanFailureScreenshot(entry.artifact())) {
            return "At failure, with the Test Lens HUD";
        }
        if (purpose.equals("failure-clean") || StepTimelineModel.isCleanFailureScreenshot(entry.artifact())) {
            return "At failure, without the Test Lens HUD";
        }
        if (purpose.equals("failed-step") || purpose.equals("step-failure")) return "At step failure";
        return purpose.isEmpty() ? "Captured by the test" : purpose;
    }

    /** Test and attempt the artifact belongs to, so a screenshot cannot be mistaken for another run's. */
    static String ownerLabel(ReportArtifacts.Entry entry) {
        List<String> parts = new ArrayList<>();
        if (!entry.sessionName().isBlank()) parts.add(entry.sessionName());
        if (!entry.attempt().isBlank()) parts.add("attempt " + entry.attempt());
        return String.join(" · ", parts);
    }

    static String sizeLabel(long bytes) {
        if (bytes < 0) return "";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1024.0d);
        return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0d * 1024.0d));
    }

    /**
     * A screenshot with a thumbnail that zooms, a link to the full image and its test, attempt and purpose; or its
     * status and reason when the file is not available.
     */
    static void figure(StringBuilder out, ReportArtifacts.Entry entry, boolean preview, String extraClass) {
        String name = entry.artifact().name();
        String purpose = purposeLabel(entry);
        String owner = ownerLabel(entry);
        out.append("<figure class=\"tl-figure").append(extraClass == null || extraClass.isEmpty() ? "" : " " + extraClass)
                .append("\" data-artifact-id=\"").append(escape(entry.artifact().id())).append("\">");
        if (entry.linkable() && entry.image() && preview) {
            String alt = "Screenshot: " + name + " (" + purpose + ")";
            if (entry.embedded()) {
                out.append("<button type=\"button\" class=\"tl-zoom\" data-zoom aria-label=\"")
                        .append(escape("Zoom screenshot " + name)).append("\"><img src=\"").append(escape(entry.href()))
                        .append("\" alt=\"").append(escape(alt)).append("\" loading=\"lazy\"></button>");
            } else {
                out.append("<a class=\"tl-zoom\" data-zoom href=\"").append(escape(entry.href())).append("\"><img src=\"")
                        .append(escape(entry.href())).append("\" alt=\"").append(escape(alt)).append("\" loading=\"lazy\"></a>");
            }
        } else if (!entry.linkable()) {
            out.append("<p class=\"tl-artifact-missing\">").append(status(entry)).append("</p>");
        }
        String note = entry.artifact().statusReason();
        if (entry.linkable() && !note.isBlank()) {
            out.append("<p class=\"tl-artifact-missing\"><span class=\"tl-artifact-reason\">").append(escape(note)).append("</span></p>");
        }
        out.append("<figcaption><strong>").append(escape(name)).append("</strong><span>").append(escape(purpose));
        if (!owner.isEmpty()) out.append(" &middot; ").append(escape(owner));
        String size = sizeLabel(entry.sizeBytes());
        if (!size.isEmpty()) out.append(" &middot; ").append(escape(size));
        out.append("</span>");
        if (entry.linkable() && !entry.embedded()) {
            out.append("<a class=\"tl-full\" href=\"").append(escape(entry.href())).append("\">Open full image</a>");
        }
        out.append("</figcaption></figure>");
    }

    /** {@code <status pill> reason} for an artifact that cannot be linked. */
    static String status(ReportArtifacts.Entry entry) {
        boolean bad = entry.status() != io.github.testlens.core.trace.TraceArtifactStatus.CAPTURED
                && entry.status() != io.github.testlens.core.trace.TraceArtifactStatus.SKIPPED_BY_CONFIGURATION;
        StringBuilder out = new StringBuilder();
        out.append("<span class=\"tl-ev-status ").append(bad ? "failed" : "off").append("\" data-artifact-status=\"")
                .append(entry.status().name()).append("\">").append(escape(entry.statusLabel())).append("</span>");
        if (!entry.reason().isBlank()) out.append(" <span class=\"tl-artifact-reason\">").append(escape(entry.reason())).append("</span>");
        return out.toString();
    }

    /** A named link to a verified file, or the name with its status. Never a link to an unverified file. */
    static String link(ReportArtifacts.Entry entry) {
        String label = entry.artifact().name();
        if (entry.linkable() && !entry.embedded()) {
            String note = entry.artifact().statusReason();
            return "<a href=\"" + escape(entry.href()) + "\">" + escape(label) + "</a>"
                    + (note.isBlank() ? "" : " <span class=\"tl-artifact-reason\">" + escape(note) + "</span>");
        }
        if (entry.linkable()) return "<span>" + escape(label) + "</span> <span class=\"tl-ev-status captured\">Embedded</span>";
        return "<span>" + escape(label) + "</span> " + status(entry);
    }
}
