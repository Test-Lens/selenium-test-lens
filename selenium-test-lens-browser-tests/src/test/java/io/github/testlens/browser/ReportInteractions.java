package io.github.testlens.browser;

import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chromium.HasCdp;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drives the interactive parts of generated reports in a real browser. */
final class ReportInteractions {
    private ReportInteractions() {}

    static void failedReport(WebDriver driver, Path report) {
        driver.get(report.toUri().toString());
        JavascriptExecutor js = (JavascriptExecutor) driver;
        assertEquals(Boolean.TRUE, js.executeScript("return document.documentElement.classList.contains('report-enhanced')"));
        assertEquals(Boolean.TRUE, js.executeScript(
                "return performance.getEntriesByType('resource').every(entry => entry.name.startsWith('file:'))"),
                "the report loads nothing over the network");

        // Filter chips: each filter keeps matching rows plus their parent steps, and All restores everything.
        long all = visibleRows(js);
        assertTrue(all >= 6, "steps table renders rows: " + all);
        click(driver, ".tl-chip[data-filter='failures']");
        assertEquals("true", driver.findElement(By.cssSelector(".tl-chip[data-filter='failures']")).getAttribute("aria-pressed"));
        assertEquals("false", driver.findElement(By.cssSelector(".tl-chip[data-filter='all']")).getAttribute("aria-pressed"));
        assertEquals(Boolean.TRUE, js.executeScript("""
                const rows = Array.from(document.querySelectorAll('table.tl-steps tbody tr.tl-row'));
                const shown = rows.filter(row => row.offsetParent !== null);
                const ids = new Set(shown.map(row => row.id));
                return shown.length > 0 && shown.length < rows.length
                  && shown.every(row => row.dataset.failed === 'true'
                      || rows.some(other => ids.has(other.id) && other.dataset.failed === 'true'
                          && (other.dataset.parents || '').split(' ').includes(row.id)));
                """));
        click(driver, ".tl-chip[data-filter='retries']");
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('table.tl-steps tbody tr.tl-row'))
                  .filter(row => row.offsetParent !== null).some(row => row.dataset.retried === 'true');
                """));
        click(driver, ".tl-chip[data-filter='network']");
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('table.tl-steps tbody tr.tl-row'))
                  .filter(row => row.offsetParent !== null).some(row => row.dataset.network === 'true');
                """));
        click(driver, ".tl-chip[data-filter='all']");
        assertEquals(all, visibleRows(js));

        // Step collapse: the first step hides its children and reports aria-expanded.
        WebElement toggle = driver.findElement(By.cssSelector("table.tl-steps .tl-toggle[aria-controls]"));
        assertEquals("true", toggle.getAttribute("aria-expanded"));
        toggle.click();
        assertEquals("false", toggle.getAttribute("aria-expanded"));
        assertTrue(visibleRows(js) < all);
        toggle.click();
        assertEquals(all, visibleRows(js));

        // With HUD / Clean toggle swaps the image and the pressed state.
        List<WebElement> shots = driver.findElements(By.cssSelector(".tl-shot[data-shot-group='why']"));
        assertEquals(2, shots.size(), "both failure screenshots are linked");
        assertTrue(shot(driver, "hud").isDisplayed());
        assertFalse(shot(driver, "clean").isDisplayed());
        click(driver, ".tl-seg [data-variant='clean']");
        assertTrue(shot(driver, "clean").isDisplayed());
        assertFalse(shot(driver, "hud").isDisplayed());
        assertEquals("true", driver.findElement(By.cssSelector(".tl-seg [data-variant='clean']")).getAttribute("aria-pressed"));
        assertEquals(Boolean.TRUE, js.executeScript(
                "const img = document.querySelector(\".tl-shot[data-variant='clean'] img\"); return img.complete && img.naturalWidth > 0;"),
                "the clean screenshot loads from its relative path");

        // Copy failure summary writes the plain summary and announces it.
        js.executeScript("window.__copied = null; navigator.clipboard.writeText = text => { window.__copied = text; return Promise.resolve(); };");
        click(driver, "[data-copy-target='tl-copy-text']");
        String copied = (String) js.executeScript("return window.__copied");
        assertTrue(copied != null && copied.contains("Order confirmation") && copied.contains("Failed step"), copied);
        assertEquals("Copied", driver.findElement(By.id("tl-copy-status")).getAttribute("textContent"));

        // Technical details open in full width and keep the legacy sections.
        WebElement details = driver.findElement(By.id("technical-details"));
        details.findElement(By.tagName("summary")).click();
        assertEquals("true", details.getAttribute("open") == null ? "false" : "true");
        assertTrue(details.getText().contains("Timeline"));

        // Evidence links point to existing files.
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('.tl-evidence a')).every(a => a.getAttribute('href')
                  && !/^[a-z]+:/i.test(a.getAttribute('href')));
                """));
    }

    static void suiteReport(WebDriver driver, Path report) {
        driver.get(report.toUri().toString());
        JavascriptExecutor js = (JavascriptExecutor) driver;
        String first = firstTestName(js);
        WebElement duration = driver.findElement(By.xpath("//table[@data-sortable]//th[.//button[normalize-space()='Duration']]"));
        duration.findElement(By.tagName("button")).click();
        assertEquals("ascending", duration.getAttribute("aria-sort"));
        String shortest = firstTestName(js);
        duration.findElement(By.tagName("button")).click();
        assertEquals("descending", duration.getAttribute("aria-sort"));
        assertNotEquals(shortest, firstTestName(js));
        assertNotEquals(null, first);

        // A test link opens the matching session inside the collapsed technical details.
        driver.findElement(By.cssSelector("table[data-sortable] tbody tr td a")).click();
        assertEquals(Boolean.TRUE, js.executeScript("""
                const target = document.getElementById(decodeURIComponent(location.hash.slice(1)));
                return !!target && !!target.closest('details[open]');
                """));
    }

    /** Without JavaScript the report stays readable: rows and screenshots visible, script-only controls hidden. */
    static void readableWithoutScript(WebDriver driver, Path report) {
        HasCdp cdp = (HasCdp) driver;
        cdp.executeCdpCommand("Emulation.setScriptExecutionDisabled", Map.of("value", true));
        try {
            driver.get(report.toUri().toString());
            assertFalse(driver.findElement(By.cssSelector(".tl-chips")).isDisplayed());
            assertFalse(driver.findElement(By.cssSelector("[data-copy-target]")).isDisplayed());
            assertTrue(driver.findElements(By.cssSelector("table.tl-steps tbody tr.tl-row")).stream().allMatch(WebElement::isDisplayed));
            assertTrue(driver.findElement(By.cssSelector(".tl-why .tl-sentence")).isDisplayed());
            assertTrue(shot(driver, "hud").isDisplayed());
        } finally {
            cdp.executeCdpCommand("Emulation.setScriptExecutionDisabled", Map.of("value", false));
        }
    }

    private static String firstTestName(JavascriptExecutor js) {
        return (String) js.executeScript("return document.querySelector('table[data-sortable] tbody tr td').textContent");
    }

    private static WebElement shot(WebDriver driver, String variant) {
        return driver.findElement(By.cssSelector(".tl-shot[data-shot-group='why'][data-variant='" + variant + "']"));
    }

    private static void click(WebDriver driver, String css) {
        driver.findElement(By.cssSelector(css)).click();
    }

    private static long visibleRows(JavascriptExecutor js) {
        return ((Number) js.executeScript(
                "return Array.from(document.querySelectorAll('table.tl-steps tbody tr.tl-row')).filter(row => row.offsetParent !== null).length"))
                .longValue();
    }
}
