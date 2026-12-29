package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactStatus;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Report artifact integrity: a report links only verified files, with links that survive moving the report. */
class ReportArtifactIntegrityTest {
    @TempDir
    Path temp;

    @Test
    void capturedScreenshotIsPackagedVerifiedAndPresentedWithItsOwner() throws Exception {
        Path external = png(temp.resolve("agent-work").resolve("shots").resolve("login.png"));
        UiTestLensSession session = failedSession("LoginTest.loginAfterSmsPassReset");
        session.describeAttempt("LoginTest#loginAfterSmsPassReset", 2);
        TraceArtifact attached = session.attachArtifact(TraceArtifact.screenshot("Failure diagnostic", external)
                .withMetadata(TraceArtifact.PURPOSE, "failure-diagnostic"));
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("report").resolve("index.html"));
        String html = Files.readString(report);

        assertFalse(attached.id().isBlank(), "every artifact has a unique id");
        String packaged = "assets/screenshots/failure-diagnostic-" + shortId(attached) + ".png";
        assertTrue(Files.isRegularFile(report.getParent().resolve(packaged)), "the file is copied into the report package");
        assertEquals(List.of(), ReportLinkChecker.problems(html, report.getParent()));
        assertTrue(html.contains("<a class=\"tl-shot tl-zoom\" data-zoom data-shot-group=\"why\" data-variant=\"hud\" href=\""
                + packaged + "\"><img src=\"" + packaged + "\""), "thumbnail that zooms, in the failure panel");
        assertTrue(html.contains("LoginTest.loginAfterSmsPassReset · attempt 2"), "the screenshot names its test and attempt");
        assertTrue(html.contains("data-artifact-status=\"CAPTURED\""));
        assertFalse(html.contains(temp.toString()), "no path of the producing machine");
        assertFalse(html.contains(temp.toString().replace('\\', '/')));
        assertFalse(html.contains("file:"));

        String manifest = Files.readString(report.getParent().resolve("index.manifest.json"));
        assertTrue(manifest.contains("\"id\":\"" + attached.id() + "\""), manifest);
        assertTrue(manifest.contains("\"status\":\"CAPTURED\""));
        assertTrue(manifest.contains("\"path\":\"" + packaged + "\""));
        assertTrue(manifest.contains("\"attempt\":\"2\""));
        assertTrue(manifest.contains("\"sizeBytes\":" + Files.size(external)));
        assertTrue(manifest.contains("\"sha256\":\"" + sha256(external) + "\""));
        assertFalse(manifest.contains(temp.toString().replace("\\", "\\\\")), "the manifest holds package paths only");
    }

    @Test
    void failedAttachedOperationShowsItsScreenshotInlineInTheFlow() throws Exception {
        Path external = png(temp.resolve("out").resolve("step.png"));
        UiTestLensSession session = failedSession("Inline");
        session.attachArtifact(TraceArtifact.screenshot("Failure diagnostic", external)
                .withMetadata(TraceArtifact.PURPOSE, "failure-diagnostic"));
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("inline").resolve("report.html"));
        String html = Files.readString(report);

        int failedOperation = html.indexOf("data-kind=\"wait\" data-failed=\"true\"");
        int shots = html.indexOf("<div class=\"tl-node-shots\"><h4>Screenshot at failure</h4>", failedOperation);
        int nextNode = html.indexOf("<li class=\"tl-node", failedOperation + 1);
        assertTrue(failedOperation >= 0 && shots > failedOperation, "the failed operation carries the failure screenshot");
        assertTrue(nextNode < 0 || shots < nextNode, "inside the failed operation, not after it");
        assertTrue(html.indexOf("Open full image", shots) > shots);
        assertEquals(List.of(), ReportLinkChecker.problems(html, report.getParent()));
    }

    @Test
    void unavailableScreenshotsAreExplainedAndNeverLinked() throws Exception {
        record Case(TraceArtifactStatus status, String label, String reason) {}
        List<Case> cases = List.of(
                new Case(TraceArtifactStatus.CAPTURE_FAILED, "Capture failed", "The browser returned no image"),
                new Case(TraceArtifactStatus.REDACTION_FAILED, "Redaction failed", "A required visual mask could not be applied"),
                new Case(TraceArtifactStatus.WRITE_FAILED, "Write failed", "The disk is full"),
                new Case(TraceArtifactStatus.SKIPPED_BY_CONFIGURATION, "Skipped by configuration", "Disabled by screenshotOnFailure=false"));
        for (Case scenario : cases) {
            UiTestLensSession session = failedSession("Unavailable " + scenario.status());
            session.attachArtifact(TraceArtifact.unavailable("Failure diagnostic", TraceArtifactType.SCREENSHOT,
                    scenario.status(), scenario.reason()).withMetadata(TraceArtifact.PURPOSE, "failure-diagnostic"));
            Path directory = temp.resolve("unavailable-" + scenario.status());
            Path report = new TraceHtmlExporter().exportTo(failed(session), directory.resolve("report.html"));
            String html = Files.readString(report);

            assertTrue(html.contains("data-artifact-status=\"" + scenario.status() + "\">" + scenario.label() + "</span>"),
                    scenario.status() + " is stated in the report");
            assertTrue(html.contains(scenario.reason()), "with its reason");
            assertFalse(html.contains("<img src="), "no image element for a file that does not exist");
            assertEquals(List.of(), ReportLinkChecker.localLinks(html), "and no link to it");
            assertFalse(Files.exists(directory.resolve("assets")), "nothing is packaged");
            assertTrue(Files.readString(directory.resolve("report.manifest.json"))
                    .contains("\"status\":\"" + scenario.status() + "\""));
        }
    }

    @Test
    void fileDeletedBeforeTheReportIsReportedMissing() throws Exception {
        Path vanished = png(temp.resolve("gone.png"));
        UiTestLensSession session = failedSession("Missing");
        session.attachScreenshot("Before submit", vanished);
        Files.delete(vanished);
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("missing").resolve("report.html"));
        String html = Files.readString(report);

        assertTrue(html.contains("data-artifact-status=\"MISSING\">Missing</span>"));
        assertTrue(html.contains("The file was not found when the report was generated"));
        assertEquals(List.of(), ReportLinkChecker.localLinks(html));
        assertFalse(html.contains("<img src="));
    }

    @Test
    void emptyFileIsNotPublished() throws Exception {
        Path empty = Files.createFile(temp.resolve("empty.png"));
        UiTestLensSession session = failedSession("Empty");
        session.attachScreenshot("Empty", empty);
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("empty").resolve("report.html"));
        String html = Files.readString(report);

        assertTrue(html.contains("data-artifact-status=\"WRITE_FAILED\""));
        assertEquals(List.of(), ReportLinkChecker.localLinks(html));
    }

    @Test
    void movedReportDirectoryKeepsEveryLinkWorking() throws Exception {
        Path source = png(temp.resolve("ci-agent").resolve("work").resolve("shot.png"));
        UiTestLensSession session = failedSession("Moved");
        session.attachScreenshot("Before submit", source);
        session.attachArtifact(TraceArtifact.screenshot("Failure diagnostic", png(temp.resolve("ci-agent").resolve("f.png")))
                .withMetadata(TraceArtifact.PURPOSE, "failure-diagnostic"));
        Path original = temp.resolve("produced");
        new TraceHtmlExporter().exportTo(failed(session), original.resolve("report.html"));

        // The report travels: the directory is moved and the machine that produced it is gone.
        Path moved = temp.resolve("downloaded from CI").resolve("report copy");
        Files.createDirectories(moved.getParent());
        Files.move(original, moved);
        deleteTree(temp.resolve("ci-agent"));

        String html = Files.readString(moved.resolve("report.html"));
        List<String> links = ReportLinkChecker.localLinks(html);
        assertFalse(links.isEmpty());
        assertEquals(List.of(), ReportLinkChecker.problems(html, moved));
        assertFalse(html.contains("ci-agent"));
    }

    @Test
    void pathsWithSpacesAndSpecialCharactersResolve() throws Exception {
        Path directory = temp.resolve("raport nr 1 (100%) #final zażółć & co");
        Path inPlace = png(directory.resolve("zrzut ekranu #1 100%.png"));
        Path external = png(temp.resolve("źródło z odstępem").resolve("po kliknięciu.png"));
        UiTestLensSession session = failedSession("Special characters");
        session.attachScreenshot("In place", inPlace);
        session.attachScreenshot("External", external);
        Path report = new TraceHtmlExporter().exportTo(failed(session), directory.resolve("report.html"));
        String html = Files.readString(report);

        assertEquals(List.of(), ReportLinkChecker.problems(html, directory));
        assertTrue(html.contains("href=\"zrzut%20ekranu%20%231%20100%25.png\""),
                "a file inside the report directory is linked in place, percent-encoded");
        assertFalse(html.contains("źródło z odstępem"), "the external directory is not written");
    }

    @Test
    void selfContainedReportEmbedsImagesAndLinksNoLocalFile() throws Exception {
        Path external = png(temp.resolve("shots").resolve("embedded.png"));
        UiTestLensSession session = failedSession("Embedded");
        session.attachArtifact(TraceArtifact.screenshot("Failure diagnostic", external)
                .withMetadata(TraceArtifact.PURPOSE, "failure-diagnostic"));
        TraceHtmlExportOptions options = TraceHtmlExportOptions.builder().embedArtifacts(true).build();
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("single").resolve("report.html"), options);
        String html = Files.readString(report);

        assertEquals(List.of(), ReportLinkChecker.localLinks(html), "a single file needs nothing next to it");
        assertEquals(1, count(html, "src=\"data:image/png;base64,"), "the image is stored once");
        assertFalse(Files.exists(report.getParent().resolve("assets")));
        assertEquals(List.of(), ReportLinkChecker.problems(html, report.getParent()));
        assertTrue(new TraceHtmlExporter().export(failed(session), options).contains("src=\"data:image/png;base64,"),
                "the string export can carry the image too");
    }

    @Test
    void stringExportAndDisabledPackagingNeverLinkAFileOutsideThePackage() throws Exception {
        Path external = png(temp.resolve("elsewhere").resolve("shot.png"));
        UiTestLensSession session = failedSession("Not packaged");
        session.attachScreenshot("Before submit", external);

        String text = new TraceHtmlExporter().export(failed(session));
        assertEquals(List.of(), ReportLinkChecker.localLinks(text));
        assertTrue(text.contains("Captured, not packaged"));

        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("no-copy").resolve("report.html"),
                TraceHtmlExportOptions.builder().packageArtifacts(false).build());
        String html = Files.readString(report);
        assertEquals(List.of(), ReportLinkChecker.localLinks(html));
        assertTrue(html.contains("artifact packaging is disabled"));
        assertFalse(Files.exists(report.getParent().resolve("assets")));
    }

    @Test
    void longCustomIdsAndPurposesGetShortNamesThatStayApart() throws Exception {
        UiTestLensSession session = failedSession("Custom ids");
        String id = "checkout-step-with-a-very-long-custom-identifier-".repeat(5);
        String purpose = "evidence-required-by-the-audit-of-the-payment-process";
        for (String suffix : List.of("1", "2")) {
            session.attachArtifact(TraceArtifact.screenshot("Shot " + suffix, png(temp.resolve("in" + suffix).resolve("a.png"), suffix.hashCode()))
                    .withMetadata(TraceArtifact.ID, id + suffix).withMetadata(TraceArtifact.PURPOSE, purpose));
        }
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("custom").resolve("report.html"));
        assertEquals(List.of(), ReportLinkChecker.problems(Files.readString(report), report.getParent()));
        try (var files = Files.list(report.getParent().resolve("assets/screenshots"))) {
            List<String> names = files.map(file -> file.getFileName().toString()).toList();
            assertEquals(2, names.size(), names.toString());
            assertTrue(names.stream().allMatch(name -> name.length() <= 40), names.toString());
        }
    }

    private static String shortId(TraceArtifact artifact) {
        return artifact.id().replace("-", "").substring(0, 16);
    }

    @Test
    void sameNamedScreenshotsOfParallelSessionsNeverShareAFile() throws Exception {
        UiTestLensSession first = failedSession("Parallel A");
        UiTestLensSession second = failedSession("Parallel B");
        TraceArtifact a = first.attachScreenshot("failure", png(temp.resolve("a").resolve("failure.png"), 0x10));
        TraceArtifact b = second.attachScreenshot("failure", png(temp.resolve("b").resolve("failure.png"), 0x80));
        Path report = new TraceHtmlExporter().exportSuiteTo(List.of(failed(first), failed(second)), temp.resolve("suite").resolve("index.html"));
        String html = Files.readString(report);

        assertFalse(a.id().equals(b.id()));
        Path packagedA = report.getParent().resolve("assets/screenshots/screenshot-" + shortId(a) + ".png");
        Path packagedB = report.getParent().resolve("assets/screenshots/screenshot-" + shortId(b) + ".png");
        assertEquals(sha256(temp.resolve("a").resolve("failure.png")), sha256(packagedA));
        assertEquals(sha256(temp.resolve("b").resolve("failure.png")), sha256(packagedB));
        assertEquals(List.of(), ReportLinkChecker.problems(html, report.getParent()));
        // Each screenshot is presented with the session it belongs to.
        Matcher owner = Pattern.compile("data-artifact-id=\"" + a.id() + "\">.*?<figcaption>.*?</figcaption>", Pattern.DOTALL).matcher(html);
        assertTrue(owner.find());
        assertTrue(owner.group().contains("Parallel A"));
        assertFalse(owner.group().contains("Parallel B"));
    }

    @Test
    void secretInAnArtifactPathNeverBreaksOrLeaksTheLink() throws Exception {
        // The redaction policy rewrites the recorded path; the link must still be built from the real file.
        String secret = "s3cr3t-token-value";
        Path file = png(temp.resolve("out-" + secret).resolve("shot.png"));
        UiTestLensSession session = UiTestLensSession.start("Secret path", io.github.testlens.core.trace.RetryOutcomePolicy.REPORT_ONLY, 0,
                io.github.testlens.core.redaction.RedactionPolicy.builder().secret(secret).build());
        session.attachScreenshot("Shot", file);
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("secret").resolve("report.html"));
        String html = Files.readString(report);

        assertFalse(html.contains(secret));
        assertFalse(Files.readString(report.getParent().resolve("report.manifest.json")).contains(secret));
        assertEquals(1, ReportLinkChecker.localLinks(html).stream().distinct().count());
        assertEquals(List.of(), ReportLinkChecker.problems(html, report.getParent()));
    }

    @Test
    void fileInsideTheReportDirectoryWhoseNameWasRedactedIsNotLinkedUnderItsRealName() throws Exception {
        String secret = "s3cr3t-token-value";
        Path directory = temp.resolve("inside");
        Path file = png(directory.resolve("shots").resolve("shot-" + secret + ".png"));
        UiTestLensSession session = UiTestLensSession.start("Secret name", io.github.testlens.core.trace.RetryOutcomePolicy.REPORT_ONLY, 0,
                io.github.testlens.core.redaction.RedactionPolicy.builder().secret(secret).build());
        TraceArtifact attached = session.attachScreenshot("Shot", file);
        Path report = new TraceHtmlExporter().exportTo(failed(session), directory.resolve("report.html"));
        String html = Files.readString(report);

        assertFalse(html.contains(secret), "the on-disk name is not shown");
        assertFalse(Files.readString(directory.resolve("report.manifest.json")).contains(secret));
        assertTrue(ReportLinkChecker.localLinks(html).stream().allMatch(link -> link.startsWith("assets/screenshots/")),
                "the image is packaged under a neutral name: " + ReportLinkChecker.localLinks(html));
        assertTrue(html.contains(attached.id()), "named by the artifact id");
        assertEquals(List.of(), ReportLinkChecker.problems(html, directory));
    }

    @Test
    void disabledArtifactsAreNeitherCopiedNorEmbedded() throws Exception {
        Path external = png(temp.resolve("elsewhere").resolve("shot.png"));
        UiTestLensSession session = failedSession("No artifacts");
        session.attachScreenshot("Shot", external);
        Path report = new TraceHtmlExporter().exportTo(failed(session), temp.resolve("off").resolve("report.html"),
                TraceHtmlExportOptions.builder().includeArtifacts(false).build());
        Path embedded = new TraceHtmlExporter().exportTo(session, temp.resolve("off-embedded").resolve("report.html"),
                TraceHtmlExportOptions.builder().includeArtifacts(false).embedArtifacts(true).build());

        assertFalse(Files.exists(report.getParent().resolve("assets")), "nothing is copied when artifacts are excluded");
        assertEquals(List.of(), ReportLinkChecker.localLinks(Files.readString(report)));
        assertFalse(Files.readString(embedded).contains("data:image/png"), "nothing is embedded either");
    }

    @Test
    void machinePathsAreRemovedOnlyWhereTheyStartAPathNotInsideUrlsOrOtherNames() throws Exception {
        Path directory = temp.resolve("scrub");
        String forward = directory.toAbsolutePath().normalize().toString().replace('\\', '/');
        String url = "https://files.example/mirror/" + forward.replace(":", "") + "/index.html";
        String mirrored = "https://files.example/" + forward + "/index.html";
        UiTestLensSession session = failedSession("Scrub");
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.INFO, "note")
                .attribute("metadata.url", url).attribute("metadata.mirror", mirrored)
                .attribute("metadata.picture", "https://app.example/static/login.png")
                .attribute("metadata.file", directory.toAbsolutePath().normalize().resolve("notes").resolve("a.txt").toString()).build());
        // Recorded with a relative path: it names nothing on this machine and must not rewrite other text.
        session.attachArtifact(TraceArtifact.screenshot("Login", Path.of("login.png")));
        String html = Files.readString(new TraceHtmlExporter().exportTo(failed(session), directory.resolve("report.html")));

        assertTrue(html.contains("https://app.example/static/login.png"), "a URL that ends like an artifact name is untouched");
        assertTrue(html.contains(mirrored.replace("&", "&amp;")), "the directory text inside a URL is untouched");
        assertFalse(html.contains(directory.toAbsolutePath().normalize().resolve("notes").toString()), "a real machine path is removed");
        assertTrue(html.contains("notes" + java.io.File.separator + "a.txt") || html.contains("notes/a.txt"),
                "its part inside the report directory stays readable");
    }

    @Test
    void recordOfAScreenshotThatWasNotProducedIsNotCountedAsAScreenshot() throws Exception {
        UiTestLensSession session = failedSession("Counted");
        session.attachScreenshot("Shot", png(temp.resolve("counted").resolve("shot.png")));
        session.attachArtifact(TraceArtifact.unavailable("Failure clean", TraceArtifactType.SCREENSHOT,
                io.github.testlens.core.trace.TraceArtifactStatus.SKIPPED_BY_CONFIGURATION, "Disabled"));

        assertEquals(2, session.artifacts().size());
        assertEquals(1, TraceReportSupport.screenshotCount(session));
    }

    @Test
    void failureBundleComponentsAreLinkedOnlyWhenTheirFileExists() throws Exception {
        Path directory = temp.resolve("bundle");
        Files.createDirectories(directory.resolve("failure-bundle"));
        Files.writeString(directory.resolve("failure-bundle").resolve("failure.json"), "{}");
        UiTestLensSession session = UiTestLensSession.start("Bundle");
        for (String[] component : new String[][] {{"failure", "failure-bundle/failure.json"}, {"context", "failure-bundle/context.json"},
                {"pageSource", "../../outside.html"}}) {
            session.addEvent(TraceEvent.builder(TraceEventType.FAILURE_BUNDLE, TraceStatus.INFO, "Failure bundle: " + component[0])
                    .attribute("component", component[0]).attribute("componentStatus", "CAPTURED")
                    .attribute("path", component[1]).attribute("archive", "failure-bundle.zip").build());
        }
        Path report = new TraceHtmlExporter().exportTo(failed(session), directory.resolve("report.html"));
        String html = Files.readString(report);

        assertTrue(html.contains("<a href=\"failure-bundle/failure.json\">Failure details</a>"));
        assertFalse(html.contains("href=\"failure-bundle/context.json\""), "a component whose file is absent is not linked");
        assertFalse(html.contains("href=\"../../outside.html\""), "a component outside the package is not linked");
        assertFalse(html.contains("href=\"failure-bundle.zip\""), "the archive does not exist yet");
        assertEquals(List.of(), ReportLinkChecker.problems(html, directory));

        Files.writeString(directory.resolve("failure-bundle.zip"), "zip");
        String withArchive = Files.readString(new TraceHtmlExporter().exportTo(failed(session), directory.resolve("report.html")));
        assertTrue(withArchive.contains("href=\"failure-bundle.zip\" download>Download evidence (.zip)</a>"));
        assertEquals(List.of(), ReportLinkChecker.problems(withArchive, directory));
    }

    @Test
    void packagedExportFollowsTheLayoutOfTheTargetPackage() throws Exception {
        Path directory = temp.resolve("session");
        png(directory.resolve("failure-diagnostic.png"));
        png(directory.resolve("failure-bundle").resolve("failure-clean.png"));
        Files.writeString(directory.resolve("failure-bundle.zip"), "zip");
        UiTestLensSession session = failedSession("Archive");
        session.attachScreenshot("Failure diagnostic", directory.resolve("failure-diagnostic.png"));
        session.attachScreenshot("Failure clean", directory.resolve("failure-bundle").resolve("failure-clean.png"));
        session.addEvent(TraceEvent.builder(TraceEventType.FAILURE_BUNDLE, TraceStatus.INFO, "Failure bundle: cleanScreenshot")
                .attribute("component", "cleanScreenshot").attribute("componentStatus", "CAPTURED")
                .attribute("path", "failure-bundle/failure-clean.png").attribute("archive", "failure-bundle.zip").build());

        // The archive stores failure-bundle/ flat and does not contain itself.
        Path report = new TraceHtmlExporter().exportPackagedTo(failed(session), directory.resolve("failure-bundle").resolve("report.html"),
                directory, path -> path.equals("failure-bundle.zip") ? null
                        : path.startsWith("failure-bundle/") ? path.substring("failure-bundle/".length()) : path,
                TraceHtmlExportOptions.defaults());
        String html = Files.readString(report);
        Path unpacked = temp.resolve("unpacked");
        Files.createDirectories(unpacked);
        Files.copy(report, unpacked.resolve("report.html"));
        Files.copy(directory.resolve("failure-diagnostic.png"), unpacked.resolve("failure-diagnostic.png"));
        Files.copy(directory.resolve("failure-bundle").resolve("failure-clean.png"), unpacked.resolve("failure-clean.png"));

        assertEquals(List.of(), ReportLinkChecker.problems(html, unpacked));
        assertTrue(html.contains("src=\"failure-clean.png\""));
        assertFalse(html.contains("src=\"failure-bundle/"), "no link keeps the directory the archive flattens");
        assertFalse(html.contains("href=\"failure-bundle/"));
        assertFalse(html.contains("href=\"failure-bundle.zip\""), "the archive does not link itself");
        assertTrue(Files.readString(report.resolveSibling("report.manifest.json")).contains("\"path\":\"failure-clean.png\""));
    }

    private static UiTestLensSession failedSession(String name) {
        UiTestLensSession session = UiTestLensSession.start(name);
        java.time.Instant start = session.metadata().startedAt();
        session.addEvent(TraceEvent.builder(TraceEventType.STEP_STARTED, TraceStatus.STARTED, "Login / form-ready")
                .timestamp(start).attribute("metadata.operationId", "step-1").build());
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.STARTED, "Wait")
                .timestamp(start.plusMillis(5)).attribute("uiEventType", "WAIT").attribute("metadata.operationId", "op-1")
                .attribute("action", "locator.waitUntilVisible").attribute("metadata.apiMethod", "waitUntilVisible")
                .attribute("metadata.locator", "By.cssSelector: input[type='email']").build());
        session.addEvent(TraceEvent.builder(TraceEventType.CUSTOM, TraceStatus.FAILED, "Wait")
                .timestamp(start.plusMillis(60)).attribute("uiEventType", "WAIT").duration(java.time.Duration.ofMillis(55))
                .attribute("metadata.operationId", "op-1").attribute("action", "locator.waitUntilVisible")
                .attribute("metadata.apiMethod", "waitUntilVisible")
                .attribute("metadata.locator", "By.cssSelector: input[type='email']")
                .failure(io.github.testlens.core.trace.TraceFailure.from(new IllegalStateException("not visible"), false)).build());
        session.addEvent(TraceEvent.builder(TraceEventType.STEP_FAILED, TraceStatus.FAILED, "Login / form-ready")
                .timestamp(start.plusMillis(70)).duration(java.time.Duration.ofMillis(70))
                .attribute("metadata.operationId", "step-1").build());
        return session;
    }

    private static UiTestLensSession failed(UiTestLensSession session) {
        if (session.metadata().status() == TraceStatus.STARTED) session.finishFailed(new IllegalStateException("not visible"));
        return session;
    }

    private static Path png(Path file) throws IOException {
        return png(file, 0x40);
    }

    private static Path png(Path file, int shade) throws IOException {
        Files.createDirectories(file.getParent());
        BufferedImage image = new BufferedImage(8, 6, BufferedImage.TYPE_INT_RGB);
        for (int x = 0; x < 8; x++) for (int y = 0; y < 6; y++) image.setRGB(x, y, shade << 16 | shade << 8 | shade);
        ImageIO.write(image, "png", file.toFile());
        return file;
    }

    private static String sha256(Path file) throws Exception {
        StringBuilder out = new StringBuilder();
        for (byte value : MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file))) out.append(String.format("%02x", value));
        return out.toString();
    }

    private static void deleteTree(Path root) throws IOException {
        try (Stream<Path> walk = Files.walk(root)) {
            for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    private static int count(String text, String needle) {
        int count = 0;
        for (int index = text.indexOf(needle); index >= 0; index = text.indexOf(needle, index + needle.length())) count++;
        return count;
    }
}
