# What's new in 0.7.2: Screenshots of the page that failed

**Test Lens 0.7.2 makes failure screenshots show the page that failed, or says why there is no image.** It follows 0.7.1
directly. Java 17 and Selenium 4.39.0 remain the baseline, and the public API changed by additions only.

Upgrading from 0.7.1? Read [Migrating from 0.7.1 to 0.7.2](migrating-0.7.1-to-0.7.2.md).

## Evidence before teardown

The JUnit 5 and TestNG adapters capture the failure screenshots and the page context directly after the failure, before
an `@AfterEach` or `@AfterMethod` can sign out or navigate. Projects that manage `TestLens` themselves call
`lens.captureFailureEvidence()` at the same moment. See [TestNG without the adapter](integrations/testng-manual.md) and
[Screenshots](observability/screenshots-evidence.md).

## An image never shows another page

Every image is confirmed to belong to the document that was open when the capture began. In 0.7.1 a `FULL_PAGE` capture
could continue on a page that had replaced the original one, for example an HTTP 403 page, or fail with
`Full-page capture state is unavailable`. The report now states `DOCUMENT_CHANGED` or `BROWSING_CONTEXT_CHANGED`. The
first part of the original page is kept if it had already been captured.

If a full-page capture fails while the page is unchanged, the failure bundle takes an image of the viewport with newly
verified masks and states the cause next to it.

## Masks supplied at capture time

```java
VisualMaskProvider customerData = page -> List.of(
        VisualMaskRule.ifPresent(By.cssSelector("[data-pii]"), VisualMaskMode.SOLID).named("customer data"));

TestLensOptions.builder().maskProvider(customerData).build();
```

The provider is asked before every image. Supplied masks are always fail-closed, and the report names a mask that failed
and the cause. See [Masks supplied at capture time](security/visual-redaction.md#masks-supplied-at-capture-time-072).

## Fewer withheld screenshots

A password input that is not displayed, for example in a closed login dialog, no longer withholds every screenshot under
the default masking.
