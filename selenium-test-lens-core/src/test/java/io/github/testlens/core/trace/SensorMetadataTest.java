package io.github.testlens.core.trace;

import io.github.testlens.core.redaction.RedactionPolicy;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class SensorMetadataTest {
    @Test
    void absentEnvironmentStaysAbsentEvenWhenItsKeyIsSensitive() {
        UiTestLensSession session = UiTestLensSession.start("safe", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.builder().sensitiveKey("environment").build());
        session.markSensor(SensorMetadata.builder("contact-chat", "Contact page chat").build());
        assertEquals("", session.sensor().orElseThrow().environment());
        assertEquals("", session.metadata().environment());
        assertFalse(session.exportJson().contains("\"environment\":"));
    }

    @Test
    void buildsTrimmedMetadataAndIndependentImmutableSnapshots() {
        var builder = SensorMetadata.builder("  checkout:v1._-  ", "  Checkout availability  ")
                .category("  smoke  ").description("  First line\r\nSecond\tline  ")
                .environment("  staging  ");
        SensorMetadata first = builder.build();
        builder.category("other").environment("production");

        assertEquals("checkout:v1._-", first.id());
        assertEquals("Checkout availability", first.name());
        assertEquals("smoke", first.category());
        assertEquals("First line\r\nSecond\tline", first.description());
        assertEquals("staging", first.environment());
        assertEquals("other", builder.build().category());
    }

    @Test
    void optionalNullOrBlankValuesBecomeEmptyStrings() {
        for (String optional : new String[]{null, "", " \t\r\n "}) {
            SensorMetadata sensor = SensorMetadata.builder("a", "Availability")
                    .category(optional).description(optional).environment(optional).build();
            assertEquals("", sensor.category());
            assertEquals("", sensor.description());
            assertEquals("", sensor.environment());
        }
    }

    @Test
    void validatesRequiredIdentityAndAsciiIdAlphabet() {
        for (String id : new String[]{null, "", "  ", ".a", "-a", "_a", ":a", "a b", "a/b", "a@b", "ż", "a\nb"}) {
            assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder(id, "Name").build());
        }
        for (String name : new String[]{null, "", " \t\n "}) {
            assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", name).build());
        }
        assertEquals("9", SensorMetadata.builder("9", "Name").build().id());
        assertEquals("Nazwa żółć", SensorMetadata.builder("a", "Nazwa żółć").build().name());
    }

    @Test
    void acceptsLengthLimitsAndRejectsValuesBeyondThem() {
        SensorMetadata boundary = SensorMetadata.builder("a".repeat(128), "n".repeat(256))
                .category("c".repeat(128)).environment("e".repeat(128)).description("d".repeat(2048)).build();
        assertEquals(128, boundary.id().length());
        assertEquals(256, boundary.name().length());
        assertEquals(128, boundary.category().length());
        assertEquals(128, boundary.environment().length());
        assertEquals(2048, boundary.description().length());
        assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a".repeat(129), "Name").build());
        assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "n".repeat(257)).build());
        assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "Name").category("c".repeat(129)).build());
        assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "Name").environment("e".repeat(129)).build());
        assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "Name").description("d".repeat(2049)).build());
    }

    @Test
    void rejectsEmbeddedControlsExceptDescriptionLineBreaksAndTabs() {
        for (char control : new char[]{'\u0000', '\u0001', '\t', '\r', '\n', '\u007f', '\u0085', '\u009f'}) {
            String value = "before" + control + "after";
            assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", value).build());
            assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "Name").category(value).build());
            assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "Name").environment(value).build());
            if (control != '\r' && control != '\n' && control != '\t') {
                assertThrows(IllegalArgumentException.class, () -> SensorMetadata.builder("a", "Name").description(value).build());
            }
        }
    }

    @Test
    void markingOnlyChangesMetadataAndOmitsAbsentOptionalLabels() {
        UiTestLensSession session = UiTestLensSession.start("ordinary test");
        assertTrue(session.sensor().isEmpty());
        assertFalse(session.exportJson().contains("testlens.sensor."));
        TraceMetadata before = session.metadata();
        var events = session.events();
        var artifacts = session.artifacts();

        session.markSensor(SensorMetadata.builder("checkout", "Checkout").build());

        assertEquals(before.sessionId(), session.id());
        assertEquals(before.name(), session.metadata().name());
        assertEquals(before.status(), session.metadata().status());
        assertEquals(before.startedAt(), session.metadata().startedAt());
        assertEquals(before.finishedAt(), session.metadata().finishedAt());
        assertEquals(events, session.events());
        assertEquals(artifacts, session.artifacts());
        assertEquals("checkout", session.sensor().orElseThrow().id());
        Map<String, String> labels = session.metadata().labels();
        assertEquals("checkout", labels.get("testlens.sensor.id"));
        assertEquals("Checkout", labels.get("testlens.sensor.name"));
        assertFalse(labels.containsKey("testlens.sensor.category"));
        assertFalse(labels.containsKey("testlens.sensor.description"));
        assertFalse(labels.containsKey("testlens.sensor.environment"));
        assertEquals("", session.metadata().environment());
        assertFalse(session.exportJson().contains("testlens.sensor.category"));
        assertFalse(session.exportJson().contains("testlens.sensor.description"));
        assertFalse(session.exportJson().contains("testlens.sensor.environment"));
        assertThrows(UnsupportedOperationException.class, () -> labels.put("testlens.sensor.id", "changed"));
    }

    @Test
    void rejectsNullAndRepeatedMarkWithoutChangingTheOriginalSensor() {
        UiTestLensSession session = UiTestLensSession.start("sensor");
        assertThrows(IllegalArgumentException.class, () -> session.markSensor(null));
        assertTrue(session.sensor().isEmpty());
        session.markSensor(SensorMetadata.builder("first", "First").build());
        assertThrows(IllegalStateException.class,
                () -> session.markSensor(SensorMetadata.builder("second", "Second").build()));
        assertEquals("first", session.sensor().orElseThrow().id());
    }

    @Test
    void metadataSurvivesEveryTerminalOutcomeAndLateMarkIsRejected() {
        for (TraceStatus outcome : List.of(TraceStatus.PASSED, TraceStatus.FAILED, TraceStatus.SKIPPED)) {
            UiTestLensSession session = UiTestLensSession.start("sensor");
            session.markSensor(SensorMetadata.builder("checkout", "Checkout").environment("staging").build());
            finish(session, outcome);
            assertEquals(outcome, session.metadata().status());
            assertEquals("checkout", session.sensor().orElseThrow().id());
            assertEquals("staging", session.metadata().environment());
            assertThrows(IllegalStateException.class,
                    () -> session.markSensor(SensorMetadata.builder("late", "Late").build()));

            UiTestLensSession ordinary = UiTestLensSession.start("ordinary");
            finish(ordinary, outcome);
            assertThrows(IllegalStateException.class,
                    () -> ordinary.markSensor(SensorMetadata.builder("late", "Late").build()));
            assertTrue(ordinary.sensor().isEmpty());
        }
    }

    @Test
    void redactsEveryFieldBeforeStorageAndLeavesCallerObjectUnchanged() {
        String secret = "sensor-canary-5821";
        SensorMetadata original = SensorMetadata.builder(secret, "Name " + secret)
                .category("Category " + secret).description("Description " + secret)
                .environment("Environment " + secret).build();
        UiTestLensSession session = UiTestLensSession.start("safe", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.builder().secret(secret).build());
        session.markSensor(original);
        SensorMetadata safe = session.sensor().orElseThrow();
        assertEquals("[REDACTED]", safe.id());
        assertEquals("Name [REDACTED]", safe.name());
        assertEquals("Category [REDACTED]", safe.category());
        assertEquals("Description [REDACTED]", safe.description());
        assertEquals("Environment [REDACTED]", safe.environment());
        assertEquals(secret, original.id());
        assertEquals("Name " + secret, original.name());
        assertEquals("Category " + secret, original.category());
        assertEquals("Description " + secret, original.description());
        assertEquals("Environment " + secret, original.environment());
        assertFalse(session.metadata().labels().toString().contains(secret));
        assertFalse(session.metadata().environment().contains(secret));
        assertFalse(session.exportJson().contains(secret));
        assertFalse(session.exportHtml().contains(secret));
    }

    @Test
    void appliesConfiguredSensitiveKeysToAllFiveFields() {
        var policy = RedactionPolicy.builder();
        for (String key : List.of("id", "name", "category", "description", "environment")) {
            policy.sensitiveKey(key);
        }
        UiTestLensSession session = UiTestLensSession.start("safe", RetryOutcomePolicy.REPORT_ONLY, 0, policy.build());
        session.markSensor(SensorMetadata.builder("checkout", "Checkout").category("smoke")
                .description("Availability").environment("staging").build());
        SensorMetadata safe = session.sensor().orElseThrow();
        assertEquals(List.of("[REDACTED]", "[REDACTED]", "[REDACTED]", "[REDACTED]", "[REDACTED]"),
                List.of(safe.id(), safe.name(), safe.category(), safe.description(), safe.environment()));
        assertEquals("[REDACTED]", session.metadata().labels().get("testlens.sensor.id"));
        assertFalse(session.exportJson().contains("checkout"));
        assertFalse(session.exportHtml().contains("staging"));
    }

    @Test
    void disabledRedactionPreservesValues() {
        UiTestLensSession session = UiTestLensSession.start("safe", RetryOutcomePolicy.REPORT_ONLY, 0,
                RedactionPolicy.disabled());
        session.markSensor(SensorMetadata.builder("checkout", "password=example")
                .description("token=example").build());
        assertEquals("password=example", session.sensor().orElseThrow().name());
        assertEquals("token=example", session.sensor().orElseThrow().description());
    }

    @Test
    void exportsThroughExistingMetadataWithoutChangingSchemaAndEscapesHtml() {
        UiTestLensSession session = UiTestLensSession.start("session");
        session.markSensor(SensorMetadata.builder("checkout:v1", "Checkout \"<available>\"")
                .category("smoke").description("First\nSecond").environment("staging").build());
        String json = session.exportJson();
        assertTrue(json.contains("\"schemaVersion\":\"1.0\""));
        String labels = "\"labels\":{\"testlens.sensor.category\":\"smoke\","
                + "\"testlens.sensor.description\":\"First\\nSecond\",\"testlens.sensor.id\":\"checkout:v1\","
                + "\"testlens.sensor.name\":\"Checkout \\\"<available>\\\"\"}";
        assertEquals(2, occurrences(json, labels), "Session and metadata must expose the same existing labels");
        assertEquals(2, occurrences(json, "\"environment\":\"staging\""));
        assertFalse(json.contains("\"sensor\":"));
        String html = session.exportHtml();
        assertTrue(html.contains("checkout:v1"));
        assertTrue(html.contains("testlens.sensor.name"));
        assertTrue(html.contains("&lt;available&gt;"));
        assertFalse(html.contains("<available>"));
        assertTrue(html.contains("staging"));
    }

    @Test
    void simultaneousSessionsKeepDistinctSensorMetadata() throws Exception {
        var executor = Executors.newFixedThreadPool(2);
        var release = new CountDownLatch(1);
        UiTestLensSession first = UiTestLensSession.start("first");
        UiTestLensSession second = UiTestLensSession.start("second");
        try {
            var a = executor.submit(() -> { await(release); first.markSensor(SensorMetadata.builder("first", "First").build()); });
            var b = executor.submit(() -> { await(release); second.markSensor(SensorMetadata.builder("second", "Second").build()); });
            release.countDown();
            a.get(5, TimeUnit.SECONDS);
            b.get(5, TimeUnit.SECONDS);
            assertEquals("first", first.sensor().orElseThrow().id());
            assertEquals("second", second.sensor().orElseThrow().id());
            assertTrue(UiTestLensSession.start("third").sensor().isEmpty());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    @Test
    void racingMarkAndFinishHasOneConsistentOutcome() throws Exception {
        UiTestLensSession session = UiTestLensSession.start("race");
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var release = new CountDownLatch(1);
        try {
            var mark = executor.submit(() -> {
                ready.countDown(); await(release);
                try {
                    session.markSensor(SensorMetadata.builder("checkout", "Checkout").build());
                    return true;
                } catch (IllegalStateException terminalWon) {
                    return false;
                }
            });
            var finish = executor.submit(() -> { ready.countDown(); await(release); session.finishPassed(); });
            assertTrue(ready.await(5, TimeUnit.SECONDS));
            release.countDown();
            boolean marked = mark.get(5, TimeUnit.SECONDS);
            finish.get(5, TimeUnit.SECONDS);
            assertEquals(TraceStatus.PASSED, session.metadata().status());
            assertEquals(marked, session.sensor().isPresent());
            assertEquals(marked, session.metadata().labels().containsKey("testlens.sensor.id"));
            assertEquals(1, session.events().stream().filter(e -> e.type() == TraceEventType.SESSION_FINISHED).count());
        } finally {
            release.countDown();
            executor.shutdownNow();
        }
    }

    private static void finish(UiTestLensSession session, TraceStatus status) {
        switch (status) {
            case PASSED -> session.finishPassed();
            case FAILED -> session.finishFailed(new IllegalStateException("application failure"));
            case SKIPPED -> session.finishSkipped("not available");
            default -> throw new AssertionError(status);
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("Concurrent test timed out");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }

    private static int occurrences(String text, String value) {
        int count = 0;
        for (int at = 0; (at = text.indexOf(value, at)) >= 0; at += value.length()) count++;
        return count;
    }
}
