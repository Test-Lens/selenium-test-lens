package io.github.testlens.core.redaction;

/**
 * The result of preparing a request or response body for publication. Content that could not be prepared safely is
 * {@link Outcome#WITHHELD}: it has no text, only the reason.
 *
 * @since 0.8.0
 */
public final class PayloadRedaction {
    /**
     * What happened to the content.
     *
     * @since 0.8.0
     */
    public enum Outcome {
        /** No rule matched; the text is the content. */
        UNCHANGED,
        /** At least one value was masked. */
        REDACTED,
        /** The content must not be published. */
        WITHHELD
    }

    /**
     * How the content was read.
     *
     * @since 0.8.0
     */
    public enum Format { JSON, FORM, TEXT }

    private final Outcome outcome;
    private final Format format;
    private final String text;
    private final String reason;

    private PayloadRedaction(Outcome outcome, Format format, String text, String reason) {
        this.outcome = outcome;
        this.format = format;
        this.text = text;
        this.reason = reason;
    }

    static PayloadRedaction of(String original, String safe, Format format) {
        return new PayloadRedaction(original.equals(safe) ? Outcome.UNCHANGED : Outcome.REDACTED, format, safe, "");
    }

    static PayloadRedaction withheld(Format format, String reason) {
        return new PayloadRedaction(Outcome.WITHHELD, format, "", reason);
    }

    public Outcome outcome() {
        return outcome;
    }

    public Format format() {
        return format;
    }

    /** The text that may be published; empty when the content is withheld. */
    public String text() {
        return text;
    }

    /** Why the content is withheld; empty otherwise. It never quotes the content. */
    public String reason() {
        return reason;
    }

    public boolean withheld() {
        return outcome == Outcome.WITHHELD;
    }

    @Override
    public String toString() {
        return "PayloadRedaction[" + outcome + ", " + format + (reason.isEmpty() ? "" : ", " + reason) + "]";
    }
}
