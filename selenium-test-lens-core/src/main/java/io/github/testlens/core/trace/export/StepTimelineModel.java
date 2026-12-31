package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceArtifactType;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceEventType;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * One row per operation for the step waterfall. STARTED, polling and terminal events that share an operation ID
 * become one row; events without an operation ID are paired by type and name. Rows opened while a step is open are
 * nested under that step. Offsets are measured from the session start and durations come from the measured
 * terminal event only; an operation that was never measured has no duration instead of a synthetic 0 ms.
 */
final class StepTimelineModel {
    enum Kind { STEP, STAGE, ACTION, ASSERTION, WAIT, NETWORK, SCREENSHOT, PAGE_HEALTH }

    static final class Row {
        final String id;
        final Kind kind;
        final Row parent;
        final int depth;
        int ordinal;
        final List<TraceEvent> events = new ArrayList<>();
        final List<Row> children = new ArrayList<>();
        final List<TraceEvent> retryEvents = new ArrayList<>();
        final List<TraceArtifact> screenshots = new ArrayList<>();
        /** Requests whose canonical place is this step: they started while it was the innermost open step. */
        final List<Row> network = new ArrayList<>();
        /** Requests stored elsewhere that overlap this row; rendered as references only. */
        final List<Row> networkRefs = new ArrayList<>();
        /** For a network row: the step that owns it, or null when it could not be assigned. */
        Row owner;
        /** For an unassigned network row: why no step owns it. */
        String unassignedReason = "";
        String thread = "";
        TraceEvent primary;
        TraceEvent terminal;
        Instant start;
        Instant end;
        Duration duration;
        Duration offset = Duration.ZERO;
        TraceStatus status = TraceStatus.STARTED;
        String httpStatus = "";

        Row(String id, Kind kind, Row parent) {
            this.id = id;
            this.kind = kind;
            this.parent = parent;
            this.depth = parent == null ? 0 : parent.depth + 1;
        }

        /** Recovery retries of this row, or of its children for a step or a stage. */
        int retries() {
            int own = retryEvents.size();
            if (!container()) return own;
            int total = own;
            for (Row child : children) total += child.retries();
            return total;
        }

        Duration retryTimeLost() {
            Duration lost = Duration.ZERO;
            for (TraceEvent retry : retryEvents) lost = lost.plus(retry.duration());
            if (container()) for (Row child : children) lost = lost.plus(child.retryTimeLost());
            return lost;
        }

        boolean failed() {
            return status == TraceStatus.FAILED || status == TraceStatus.ERROR;
        }

        /** Steps and lifecycle stages group the operations executed while they are open. */
        boolean container() {
            return kind == Kind.STEP || kind == Kind.STAGE;
        }

        /** Whether this row or any row below it failed. */
        boolean subtreeFailed() {
            if (failed()) return true;
            for (Row child : children) if (child.subtreeFailed()) return true;
            return false;
        }

        /** Requests owned by this row and by the steps below it. */
        int networkTotal() {
            int total = network.size();
            for (Row child : children) total += child.networkTotal();
            return total;
        }

        int networkFailed() {
            int total = 0;
            for (Row request : network) if (request.failed()) total++;
            for (Row child : children) total += child.networkFailed();
            return total;
        }

        /** Public API method recorded for the operation, or an empty string for traces that predate it. */
        String apiMethod() {
            return attribute("metadata.apiMethod");
        }

        /** State changes a wait recorded while polling, oldest first. */
        List<TraceEvent> stateEvents() {
            List<TraceEvent> states = new ArrayList<>();
            for (TraceEvent event : events) {
                String state = event.attributes().get("metadata.waitState");
                if (state != null && !state.isBlank()) states.add(event);
            }
            return states;
        }

        String operationId() {
            for (TraceEvent event : events) {
                String id = StepTimelineModel.operationId(event);
                if (!id.isEmpty()) return id;
            }
            return "";
        }

        /** The value the latest event of the row has, for facts that a later event replaces. */
        String latestAttribute(String key) {
            for (int i = events.size() - 1; i >= 0; i--) {
                String value = events.get(i).attributes().get(key);
                if (value != null && !value.isBlank()) return value;
            }
            return "";
        }

        String attribute(String key) {
            TraceEvent source = terminal != null ? terminal : primary;
            String value = source == null ? null : source.attributes().get(key);
            if (value != null && !value.isBlank()) return value;
            for (TraceEvent event : events) {
                value = event.attributes().get(key);
                if (value != null && !value.isBlank()) return value;
            }
            return "";
        }

        /** {@code Verb :: label :: detail} for operations; the plain name for steps. */
        String name() {
            return switch (kind) {
                case STEP -> primary.name();
                case STAGE -> stageName();
                case ACTION -> join(verb(), targetLabel(), locator());
                case ASSERTION -> join("Expect", targetLabel(), assertion());
                case WAIT -> apiMethod().isEmpty() ? join("Wait", waitLabel()) : join(apiMethod(), targetLabel(), locator());
                case NETWORK -> networkName();
                case SCREENSHOT -> join("Screenshot", screenshots.isEmpty() ? "" : screenshots.get(0).name());
                case PAGE_HEALTH -> join("Page health", pageHealthSummary());
            };
        }

        String stageName() {
            String stage = attribute("metadata.stage");
            String label = switch (stage) {
                case "RESTORE" -> "Restore saved state";
                case "SESSION_VALIDATION" -> "Validate restored session";
                case "RECOVERY" -> "Recovery: clear browser state";
                case "LOGIN" -> "Login";
                case "RELOGIN" -> "Re-login";
                case "LOGIN_VALIDATION" -> "Validate session after login";
                case "CAPTURE" -> "Capture authenticated state";
                case "PERSIST" -> "Save state";
                case "INVALIDATE" -> "Invalidate saved state";
                case "LOCK" -> "Acquire state lock";
                case "REGISTRATION" -> "Register state request";
                default -> stage.isEmpty() ? primary.name() : stage;
            };
            return "Managed Auth State :: " + label;
        }

        String verb() {
            String api = apiMethod();
            if (!api.isEmpty()) return api;
            String action = attribute("action");
            if (action.isEmpty()) action = primary.name();
            if (action.startsWith("locator.")) action = action.substring("locator.".length());
            if (action.equals("resolve")) return "Find";
            if (action.isEmpty()) return "Action";
            return Character.toUpperCase(action.charAt(0)) + action.substring(1);
        }

        String targetLabel() {
            String label = attribute("target.label");
            if (label.isEmpty()) label = attribute("metadata.description");
            int locatorStart = label.indexOf(" (By.");
            return locatorStart > 0 ? label.substring(0, locatorStart) : label;
        }

        String locator() {
            String locator = attribute("metadata.locator");
            if (locator.isEmpty()) locator = attribute("target.selector");
            return shortLocator(locator);
        }

        String assertion() {
            String assertion = attribute("metadata.assertion");
            if (assertion.isEmpty()) {
                String action = attribute("action");
                assertion = action.startsWith("assert.") ? action.substring("assert.".length()) : action;
            }
            return assertion.isEmpty() ? "" : assertion + "()";
        }

        String waitLabel() {
            String kindName = attribute("metadata.waitKind");
            if (kindName.isEmpty()) kindName = attribute("metadata.waitType");
            if (kindName.isEmpty()) {
                String description = attribute("metadata.description");
                return description.isEmpty() ? primary.name() : description;
            }
            return kindName.toLowerCase(Locale.ROOT).replace('_', ' ');
        }

        String networkName() {
            String method = attribute("metadata.method");
            String url = attribute("metadata.url");
            if (method.isEmpty() && url.isEmpty()) return primary.message();
            String outcome = httpStatus.isEmpty() ? (failed() ? " → failed" : "") : " → " + httpStatus;
            return (method + " " + displayUrl(url)).trim() + outcome;
        }

        String pageHealthSummary() {
            String message = primary.message() == null ? "" : primary.message();
            int colon = message.indexOf(':');
            String summary = colon >= 0 ? message.substring(colon + 1) : message;
            int separator = summary.indexOf(" | ");
            if (separator >= 0) summary = summary.substring(0, separator);
            int newline = summary.indexOf('\n');
            if (newline >= 0) summary = summary.substring(0, newline);
            return summary.trim();
        }

        boolean monospace() {
            return !container();
        }
    }

    final Instant sessionStart;
    final Duration total;
    final List<Row> rows;
    /** Top-level steps, stages and operations in execution order; network requests are stored on their owners. */
    final List<Row> roots;
    /** Every request hop in chronological order: the session telemetry view. */
    final List<Row> networkRows;
    /** Requests that no step owns: nothing was open, or concurrent threads had steps open at the same time. */
    final List<Row> unassignedNetwork;

    private StepTimelineModel(Instant sessionStart, Duration total, List<Row> rows, List<Row> roots,
                              List<Row> networkRows, List<Row> unassignedNetwork) {
        this.sessionStart = sessionStart;
        this.total = total;
        this.rows = List.copyOf(rows);
        this.roots = List.copyOf(roots);
        this.networkRows = List.copyOf(networkRows);
        this.unassignedNetwork = List.copyOf(unassignedNetwork);
    }

    static StepTimelineModel of(UiTestLensSession session) {
        return of(session.events(), session.artifacts(), session.metadata().startedAt(), session.metadata().finishedAt());
    }

    static StepTimelineModel of(List<TraceEvent> events, List<TraceArtifact> artifacts, Instant startedAt, Instant finishedAt) {
        List<TraceEvent> safeEvents = events == null ? List.of() : events.stream().filter(Objects::nonNull).toList();
        Instant start = startedAt;
        for (TraceEvent event : safeEvents) {
            if (event.timestamp() != null && (start == null || event.timestamp().isBefore(start))) start = event.timestamp();
        }
        if (start == null) start = Instant.EPOCH;
        Builder builder = new Builder(start, browserClockOffset(safeEvents));
        for (TraceEvent event : safeEvents) builder.accept(event);
        List<Row> rows = builder.rows;
        Instant end = finishedAt != null && !finishedAt.isBefore(start) ? finishedAt : start;
        for (Row row : rows) {
            builder.finishTiming(row);
            if (row.end != null && row.end.isAfter(end)) end = row.end;
        }
        int ordinal = 0;
        for (Row row : rows) {
            row.ordinal = ordinal++;
            // A step that never reported its end stayed open until the session ended.
            if (row.container() && row.terminal == null) row.end = end;
        }
        attachScreenshots(rows, artifacts, builder.byKey);
        List<Row> networkRows = rows.stream().filter(row -> row.kind == Kind.NETWORK).toList();
        List<Row> unassigned = assignNetwork(rows, networkRows);
        Duration total = Duration.between(start, end);
        if (total.isZero() || total.isNegative()) total = Duration.ofMillis(1);
        return new StepTimelineModel(start, total, rows, builder.roots, networkRows, unassigned);
    }

    /** The log event that carries the published form of a request or response body. */
    static final String NETWORK_BODY = "NETWORK_BODY_RECORDED";

    /** Event attribute: epoch milliseconds at which the browser observed a network event. */
    static final String OBSERVED_AT = "metadata.observedAtEpochMs";

    /**
     * Offset between the browser clock and the clock of the trace, estimated as the smallest delay with which any
     * network event of the session was recorded. It removes a clock difference between the test and a remote
     * browser and keeps every event at or before the moment it was recorded.
     */
    private static Long browserClockOffset(List<TraceEvent> events) {
        Long offset = null;
        for (TraceEvent event : events) {
            if (event.type() != TraceEventType.NETWORK_EVENT || event.timestamp() == null) continue;
            long observed = parseLong(event.attributes().getOrDefault(OBSERVED_AT, ""));
            if (observed <= 0) continue;
            long delay = event.timestamp().toEpochMilli() - observed;
            if (offset == null || delay < offset) offset = delay;
        }
        return offset;
    }

    long count(java.util.function.Predicate<Row> predicate) {
        return rows.stream().filter(predicate).count();
    }

    /** Bar position of a row as a percentage of the session axis. */
    double leftPercent(Row row) {
        return 100.0d * row.offset.toNanos() / (double) total.toNanos();
    }

    double widthPercent(Row row) {
        if (row.duration == null) return 0.0d;
        double remaining = 100.0d - leftPercent(row);
        return Math.min(remaining, 100.0d * row.duration.toNanos() / (double) total.toNanos());
    }

    private static final class Builder {
        private final Instant sessionStart;
        private final List<Row> rows = new ArrayList<>();
        private final List<Row> roots = new ArrayList<>();
        private final Map<String, Row> byKey = new HashMap<>();
        private final Map<String, Deque<Row>> pending = new LinkedHashMap<>();
        // One stack per emitting thread: concurrent threads never nest their rows under each other.
        private final Map<String, Deque<Row>> stepsByThread = new HashMap<>();
        private final Map<String, Deque<Row>> operationsByThread = new HashMap<>();
        private int sequence;
        /** Milliseconds to add to a browser timestamp to express it on the clock of the trace; null when unknown. */
        private final Long browserClockOffset;

        Builder(Instant sessionStart, Long browserClockOffset) {
            this.sessionStart = sessionStart;
            this.browserClockOffset = browserClockOffset;
        }

        /**
         * When a network event happened. The browser reports the time of the event itself; the trace timestamp is
         * the time the event was processed, which lags when many events arrive at once.
         */
        private Instant happenedAt(TraceEvent event) {
            if (event == null) return null;
            long observed = browserClockOffset == null ? -1L
                    : parseLong(event.attributes().getOrDefault(OBSERVED_AT, ""));
            return observed > 0 ? Instant.ofEpochMilli(observed + browserClockOffset) : event.timestamp();
        }

        void accept(TraceEvent event) {
            if (event.type() == TraceEventType.RETRY) {
                attachRetry(event);
                return;
            }
            Kind kind = classify(event);
            if (kind == null) return;
            String operationId = operationId(event);
            String key = kind == Kind.NETWORK ? networkKey(event) : operationId.isEmpty() ? "" : "op:" + operationId;
            Row row = key.isEmpty() ? null : byKey.get(key);
            // A body belongs to the exchange it was read for; without that exchange there is nothing to attach it to.
            if (row == null && kind == Kind.NETWORK && NETWORK_BODY.equals(uiType(event))) return;
            if (row == null && key.isEmpty() && !isTerminal(event) && event.status() != TraceStatus.STARTED) {
                if (kind != Kind.PAGE_HEALTH) return;
            }
            if (row == null && key.isEmpty() && isTerminal(event)) {
                Deque<Row> queue = pending.get(pairKey(kind, event));
                if (queue != null && !queue.isEmpty()) row = queue.pollLast();
            }
            if (row == null && event.type() == TraceEventType.LOCATOR_RESOLVE && event.status() != TraceStatus.FAILED) {
                // A resolve that belongs to no action is plumbing of another operation; only a failure gets its own row.
                return;
            }
            if (row == null) {
                row = open(kind, event, key);
            }
            add(row, event);
        }

        private Row open(Kind kind, TraceEvent event, String key) {
            String thread = thread(event);
            // A request is not executed by a test thread; its owner is resolved from intervals once all rows are timed.
            Row parent = kind == Kind.NETWORK ? null : steps(thread).peek();
            Row row = new Row("row-" + (++sequence), kind, parent);
            row.primary = event;
            row.thread = thread;
            row.start = event.timestamp();
            rows.add(row);
            if (kind != Kind.NETWORK) {
                if (parent == null) roots.add(row); else parent.children.add(row);
            }
            if (!key.isEmpty()) byKey.put(key, row);
            if (key.isEmpty() && event.status() == TraceStatus.STARTED) {
                pending.computeIfAbsent(pairKey(kind, event), ignored -> new ArrayDeque<>()).addLast(row);
            }
            if (row.container()) steps(thread).push(row);
            else if (kind != Kind.NETWORK && kind != Kind.PAGE_HEALTH) operations(thread).push(row);
            return row;
        }

        private Deque<Row> steps(String thread) {
            return stepsByThread.computeIfAbsent(thread, ignored -> new ArrayDeque<>());
        }

        private Deque<Row> operations(String thread) {
            return operationsByThread.computeIfAbsent(thread, ignored -> new ArrayDeque<>());
        }

        private static String thread(TraceEvent event) {
            String thread = event.attributes().get(TraceEvent.CONTEXT_THREAD);
            return thread == null ? "" : thread;
        }

        private void add(Row row, TraceEvent event) {
            if (row.events.isEmpty() || row.primary.type() == TraceEventType.LOCATOR_RESOLVE
                    && event.type() != TraceEventType.LOCATOR_RESOLVE) {
                row.primary = event;
            }
            row.events.add(event);
            if (row.kind == Kind.NETWORK) {
                acceptNetwork(row, event);
                return;
            }
            if (row.kind == Kind.PAGE_HEALTH) {
                row.terminal = event;
                row.status = pageHealthStatus(event);
                return;
            }
            if (!isTerminal(event)) return;
            boolean resolveOnly = event.type() == TraceEventType.LOCATOR_RESOLVE;
            if (resolveOnly && row.terminal != null && row.terminal.type() != TraceEventType.LOCATOR_RESOLVE) return;
            if (resolveOnly && row.primary.type() != TraceEventType.LOCATOR_RESOLVE) return;
            row.terminal = event;
            row.status = event.status() == TraceStatus.ERROR ? TraceStatus.FAILED : event.status();
            if (row.container()) steps(row.thread).remove(row);
            operations(row.thread).remove(row);
        }

        private void acceptNetwork(Row row, TraceEvent event) {
            String type = uiType(event);
            if (type.equals("NETWORK_RESPONSE_RECORDED") || type.equals("NETWORK_FAILURE_RECORDED")) {
                row.terminal = event;
                String status = event.attributes().getOrDefault("metadata.status", "");
                row.httpStatus = status == null ? "" : status.trim();
                int code = parseInt(row.httpStatus);
                boolean failed = type.equals("NETWORK_FAILURE_RECORDED") || code >= 400;
                row.status = failed ? TraceStatus.FAILED : TraceStatus.PASSED;
            } else if (row.terminal == null) {
                row.status = TraceStatus.STARTED;
            }
        }

        private void attachRetry(TraceEvent retry) {
            String operationId = operationId(retry);
            Row row = operationId.isEmpty() ? null : byKey.get("op:" + operationId);
            if (row == null) row = operations(thread(retry)).peek();
            if (row == null) row = steps(thread(retry)).peek();
            if (row != null) {
                row.retryEvents.add(retry);
                row.events.add(retry);
            }
        }

        void finishTiming(Row row) {
            TraceEvent terminal = row.terminal;
            Duration measured = null;
            if (row.kind == Kind.NETWORK) {
                long millis = parseLong(terminal == null ? "" : terminal.attributes().getOrDefault("metadata.durationMs", ""));
                if (millis >= 0) measured = Duration.ofMillis(millis);
            } else if (terminal != null && row.kind != Kind.PAGE_HEALTH && TraceReportSupport.hasMeasuredDuration(terminal)) {
                measured = terminal.duration();
            }
            row.duration = measured;
            Instant start = row.start == null ? sessionStart : row.start;
            if (measured != null && terminal != null && terminal.timestamp() != null && row.kind != Kind.NETWORK) {
                start = terminal.timestamp().minus(measured);
            }
            Instant responded = null;
            if (row.kind == Kind.NETWORK) {
                Instant requested = happenedAt(row.primary);
                responded = terminal == null ? null : happenedAt(terminal);
                if (requested != null) start = requested;
                if (measured != null && responded != null && row.primary == terminal) {
                    // Only the response was recorded: the request started one measured duration earlier.
                    start = responded.minus(measured);
                }
            }
            if (start.isBefore(sessionStart)) start = sessionStart;
            row.start = start;
            row.offset = Duration.between(sessionStart, start);
            if (measured != null) {
                row.end = start.plus(measured);
            } else if (responded != null) {
                row.end = responded.isBefore(start) ? start : responded;
            } else {
                Instant last = start;
                for (TraceEvent event : row.events) {
                    if (event.timestamp() != null && event.timestamp().isAfter(last)) last = event.timestamp();
                }
                row.end = last;
            }
        }
    }

    /**
     * Stores every request under the innermost step that was open when the request started. A request is left
     * unassigned when no step was open or when steps of more than one thread were open, because nothing in the
     * trace says which of them issued it. Operations only reference the requests that overlap them.
     */
    private static List<Row> assignNetwork(List<Row> rows, List<Row> networkRows) {
        List<Row> containers = rows.stream().filter(Row::container).toList();
        List<Row> operations = rows.stream()
                .filter(row -> row.kind == Kind.ACTION || row.kind == Kind.ASSERTION || row.kind == Kind.WAIT).toList();
        List<Row> unassigned = new ArrayList<>();
        for (Row request : networkRows) {
            Instant at = request.start;
            Row owner = null;
            boolean ambiguous = false;
            if (at != null) {
                for (Row container : containers) {
                    if (!covers(container, at)) continue;
                    if (owner != null && !owner.thread.equals(container.thread)) {
                        ambiguous = true;
                        break;
                    }
                    if (owner == null || container.depth >= owner.depth) owner = container;
                }
            }
            if (ambiguous || owner == null) {
                request.unassignedReason = ambiguous
                        ? "Steps of more than one thread were open when the request started"
                        : "No step was open when the request started";
                unassigned.add(request);
            } else {
                request.owner = owner;
                owner.network.add(request);
            }
            if (ambiguous || at == null) continue;
            Instant until = request.end == null ? at : request.end;
            for (Row operation : operations) {
                if (operation.start == null || operation.end == null) continue;
                if (owner != null && !operation.thread.equals(owner.thread)) continue;
                if (!operation.start.isAfter(until) && !operation.end.isBefore(at)) operation.networkRefs.add(request);
            }
            // A request that started in one step and finished in another is referenced where it finished.
            if (owner != null && request.end != null && !covers(owner, request.end)) {
                Row finishedIn = null;
                for (Row container : containers) {
                    if (!container.thread.equals(owner.thread) || !covers(container, request.end)) continue;
                    if (finishedIn == null || container.depth >= finishedIn.depth) finishedIn = container;
                }
                if (finishedIn != null && finishedIn != owner) finishedIn.networkRefs.add(request);
            }
        }
        return unassigned;
    }

    private static boolean covers(Row row, Instant at) {
        return row.start != null && row.end != null && !at.isBefore(row.start) && !at.isAfter(row.end);
    }

    private static void attachScreenshots(List<Row> rows, List<TraceArtifact> artifacts, Map<String, Row> byKey) {
        if (artifacts == null) return;
        for (TraceArtifact artifact : artifacts) {
            if (artifact == null || !isScreenshot(artifact) || isFailureScreenshot(artifact)) continue;
            // An explicit operation link wins over the capture time.
            Row linked = artifact.operationId().isEmpty() ? null : byKey.get("op:" + artifact.operationId());
            if (linked != null) {
                linked.screenshots.add(artifact);
                continue;
            }
            if (artifact.createdAt() == null) continue;
            // Otherwise the operation that was running, on the same thread, when the screenshot was captured.
            String thread = artifact.metadata().getOrDefault(TraceEvent.CONTEXT_THREAD, "");
            Row best = null;
            for (Row row : rows) {
                if (row.start == null || row.end == null) continue;
                if (!thread.isEmpty() && !row.thread.isEmpty() && !thread.equals(row.thread)) continue;
                boolean inside = !artifact.createdAt().isBefore(row.start)
                        && !artifact.createdAt().isAfter(row.end.plusMillis(20));
                if (!inside) continue;
                if (best == null || rank(row) > rank(best) || rank(row) == rank(best) && row.depth >= best.depth) best = row;
            }
            if (best != null) best.screenshots.add(artifact);
        }
    }

    private static int rank(Row row) {
        return switch (row.kind) {
            case SCREENSHOT -> 3;
            case STEP, STAGE -> 1;
            case NETWORK, PAGE_HEALTH -> 0;
            default -> 2;
        };
    }

    static boolean isScreenshot(TraceArtifact artifact) {
        return artifact.type() == TraceArtifactType.SCREENSHOT || ReportFormat.isImagePath(artifact.path());
    }

    static boolean isFailureScreenshot(TraceArtifact artifact) {
        String file = ReportFormat.lower(ReportFormat.fileName(artifact.path()));
        String name = ReportFormat.lower(artifact.name());
        if (artifact.purpose().startsWith("failure-")) return true;
        return file.startsWith("failure-diagnostic") || file.startsWith("failure-clean")
                || name.equals("failure diagnostic") || name.equals("failure clean");
    }

    static boolean isCleanFailureScreenshot(TraceArtifact artifact) {
        return ReportFormat.lower(ReportFormat.fileName(artifact.path())).startsWith("failure-clean")
                || ReportFormat.lower(artifact.name()).equals("failure clean");
    }

    private static Kind classify(TraceEvent event) {
        if (event.type() == null) return null;
        String uiType = uiType(event);
        return switch (event.type()) {
            case STEP_STARTED, STEP_PASSED, STEP_FAILED -> Kind.STEP;
            case ACTION_STARTED, ACTION_PASSED, ACTION_FAILED, LOCATOR_RESOLVE -> Kind.ACTION;
            case LOCATOR_ACTION -> operationId(event).isEmpty() && isPollingOrInfo(event) ? null : Kind.ACTION;
            case ASSERTION_STARTED, ASSERTION_PASSED, ASSERTION_FAILED,
                    BUSINESS_ASSERTION_STARTED, BUSINESS_ASSERTION_PASSED, BUSINESS_ASSERTION_FAILED -> Kind.ASSERTION;
            case NETWORK_WAIT -> Kind.WAIT;
            case NETWORK_EVENT -> uiType.startsWith("NETWORK_REQUEST") || uiType.startsWith("NETWORK_RESPONSE")
                    || uiType.startsWith("NETWORK_FAILURE") || uiType.equals(NETWORK_BODY) ? Kind.NETWORK : null;
            case SCREENSHOT -> Kind.SCREENSHOT;
            case CUSTOM -> {
                if ("true".equals(event.attributes().get("metadata.pageHealth"))) yield Kind.PAGE_HEALTH;
                if (uiType.startsWith("AUTH_STATE_STAGE_")) yield Kind.STAGE;
                yield uiType.equals("WAIT") ? Kind.WAIT : null;
            }
            default -> null;
        };
    }

    private static boolean isPollingOrInfo(TraceEvent event) {
        return event.status() == TraceStatus.INFO || event.status() == TraceStatus.WARNING;
    }

    private static TraceStatus pageHealthStatus(TraceEvent event) {
        String message = event.message() == null ? "" : event.message();
        if (message.startsWith("PAGE HEALTH FAILURE")) return TraceStatus.FAILED;
        if (message.startsWith("PAGE HEALTH EXPECTED")) return TraceStatus.INFO;
        return TraceStatus.WARNING;
    }

    static boolean isTerminal(TraceEvent event) {
        TraceStatus status = event.status();
        return status == TraceStatus.PASSED || status == TraceStatus.FAILED || status == TraceStatus.ERROR
                || status == TraceStatus.SKIPPED;
    }

    static String operationId(TraceEvent event) {
        String id = event.attributes().get("metadata.operationId");
        if (id == null || id.isBlank()) id = event.attributes().get("operationId");
        return id == null ? "" : id.trim();
    }

    static String uiType(TraceEvent event) {
        String type = event.attributes().get("uiEventType");
        if (type == null || type.isBlank()) type = event.attributes().get("eventType");
        return type == null ? "" : type;
    }

    /** One row per request hop: BiDi keeps the request ID across redirects and counts the hops separately. */
    private static String networkKey(TraceEvent event) {
        String requestId = event.attributes().get("metadata.requestId");
        if (requestId == null || requestId.isBlank()) return "";
        String hop = event.attributes().get("metadata.redirectCount");
        return "net:" + requestId + (hop == null || hop.isBlank() ? "" : "#" + hop);
    }

    private static String pairKey(Kind kind, TraceEvent event) {
        // The thread keeps an event without an operation id from closing the pending row of a parallel thread.
        return kind + "|" + event.type() + "|" + event.name() + "|"
                + event.attributes().getOrDefault("metadata.waitKind", "") + "|"
                + event.attributes().getOrDefault(TraceEvent.CONTEXT_THREAD, "");
    }

    static String shortLocator(String locator) {
        if (locator == null) return "";
        String value = locator.trim();
        if (value.startsWith("By.id: ")) return "#" + value.substring("By.id: ".length());
        if (value.startsWith("By.cssSelector: ")) return value.substring("By.cssSelector: ".length());
        if (value.startsWith("By.xpath: ")) return value.substring("By.xpath: ".length());
        if (value.startsWith("By.name: ")) return "[name=\"" + value.substring("By.name: ".length()) + "\"]";
        if (value.startsWith("By.className: ")) return "." + value.substring("By.className: ".length());
        if (value.startsWith("By.tagName: ")) return value.substring("By.tagName: ".length());
        return value;
    }

    static String displayUrl(String url) {
        if (url == null) return "";
        int scheme = url.indexOf("://");
        if (scheme < 0) return url;
        int path = url.indexOf('/', scheme + 3);
        return path < 0 ? "/" : url.substring(path);
    }

    private static String join(String... parts) {
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part == null || part.isBlank()) continue;
            if (out.length() > 0) out.append(" :: ");
            out.append(part.trim());
        }
        return out.toString();
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value == null ? "" : value.trim());
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value == null ? "" : value.trim());
        } catch (NumberFormatException ignored) {
            return -1L;
        }
    }
}
