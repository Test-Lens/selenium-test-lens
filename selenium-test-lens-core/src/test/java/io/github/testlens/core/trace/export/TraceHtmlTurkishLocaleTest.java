package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Technical identifiers in the HTML report must not depend on the JVM default locale. In Turkish,
 * {@code "I".toLowerCase()} yields a dotless {@code ı}, which previously produced CSS classes such as
 * {@code category-sessıon} and hid {@code .GIF} screenshot thumbnails.
 */
@ResourceLock(Resources.LOCALE)
class TraceHtmlTurkishLocaleTest {

    @Test
    void cssClassesAndImageDetectionAreLocaleIndependent(@TempDir Path directory) throws Exception {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            Path image = Files.write(directory.resolve("FAILURE-SHOT.GIF"), new byte[]{71, 73, 70});
            UiTestLensSession session = UiTestLensSession.start("locale identifiers");
            session.addEvent(TraceEvent.builder(TraceEventType.ACTIONABILITY_CHECK, TraceStatus.INFO, "check").build());
            session.attachArtifact(TraceArtifact.video("recording", directory.resolve("video.webm")));
            session.attachArtifact(TraceArtifact.screenshot("failure", image));

            String html = new TraceHtmlExporter().export(session);

            assertTrue(html.contains("category-session"), "session category class");
            assertTrue(html.contains("category-actionability"), "actionability category class");
            assertTrue(html.contains("artifact-video"), "video artifact class");
            assertTrue(html.contains("artifact-thumb"), "upper-case .GIF must be recognized as an image");
            assertFalse(html.contains("ı"), "report must not contain locale-dependent dotless i");
        } finally {
            Locale.setDefault(original);
        }
    }
}
