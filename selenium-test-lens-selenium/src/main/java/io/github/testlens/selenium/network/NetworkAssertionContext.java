package io.github.testlens.selenium.network;

import io.github.testlens.core.redaction.PayloadRedaction;
import io.github.testlens.core.redaction.PayloadRedactionRules;
import io.github.testlens.core.redaction.RedactionPolicy;

import java.util.List;
import java.util.function.BiConsumer;

/** What an assertion on an observed exchange needs to report its outcome without quoting protected content. */
final class NetworkAssertionContext {
    static final String WITHHELD = "(value withheld)";
    private static final int MAX_SHOWN = 200;
    private final RedactionPolicy policy;
    private final PayloadRedactionRules rules;
    private final String subject;
    private final BiConsumer<Boolean, String> log;

    NetworkAssertionContext(RedactionPolicy policy, PayloadRedactionRules rules, String subject,
                            BiConsumer<Boolean, String> log) {
        this.policy = policy == null ? RedactionPolicy.defaults() : policy;
        this.rules = rules == null ? PayloadRedactionRules.defaults() : rules;
        this.subject = subject == null ? "" : subject;
        this.log = log == null ? (passed, message) -> { } : log;
    }

    /** The exchange in words, such as {@code POST /api/orders}; already safe to publish. */
    String subject() {
        return subject;
    }

    void passed(String message) {
        log.accept(true, message);
    }

    NetworkAssertionError failed(String message) {
        log.accept(false, message);
        return new NetworkAssertionError(message, null);
    }

    /** The text of a whole document as it may be published, or {@code null} when it must not be. */
    String publishable(String content, String contentType) {
        PayloadRedaction redaction = policy.redactPayload(content, contentType, rules);
        return redaction.withheld() ? null : redaction.text();
    }

    /**
     * A value as it may appear in a message: the value itself when no rule protects the field it stands in, the
     * replacement of the policy when a rule masks it, and {@link #WITHHELD} when that cannot be decided safely.
     */
    String shown(List<JsonDocument.Step> steps, Object value) {
        StringBuilder document = new StringBuilder();
        int closing = 0;
        StringBuilder tail = new StringBuilder();
        for (JsonDocument.Step step : steps) {
            if (step.isIndex()) {
                document.append('[');
                tail.insert(0, ']');
            } else {
                document.append('{');
                JsonDocument.quote(document, step.name());
                document.append(':');
                tail.insert(0, '}');
            }
            closing++;
        }
        document.append(JsonDocument.write(value)).append(tail);
        String safe = publishable(document.toString(), "application/json");
        if (safe == null) return WITHHELD;
        try {
            Object current = JsonDocument.parse(safe);
            for (int i = 0; i < closing; i++) {
                JsonDocument.Step step = steps.get(i);
                if (step.isIndex()) {
                    if (!(current instanceof List<?> list) || list.isEmpty()) return policy.replacement();
                    current = list.get(0);
                } else {
                    if (!(current instanceof java.util.Map<?, ?> map) || !map.containsKey(step.name())) {
                        return policy.replacement();
                    }
                    current = map.get(step.name());
                }
            }
            String text = JsonDocument.write(current);
            return text.length() <= MAX_SHOWN ? text : text.substring(0, MAX_SHOWN) + "...";
        } catch (IllegalArgumentException failure) {
            return WITHHELD;
        }
    }
}
