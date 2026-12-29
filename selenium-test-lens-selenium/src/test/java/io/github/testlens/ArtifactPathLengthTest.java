package io.github.testlens;

import io.github.testlens.selenium.evidence.FailureBundleOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureOptions;
import io.github.testlens.selenium.evidence.ScreenshotCaptureResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.OutputType;
import org.openqa.selenium.TakesScreenshot;
import org.openqa.selenium.WebDriver;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Windows programs without long-path support, browsers among them, open paths of at most 259 characters. A CI agent
 * already spends many of them on its nested work directory, so what Test Lens adds below the output root is bounded.
 */
class ArtifactPathLengthTest {
    /** Documented in docs/observability/reports.md. */
    private static final int MAX_BELOW_OUTPUT_ROOT = 150;
    private static final String LONG_NAME = "LoginAfterSmsPasswordResetTest.customerSignsInAfterResettingThePasswordBySms"
            + "WithAnExpiredCode".repeat(12);

    @TempDir
    Path temp;

    @Test
    void filesOfALongNamedAndRepeatedlyRetriedTestStayWithinTheDocumentedLength() throws Exception {
        Path outputRoot = temp.resolve("out");
        Set<Path> directories = new HashSet<>();
        for (int attempt = 1; attempt <= 4; attempt++) {
            TestLens lens = TestLens.attach(driver(), TestLensOptions.builder().outputRoot(outputRoot)
                    .failureBundleOptions(FailureBundleOptions.complete()).build());
            lens.startSession(LONG_NAME).describeAttempt(LONG_NAME, attempt);
            ScreenshotCaptureResult step = lens.captureScreenshot("the form " + "before the second factor ".repeat(20),
                    ScreenshotCaptureOptions.builder().outputDirectory(outputRoot.resolve("screenshots")).build());
            assertTrue(step.isCaptured(), step.status() + ": " + step.message());
            TestLensFinalizationResult result = lens.finishFailed(new AssertionError("failure"));

            assertTrue(directories.add(result.outputDirectory()), "every attempt keeps its own directory");
            assertEquals(List.of(), ReportLinks.problems(result.htmlReport()));
            assertTrue(Files.readString(result.htmlReport()).contains(LONG_NAME), "the report shows the full test name");
            Path unzipped = temp.resolve("unzipped-" + attempt);
            unzip(result.failureBundleArchive().orElseThrow(), unzipped);
            assertEquals(List.of(), ReportLinks.problems(unzipped.resolve("report.html")));
            assertTrue(ReportLinks.local(Files.readString(unzipped.resolve("report.html"))).stream()
                    .anyMatch(link -> link.startsWith("assets/screenshots/")), "the step screenshot is part of the package");
        }
        try (var files = Files.walk(outputRoot)) {
            for (Path file : files.toList()) {
                int added = file.toString().length() - outputRoot.toString().length();
                assertTrue(added <= MAX_BELOW_OUTPUT_ROOT, added + " characters: " + outputRoot.relativize(file));
            }
        }
    }

    @Test
    void shortNamesAreKeptAndLongNamesThatShareAPrefixStayApart() {
        Path root = temp.resolve("names");
        assertEquals("logintest.signin-invocation-1", readable(root, "LoginTest.signIn [invocation 1]"));
        String first = readable(root, LONG_NAME + " A");
        String second = readable(root, LONG_NAME + " B");
        assertTrue(first.startsWith("loginaftersmspasswordresettest."), first);
        assertNotEquals(first, second);
        assertEquals(first, readable(root, LONG_NAME + " A"), "the same test always uses the same directory name");
    }

    private static String readable(Path root, String name) {
        TestLens lens = TestLens.attach(driver(), TestLensOptions.builder().outputRoot(root).build());
        lens.startSession(name);
        return lens.finishPassed().outputDirectory().getParent().getFileName().toString();
    }

    private static void unzip(Path archive, Path target) throws Exception {
        try (ZipFile zip = new ZipFile(archive.toFile())) {
            for (ZipEntry entry : java.util.Collections.list(zip.entries())) {
                Path file = target.resolve(entry.getName()).normalize();
                assertTrue(file.startsWith(target), entry.getName());
                Files.createDirectories(file.getParent());
                try (var in = zip.getInputStream(entry)) { Files.copy(in, file); }
            }
        }
    }

    private static WebDriver driver() {
        return (WebDriver) Proxy.newProxyInstance(ArtifactPathLengthTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class, TakesScreenshot.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getScreenshotAs")) return ((OutputType<?>) args[0]).convertFromPngBytes(png());
                    if (method.getName().equals("findElements")) return List.of();
                    if (method.getName().equals("toString")) return "driver";
                    if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                    if (method.getName().equals("equals")) return proxy == args[0];
                    if (method.getReturnType() == String.class) return "";
                    if (method.getReturnType() == boolean.class) return false;
                    return null;
                });
    }

    private static byte[] png() throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(4, 4, java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }
}
