package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.By;
import org.openqa.selenium.ImmutableCapabilities;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.ui.ExpectedConditions;
import org.openqa.selenium.support.ui.WebDriverWait;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests select elements by the data they look for. No file of a failed session may contain that data. */
class SelectorPrivacyTest {
    @TempDir Path output;

    @Test
    void personalDataAndSecretsOfATestReachNoFileAndNoLog() throws Exception {
        List<String> canaries = List.of("canary.jan@example.com", "canary.jan%40example.com", "48600700811", "600 700 822",
                "4111 1111 1111 1122", "canary-typed", "canary-argument", "canary-source", "canary-token", "canary-password");
        PrintStream console = System.out;
        ByteArrayOutputStream printed = new ByteArrayOutputStream();
        System.setOut(new PrintStream(printed, true, StandardCharsets.UTF_8));
        try {
            run(RedactionPolicy.defaults());
        } finally {
            System.setOut(console);
        }
        assertAbsent(canaries, contents(output));
        assertAbsent(canaries, Map.of("console", printed.toString(StandardCharsets.UTF_8)));
    }

    @Test
    void namesInSelectorsAreRemovedOnRequest() throws Exception {
        run(RedactionPolicy.builder().maskSelectorLiterals(true).build());
        assertAbsent(List.of("Canary Kowalska", "Canary Link"), contents(output));
    }

    /** The observing facade describes elements in free text, and is the only source when the driver has no executor. */
    private void observe(TestLens lens, WebDriver driver) {
        WebDriver observed = lens.observeDriver();
        WebElement row = observed.findElement(By.xpath("//tr[td='canary.jan@example.com' or td='48600700811' or td='Canary Kowalska']"));
        row.click();
        lens.locator(By.linkText("Canary Link")).click();
        row.findElement(By.linkText("Canary Link")).click();
    }

    private void run(RedactionPolicy policy) {
        CommandCaptureTest.RemoteEnd remote = new CommandCaptureTest.RemoteEnd();
        RemoteWebDriver driver = new RemoteWebDriver(remote, new ImmutableCapabilities("browserName", "chrome"));
        TestLens lens = TestLens.attach(driver, TestLensOptions.builder().outputRoot(output).redactionPolicy(policy)
                .overlayConfig(OverlayConfig.builder().enabled(false).build()).build());
        lens.startSession("customer search");
        driver.get("https://user:canary-password@example.com/find/canary.jan@example.com?q=canary.jan%40example.com&access_token=canary-token");
        WebElement field = driver.findElement(By.xpath("//tr[td='canary.jan@example.com']//input[@data-phone='48600700811']"));
        field.sendKeys("canary-typed");
        field.findElement(By.xpath(".//b[.='4111 1111 1111 1122']")).click();
        driver.executeScript("/* canary-source */ return arguments[0]", "canary-argument");
        observe(lens, driver);
        By customer = By.xpath("//td[text()='Canary Kowalska' or text()='600 700 822']");
        Throwable failure = assertThrows(RuntimeException.class, () -> lens.step("Find the customer", () -> {
            remote.missing = 1;
            assertThrows(RuntimeException.class, () -> driver.findElement(By.linkText("Canary Link")));
            remote.missing = Integer.MAX_VALUE;
            assertThrows(RuntimeException.class, () -> lens.locator(customer).waitUntilVisible(Duration.ofMillis(40)));
            new WebDriverWait(driver, Duration.ofMillis(40)).pollingEvery(Duration.ofMillis(5))
                    .until(ExpectedConditions.visibilityOfElementLocated(customer));
        }));
        lens.finishFailed(failure);
    }

    private static void assertAbsent(List<String> canaries, Map<String, String> contents) {
        assertTrue(!contents.isEmpty());
        TreeMap<String, String> found = new TreeMap<>();
        contents.forEach((name, text) -> canaries.stream().filter(text::contains).forEach(canary -> {
            int at = text.indexOf(canary);
            found.put(name + " " + canary, text.substring(Math.max(0, at - 120), Math.min(text.length(), at + 60)));
        }));
        assertEquals(Map.of(), found);
    }

    /** Every file below the directory, also those inside archives. */
    private static Map<String, String> contents(Path root) throws IOException {
        Map<String, String> result = new TreeMap<>();
        try (Stream<Path> files = Files.walk(root)) {
            for (Path file : files.filter(Files::isRegularFile).toList()) {
                String name = root.relativize(file).toString();
                if (name.endsWith(".zip")) {
                    try (InputStream in = Files.newInputStream(file); ZipInputStream zip = new ZipInputStream(in)) {
                        for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                            result.put(name + "!" + entry.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                        }
                    }
                }
                result.put(name, new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1));
            }
        }
        return result;
    }
}
