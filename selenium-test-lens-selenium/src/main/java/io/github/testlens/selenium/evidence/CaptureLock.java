package io.github.testlens.selenium.evidence;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WrapsDriver;
import org.openqa.selenium.remote.RemoteWebDriver;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Lets one capture at a time change the page of a browser session. A capture scrolls, hides elements and installs
 * masks, so a second one in the same session would photograph and restore the state of the first. Different sessions do
 * not wait for each other.
 */
final class CaptureLock implements AutoCloseable {
    private static final Map<Object, CaptureLock> ACTIVE = new ConcurrentHashMap<>();
    private final Object key;
    private final ReentrantLock lock = new ReentrantLock();
    private int users;

    private CaptureLock(Object key) { this.key = key; }

    static CaptureLock acquire(WebDriver driver) {
        CaptureLock lock = ACTIVE.compute(key(driver), (key, current) -> {
            CaptureLock active = current == null ? new CaptureLock(key) : current;
            active.users++;
            return active;
        });
        lock.lock.lock();
        return lock;
    }

    @Override
    public void close() {
        lock.unlock();
        ACTIVE.compute(key, (ignored, current) -> --users == 0 ? null : current);
    }

    /** The session behind any decoration, so that two wrappers of one browser share the lock. */
    private static Object key(WebDriver driver) {
        WebDriver current = driver;
        for (int depth = 0; depth < 16 && current instanceof WrapsDriver wrapper; depth++) {
            WebDriver next;
            try {
                next = wrapper.getWrappedDriver();
            } catch (RuntimeException unavailable) {
                break;
            }
            if (next == null || next == current) break;
            current = next;
        }
        if (current instanceof RemoteWebDriver remote && remote.getSessionId() != null) return remote.getSessionId();
        return new Identity(current);
    }

    private record Identity(WebDriver driver) {
        @Override public boolean equals(Object other) { return other instanceof Identity that && that.driver == driver; }
        @Override public int hashCode() { return System.identityHashCode(driver); }
    }
}
