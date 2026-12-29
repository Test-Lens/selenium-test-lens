package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * States in the report that the network capture a session asked for was not available. Without it an empty network
 * section reads as "no requests failed", which a session without capture cannot show.
 */
final class NetworkCaptureNotice {
    final boolean lost;
    final String requested;
    final String status;
    final String availability;
    final String category;
    final String stage;
    final String listener;
    final String attempts;
    final String detectedBy;
    final String message;
    final String cause;
    final Duration offset;

    private NetworkCaptureNotice(boolean lost, TraceEvent event, Instant sessionStart) {
        this.lost = lost;
        this.requested = attribute(event, "requestedMode");
        this.status = attribute(event, "captureStatus");
        this.availability = attribute(event, "availability");
        this.category = attribute(event, "failureCategory");
        this.stage = attribute(event, "initializationStage");
        this.listener = attribute(event, "failedListener");
        this.attempts = attribute(event, "captureStartAttempts");
        this.detectedBy = attribute(event, "lossDetectedBy");
        this.message = event.message() == null || event.message().isBlank() ? event.name() : event.message();
        this.cause = event.failure() == null ? "" : rootCause(event);
        this.offset = sessionStart == null || event.timestamp() == null || event.timestamp().isBefore(sessionStart)
                ? null : Duration.between(sessionStart, event.timestamp());
    }

    /** The state the capture ended in; empty when the session captured the network or never asked for a capture. */
    static Optional<NetworkCaptureNotice> of(UiTestLensSession session) {
        if (session == null) return Optional.empty();
        TraceEvent unavailable = null;
        boolean active = false;
        boolean lost = false;
        for (TraceEvent event : session.events()) {
            String type = StepTimelineModel.uiType(event);
            if (type.equals("NETWORK_DIAGNOSTICS_STOPPED")) {
                // A stop after a loss releases the capture; it does not bring the missing events back.
                if (active) unavailable = null;
                active = false;
                continue;
            }
            if (!type.equals("NETWORK_DIAGNOSTICS_STARTED")) continue;
            String captureStatus = attribute(event, "captureStatus");
            if (captureStatus.equals("FAILED") || captureStatus.equals("UNSUPPORTED")) {
                unavailable = event;
                lost = active;
                active = false;
            } else if (event.status() == TraceStatus.STARTED || captureStatus.equals("STARTED")) {
                if (event.status() == TraceStatus.STARTED) {
                    // A capture that started later replaces an earlier failed start.
                    unavailable = null;
                    active = true;
                }
            }
        }
        if (unavailable == null) return Optional.empty();
        return Optional.of(new NetworkCaptureNotice(lost, unavailable, session.metadata().startedAt()));
    }

    void render(StringBuilder out, String scope) {
        out.append("<section class=\"tl-panel tl-section tl-capture-note\" role=\"note\" id=\"").append(scope)
                .append("tl-network-capture\" data-capture-status=\"").append(escape(status)).append("\"><h2>")
                .append(lost ? "Network capture was lost" : "Network capture unavailable").append("</h2><p>")
                .append(lost
                        // The event marks when the loss was noticed: by a failed event callback, or by the check that
                        // runs before a network wait or assertion and when the capture is stopped.
                        ? "Lens found the capture unavailable" + (offset == null ? ""
                                : " at " + escape("+" + ReportFormat.duration(offset))) + detection()
                                + ". The loss can be older than its detection: requests after the last recorded"
                                + " network event may be missing from this report."
                        : "The capture did not start. Requests made while no capture was running are not in this"
                                + " report, so an empty network section does not show that no request failed.")
                .append("</p><dl class=\"tl-facts\">");
        fact(out, "Requested mode", requested);
        fact(out, "Active mode", "none");
        fact(out, "Status", status);
        fact(out, "Availability policy", availability);
        List<String> reason = new ArrayList<>();
        if (!category.isEmpty()) reason.add(category);
        if (!stage.isEmpty()) reason.add("stage " + stage);
        if (!listener.isEmpty()) reason.add("listener " + listener);
        if (!attempts.isEmpty() && !attempts.equals("0")) reason.add(ReportFormat.plural(parse(attempts), "start attempt", "start attempts"));
        fact(out, "Failure", String.join(" · ", reason));
        fact(out, "Message", message);
        fact(out, "Cause", cause);
        out.append("</dl></section>");
    }

    /** What noticed the loss. Fixed text only: the value of the event selects a sentence and is never printed. */
    private String detection() {
        return switch (detectedBy) {
            case "STOP" -> ", when it stopped the capture. A driver that is quit before Lens finishes the session is"
                    + " found the same way";
            case "WAIT", "ASSERTION" -> ", when it checked the capture before a network wait or assertion";
            case "EVENT" -> ", while it processed a network event";
            default -> "";
        };
    }

    private static void fact(StringBuilder out, String term, String value) {
        if (value == null || value.isEmpty()) return;
        out.append("<dt>").append(escape(term)).append("</dt><dd>").append(escape(value)).append("</dd>");
    }

    /** The innermost recorded exception: for a wrapped BiDi failure that is the command that actually failed. */
    private static String rootCause(TraceEvent event) {
        var failure = event.failure();
        String type = failure.rootCause().map(cause -> cause.exceptionType()).orElse(failure.exceptionType());
        String text = failure.rootCause().map(cause -> cause.message()).orElse(failure.message());
        String simple = type == null ? "" : type.substring(type.lastIndexOf('.') + 1);
        if (text == null || text.isBlank() || text.equals(simple)) return simple;
        return simple + ": " + (text.length() <= 300 ? text : text.substring(0, 297) + "...");
    }

    private static int parse(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException invalid) {
            return 1;
        }
    }

    private static String attribute(TraceEvent event, String name) {
        return event.attributes().getOrDefault("metadata." + name, "");
    }

    private static String escape(String value) {
        return ReportFormat.escape(value);
    }
}
