package io.github.testlens.junit5;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandScope;
import io.github.testlens.core.trace.command.CommandScopeKind;
import io.github.testlens.core.trace.command.TestPhase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.platform.testkit.engine.EngineTestKit;
import org.openqa.selenium.WebDriver;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/** Set up, test body and tear down are measured separately, with the commands sent in each. */
class LifecyclePhasesTest {
    static final List<UiTestLensSession> SESSIONS = new CopyOnWriteArrayList<>();

    @BeforeEach void clear() { SESSIONS.clear(); }

    @Test
    void fixturesAndTestBodyAreSeparatePhasesWithTheirOwnCommands() {
        run(OrdinaryFixture.class).assertStatistics(stats -> stats.succeeded(1));
        CommandHistory history = SESSIONS.get(0).commandHistory();
        assertEquals(List.of("SETUP prepareData shared PASSED", "SETUP Create browser PASSED", "SETUP openPage PASSED",
                "TEST readsTitle PASSED", "TEARDOWN leavePage PASSED"), phases(history));
        assertEquals("readsTitle", phaseOf(history, "getTitle"));
        assertEquals("openPage", phaseOf(history, "get"));
        assertEquals("leavePage", phaseOf(history, "getCurrentUrl"));
        assertFalse(history.timing().test().isZero());
        assertTrue(history.timing().setup().compareTo(history.scopes().stream()
                .filter(scope -> scope.name().equals("prepareData")).findFirst().orElseThrow().duration()) != 0,
                "a shared fixture is not part of the time of one test");
    }

    @Test
    void aFailedFixtureKeepsItsStatusAndTheTestBodyIsAbsent() {
        run(BrokenFixture.class).assertStatistics(stats -> stats.failed(1));
        assertEquals(List.of("SETUP Create browser PASSED", "SETUP breaks FAILED", "TEARDOWN cleans PASSED"),
                phases(SESSIONS.get(0).commandHistory()));
    }

    @Test
    void everyTemplateInvocationHasItsOwnPhases() {
        run(TemplateFixture.class).assertStatistics(stats -> stats.succeeded(2));
        assertEquals(2, SESSIONS.size());
        for (UiTestLensSession session : SESSIONS) {
            assertEquals(List.of("SETUP Create browser PASSED", "TEST template PASSED"), phases(session.commandHistory()));
        }
    }

    @Test
    void dynamicTestsAreTestPhasesOfTheFactorySession() {
        run(FactoryFixture.class).assertStatistics(stats -> stats.succeeded(2));
        assertEquals(List.of("SETUP Create browser PASSED", "SETUP tests PASSED", "TEST one PASSED", "TEST two PASSED"),
                phases(SESSIONS.get(0).commandHistory()));
    }

    private static org.junit.platform.testkit.engine.Events run(Class<?> fixture) {
        return EngineTestKit.engine("junit-jupiter").selectors(selectClass(fixture))
                .execute().testEvents();
    }

    private static List<String> phases(CommandHistory history) {
        return history.scopes().stream().filter(scope -> scope.kind() == CommandScopeKind.PHASE)
                .map(scope -> scope.phase() + " " + scope.name() + (scope.shared() ? " shared" : "") + " " + scope.status()).toList();
    }

    private static String phaseOf(CommandHistory history, String command) {
        CommandEntry entry = history.entries().stream().filter(found -> found.name().equals(command)).findFirst().orElseThrow();
        String id = entry.scopeId();
        while (true) {
            String current = id;
            CommandScope scope = history.scopes().stream().filter(found -> found.id().equals(current)).findFirst().orElseThrow();
            if (scope.kind() == CommandScopeKind.PHASE) return scope.name();
            id = scope.parentId();
        }
    }

    static TestLensExtension extension() {
        return TestLensExtension.builder(LifecyclePhasesTest::driver).lensOptions(TestLensOptions.builder()
                .overlayConfig(OverlayConfig.builder().enabled(false).build()).build()).build();
    }

    private static WebDriver driver() {
        return (WebDriver) Proxy.newProxyInstance(WebDriver.class.getClassLoader(), new Class<?>[]{WebDriver.class, org.openqa.selenium.JavascriptExecutor.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getTitle", "getCurrentUrl" -> "about:blank";
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == arguments[0];
                    case "toString" -> "scripted driver";
                    default -> null;
                });
    }

    static class OrdinaryFixture {
        @RegisterExtension static final TestLensExtension LENS = extension();
        @BeforeAll static void prepareData() { }
        @BeforeEach void openPage(TestLens lens) {
            SESSIONS.add(lens.session().orElseThrow());
            lens.observeDriver().get("https://example.test/");
        }
        @Test void readsTitle(TestLens lens) throws Exception {
            lens.observeDriver().getTitle();
            Thread.sleep(2);
        }
        @AfterEach void leavePage(TestLens lens) { lens.observeDriver().getCurrentUrl(); }
    }

    static class BrokenFixture {
        @RegisterExtension final TestLensExtension lens = extension();
        @BeforeEach void breaks(TestLens lens) {
            SESSIONS.add(lens.session().orElseThrow());
            throw new IllegalStateException("fixture");
        }
        @Test void never() { }
        @AfterEach void cleans() { }
    }

    static class TemplateFixture {
        @RegisterExtension final TestLensExtension lens = extension();
        @ParameterizedTest @ValueSource(ints = {1, 2}) void template(int value, TestLens lens) { SESSIONS.add(lens.session().orElseThrow()); }
    }

    static class FactoryFixture {
        @RegisterExtension final TestLensExtension lens = extension();
        @TestFactory Stream<DynamicTest> tests(TestLens lens) {
            SESSIONS.add(lens.session().orElseThrow());
            return Stream.of(DynamicTest.dynamicTest("one", () -> { }), DynamicTest.dynamicTest("two", () -> { }));
        }
    }
}
