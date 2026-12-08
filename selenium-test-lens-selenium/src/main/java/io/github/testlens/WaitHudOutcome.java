package io.github.testlens;

import io.github.testlens.core.logging.UiTestLensLogLevel;
import io.github.testlens.core.logging.UiTestLensStatus;

/** Internal outcome of one {@link OverlayWait} execution, used to report the real terminal wait status. */
enum WaitHudOutcome {
    DONE(UiTestLensStatus.PASSED, UiTestLensLogLevel.INFO),
    TIMEOUT(UiTestLensStatus.FAILED, UiTestLensLogLevel.WARN),
    ERROR(UiTestLensStatus.FAILED, UiTestLensLogLevel.ERROR);

    private final UiTestLensStatus status;
    private final UiTestLensLogLevel level;

    WaitHudOutcome(UiTestLensStatus status, UiTestLensLogLevel level) {
        this.status = status;
        this.level = level;
    }

    UiTestLensStatus status() {
        return status;
    }

    UiTestLensLogLevel level() {
        return level;
    }
}
