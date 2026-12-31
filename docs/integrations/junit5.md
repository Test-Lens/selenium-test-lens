# JUnit 5 integration

For BiDi network capture, stock Chrome/ChromeDriver 157.0.8103.78 on Windows passed the complete nine-version local/Grid matrix and both 50-redirect probes. Release CI verifies the same Linux-built frozen JAR on Windows; Linux stock 157/158 network integrity remains uncertified. No custom mapper is required; follow the [exact browser/transport boundary](../selenium-compatibility.md). It requires no Lens API or test-source change.


Use Test Lens 0.8.0 runtime and adapter versions together; see [upgrade instructions](../migrating-0.7.2-to-0.8.0.md).

The `selenium-test-lens-junit5` module is the recommended JUnit Jupiter integration. It creates one `WebDriver`, `TestLens`, and trace session for every test invocation, injects the driver and Lens into the test method, finalizes diagnostics, and only then closes the driver.

Inside a test, `lens.expectPage()` polls URL or title on that invocation's active window. These checks use the normal Lens assertion events and results; they are neither JUnit retries nor recovery retries. Explicitly switch a popup before asserting its URL or title.

0.7.2 to 0.8.0 Install

Add the extension in test scope and keep Selenium explicit at the version managed by your project:

```xml
<dependency>
    <groupId>io.github.test-lens</groupId>
    <artifactId>selenium-test-lens-junit5</artifactId>
    <version>0.8.0</version>
    <scope>test</scope>
</dependency>

<dependency>
    <groupId>org.seleniumhq.selenium</groupId>
    <artifactId>selenium-java</artifactId>
    <version>${selenium.version}</version>
    <scope>test</scope>
</dependency>
```

The extension artifact depends on `selenium-test-lens` and `junit-jupiter-api`. Its Selenium dependency is optional. JUnit engine, parameterized-test support, and Platform TestKit are not runtime dependencies of the artifact.

Gradle users can use Kotlin DSL:

```kotlin
dependencies {
    testImplementation("io.github.test-lens:selenium-test-lens-junit5:0.8.0")
}
```

or Groovy DSL:

```groovy
dependencies {
    testImplementation 'io.github.test-lens:selenium-test-lens-junit5:0.8.0'
}
```

0.7.2 to 0.8.0 Register and inject

<!-- API SIGNATURES: io.github.testlens.junit5.TestLensExtension -->
```java
public static TestLensExtension.Builder builder(java.util.function.Supplier<? extends org.openqa.selenium.WebDriver>)
public static TestLensExtension.Builder builder(java.util.function.Function<io.github.testlens.selenium.execution.BrowserExecutionConfig, ? extends org.openqa.selenium.WebDriver>)
```

<!-- API SIGNATURES: io.github.testlens.junit5.TestLensExtension$Builder -->
```java
public TestLensExtension.Builder headless(io.github.testlens.selenium.execution.HeadlessMode)
public TestLensExtension.Builder lensOptions(io.github.testlens.TestLensOptions)
public TestLensExtension.Builder sessionName(java.util.function.Function<org.junit.jupiter.api.extension.ExtensionContext, java.lang.String>)
public TestLensExtension build()
```

```java
import io.github.testlens.TestLens;
import io.github.testlens.junit5.TestLensExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.chrome.ChromeDriver;

class OrderTest {
    @RegisterExtension
    final TestLensExtension testLens =
            TestLensExtension.builder(ChromeDriver::new).build();

    @Test
    void savesOrder(WebDriver driver, TestLens lens) {
        driver.get("http://localhost:8080/orders/new");
        lens.getByTestId("save").click();
    }
}
```

The `driverFactory` is called exactly once for each invocation. `WebDriver` and `TestLens` parameters refer to that same invocation and the Lens is attached to that exact driver. Other parameter types are left to JUnit or other registered resolvers. The extension also owns one `SuiteStateManager` in the root extension context; invocations in that execution share it, and the root store clears it when the run closes.

Do not call `driver.quit()` in `@AfterEach`: the extension owns the returned driver. It finalizes Lens and its JSON/HTML reports first, then calls `quit()` exactly once. `TestLens` itself still never closes the driver. A test may have already called a Lens finalizer; the extension then reuses that session's first terminal result without duplicating reports, evidence, or terminal events, and still performs its one owned driver cleanup.

For one-time headed/headless adaptation, use the configured overload and apply the intent to the factory's existing
browser options before construction:

```java
@RegisterExtension
final TestLensExtension testLens = TestLensExtension
        .builder((BrowserExecutionConfig execution) -> ExistingDriverFactory.create(execution))
        .headless(HeadlessMode.UNSET)
        .build();
```

After this adaptation, `-DtestLens.headless=true|false` or `TEST_LENS_HEADLESS=true|false` controls creation without
changes to tests or Page Objects. A Java `headless(TRUE|FALSE)` override wins. The legacy `Supplier` overload remains
unchanged for `UNSET`; a configured mode fails before `Supplier.get()` instead of being ignored.

The extension does not upload reports. If a test deliberately finalizes and uploads before returning, the extension safely reuses that terminal result and performs its normal single driver cleanup. For centralized upload of every outcome, add an ordered project-owned extension around the explicit [report uploader](../observability/report-upload.md); do not place credentials in test names or Lens metadata.

0.7.2 to 0.8.0 Configure Lens and names

```java
@RegisterExtension
final TestLensExtension testLens = TestLensExtension.builder(ChromeDriver::new)
        .lensOptions(TestLensOptions.builder()
                .outputRoot(Path.of("target", "ui-test-lens"))
                .build())
        .sessionName(context -> context.getRequiredTestClass().getSimpleName()
                + " - " + context.getDisplayName())
        .build();
```

Without `sessionName(...)`, the default combines the test class, invocation display name, and a short identifier derived from JUnit's unique context ID. State isolation does not depend on that name: the extension stores invocation state under the complete unique ID.

0.7.2 to 0.8.0 Outcome and cleanup mapping

| JUnit invocation outcome | Lens finalizer | Trace status |
| --- | --- | --- |
| no execution exception | `finishPassed()` | `PASSED` |
| `TestAbortedException`, including assumptions | `finishSkipped(reason)` | `SKIPPED` |
| any other `Throwable` | `finishFailed(originalFailure)` | `FAILED` |

An empty aborted message receives a safe fallback. Diagnostics returned by Lens finalization remain best-effort and do not change the JUnit result. If a failed or aborted test also encounters a driver cleanup failure, that cleanup error is suppressed on the original throwable. If a passed test cannot close its driver, the callback fails so cleanup corruption is visible.

If setup fails after driver creation, the extension closes that driver and rethrows the original setup failure; a concurrent quit failure is suppressed on it. A null driver from the factory fails setup with a clear message. `@Disabled` tests do not execute `beforeEach`, so they create neither a driver nor an empty Lens session.

0.7.2 to 0.8.0 Parameterized, repeated, nested, and parallel tests

Each `@ParameterizedTest` value and each `@RepeatedTest` repetition receives a different driver, Lens, session ID, scenario state, resource manager, and report directory. Nested tests are isolated the same way. The same extension object can serve concurrent invocations because current state is never kept in extension fields, a global singleton, or a `ThreadLocal`; it resides in `ExtensionContext.Store` under `context.getUniqueId()`. Scenario resources are cleaned during Lens finalization before the owned driver is quit. See [Managed Test State & Resources](../features/managed-test-state.md).

Your driver factory and application test data must still be parallel-safe. Do not share a driver returned by the factory across invocations.

0.7.2 to 0.8.0# Attempts in reports (0.7.1)

The extension labels every session with the test it belongs to and the number of the attempt. The test is identified
by the class, the method and, for a parameterized or repeated test, the invocation index; display names and parameter
values are not used. When the same test is executed again in the JVM, for example by a rerun mechanism of the build,
the second session is attempt 2. The session report shows the attempt in its header, and a suite report groups the
sessions as **Test → Attempt**. Screenshots and other artifacts carry the same test and attempt in the report manifest.

0.7.2 to 0.8.0# Lifecycle phases in reports (0.8.0)

The extension measures the lifecycle of a test, and the report lists it under **Time** with the commands of each phase:

| Phase | Methods |
| --- | --- |
| Set up | Creation of the browser, `@BeforeEach`, `@TestFactory` |
| Test body | `@Test`, `@ParameterizedTest`, `@RepeatedTest`, each dynamic test |
| Tear down | `@AfterEach` |

A `@BeforeAll` method runs once, before the session of any test exists. Every test of the class lists it as *shared by
several tests*, and its time is not added to the time of the test. JUnit offers `@BeforeAll` to an extension that is
registered with `@ExtendWith` or in a `static` field, not to one in an instance field. `@AfterAll` and the end of the
driver come after the report was written and are not in it.

0.7.2 to 0.8.0 Recovery-retry policy

Pass the policy through `lensOptions(...)`. If `finishPassed()` raises `RetryPolicyViolationException`, the extension fails that invocation after JSON/HTML and the optional failure screenshot are produced, then quits the driver. A quit failure is suppressed on the policy violation, and the session is not finalized a second time. Parameterized and repeated invocations each evaluate their own session summary.

If a test starts `lens.network()`, all three Lens finalizers stop its active capture before session completion and before the extension calls `quit()`. To use `BIDI` or `AUTO`, the extension's driver factory must create options with `enableBiDi()`; the adapter does not retrofit the capability or fall back to manual capture.

Use one aligned Selenium runtime across the adapter and application. Select its version from the [Lens release-specific compatibility matrix](../selenium-compatibility.md), then verify a real request/response on the actual local or remote session. Connection availability alone does not certify working capture; mapping or transport failure invalidates network assertions.

The extension captures the failure screenshots and the page context directly after the failed test or `@BeforeEach` method, before any `@AfterEach` method can sign out or navigate. For final `FAILED`, it waits for the complete failure-bundle pipeline—including reports, HUD cleanup, manifest, and ZIP—before `driver.quit()`. Partial evidence never replaces the test throwable. Configure it through the same `lensOptions(...)`; raw page source and browser console remain opt-in.

The extension propagates `TestLensOptions.redactionPolicy(...)` and `visualRedaction(...)` unchanged to every invocation. Redaction completes during Lens finalization before the extension's single `driver.quit()`; it neither replaces the execution throwable nor changes passed/failed/aborted mapping. Optional page source and console remain best-effort text protection, while configured visual masks protect screenshot pixels.
# JUnit 5 integration
