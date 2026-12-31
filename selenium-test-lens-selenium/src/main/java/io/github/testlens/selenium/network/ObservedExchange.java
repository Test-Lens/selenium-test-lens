package io.github.testlens.selenium.network;

/**
 * One request an observation selected, from the moment it was seen until its response or failure. Guarded by the lock
 * of the diagnostics that owns the observation.
 */
final class ObservedExchange {
    final String requestId;
    String method;
    /** The retained, redacted response event of the final hop. */
    NetworkEvent response;
    /** The redacted text of a transport failure. */
    String failure;
    final Slot request = new Slot();
    final Slot body = new Slot();
    /** The response handed to the test, which then owns the content. */
    NetworkObservedResponse delivered;

    ObservedExchange(String requestId, String method) {
        this.requestId = requestId;
        this.method = method == null ? "" : method;
    }

    Slot slot(NetworkBodyDirection direction) {
        return direction == NetworkBodyDirection.REQUEST ? request : body;
    }

    boolean bodiesPending() {
        return request.pending || body.pending;
    }

    /** Ends every read that is still open with the reason it will not complete. */
    void abandonPending(String reason) {
        for (Slot slot : new Slot[] {request, body}) {
            if (!slot.pending) continue;
            slot.pending = false;
            slot.status = NetworkBodyStatus.UNAVAILABLE;
            slot.reason = reason;
            slot.content = null;
        }
    }

    /** Drops content that was read and not handed out, so a later wait cannot return it. */
    void dropContent(String why) {
        for (Slot slot : new Slot[] {request, body}) {
            if (slot.content == null && slot.status != NetworkBodyStatus.AVAILABLE) continue;
            slot.content = null;
            slot.status = NetworkBodyStatus.UNAVAILABLE;
            slot.reason = why;
        }
    }

    void clearContent() {
        request.content = null;
        body.content = null;
    }

    /** What is known about one body of the exchange. */
    static final class Slot {
        NetworkBodyStatus status = NetworkBodyStatus.DISABLED;
        String reason = "Body capture is not enabled; see NetworkBodyCaptureOptions";
        boolean pending;
        /** The content as the browser provided it, until it is handed to the test. */
        String content;
        String contentType = "";
        long sizeBytes = -1;
    }
}
