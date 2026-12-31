package io.github.testlens.testng;

import io.github.testlens.OverlayConfig;
import io.github.testlens.TestLensOptions;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandScopeKind;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openqa.selenium.WebDriver;
import org.testng.TestNG;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.BeforeMethod;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Set up, test body and tear down are measured separately in both driver scopes. */
class LifecyclePhasesTest {
    static final List<UiTestLensSession> SESSIONS = new CopyOnWriteArrayList<>();

    @BeforeEach void clear() { SESSIONS.clear(); }

    @Test
    void perClassSessionsContainTheirFixturesAndListSharedOnes() {
        run(PerClass.class);
        assertEquals(2, SESSIONS.size());
        List<String> first = phases(SESSIONS.get(0).commandHistory());
        assertEquals(List.of("SETUP prepareClass shared PASSED", "SETUP Create browser shared PASSED",
                "SETUP openPage PASSED", "TEST first PASSED", "TEARDOWN leavePage PASSED"), first);
        assertEquals("TEST second PASSED", phases(SESSIONS.get(1).commandHistory()).get(3));
    }

    @Test
    void perMethodSessionsAddTheFixturesThatRanBeforeTheyStarted() {
        run(PerMethod.class);
        assertEquals(1, SESSIONS.size());
        assertEquals(List.of("SETUP prepareClass shared PASSED", "SETUP openPage PASSED", "SETUP Create browser PASSED",
                "TEST only PASSED"), phases(SESSIONS.get(0).commandHistory()));
    }

    @Test
    void aSkippedInvocationLeavesNoFixtureToTheNextOne() {
        TestNG runner = new TestNG(false);
        runner.setTestClasses(new Class<?>[]{SkippedFirst.class});
        runner.setUseDefaultListeners(false);
        runner.setConfigFailurePolicy(org.testng.xml.XmlSuite.FailurePolicy.CONTINUE);
        SkippedFirst.CALLS.set(0);
        runner.run();
        assertEquals(1, SESSIONS.size());
        assertEquals(List.of("SETUP openPage PASSED", "SETUP Create browser PASSED", "TEST row PASSED"),
                phases(SESSIONS.get(0).commandHistory()));
    }

    @Test
    void aRetriedTestReportsItsPhasesPerAttempt() {
        run(Retried.class);
        assertEquals(2, SESSIONS.size());
        assertEquals("TEST flaky PASSED", phases(SESSIONS.get(1).commandHistory()).get(1));
        assertEquals(2, phases(SESSIONS.get(0).commandHistory()).size());
    }

    private static void run(Class<?> fixture) {
        TestNG runner = new TestNG(false);
        runner.setTestClasses(new Class<?>[]{fixture});
        runner.setUseDefaultListeners(false);
        runner.run();
    }

    private static List<String> phases(CommandHistory history) {
        return history.scopes().stream().filter(scope -> scope.kind() == CommandScopeKind.PHASE)
                .map(scope -> scope.phase() + " " + scope.name() + (scope.shared() ? " shared" : "") + " " + scope.status()).toList();
    }

    public static final class Factory implements TestLensTestNgFactory {
        @Override public WebDriver createDriver() {
            return (WebDriver) Proxy.newProxyInstance(WebDriver.class.getClassLoader(), new Class<?>[]{WebDriver.class, org.openqa.selenium.JavascriptExecutor.class},
                    (proxy, method, arguments) -> switch (method.getName()) {
                        case "hashCode" -> System.identityHashCode(proxy);
                        case "equals" -> proxy == arguments[0];
                        case "toString" -> "scripted driver";
                        default -> null;
                    });
        }
        @Override public TestLensOptions lensOptions() {
            return TestLensOptions.builder().overlayConfig(OverlayConfig.builder().enabled(false).build()).build();
        }
    }

    @org.testng.annotations.Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class)
    public static class SkippedFirst {
        static final java.util.concurrent.atomic.AtomicInteger CALLS = new java.util.concurrent.atomic.AtomicInteger();
        @BeforeMethod public void openPage() { if (CALLS.incrementAndGet() == 1) throw new IllegalStateException("not ready"); }
        @org.testng.annotations.Test(invocationCount = 2) public void row() { SESSIONS.add(TestLensTestNgContext.current().session()); }
    }

    abstract static class Fixture {
        @BeforeClass public void prepareClass() { }
        @BeforeMethod public void openPage() { }
        @AfterMethod public void leavePage() { }
    }

    @org.testng.annotations.Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class, driverScope = DriverScope.PER_CLASS)
    public static class PerClass extends Fixture {
        @org.testng.annotations.Test(priority = 1) public void first() { SESSIONS.add(TestLensTestNgContext.current().session()); }
        @org.testng.annotations.Test(priority = 2) public void second() { SESSIONS.add(TestLensTestNgContext.current().session()); }
    }

    @org.testng.annotations.Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class)
    public static class PerMethod extends Fixture {
        @org.testng.annotations.Test public void only() { SESSIONS.add(TestLensTestNgContext.current().session()); }
    }

    public static final class Once implements org.testng.IRetryAnalyzer {
        private boolean used;
        @Override public boolean retry(org.testng.ITestResult result) { if (used) return false; used = true; return true; }
    }

    @org.testng.annotations.Listeners(TestLensTestNgListener.class)
    @TestLensTestNg(factory = Factory.class)
    public static class Retried {
        @org.testng.annotations.Test(retryAnalyzer = Once.class) public void flaky() {
            SESSIONS.add(TestLensTestNgContext.current().session());
            if (SESSIONS.size() == 1) throw new AssertionError("first attempt");
        }
    }
}
