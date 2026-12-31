package io.github.testlens.browser;

import org.openqa.selenium.By;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.Keys;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.chromium.HasCdp;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Drives the interactive parts of generated reports in a real browser. */
final class ReportInteractions {
    private static final Duration WAIT = Duration.ofSeconds(5);

    private ReportInteractions() {}

    /** Opens a report from the file system and checks what a reader sees before the first click. */
    static void openedFailedReport(WebDriver driver, Path report) {
        driver.get(report.toUri().toString());
        JavascriptExecutor js = (JavascriptExecutor) driver;
        assertEquals(Boolean.TRUE, js.executeScript("return document.documentElement.classList.contains('report-enhanced')"));
        assertEquals(Boolean.TRUE, js.executeScript(
                "return performance.getEntriesByType('resource').every(entry => entry.name.startsWith('file:'))"),
                "the report loads nothing over the network");
        assertEquals(List.of(), brokenLocalLinks(js, report), "every local link of the report points to an existing file");
        assertEquals(List.of(), brokenImages(js), "every image of the report loads");

        // The root cause is readable without a click, and the failed path of the test flow is already open.
        assertTrue(driver.findElement(By.cssSelector(".tl-why .tl-sentence")).isDisplayed());
        assertTrue(driver.findElement(By.cssSelector(".tl-why .tl-facts")).isDisplayed());
        assertEquals(Boolean.TRUE, js.executeScript("""
                const failed = Array.from(document.querySelectorAll('[data-flow] .tl-node[data-failed="true"] > details'));
                return failed.length > 0 && failed.every(details => details.open);
                """), "failed steps and operations start expanded");
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('[data-flow] .tl-node.is-step[data-failed="false"] > details'))
                  .every(details => !details.open);
                """), "passed steps of a failed test start collapsed");
        assertEquals(Boolean.TRUE, js.executeScript("""
                const telemetry = document.querySelector('details.tl-telemetry');
                return !telemetry || !telemetry.open;
                """), "session telemetry starts collapsed");
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('[data-flow] details.tl-diag[data-diag="network"]'))
                  .every(details => !details.open);
                """), "network details start collapsed");
    }

    /** The failure screenshot is visible next to the explanation and can be enlarged and opened. */
    static void failureScreenshot(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        WebElement shot = driver.findElements(By.cssSelector("#tl-why-shot .tl-shot[data-zoom]")).stream()
                .filter(WebElement::isDisplayed).findFirst().orElseThrow();
        assertEquals(Boolean.TRUE, js.executeScript(
                "const img = arguments[0].querySelector('img'); return img.complete && img.naturalWidth > 0;", shot),
                "the failure screenshot loads from its relative path");
        String href = shot.getAttribute("href");
        assertTrue(href != null && href.startsWith("file:"), "the thumbnail links the full image: " + href);
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('[data-flow] .tl-node[data-failed="true"] .tl-node-shots img'))
                  .every(img => img.complete && img.naturalWidth > 0);
                """), "the screenshot in the failed operation loads as well");

        shot.click();
        WebElement dialog = driver.findElement(By.id("tl-lightbox"));
        new WebDriverWait(driver, WAIT).until(ignored -> dialog.getAttribute("open") != null);
        assertEquals(Boolean.TRUE, js.executeScript("""
                const img = document.querySelector('#tl-lightbox img');
                return img.getAttribute('src').length > 0 && !/^[a-z]+:/i.test(img.getAttribute('src'));
                """), "the enlarged image uses the same relative file");
        new WebDriverWait(driver, WAIT).until(ignored -> (Boolean) js.executeScript(
                "const img = document.querySelector('#tl-lightbox img'); return img.complete && img.naturalWidth > 0;"));
        // The dialog closes from the keyboard through its Close button.
        dialog.findElement(By.cssSelector("button")).sendKeys(Keys.ENTER);
        new WebDriverWait(driver, WAIT).until(ignored -> dialog.getAttribute("open") == null);
    }

    /** Flow toolbar: expand, collapse, failures only, search, diagnostics and network visibility. */
    static void flowControls(WebDriver driver, String searchTerm) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        long nodes = count(js, "[data-flow] .tl-node");
        assertTrue(nodes >= 3, "the flow renders steps and operations: " + nodes);

        click(driver, "[data-flow-action='expand']");
        assertEquals(Boolean.TRUE, js.executeScript(
                "return Array.from(document.querySelectorAll('[data-flow] .tl-node > details')).every(details => details.open)"));
        assertEquals(nodes, visible(js, "[data-flow] .tl-node"), "expanding shows every step and operation");

        // Diagnostics and network sections can be hidden without collapsing the flow.
        long diagnostics = visible(js, "[data-flow] details.tl-diag");
        assertTrue(diagnostics > 0, "the expanded flow shows diagnostic sections");
        WebElement diagnosticsChip = driver.findElement(By.cssSelector("[data-flow-toggle='diagnostics']"));
        diagnosticsChip.click();
        assertEquals("false", diagnosticsChip.getAttribute("aria-pressed"));
        assertEquals(0, visible(js, "[data-flow] details.tl-diag"));
        assertEquals(nodes, visible(js, "[data-flow] .tl-node"), "steps and operations stay visible");
        diagnosticsChip.click();
        assertEquals(diagnostics, visible(js, "[data-flow] details.tl-diag"));
        long network = visible(js, "[data-flow] details.tl-diag[data-diag='network']");
        if (network > 0) {
            WebElement networkChip = driver.findElement(By.cssSelector("[data-flow-toggle='network']"));
            networkChip.click();
            assertEquals("false", networkChip.getAttribute("aria-pressed"));
            assertEquals(0, visible(js, "[data-flow] details.tl-diag[data-diag='network']"));
            assertEquals(diagnostics - network, visible(js, "[data-flow] details.tl-diag"), "only network sections are hidden");
            networkChip.click();
            assertEquals(network, visible(js, "[data-flow] details.tl-diag[data-diag='network']"));
        }

        click(driver, "[data-flow-action='collapse']");
        assertEquals(Boolean.TRUE, js.executeScript(
                "return Array.from(document.querySelectorAll('[data-flow] .tl-node > details')).every(details => !details.open)"));

        // Failures only keeps failed nodes and the steps that contain them.
        click(driver, "[data-flow-action='expand']");
        WebElement failures = driver.findElement(By.cssSelector("[data-flow-toggle='failures']"));
        if (failures.isEnabled()) {
            failures.click();
            assertEquals("true", failures.getAttribute("aria-pressed"));
            assertEquals(Boolean.TRUE, js.executeScript("""
                    const nodes = Array.from(document.querySelectorAll('[data-flow] .tl-node'));
                    const shown = nodes.filter(node => node.offsetParent !== null);
                    const failed = nodes.filter(node => node.dataset.failed === 'true');
                    return failed.length > 0 && shown.length === failed.length && shown.every(node => node.dataset.failed === 'true');
                    """), "only the failed path remains");
            failures.click();
            assertEquals(nodes, visible(js, "[data-flow] .tl-node"));
        }
        List<WebElement> retries = driver.findElements(By.cssSelector("[data-flow-toggle='retries']"));
        if (!retries.isEmpty()) {
            retries.get(0).click();
            assertEquals(Boolean.TRUE, js.executeScript("""
                    const shown = Array.from(document.querySelectorAll('[data-flow] .tl-node')).filter(node => node.offsetParent !== null);
                    return shown.some(node => node.dataset.retried === 'true');
                    """), "the retried operation remains");
            retries.get(0).click();
            assertEquals(nodes, visible(js, "[data-flow] .tl-node"));
        }

        // Search by step name, operation or selector.
        click(driver, "[data-flow-action='collapse']");
        WebElement search = driver.findElement(By.cssSelector("[data-flow-search]"));
        search.sendKeys(searchTerm);
        String needle = searchTerm.toLowerCase(java.util.Locale.ROOT);
        assertEquals(Boolean.TRUE, js.executeScript("""
                const text = node => node.dataset.search ?? node.querySelector('.tl-node-name').textContent.toLowerCase();
                const shown = Array.from(document.querySelectorAll('[data-flow] .tl-node')).filter(node => node.offsetParent !== null);
                return shown.length > 0 && shown.some(node => text(node).includes(arguments[0]));
                """, needle), "search reveals the matching node inside its collapsed step: " + searchTerm);
        // Exactly the matching nodes, the steps that contain them and what they contain stay visible.
        assertEquals(Boolean.TRUE, js.executeScript("""
                const all = Array.from(document.querySelectorAll('[data-flow] .tl-node'));
                const text = node => node.dataset.search ?? node.querySelector('.tl-node-name').textContent.toLowerCase();
                const matches = node => text(node).includes(arguments[0]);
                const expected = node => matches(node) || Array.from(node.querySelectorAll('.tl-node')).some(matches)
                    || all.some(other => other !== node && other.contains(node) && matches(other));
                return all.every(node => (node.offsetParent !== null) === expected(node));
                """, needle), "non-matching steps are hidden and the matching path stays visible");
        search.sendKeys("-no-such-step");
        assertTrue(driver.findElement(By.cssSelector("[data-flow] .tl-flow-none")).isDisplayed(), "an empty result is announced");
        search.clear();
        search.sendKeys("x", Keys.BACK_SPACE);
        new WebDriverWait(driver, WAIT).until(ignored -> count(js, "[data-flow] .tl-node.is-filtered") == 0);
    }

    /** A step or operation is opened and closed from the keyboard through the native disclosure. */
    static void keyboardDisclosure(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        click(driver, "[data-flow-action='collapse']");
        WebElement summary = driver.findElement(By.cssSelector("[data-flow] .tl-node > details > summary"));
        assertEquals(Boolean.TRUE, js.executeScript("arguments[0].focus(); return document.activeElement === arguments[0];", summary),
                "a step summary takes keyboard focus");
        summary.sendKeys(Keys.ENTER);
        new WebDriverWait(driver, WAIT).until(ignored -> (Boolean) js.executeScript("return arguments[0].parentElement.open", summary));
        summary.sendKeys(Keys.ENTER);
        new WebDriverWait(driver, WAIT).until(ignored -> !(Boolean) js.executeScript("return arguments[0].parentElement.open", summary));
    }

    /** A request is reachable from its step and from session telemetry, in both directions. */
    static void stepAndTelemetryNavigation(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        click(driver, "[data-flow-action='collapse']");
        String telemetryId = (String) js.executeScript("""
                const link = document.querySelector('[data-flow] li[id*="tl-net-"] > a.tl-ref');
                return link ? link.getAttribute('href').slice(1) : null;
                """);
        assertTrue(telemetryId != null && telemetryId.contains("tl-tel-"), "a stored request links to session telemetry");
        // The link sits inside collapsed sections; following it opens the telemetry view at that request.
        js.executeScript("location.hash = arguments[0]", telemetryId);
        WebElement row = driver.findElement(By.id(telemetryId));
        new WebDriverWait(driver, WAIT).until(ignored -> row.isDisplayed());
        assertEquals(Boolean.TRUE, js.executeScript("return document.querySelector('details.tl-telemetry').open"));

        WebElement back = row.findElement(By.cssSelector("a[href*='tl-net-']"));
        String requestId = back.getAttribute("href").substring(back.getAttribute("href").indexOf('#') + 1);
        back.click();
        WebElement request = driver.findElement(By.id(requestId));
        new WebDriverWait(driver, WAIT).until(ignored -> request.isDisplayed());
        assertEquals(Boolean.TRUE, js.executeScript("""
                for (let node = arguments[0].parentElement; node; node = node.parentElement) {
                  if (node.tagName === 'DETAILS' && !node.open) return false;
                }
                return true;
                """, request), "the owning step and its network section are opened");
        assertEquals(1L, count(js, "[id='" + requestId + "']"), "the request is stored in one place");

        // Telemetry filter and search.
        List<WebElement> failedOnly = driver.findElements(By.cssSelector("[data-telemetry-filter='failed']"));
        long rows = visible(js, "table.tl-telemetry-table tbody tr");
        if (!failedOnly.isEmpty() && failedOnly.get(0).isEnabled()) {
            js.executeScript("arguments[0].scrollIntoView({block:'center'})", failedOnly.get(0));
            failedOnly.get(0).click();
            assertEquals(Boolean.TRUE, js.executeScript("""
                    return Array.from(document.querySelectorAll('table.tl-telemetry-table tbody tr'))
                      .filter(row => !row.hidden).every(row => row.dataset.failed === 'true');
                    """));
            driver.findElement(By.cssSelector("details.tl-telemetry [data-telemetry-filter='all']")).click();
            assertEquals(rows, visible(js, "table.tl-telemetry-table tbody tr"));
        }
    }

    /** The command axis has its own filters, and hiding the network sections does not hide it. */
    static void commandAxis(WebDriver driver) {
        JavascriptExecutor js = (JavascriptExecutor) driver;
        String rows = "table.tl-command-table tbody tr";
        assertEquals(0L, count(js, rows), "the table is built when it is opened");
        js.executeScript("document.querySelector('details.tl-command-axis').open = true");
        new WebDriverWait(driver, WAIT).until(ignored -> count(js, rows) > 0);
        long all = visible(js, rows);
        for (String filter : List.of("test", "lens-operation", "lens-diagnostic", "poll", "event", "outside", "error")) {
            WebElement chip = driver.findElement(By.cssSelector(".tl-command-axis [data-command-filter='" + filter + "']"));
            if (!chip.isEnabled()) continue;
            js.executeScript("arguments[0].scrollIntoView({block:'center'})", chip);
            chip.click();
            assertEquals(Boolean.TRUE, js.executeScript("""
                    const shown = Array.from(document.querySelectorAll('table.tl-command-table tbody tr')).filter(row => !row.hidden);
                    return shown.length > 0 && shown.every(row => row.dataset.tags.split(' ').includes(arguments[0]));
                    """, filter), filter);
        }
        driver.findElement(By.cssSelector(".tl-command-axis [data-command-filter='all']")).click();
        assertEquals(all, visible(js, rows));
        WebElement network = driver.findElement(By.cssSelector("[data-flow-toggle='network']"));
        js.executeScript("arguments[0].scrollIntoView({block:'center'})", network);
        network.click();
        assertEquals(all, visible(js, rows), "commands are not network events");
        network.click();
    }

    static void failedReport(WebDriver driver, Path report) {
        openedFailedReport(driver, report);
        JavascriptExecutor js = (JavascriptExecutor) driver;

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
        click(driver, ".tl-seg [data-variant='hud']");

        failureScreenshot(driver);
        flowControls(driver, "place order");
        keyboardDisclosure(driver);
        stepAndTelemetryNavigation(driver);

        // Copy failure summary writes the plain summary and announces it.
        js.executeScript("window.scrollTo(0, 0)");
        js.executeScript("window.__copied = null; navigator.clipboard.writeText = text => { window.__copied = text; return Promise.resolve(); };");
        click(driver, "[data-copy-target='tl-copy-text']");
        String copied = (String) js.executeScript("return window.__copied");
        assertTrue(copied != null && copied.contains("Order confirmation") && copied.contains("Failed step"), copied);
        assertEquals("Copied", driver.findElement(By.id("tl-copy-status")).getAttribute("textContent"));

        // Technical details open in full width and keep the legacy sections.
        WebElement details = driver.findElement(By.id("technical-details"));
        WebElement summary = details.findElement(By.cssSelector(":scope > summary"));
        js.executeScript("arguments[0].scrollIntoView({block:'center'})", summary);
        summary.click();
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
        assertEquals(List.of(), brokenLocalLinks(js, report), "every local link of the suite report points to an existing file");
        assertEquals(List.of(), brokenImages(js), "every image of the suite report loads");

        // Test executions: Test -> Attempt -> Step -> Action, with failed attempts open.
        assertTrue(count(js, ".tl-suite-flow .tl-node[data-kind='test']") >= 2, "tests are listed");
        assertEquals(Boolean.TRUE, js.executeScript("""
                const failed = Array.from(document.querySelectorAll('.tl-suite-flow .tl-node[data-kind="attempt"][data-failed="true"] > details'));
                const passed = Array.from(document.querySelectorAll('.tl-suite-flow .tl-node[data-kind="attempt"][data-failed="false"] > details'));
                return failed.length > 0 && failed.every(details => details.open) && passed.every(details => !details.open);
                """), "failed attempts start expanded, passed attempts collapsed");
        assertEquals(Boolean.TRUE, js.executeScript("""
                return Array.from(document.querySelectorAll('.tl-suite-flow .tl-node[data-kind="attempt"][data-failed="true"]'))
                  .every(attempt => attempt.querySelector('.tl-attempt-why') && attempt.querySelector('.tl-attempt-why').offsetParent !== null);
                """), "a failed attempt states its cause without a click");

        String first = firstTestName(js);
        WebElement duration = driver.findElement(By.xpath("//table[@data-sortable]//th[.//button[normalize-space()='Duration']]"));
        js.executeScript("arguments[0].scrollIntoView({block:'center'})", duration);
        duration.findElement(By.tagName("button")).click();
        assertEquals("ascending", duration.getAttribute("aria-sort"));
        String shortest = firstTestName(js);
        duration.findElement(By.tagName("button")).click();
        assertEquals("descending", duration.getAttribute("aria-sort"));
        assertNotEquals(shortest, firstTestName(js));
        assertNotEquals(null, first);

        // A test link opens the matching attempt in the test flow.
        WebElement link = driver.findElement(By.cssSelector("table[data-sortable] tbody tr td a"));
        js.executeScript("arguments[0].scrollIntoView({block:'center'})", link);
        link.click();
        new WebDriverWait(driver, WAIT).until(ignored -> (Boolean) js.executeScript("""
                const target = document.getElementById(decodeURIComponent(location.hash.slice(1)));
                return !!target && target.offsetParent !== null && target.matches('.tl-node[data-kind="attempt"]')
                  && target.querySelector(':scope > details').open;
                """));
    }

    /** Without JavaScript the report stays readable: the flow, the cause and the screenshot are visible. */
    static void readableWithoutScript(WebDriver driver, Path report) {
        HasCdp cdp = (HasCdp) driver;
        cdp.executeCdpCommand("Emulation.setScriptExecutionDisabled", Map.of("value", true));
        try {
            driver.get(report.toUri().toString());
            assertFalse(driver.findElement(By.cssSelector(".tl-flow-tools")).isDisplayed());
            assertFalse(driver.findElement(By.cssSelector("[data-copy-target]")).isDisplayed());
            assertTrue(driver.findElement(By.cssSelector(".tl-why .tl-sentence")).isDisplayed());
            assertTrue(shot(driver, "hud").isDisplayed());
            // The failed path is open in the markup itself, and every other step opens with the native disclosure.
            List<WebElement> failed = driver.findElements(By.cssSelector("[data-flow] .tl-node[data-failed='true'] > details > summary"));
            assertFalse(failed.isEmpty());
            assertTrue(failed.stream().allMatch(WebElement::isDisplayed));
            WebElement collapsed = driver.findElement(By.cssSelector("[data-flow] .tl-node.is-step[data-failed='false'] > details > summary"));
            collapsed.click();
            assertTrue(collapsed.findElement(By.xpath("..")).getAttribute("open") != null, "native disclosure works without script");
        } finally {
            cdp.executeCdpCommand("Emulation.setScriptExecutionDisabled", Map.of("value", false));
        }
    }

    /** Local {@code href} and {@code src} targets of the open page that do not exist next to the report. */
    static List<String> brokenLocalLinks(JavascriptExecutor js, Path report) {
        @SuppressWarnings("unchecked")
        List<String> links = (List<String>) js.executeScript("""
                return Array.from(document.querySelectorAll('[href],[src]'))
                  .map(element => element.getAttribute('href') || element.getAttribute('src'))
                  .filter(link => link && !link.startsWith('#') && !link.startsWith('data:') && !/^https?:/i.test(link));
                """);
        Path directory = report.toAbsolutePath().getParent().normalize();
        List<String> broken = new ArrayList<>();
        for (String link : links) {
            String target = link.contains("#") ? link.substring(0, link.indexOf('#')) : link;
            if (target.isEmpty()) continue;
            if (target.matches("^[A-Za-z][A-Za-z0-9+.-]*:.*") || target.startsWith("/") || target.contains("\\")) {
                broken.add("machine-specific link: " + link);
                continue;
            }
            Path file = directory.resolve(URLDecoder.decode(target.replace("+", "%2B"), StandardCharsets.UTF_8)).normalize();
            try {
                if (!file.startsWith(directory)) broken.add("link leaves the report directory: " + link);
                else if (!Files.isRegularFile(file) || Files.size(file) == 0) broken.add("missing file: " + link);
            } catch (IOException unreadable) {
                broken.add("unreadable file: " + link);
            }
        }
        return broken;
    }

    /** Images of the open page that the browser could not load. */
    static List<String> brokenImages(JavascriptExecutor js) {
        // Thumbnails inside collapsed sections are lazy; ask the browser to load them now from the same relative paths.
        js.executeScript("Array.from(document.images).forEach(img => { if (img.loading === 'lazy') img.loading = 'eager'; });");
        new WebDriverWait((WebDriver) js, WAIT).until(ignored -> (Boolean) js.executeScript(
                "return Array.from(document.images).filter(img => img.getAttribute('src')).every(img => img.complete)"));
        @SuppressWarnings("unchecked")
        List<String> broken = (List<String>) js.executeScript("""
                return Array.from(document.images).filter(img => img.getAttribute('src') && img.naturalWidth === 0)
                  .map(img => img.getAttribute('src'));
                """);
        return broken;
    }

    private static String firstTestName(JavascriptExecutor js) {
        return (String) js.executeScript("return document.querySelector('table[data-sortable] tbody tr td').textContent");
    }

    private static WebElement shot(WebDriver driver, String variant) {
        return driver.findElement(By.cssSelector(".tl-shot[data-shot-group='why'][data-variant='" + variant + "']"));
    }

    private static void click(WebDriver driver, String css) {
        WebElement element = driver.findElement(By.cssSelector(css));
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'})", element);
        element.click();
    }

    private static long count(JavascriptExecutor js, String css) {
        return ((Number) js.executeScript("return document.querySelectorAll(arguments[0]).length", css)).longValue();
    }

    private static long visible(JavascriptExecutor js, String css) {
        return ((Number) js.executeScript(
                "return Array.from(document.querySelectorAll(arguments[0])).filter(node => node.offsetParent !== null && !node.hidden).length", css))
                .longValue();
    }
}
