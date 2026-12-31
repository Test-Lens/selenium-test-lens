package io.github.testlens.selenium.network;

import java.util.function.Consumer;

/** Reads and releases bodies that the browser collected for a capture source. Nothing here blocks the caller. */
interface NetworkBodyChannel {
    /** Why bodies of a direction cannot be read; empty when a collector is installed for it. */
    String unavailableReason(NetworkBodyDirection direction);

    /** Reads a body and gives it up in the browser. The callback runs exactly once, on another thread or at once. */
    void read(NetworkBodyDirection direction, String requestId, Consumer<BodyRead> callback);

    /** As {@link #read(NetworkBodyDirection, String, Consumer)}; an urgent read goes before the ones that wait. */
    default void read(NetworkBodyDirection direction, String requestId, boolean urgent, Consumer<BodyRead> callback) {
        read(direction, requestId, callback);
    }

    /** Waits, for the given time at most, until every read that was asked for has been answered. */
    default void awaitIdle(java.time.Duration timeout) { }

    /** Gives up a body in the browser without transferring it. Best effort. */
    void release(NetworkBodyDirection direction, String requestId);

    NetworkBodyChannel NONE = new NetworkBodyChannel() {
        @Override public String unavailableReason(NetworkBodyDirection direction) {
            return "The capture source has no WebDriver BiDi data collector";
        }

        @Override public void read(NetworkBodyDirection direction, String requestId, Consumer<BodyRead> callback) {
            callback.accept(BodyRead.failed(unavailableReason(direction)));
        }

        @Override public void release(NetworkBodyDirection direction, String requestId) { }
    };
}
