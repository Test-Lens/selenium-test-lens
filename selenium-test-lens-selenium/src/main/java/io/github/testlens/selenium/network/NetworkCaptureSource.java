package io.github.testlens.selenium.network;

import java.util.Map;

/** Internal boundary around Selenium's beta BiDi API. */
interface NetworkCaptureSource extends AutoCloseable {
    default Map<String, String> diagnostics() { return Map.of(); }
    default void verifyHealth() {}
    /** The bodies the browser collected for this source; {@link NetworkBodyChannel#NONE} when it collects none. */
    default NetworkBodyChannel bodies() { return NetworkBodyChannel.NONE; }

    @Override
    void close();
}
