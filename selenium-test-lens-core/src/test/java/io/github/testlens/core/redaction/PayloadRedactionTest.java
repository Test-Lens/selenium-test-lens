package io.github.testlens.core.redaction;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PayloadRedactionTest {
    private static final RedactionPolicy POLICY = RedactionPolicy.defaults();
    private static final String JSON = "application/json; charset=utf-8";

    @Test
    void businessFieldsStayAndTheDocumentIsNotReformatted() {
        String body = "{\"result\":\"OK\", \"validationErrors\":[],\n \"operationReference\":\"example-reference\",\"count\":3,\"done\":true}";
        PayloadRedaction result = POLICY.redactPayload(body, JSON, null);
        assertEquals(PayloadRedaction.Outcome.UNCHANGED, result.outcome());
        assertEquals(PayloadRedaction.Format.JSON, result.format());
        assertEquals(body, result.text());
    }

    @Test
    void secretsAndPersonalDataAreMaskedAtAnyDepth() {
        String body = "{\"customer\":{\"email\":\"jan.kowalski@example.com\",\"phoneNumber\":\"+48 600 700 800\","
                + "\"pesel\":90010112345,\"billing_address\":{\"street\":\"Polna 1\",\"city\":\"Lublin\"}},"
                + "\"password\":\"hunter2-secret\",\"session\":{\"token\":\"tok-123456\"},"
                + "\"items\":[{\"note\":\"call 600700800 or mail anna@example.org\",\"iban\":\"PL61109010140000071219812874\"},"
                + "{\"note\":\"PL61 1090 1014 0000 0712 1981 2874\",\"ref\":1767188400000}],"
                + "\"authorizationHeader\":\"Bearer abc.def.ghi-jkl\",\"result\":\"OK\"}";
        PayloadRedaction result = POLICY.redactPayload(body, JSON, PayloadRedactionRules.defaults());
        assertEquals(PayloadRedaction.Outcome.REDACTED, result.outcome());
        String text = result.text();
        for (String secret : new String[] {"jan.kowalski", "600 700 800", "90010112345", "Polna", "Lublin", "hunter2",
                "tok-123456", "600700800", "anna@example.org", "PL61109010140000071219812874", "1090 1014",
                "1767188400000", "abc.def.ghi-jkl"}) {
            assertFalse(text.contains(secret), secret + " in " + text);
        }
        assertTrue(text.contains("\"result\":\"OK\""), text);
        assertTrue(text.contains("\"billing_address\":\"[REDACTED]\""), text);
        assertTrue(text.contains("\"pesel\":\"[REDACTED]\""), text);
    }

    @Test
    void denyRulesByNameAndPathAndValuePattern() {
        PayloadRedactionRules rules = PayloadRedactionRules.builder()
                .maskField("Internal_Note").maskJsonPath("$.order.lines[0].owner", "meta.trace")
                .maskValuesMatching("ORD-\\d+").build();
        String body = "{\"internalNote\":\"x\",\"order\":{\"lines\":[{\"owner\":\"A\",\"sku\":\"S1\"},{\"owner\":\"B\",\"sku\":\"ORD-77\"}]},"
                + "\"meta\":{\"trace\":{\"a\":1},\"kept\":\"see ORD-12 now\"},\"owner\":\"top\"}";
        String text = POLICY.redactPayload(body, JSON, rules).text();
        assertEquals("{\"internalNote\":\"[REDACTED]\",\"order\":{\"lines\":[{\"owner\":\"[REDACTED]\",\"sku\":\"S1\"},"
                + "{\"owner\":\"[REDACTED]\",\"sku\":\"[REDACTED]\"}]},\"meta\":{\"trace\":\"[REDACTED]\",\"kept\":\"see [REDACTED] now\"},"
                + "\"owner\":\"top\"}", text);
    }

    @Test
    void allowRulesExemptFieldsButNeverSecrets() {
        PayloadRedactionRules rules = PayloadRedactionRules.builder()
                .allowField("createdAt", "contactEmail", "token").allowJsonPath("$.shop.address").build();
        String body = "{\"createdAt\":1767188400000,\"contactEmail\":\"shop@example.com\",\"token\":\"tok-1\","
                + "\"shop\":{\"address\":{\"street\":\"Rynek 1\",\"password\":\"p\"}},\"address\":\"private\"}";
        String text = POLICY.redactPayload(body, JSON, rules).text();
        assertEquals("{\"createdAt\":1767188400000,\"contactEmail\":\"shop@example.com\",\"token\":\"[REDACTED]\","
                + "\"shop\":{\"address\":{\"street\":\"Rynek 1\",\"password\":\"[REDACTED]\"}},\"address\":\"[REDACTED]\"}", text);
    }

    @Test
    void allowListOnlyPublishesNothingElse() {
        PayloadRedactionRules rules = PayloadRedactionRules.builder().allowListOnly(true)
                .allowField("result").allowJsonPath("$.errors[*].code").build();
        String body = "{\"result\":\"REJECTED\",\"errors\":[{\"code\":\"E1\",\"detail\":\"limit 5\"}],\"n\":1,\"ok\":false,\"x\":null}";
        String text = POLICY.redactPayload(body, JSON, rules).text();
        assertEquals("{\"result\":\"REJECTED\",\"errors\":[{\"code\":\"E1\",\"detail\":\"[REDACTED]\"}],\"n\":\"[REDACTED]\","
                + "\"ok\":\"[REDACTED]\",\"x\":\"[REDACTED]\"}", text);
        PayloadRedaction plain = POLICY.redactPayload("free text", "text/plain", rules);
        assertTrue(plain.withheld());
        assertEquals("", plain.text());
    }

    @Test
    void jsonInsideAStringIsReadByField() {
        String body = "{\"payload\":\"{\\\"email\\\":\\\"a@example.com\\\",\\\"result\\\":\\\"OK\\\"}\"}";
        String text = POLICY.redactPayload(body, JSON, null).text();
        assertFalse(text.contains("a@example.com"), text);
        assertTrue(text.contains("result"), text);
    }

    @Test
    void formContentIsReadByField() {
        String body = "user_email=jan%40example.com&password=p%26x&q=buty+zimowe&ref=ORD-9&empty=&flag";
        PayloadRedactionRules rules = PayloadRedactionRules.builder().maskValuesMatching("ORD-\\d+").build();
        PayloadRedaction result = POLICY.redactPayload(body, "application/x-www-form-urlencoded", rules);
        assertEquals(PayloadRedaction.Format.FORM, result.format());
        assertEquals("user_email=%5BREDACTED%5D&password=%5BREDACTED%5D&q=buty+zimowe&ref=%5BREDACTED%5D&empty=&flag",
                result.text());
    }

    @Test
    void textKeepsCentralRulesAndValuePatterns() {
        PayloadRedaction result = POLICY.redactPayload("Authorization: Bearer abc.def.ghi\nwrite to jan@example.com",
                "text/plain", null);
        assertEquals(PayloadRedaction.Outcome.REDACTED, result.outcome());
        assertFalse(result.text().contains("abc.def.ghi") || result.text().contains("jan@example.com"), result.text());
        assertEquals(PayloadRedaction.Outcome.UNCHANGED, POLICY.redactPayload("pong", "text/plain", null).outcome());
    }

    @Test
    void failsClosed() {
        PayloadRedaction invalid = POLICY.redactPayload("{\"email\":\"a@example.com\"", JSON, null);
        assertTrue(invalid.withheld());
        assertEquals("", invalid.text());
        assertFalse(invalid.reason().contains("example.com") || invalid.toString().contains("example.com"));
        assertTrue(RedactionPolicy.disabled().redactPayload("{\"a\":1}", JSON, null).withheld());
        assertTrue(POLICY.redactPayload(null, JSON, null).withheld());
        String deep = "[".repeat(5000) + "]".repeat(5000);
        assertTrue(POLICY.redactPayload(deep, JSON, null).withheld());
        // Undeclared content that only looks like a document is still text, not a failure.
        assertEquals(PayloadRedaction.Format.TEXT, POLICY.redactPayload("{not json", "text/plain", null).format());
    }

    @Test
    void contentWithFieldsThatIsNotDeclaredAsJsonGetsFieldRulesOrIsWithheld() {
        RedactionPolicy policy = RedactionPolicy.defaults();
        // One document a line.
        PayloadRedaction lines = policy.redactPayload(
                "{\"surname\":\"Nowak\",\"sku\":\"S-1\"}\n\n{\"surname\":\"Kowalska\",\"sku\":\"S-2\"}\n", "text/plain", null);
        assertEquals(PayloadRedaction.Outcome.REDACTED, lines.outcome());
        assertFalse(lines.text().contains("Nowak") || lines.text().contains("Kowalska"), lines.text());
        assertTrue(lines.text().contains("S-1") && lines.text().contains("S-2") && lines.text().endsWith("}\n"), lines.text());
        // Text that begins like JSON and cannot be read has fields that cannot be told apart.
        PayloadRedaction broken = policy.redactPayload("{\"surname\":\"Nowak\",\"note\":", "text/plain", null);
        assertTrue(broken.withheld());
        assertEquals("", broken.text());
        assertTrue(policy.redactPayload("{\"surname\":\"Nowak\"}\nnot json", "text/plain", null).withheld());
        // Ordinary text is still text.
        assertEquals(PayloadRedaction.Outcome.UNCHANGED, policy.redactPayload("service: up", "text/plain", null).outcome());
        // JSON inside a form value.
        PayloadRedaction form = policy.redactPayload("data=%7B%22surname%22%3A%22Nowak%22%2C%22sku%22%3A%22S-1%22%7D&page=2",
                "application/x-www-form-urlencoded", null);
        assertFalse(form.text().contains("Nowak"), form.text());
        assertTrue(form.text().contains("S-1") && form.text().contains("page=2"), form.text());
        PayloadRedaction brokenForm = policy.redactPayload("data=%7B%22surname%22%3A%22Nowak%22&page=2",
                "application/x-www-form-urlencoded", null);
        assertFalse(brokenForm.text().contains("Nowak"), brokenForm.text());
        assertTrue(brokenForm.text().contains("page=2"), brokenForm.text());
    }

    @Test
    void pathsAreValidated() {
        assertEquals("$.a[].b", PayloadRedactionRules.normalizePath("$.a[3].b"));
        assertEquals("$.a[].b", PayloadRedactionRules.normalizePath("a[*].b"));
        assertThrows(IllegalArgumentException.class, () -> PayloadRedactionRules.builder().maskJsonPath("$..email"));
        assertThrows(IllegalArgumentException.class, () -> PayloadRedactionRules.builder().maskJsonPath("$"));
        assertThrows(IllegalArgumentException.class, () -> PayloadRedactionRules.builder().maskField(" "));
    }
}
