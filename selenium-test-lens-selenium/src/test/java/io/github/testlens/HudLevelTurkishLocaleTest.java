package io.github.testlens;

import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;

import java.lang.reflect.Proxy;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** HUD level names are technical values and must map identically under a Turkish default locale. */
@ResourceLock(Resources.LOCALE)
class HudLevelTurkishLocaleTest {

    @Test
    void upperCaseHudLevelsKeepTheirStatusUnderTurkishLocale() {
        Locale original = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            JsOverlayDebug overlay = new JsOverlayDebug(driver());
            UiTestLensSession session = overlay.startSession("turkish hud levels");

            overlay.hudLog("FAILED", "failed entry", null);
            overlay.hudLog("WARNING", "warning entry", null);

            assertEquals(TraceStatus.FAILED, event(session, "failed entry").status());
            assertEquals("ERROR", event(session, "failed entry").attributes().get("logLevel"));
            assertEquals(TraceStatus.WARNING, event(session, "warning entry").status());
        } finally {
            Locale.setDefault(original);
        }
    }

    private static TraceEvent event(UiTestLensSession session, String message) {
        return session.events().stream().filter(event -> message.equals(event.message())).findFirst().orElseThrow();
    }

    private static WebDriver driver() {
        return (WebDriver) Proxy.newProxyInstance(HudLevelTurkishLocaleTest.class.getClassLoader(),
                new Class<?>[]{WebDriver.class, JavascriptExecutor.class}, (proxy, method, args) -> {
                    if ("toString".equals(method.getName())) return "turkish-driver";
                    if ("hashCode".equals(method.getName())) return System.identityHashCode(proxy);
                    if ("equals".equals(method.getName())) return proxy == args[0];
                    Class<?> type = method.getReturnType();
                    if (type == boolean.class) return false;
                    if (type == long.class || type == int.class) return 0;
                    return null;
                });
    }
}
