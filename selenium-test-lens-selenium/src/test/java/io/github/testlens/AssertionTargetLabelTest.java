package io.github.testlens;

import io.github.testlens.core.OverlayLogger;
import io.github.testlens.core.logging.InMemoryLogSink;
import io.github.testlens.core.logging.UiTestLensLogger;
import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.*;
import io.github.testlens.selenium.assertions.*;
import io.github.testlens.selenium.locator.UiLocator;
import io.github.testlens.selenium.locator.UiLocatorOptions;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.*;

import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class AssertionTargetLabelTest {
    @Test void explicitUserLabelIsRecordedOnAssertionStartAndSuccess() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        UiTestLensSession session = lens.startSession("assertion target");
        var locator = lens.locator(By.id("status"), "  Save status  ");
        locator.expect(options()).toBeVisible();
        assertTarget(session, locator, "Save status", "EXPLICIT_USER", 2);
        assertTrue(session.sensorDiagnostics().isEmpty(), "ordinary sessions also retain assertion targets");
    }

    @Test void pollingPreservesLabelAndOperationIdentityAcrossAllPhases() {
        Fixture fixture = new Fixture();
        fixture.firstText = "Loading";
        TestLens lens = lens(fixture);
        UiTestLensSession session = lens.startSession("polling");
        session.markSensor(SensorMetadata.builder("save", "Save sensor").build());
        var locator = lens.locator(By.id("status"), "Save status");
        var result = locator.expect(options()).toHaveText("Saved");
        assertTrue(result.attempts() >= 2);
        var events = assertionEvents(session);
        assertTrue(events.stream().anyMatch(event -> "ASSERTION_RETRY".equals(event.attributes().get("uiEventType"))));
        assertTarget(session, locator, "Save status", "EXPLICIT_USER", events.size());
        session.finishPassed();
        var diagnostics = session.sensorDiagnostics().orElseThrow();
        assertEquals(2, diagnostics.evidence(SensorDiagnostics.Kind.ASSERTIONS).namedEvents());
        assertTrue(diagnostics.evidence(SensorDiagnostics.Kind.ASSERTION_POLLING).recordedEvents() >= 1);
        assertEquals(0, session.retrySummary().totalRetries());
    }

    @Test void failFastAndTimeoutKeepLabelsAndCaughtFailureAllowsPassedSession() {
        for (boolean failFast : new boolean[]{true, false}) {
            Fixture fixture = new Fixture();
            fixture.missing = true;
            TestLens lens = lens(fixture);
            UiTestLensSession session = lens.startSession("caught assertion");
            var locator = lens.locator(By.id("status"), "Save status");
            var error = assertThrows(UiAssertionError.class, () -> locator.expect(UiAssertionOptions.builder()
                    .timeout(Duration.ofMillis(25)).pollInterval(Duration.ofMillis(1)).failFastOnMissingElement(failFast).build()).toBeVisible());
            assertEquals(failFast ? UiAssertionStatus.FAILED : UiAssertionStatus.TIMED_OUT, error.result().status());
            if (failFast) assertEquals(1, error.result().attempts());
            assertTarget(session, locator, "Save status", "EXPLICIT_USER", assertionEvents(session).size());
            assertEquals(TraceEventType.ASSERTION_FAILED, assertionEvents(session).get(assertionEvents(session).size() - 1).type());
            session.finishPassed();
            assertEquals(TraceStatus.PASSED, session.metadata().status());
        }
    }

    @Test void originalDriverFailureRemainsTheAssertionCause() {
        Fixture fixture = new Fixture();
        fixture.failure = new InvalidSelectorException("invalid fixture selector");
        TestLens lens = lens(fixture);
        UiTestLensSession session = lens.startSession("driver failure");
        var locator = lens.locator(By.id("status"), "Save status");
        var error = assertThrows(UiAssertionError.class, () -> locator.expect(options()).toBeVisible());
        assertSame(fixture.failure, error.getCause());
        assertTarget(session, locator, "Save status", "EXPLICIT_USER", 2);
    }

    @Test void literalLabelsAreNeverParsedAsGeneratedDescriptions() {
        for (String label : List.of("By.id: status", "text: Save (primary)", "Save (By.cssSelector: .x)")) {
            Fixture fixture = new Fixture();
            TestLens lens = lens(fixture);
            UiTestLensSession session = lens.startSession("literal label");
            var locator = lens.locator(By.id("status"), label);
            locator.expect(options()).toHaveText("Saved");
            assertTarget(session, locator, label, "EXPLICIT_USER", 2);
        }
    }

    @Test void unnamedBlankAndSemanticLocatorsNeverInventUserLabels() {
        List<Function<TestLens, UiLocator>> factories = List.of(
                lens -> lens.locator(By.id("status")), lens -> lens.locator(By.id("status"), "   "),
                lens -> lens.getByText("Saved"), lens -> lens.getByTextContaining("Save"),
                lens -> lens.getByPlaceholder("Address"), lens -> lens.getByLabel("Address"),
                lens -> lens.getByAltText("Icon"), lens -> lens.getByRole("button"),
                lens -> lens.getByRole("button", "Address"), lens -> lens.getByTestId("status"));
        for (var factory : factories) {
            Fixture fixture = new Fixture();
            TestLens lens = lens(fixture);
            UiTestLensSession session = lens.startSession("generated label");
            var locator = factory.apply(lens);
            locator.expect(options()).toBeVisible();
            for (var event : assertionEvents(session)) {
                assertTrue(event.attributes().getOrDefault("target.label", "").isBlank(), locator.description());
                assertNotEquals("EXPLICIT_USER", event.attributes().get("target.metadata.labelProvenance"));
                assertEquals(locator.description(), event.attributes().get("metadata.locator"));
            }
        }
    }

    @Test void sameTargetDerivationsInheritOriginalLabelAndDescendantsHaveTheirOwnIdentity() {
        List<Function<UiLocator, UiLocator>> derived = List.of(
                locator -> locator.first(), locator -> locator.last(), locator -> locator.nth(0),
                locator -> locator.filterByText("Saved"), locator -> locator.filterByTextContaining("Save"),
                locator -> locator.filterByAttribute("role", "status"), locator -> locator.filterHas(By.tagName("span")));
        for (var factory : derived) {
            Fixture fixture = new Fixture();
            TestLens lens = lens(fixture);
            UiTestLensSession session = lens.startSession("inherited target");
            var locator = factory.apply(lens.locator(By.id("status"), "Original status"));
            locator.expect(options()).toBeVisible();
            assertTarget(session, locator, "Original status", "INHERITED_USER", 2);
        }
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        var parent = lens.locator(By.id("parent"), "Parent name");
        assertTrue(parent.locator(By.tagName("span")).assertionTarget().label() == null
                || parent.locator(By.tagName("span")).assertionTarget().label().isBlank());
        assertEquals("Child name", parent.locator(By.tagName("span"), "Child name").assertionTarget().label());
        assertEquals("EXPLICIT_USER", parent.locator(By.tagName("span"), "Child name").assertionTarget().metadata().get("labelProvenance"));
        var composed = parent.locator(lens.locator(By.tagName("span"), "Child name"));
        assertEquals("Child name", composed.assertionTarget().label());
        assertEquals("INHERITED_USER", composed.assertionTarget().metadata().get("labelProvenance"));
    }

    @Test void semanticExplicitLabelAndGeneratedFactoryKeepDistinctProvenanceWithoutBrowserReads() {
        Fixture fixture = new Fixture();
        TestLens lens = lens(fixture);
        var session = lens.startSession("semantic explicit label");
        var named = lens.getByText("Saved", " text: Save (By.id: status) ");
        named.expect(options()).toHaveText("Saved");
        assertTarget(session, named, "text: Save (By.id: status)", "EXPLICIT_USER", 2);
        int before = fixture.calls.get();
        var generated = UiLocator.withGeneratedDescription(fixture.driver, By.id("status"), "text: Saved",
                new JsOverlayDebug(fixture.driver), UiLocatorOptions.defaults(), OverlayLogger.noop());
        assertNull(generated.assertionTarget().label());
        assertEquals("GENERATED", generated.assertionTarget().metadata().get("labelProvenance"));
        for (UiLocator semantic : List.of(lens.getByText("Saved"), lens.getByTextContaining("Save"),
                lens.getByPlaceholder("Address"), lens.getByLabel("Address"), lens.getByAltText("Icon"),
                lens.getByRole("button"), lens.getByRole("button", "Address"))) {
            assertNull(semantic.assertionTarget().label());
            assertEquals("GENERATED", semantic.assertionTarget().metadata().get("labelProvenance"));
        }
        assertEquals(before, fixture.calls.get(), "constructing and reading assertion targets must not query Selenium");
    }

    @Test void legacyConstructorUsesNamedLocatorAndNoNamingAddsBrowserCommands() {
        Fixture named = new Fixture();
        Fixture unnamed = new Fixture();
        lens(named).locator(By.id("status"), "Save status").expect(options()).toBeVisible();
        lens(unnamed).locator(By.id("status")).expect(options()).toBeVisible();
        assertEquals(unnamed.calls.get(), named.calls.get());
        var sink = new InMemoryLogSink();
        var logger = OverlayLogger.from(UiTestLensLogger.builder().sink(sink).build());
        UiLocator locator = new UiLocator(named.driver, By.id("status"), " Legacy status ",
                new JsOverlayDebug(named.driver), UiLocatorOptions.defaults(), logger);
        new UiExpect(locator, options(), logger).toBeVisible();
        assertEquals(2, sink.entries().stream().filter(entry -> entry.action().startsWith("assert.")).count());
        sink.entries().stream().filter(entry -> entry.action().startsWith("assert.")).forEach(entry -> {
            assertEquals("Legacy status", entry.target().label());
            assertEquals("EXPLICIT_USER", entry.target().metadata().get("labelProvenance"));
        });
    }

    @Test void redactionCoversTargetInLogTraceJsonAndHtmlForEveryPhase() {
        String secret = "fixture-secret-value";
        var policy = RedactionPolicy.builder().secret(secret).build();
        var sink = new InMemoryLogSink();
        var session = UiTestLensSession.start("redaction");
        var logger = OverlayLogger.from(UiTestLensLogger.builder().redactionPolicy(policy)
                .sink(sink).sink(new TraceLogSink(session)).build());
        Fixture fixture = new Fixture();
        fixture.firstText = "Loading";
        var locator = new UiLocator(fixture.driver, By.id("status"), "Save " + secret,
                new JsOverlayDebug(fixture.driver), UiLocatorOptions.defaults(), logger);
        new UiExpect(locator, options(), logger).toHaveText("Saved");
        fixture.missing = true;
        for (boolean failFast : new boolean[]{true, false}) {
            assertThrows(UiAssertionError.class, () -> new UiExpect(locator, UiAssertionOptions.builder()
                    .timeout(Duration.ofMillis(25)).pollInterval(Duration.ofMillis(1))
                    .failFastOnMissingElement(failFast).build(), logger).toBeVisible());
        }
        assertTrue(sink.entries().stream().anyMatch(entry -> entry.eventType().name().equals("ASSERTION_RETRY")));
        assertTrue(sink.entries().stream().anyMatch(entry -> entry.eventType().name().equals("ASSERTION_FAILED")));
        assertTrue(sink.entries().stream().anyMatch(entry -> entry.eventType().name().equals("ASSERTION_TIMED_OUT")));
        sink.entries().forEach(entry -> assertFalse(entry.toString().contains(secret)));
        assertionEvents(session).forEach(event -> {
            assertFalse(event.toString().contains(secret));
            assertTrue(event.attributes().get("target.label").contains(policy.replacement()));
        });
        session.finishPassed();
        assertFalse(session.exportJson().contains(secret));
        assertFalse(session.exportHtml().contains(secret));
    }

    private static List<TraceEvent> assertionEvents(UiTestLensSession session) {
        return session.events().stream().filter(event -> event.type().name().startsWith("ASSERTION_")
                || "poll".equals(event.attributes().get("retry.kind"))).toList();
    }

    private static void assertTarget(UiTestLensSession session, UiLocator locator, String label, String provenance, int count) {
        var events = assertionEvents(session);
        assertEquals(count, events.size());
        assertFalse(events.isEmpty());
        String operation = events.get(0).attributes().get("metadata.operationId");
        assertNotNull(operation);
        assertFalse(operation.isBlank());
        for (var event : events) {
            assertEquals(label, event.attributes().get("target.label"));
            assertEquals(provenance, event.attributes().get("target.metadata.labelProvenance"));
            assertEquals(locator.description(), event.attributes().get("metadata.locator"));
            assertEquals(operation, event.attributes().get("metadata.operationId"));
        }
    }

    private static TestLens lens(Fixture fixture) {
        return TestLens.attach(fixture.driver, TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).showHudPanel(false).build())
                .screenshotOnFailure(false).build());
    }

    private static UiAssertionOptions options() {
        return UiAssertionOptions.builder().timeout(Duration.ofSeconds(1)).pollInterval(Duration.ofMillis(1)).build();
    }

    private static final class Fixture {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger textReads = new AtomicInteger();
        String firstText = "Saved";
        boolean visible = true;
        boolean missing;
        RuntimeException failure;
        final WebElement element = (WebElement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebElement.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "isDisplayed" -> visible;
                        case "isEnabled" -> true;
                        case "getText" -> textReads.getAndIncrement() == 0 ? firstText : "Saved";
                        case "getAttribute", "getDomAttribute" -> "alt".equals(args[0]) ? "Icon" : "status";
                        case "getAriaRole" -> "button";
                        case "getAccessibleName" -> "Address";
                        case "findElement" -> proxy;
                        case "findElements" -> List.of(proxy);
                        case "toString" -> "assertion-target-element";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> null;
                    };
                });
        final WebDriver driver = (WebDriver) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    calls.incrementAndGet();
                    return switch (method.getName()) {
                        case "findElement" -> { if (failure != null) throw failure; if (missing) throw new NoSuchElementException("missing fixture element"); yield element; }
                        case "findElements" -> { if (failure != null) throw failure; yield missing ? List.of() : List.of(element); }
                        case "toString" -> "assertion-target-driver";
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> null;
                    };
                });
    }
}


