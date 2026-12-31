# TestNG without the adapter

Use this page when your project creates the driver and `TestLens` itself, for example in a `@BeforeMethod` of a base
class. The [TestNG adapter](testng.md) does everything described here on its own; do not register both for one test.

Requires Test Lens 0.7.2 or newer.

## Why the capture needs its own listener

TestNG runs a failed test in this order:

```text
@Test fails
IInvokedMethodListener.afterInvocation   status FAILURE, the failed page is still open   <- capture here
RetryAnalyzer                            an attempt that will be retried becomes SKIP
@AfterMethod of the test class           may sign out, navigate or clear cookies
@AfterMethod of the base class           finish the report and quit the driver           <- finalize here
```

`@AfterMethod` methods of a subclass run before those of its base class. A base class that only calls `finishFailed(...)`
in its `@AfterMethod` therefore photographs the page that the teardown left behind, for example a login or an HTTP 403
page. `captureFailureEvidence()` takes the images earlier; `finishFailed(...)` uses them later and does not capture again.

`ITestListener.onTestFailure` is not a replacement: TestNG calls `onTestSkipped` for an attempt that is retried.

## The listener

```java
import org.testng.IInvokedMethod;
import org.testng.IInvokedMethodListener;
import org.testng.ITestResult;

/** TestNG calls afterInvocation directly after a method, before the first AfterMethod and before the retry decision. */
public final class LensFailureListener implements IInvokedMethodListener {
    @Override
    public void afterInvocation(IInvokedMethod method, ITestResult result) {
        boolean failed = result.getStatus() == ITestResult.FAILURE
                || result.getStatus() == ITestResult.SUCCESS_PERCENTAGE_FAILURE;
        if (failed && (method.isTestMethod() || result.getMethod().isBeforeMethodConfiguration())) {
            LensTestBase.captureFailure();
        }
    }
}
```

The call does nothing when the test has no active Lens session, and it never throws because of a capture problem. The
problem is reported with the evidence, and the exception of the test stays the failure.

## The base class

```java
import io.github.testlens.TestLens;
import io.github.testlens.TestLensOptions;
import io.github.testlens.selenium.evidence.VisualMaskMode;
import io.github.testlens.selenium.evidence.VisualMaskRule;
import org.openqa.selenium.By;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.testng.ITestResult;
import org.testng.SkipException;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeMethod;
import org.testng.annotations.Listeners;

import java.lang.reflect.Method;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Listeners(LensFailureListener.class)
public abstract class LensTestBase {
    private record Run(WebDriver driver, TestLens lens, List<VisualMaskRule> masks) { }

    private static final ThreadLocal<Run> RUN = new ThreadLocal<>();

    protected abstract WebDriver createDriver();

    /** Override to change the options of a test class; add to super.lensOptions(). */
    protected TestLensOptions.Builder lensOptions() { return TestLensOptions.builder(); }

    protected final WebDriver driver() { return RUN.get().driver(); }

    protected final TestLens lens() { return RUN.get().lens(); }

    /** Masks an element from now on, for example one that shows data this test has just created. */
    protected final void maskInScreenshots(String name, By locator) {
        RUN.get().masks().add(VisualMaskRule.ifPresent(locator, VisualMaskMode.SOLID).named(name));
    }

    @BeforeMethod(alwaysRun = true)
    public final void startLens(Method test) {
        WebDriver driver = createDriver();
        try {
            List<VisualMaskRule> masks = new CopyOnWriteArrayList<>();
            masks.add(VisualMaskRule.ifPresent(By.cssSelector("[data-pii]"), VisualMaskMode.SOLID).named("customer data"));
            // Asked before every image, so it also covers the masks a test adds later.
            TestLens lens = TestLens.attach(driver, lensOptions().maskProvider(page -> List.copyOf(masks)).build());
            lens.startSession(getClass().getSimpleName() + "." + test.getName());
            RUN.set(new Run(driver, lens, masks));
        } catch (RuntimeException | Error failure) {
            driver.quit();
            throw failure;
        }
    }

    /** Called by the listener: the failed page is still open and no AfterMethod has run. */
    static void captureFailure() {
        Run run = RUN.get();
        if (run == null) return;
        try {
            // An image shows the whole page, so the masks must be looked up there and not in the frame of the test.
            run.driver().switchTo().defaultContent();
        } catch (WebDriverException unavailable) {
            // The capture reports what is wrong with the browser.
        }
        run.lens().captureFailureEvidence();
    }

    /** TestNG runs the AfterMethods of subclasses first, so this one finishes the report and closes the browser. */
    @AfterMethod(alwaysRun = true)
    public final void finishLens(ITestResult result) {
        Run run = RUN.get();
        if (run == null) return;
        try {
            Throwable failure = result.getThrowable();
            if (result.isSuccess()) {
                run.lens().finishPassed();
            } else if (failure != null && !(failure instanceof SkipException)) {
                // Not "status == FAILURE": TestNG has already set an attempt it will retry to SKIP.
                run.lens().finishFailed(failure);
            } else {
                run.lens().finishSkipped(failure == null ? "Skipped by TestNG" : failure.getMessage());
            }
        } finally {
            RUN.remove();
            run.driver().quit();
        }
    }
}
```

Four details matter:

- **Decide by the throwable, not by the status.** An attempt that `RetryAnalyzer` repeats has the status `SKIP` in
  `@AfterMethod`, but `getThrowable()` still returns its failure. Checking `status == FAILURE` loses its report.
- **Start a session per attempt.** TestNG runs `@BeforeMethod` again for every retry, so each attempt gets its own
  session, evidence and report. Only the first capture of a session counts. If you share one driver across a class, keep
  it in `@BeforeClass` and still call `startSession(...)` in `@BeforeMethod`.
- **Leave the frame before the capture.** A screenshot always shows the whole page. While the driver is in a frame, masks
  can only be looked up in that frame, so Test Lens writes no image when masks were supplied. `captureFailure()`
  therefore returns to the default content first. Teardown code that needs the frame has to select it again.
- **Finalize before `quit()`.** A finalizer without a browser can only report that the capture failed.

`@Test(timeOut = ...)` runs the test body in another thread, where a `ThreadLocal` of the base class is empty. Keep the
Lens in a field of the test instance for such tests, and do not run its methods in parallel.

## Masks for personal data

A mask provider in the options, as in the base class above, is asked before every image of the Lens: both failure
screenshots, every full-page tile and explicit `captureScreenshot(...)` calls. It is the safest place, because it also
applies when a failure is captured by the finalizer.

A test adds a mask as soon as it knows which element shows sensitive data:

```java
String orderId = createOrder(customer);
maskInScreenshots("order details", By.id("order-" + orderId));
```

Masks that only the listener knows can be passed with the call. They add to those of the options, and the finalizer
applies them again if it has to capture:

```java
VisualMaskProvider failureOnly = page -> List.of(
        VisualMaskRule.ifPresent(By.cssSelector(".account-number"), VisualMaskMode.SOLID).named("account number"));
lens.captureFailureEvidence(failureOnly);
```

- `VisualMaskRule.ifPresent(...)` accepts a page without the element, for example an error page. Every element that
  matches must be masked.
- `new VisualMaskRule(...)` requires the element. If the failed page does not contain it, no image is written.
- Supplied masks are always fail-closed. If one fails, both images are withheld and the report states which mask failed
  and why. It shows the name of the mask and never the locator, so do not put personal data in the name.
- Masks are looked up in the current browsing context. After `defaultContent()` that is the page itself; content **inside**
  its frames is not searched. Mask the whole `iframe` element if it can show personal data.

See [visual redaction](../security/visual-redaction.md) for all modes and limits.

## FAST mode

Nothing changes. `ObservabilityMode.FAST` turns off the live presentation; since 0.8.0 passed tests keep their trace as in
`DEFAULT`. The failure screenshots, the masks and the failure bundle work as in `DEFAULT`:

```java
@Override
protected TestLensOptions.Builder lensOptions() {
    return super.lensOptions().observabilityMode(ObservabilityMode.FAST);
}
```

The clean and the diagnostic image usually look the same in `FAST`, because there is no HUD to hide.

## What to check once

1. Let a test with a `RetryAnalyzer` fail in a class whose `@AfterMethod` signs out.
2. Expect one session directory per attempt, each with `failure-diagnostic.png`, `failure-bundle/failure-clean.png` and
   `report.html`.
3. Both images must show the page of the failure with the masked elements covered.
4. If an image is missing, the report states the cause next to it: `REDACTION_FAILED` with the name of the mask,
   `DOCUMENT_CHANGED` when the page was replaced during the capture, or `BROWSING_CONTEXT_CHANGED` when the test code
   switched the window or the frame meanwhile.

The code on this page is the code of a consumer project that runs against the published artifacts as part of the release
verification, with retries, `FAST`, full-page capture, a failure inside a frame, a failing `@BeforeMethod` and a mask that cannot be applied.
