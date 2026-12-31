package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandLoss;
import io.github.testlens.core.trace.command.CommandOrigin;
import io.github.testlens.core.trace.command.CommandOutcome;
import io.github.testlens.core.trace.command.CommandScope;
import io.github.testlens.core.trace.command.CommandScopeKind;
import io.github.testlens.core.trace.command.CommandTiming;
import io.github.testlens.core.trace.command.TestPhase;
import io.github.testlens.core.trace.export.StepTimelineModel.Row;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static io.github.testlens.core.trace.export.ReportFormat.escape;

/**
 * The WebDriver command layer of the report. The test flow stays the business narrative; the commands sent inside a
 * step are collapsed under it, and the chronological axis lists all commands and browser events of the session,
 * including those that ran outside every step.
 *
 * <p>A command is placed by the scope recorded with it, never by its time.
 *
 * <p>Each command is in the page once, as one line of plain text that can be read without the script. The script
 * builds the lists and the table from it when a reader opens them.
 */
final class CommandReport {
    /** Native actions and waits shown as nodes of the test flow; the axis of the page lists all of them. */
    private static final int MAX_FLOW_NODES = 1_000;

    private final CommandHistory history;
    private final CommandHistoryOptions options;
    private final String prefix;
    private final int maxRows;
    private final int omittedActions;
    private final int testCommandsOutside;
    private final Map<String, CommandScope> scopes = new HashMap<>();
    private final Map<String, Integer> kept = new HashMap<>();
    private final Map<String, Integer> scopeNumbers = new HashMap<>();
    private final Map<String, Long> totals = new HashMap<>();
    /** Native actions and waits by the step that shows them; the empty key holds those outside every step. */
    private final Map<String, List<Native>> promoted = new HashMap<>();
    /** Entries that have a row on the axis and can be linked. */
    private final Set<Long> onAxis = new HashSet<>();

    /** A command or a Selenium wait of the test that no Lens operation describes. */
    record Native(CommandEntry entry, CommandScope poll) {
        Duration offset() { return poll == null ? entry.offset() : poll.offset(); }

        /** A wait that never got its answer is not a failure that Selenium reported. */
        boolean failed() { return poll == null && entry.failed(); }

        String name() { return poll == null ? actionName(entry) : poll.name(); }
    }

    private CommandReport(CommandHistory history, CommandHistoryOptions options, String prefix, int maxRows) {
        this.history = history;
        this.options = options;
        this.prefix = prefix == null ? "" : prefix;
        this.maxRows = maxRows;
        for (CommandScope scope : history.scopes()) {
            scopes.put(scope.id(), scope);
            scopeNumbers.putIfAbsent(scope.id(), scopeNumbers.size() + 1);
        }
        List<Native> actions = new ArrayList<>();
        int outside = 0;
        for (CommandScope scope : history.scopes()) {
            // Every scope adds its direct commands to itself and to each scope around it.
            Set<String> visited = new HashSet<>();
            for (CommandScope at = scope; at != null && visited.add(at.id()); at = scopes.get(at.parentId())) {
                totals.merge(at.id(), scope.commands(), Long::sum);
            }
            if (scope.kind() == CommandScopeKind.WAIT) actions.add(new Native(null, scope));
        }
        int size = history.entries().size();
        for (int index = 0; index < size; index++) {
            CommandEntry entry = history.entries().get(index);
            if (shown(index, size, maxRows)) onAxis.add(entry.sequence());
            if (entry.event()) continue;
            if (entry.origin() == CommandOrigin.TEST && step(entry) == null) outside++;
            if (onAxis.contains(entry.sequence())) kept.merge(entry.scopeId(), 1, Integer::sum);
            CommandScope scope = scopes.get(entry.scopeId());
            boolean described = scope != null
                    && (scope.kind() == CommandScopeKind.OPERATION || scope.kind() == CommandScopeKind.WAIT);
            if (entry.origin() == CommandOrigin.TEST && !described && actionLike(entry)) actions.add(new Native(entry, null));
        }
        testCommandsOutside = outside;
        actions.sort(java.util.Comparator.comparing(Native::offset));
        int limit = Math.min(maxRows, MAX_FLOW_NODES);
        for (int index = 0; index < actions.size(); index++) {
            if (!shown(index, actions.size(), limit)) continue;
            Native action = actions.get(index);
            CommandScope step = step(action.poll() == null ? action.entry().scopeId() : action.poll().parentId());
            promoted.computeIfAbsent(step == null ? "" : step.id(), ignored -> new ArrayList<>()).add(action);
        }
        omittedActions = Math.max(0, actions.size() - limit);
    }

    static CommandReport of(UiTestLensSession session, String prefix, int maxRows) {
        return new CommandReport(session.commandHistory(), session.commandTimeline().options(), prefix, Math.max(0, maxRows));
    }

    /** Whether the session asked for a command history. Sessions without one keep the report they always had. */
    boolean enabled() {
        return history.coverage().requested() != CommandCaptureMode.OFF;
    }

    /** Whether every command of the driver session was observed, so an absent command was not sent. */
    boolean complete() {
        return enabled() && history.coverage().complete() && history.loss().none();
    }

    /** Commands sent inside a row, including those of the operations nested in it. */
    long total(Row row) {
        return enabled() ? totals.getOrDefault(row.operationId(), 0L) : 0L;
    }

    /** Whether the commands sent inside this row are known. A step reported by another tool has no recorded scope. */
    boolean observed(Row row) {
        return complete() && scopes.containsKey(row.operationId());
    }

    /** Position on the session axis; the monotonic one when the row has a recorded scope. */
    Duration offset(Row row) {
        CommandScope scope = scopes.get(row.operationId());
        return scope == null ? row.offset : scope.offset();
    }

    /** Native actions and waits that no Lens operation describes, for the step with this id or outside every step. */
    List<Native> nativeActions(String stepId) {
        return enabled() ? promoted.getOrDefault(stepId, List.of()) : List.of();
    }

    /** The flow leaves out actions between the first and the last ones, and says so. */
    void appendOmittedActions(StringBuilder out) {
        if (enabled() && testCommandsOutside > 0) {
            // Lookups and reads are no nodes of the flow, so a reader has to know that there were some.
            out.append("<p class=\"tl-diag-note\">").append(escape(ReportFormat.plural(testCommandsOutside, "command", "commands")))
                    .append(" of the test ran outside every step and ").append(testCommandsOutside == 1 ? "is" : "are")
                    .append(" not assigned to one. <a href=\"#").append(escape(prefix))
                    .append("tl-commands\">WebDriver commands</a> shows them with the filter Outside steps.</p>");
        }
        if (!enabled() || omittedActions == 0) return;
        out.append("<p class=\"tl-diag-note\">").append(escape(ReportFormat.plural(omittedActions, "native Selenium action or wait is", "native Selenium actions or waits are")))
                .append(" not shown in the test flow, to keep it short. <a href=\"#").append(escape(prefix))
                .append("tl-commands\">WebDriver commands</a> lists them in order.</p>");
    }

    private static boolean actionLike(CommandEntry entry) {
        return switch (entry.category()) {
            case ACTION, NAVIGATION -> true;
            case ALERT -> !entry.name().equals("getAlertText");
            default -> false;
        };
    }

    /** Whether the commands of the driver were observed, even if some of them are missing. */
    boolean observed() {
        return enabled() && history.coverage().effective() == CommandCaptureMode.SESSION;
    }

    /** The last command of the test that the browser answered with an error; polling lookups are not failures. */
    CommandEntry lastFailure() {
        if (!enabled()) return null;
        for (int index = history.entries().size() - 1; index >= 0; index--) {
            CommandEntry entry = history.entries().get(index);
            if (entry.failed() && !entry.event() && entry.origin() != CommandOrigin.LENS_DIAGNOSTIC) return entry;
        }
        return null;
    }

    private CommandScope step(CommandEntry entry) { return step(entry.scopeId()); }

    private CommandScope step(String scopeId) {
        Set<String> visited = new HashSet<>();
        for (CommandScope at = scopes.get(scopeId); at != null && visited.add(at.id()); at = scopes.get(at.parentId())) {
            if (at.kind() == CommandScopeKind.STEP || at.kind() == CommandScopeKind.STAGE) return at;
        }
        return null;
    }

    private CommandScope phase(String scopeId) {
        Set<String> visited = new HashSet<>();
        for (CommandScope at = scopes.get(scopeId); at != null && visited.add(at.id()); at = scopes.get(at.parentId())) {
            if (at.kind() == CommandScopeKind.PHASE) return at;
        }
        return null;
    }

    // --- Inside the test flow -------------------------------------------------------------------------------------

    /** Counter on the collapsed line of a step or operation. */
    void appendCounter(StringBuilder out, Row row) {
        long total = total(row);
        if (total == 0) return;
        out.append("<span class=\"tl-counter\" data-diag=\"commands\">WebDriver ").append(total).append("</span>");
    }

    /** The commands sent directly in this step or operation; nested operations list their own. */
    void appendNode(StringBuilder out, Row row) {
        CommandScope scope = enabled() ? scopes.get(row.operationId()) : null;
        if (scope == null) return;
        long total = total(row);
        if (total == 0) return;
        long nested = total - scope.commands();
        out.append("<details class=\"tl-diag tl-commands\" data-diag=\"commands\"><summary>WebDriver commands <span class=\"tl-diag-count\">")
                .append(escape(ReportFormat.plural(total, "command", "commands")));
        if (scope.commands() > 0) out.append(", ").append(escape(duration(scope.commandTime()))).append(" waiting");
        if (nested > 0) out.append(" &middot; ").append(nested).append(" inside nested operations");
        out.append("</span></summary>");
        if (scope.commands() == 0) {
            out.append("<p class=\"tl-diag-note\">All of them belong to the operations above, which list them.</p></details>");
            return;
        }
        appendList(out, scope);
        out.append("</details>");
    }

    /** Filled by the script from the commands of the page; without it the reader is sent to them. */
    private void appendList(StringBuilder out, CommandScope scope) {
        int listed = kept.getOrDefault(scope.id(), 0);
        if (listed > 0) {
            out.append("<ol class=\"tl-net-list tl-command-list\" data-command-scope=\"").append(scopeNumbers.get(scope.id()))
                    .append("\" data-command-source=\"").append(escape(prefix)).append("tl-command-data\"><li>Listed in <a href=\"#")
                    .append(escape(prefix)).append("tl-commands\">WebDriver commands</a> under s").append(scopeNumbers.get(scope.id()))
                    .append(".</li></ol>");
        }
        long missing = scope.commands() - listed;
        if (missing > 0) {
            out.append("<p class=\"tl-diag-note\">").append(escape(ReportFormat.plural(missing, "command is", "commands are")))
                    .append(" not listed here: ").append(onAxis.size() < history.entries().size()
                            ? "omitted by the row limit of this page or not kept in the history" : "not kept in the history")
                    .append(".</p>");
        }
    }

    /** A native action or wait as a node of the flow, next to the Lens operations around it. */
    void appendNative(StringBuilder out, Native action, StepTimelineModel model) {
        CommandEntry entry = action.entry();
        CommandScope wait = action.poll();
        String status = wait != null ? "started" : entry.failed() ? "failed"
                : entry.outcome() == CommandOutcome.UNFINISHED ? "started" : "passed";
        Duration length = wait == null ? entry.duration() : wait.duration();
        double left = 100.0d * Math.max(0L, action.offset().toNanos()) / model.total.toNanos();
        double width = length == null ? 0.0d
                : Math.min(100.0d - Math.min(100.0d, left), 100.0d * length.toNanos() / model.total.toNanos());
        out.append("<li class=\"tl-node is-op is-native ").append(status).append("\" id=\"").append(escape(prefix));
        if (wait == null) out.append("tl-native-").append(entry.sequence());
        else out.append("tl-wait-").append(scopeNumbers.get(wait.id()));
        out.append("\" data-kind=\"").append(wait == null ? "command" : "wait").append("\" data-failed=\"").append(action.failed())
                .append("\"><details><summary class=\"tl-node-sum\"><span class=\"tl-node-main\"><i class=\"tl-chev tl-chev-mask\"></i>")
                .append("<span class=\"tl-kind\">").append(wait == null ? "Selenium" : "Wait")
                .append("</span><span class=\"tl-node-name tl-op-name\">").append(escape(action.name()))
                .append("</span></span><span class=\"tl-node-meta\">");
        if (wait != null) {
            out.append("<span class=\"tl-counter\">").append(escape(wait.polls() > 0 ? ReportFormat.plural(wait.polls(), "poll", "polls")
                    : ReportFormat.plural(wait.commands(), "command", "commands"))).append("</span>");
        }
        out.append("<span class=\"tl-status ").append(status).append("\">")
                .append(wait != null ? "Ended" : entry.failed() ? "Command failed" : status.equals("started") ? "Not finished" : "Sent")
                .append("</span><span class=\"tl-time\">").append(escape(duration(length)))
                .append("</span><span class=\"tl-track\" aria-hidden=\"true\"><span class=\"tl-bar ").append(status).append("\" style=\"left:")
                .append(ReportFormat.percent(left)).append(";width:").append(ReportFormat.percent(width))
                .append("\"></span></span></span></summary><div class=\"tl-node-body\">");
        if (wait == null) {
            // The name and the result are on the line above; the script adds the facts of the command when it is opened.
            out.append("<div data-command-number=\"").append(entry.sequence()).append("\" data-command-source=\"")
                    .append(escape(prefix)).append("tl-command-data\"></div>");
        } else {
            out.append("<p class=\"tl-diag-note\">Started ").append(escape(ReportFormat.offset(wait.offset()))).append(". ")
                    .append(escape(ReportFormat.plural(wait.commands(), "command", "commands"))).append(", ")
                    .append(escape(duration(wait.commandTime()))).append(" waiting for the browser. Selenium does not report whether ")
                    .append("a wait was satisfied. A lookup that found nothing is a normal poll, not a failure.</p>");
            appendList(out, wait);
        }
        out.append("</div></details></li>");
    }

    static String actionName(CommandEntry entry) {
        String verb = switch (entry.name()) {
            case "clickElement" -> "Click";
            case "sendKeysToElement" -> "Type";
            case "clearElement" -> "Clear";
            case "submitElement" -> "Submit";
            case "get" -> "Open URL";
            case "goBack" -> "Back";
            case "goForward" -> "Forward";
            case "refresh" -> "Refresh";
            case "actions" -> "Input actions";
            case "acceptAlert" -> "Accept alert";
            case "dismissAlert" -> "Dismiss alert";
            case "setAlertValue" -> "Type into alert";
            default -> entry.name();
        };
        return entry.target().isEmpty() ? verb : verb + " :: " + entry.target();
    }

    // --- Chronological axis ---------------------------------------------------------------------------------------

    void appendAxis(StringBuilder out) {
        if (!enabled()) return;
        CommandTiming timing = history.timing();
        List<CommandEntry> entries = history.entries();
        String tableId = prefix + "tl-command-table";
        out.append("<details class=\"tl-panel tl-section tl-command-axis\" id=\"").append(escape(prefix)).append("tl-commands\"><summary>")
                .append("WebDriver commands <span class=\"tl-diag-count\">")
                .append(escape(ReportFormat.plural(timing.commands(), "command", "commands")));
        if (timing.failedCommands() > 0) out.append(", ").append(timing.failedCommands()).append(" answered with an error");
        if (timing.events() > 0) out.append(", ").append(escape(ReportFormat.plural(timing.events(), "browser event", "browser events")));
        out.append("</span></summary><div class=\"tl-telemetry-body\"><p class=\"tl-diag-note\">Every recorded command in the order it was sent, ")
                .append("whichever API sent it, with the browser events in between. A command answered with an error is not a test failure: ")
                .append("waits look elements up until they appear. Values, script sources and results are never recorded.</p>");
        if (entries.isEmpty()) {
            out.append("<p class=\"tl-diag-note\">").append(timing.commands() + timing.events() == 0 ? "No command was recorded."
                    : "The individual entries were not kept; the totals above include them.").append("</p></div></details>");
            return;
        }
        String source = prefix + "tl-command-data";
        appendFilters(out, entries, tableId);
        out.append("<div class=\"tl-table-scroll tl-js-only\" data-command-table=\"").append(escape(tableId))
                .append("\" data-command-source=\"").append(escape(source)).append("\" data-command-prefix=\"").append(escape(prefix))
                .append("\"></div>");
        int omitted = entries.size() - onAxis.size();
        if (omitted > 0) {
            out.append("<p class=\"tl-diag-note tl-command-gap\"><strong>").append(omitted)
                    .append(" entries in the middle are not in this page</strong> because of its row limit. ")
                    .append("They are recorded in the JSON trace.</p>");
        }
        appendData(out, entries, source);
        out.append("</div></details>");
    }

    /**
     * The commands as text, one line each with tab-separated columns. Steps, calling code and threads are numbered,
     * because many commands share them.
     */
    private void appendData(StringBuilder out, List<CommandEntry> entries, String source) {
        Map<String, Integer> callers = new java.util.LinkedHashMap<>();
        Map<String, Integer> threads = new java.util.LinkedHashMap<>();
        Set<String> used = new HashSet<>();
        StringBuilder rows = new StringBuilder(entries.size() * 96);
        for (CommandEntry entry : entries) {
            if (!onAxis.contains(entry.sequence())) continue;
            for (CommandScope at = scopes.get(entry.scopeId()); at != null && used.add(at.id()); at = scopes.get(at.parentId())) { }
            String origin = switch (entry.origin()) {
                case TEST -> "Test";
                case LENS_OPERATION -> "Lens";
                case LENS_DIAGNOSTIC -> "Diagnostics";
                case BROWSER -> "Browser";
            };
            String result = entry.failed() ? "! " + (entry.error().isEmpty() ? "error" : entry.error())
                    : entry.outcome() == CommandOutcome.UNFINISHED ? "?" : entry.resultType();
            Integer scope = scopeNumbers.get(entry.scopeId());
            rows.append(entry.sequence());
            column(rows, millis(entry.offset()));
            column(rows, entry.duration() == null ? "" : millis(entry.duration()));
            column(rows, entry.name());
            column(rows, entry.target());
            column(rows, entry.detail());
            column(rows, result);
            column(rows, origin + (entry.via().isEmpty() ? "" : ": " + entry.via()));
            column(rows, scope == null ? "" : "s" + scope);
            column(rows, entry.api());
            column(rows, entry.caller().isEmpty() ? "" : "c" + number(callers, entry.caller()));
            column(rows, entry.event() ? "" : "t" + number(threads, thread(entry)));
            while (rows.charAt(rows.length() - 1) == '\t') rows.setLength(rows.length() - 1);
            rows.append('\n');
        }
        out.append("<div class=\"tl-command-data\" id=\"").append(escape(source)).append("\">");
        StringBuilder legend = new StringBuilder();
        for (CommandScope scope : history.scopes()) {
            if (!used.contains(scope.id())) continue;
            legend.append('s').append(scopeNumbers.get(scope.id()));
            column(legend, scope.kind().name());
            column(legend, scope.kind() == CommandScopeKind.PHASE ? phaseLabel(scope) + " " + scope.name() : scope.name());
            column(legend, where(scope));
            column(legend, step(scope.id()) == null ? "outside" : "");
            legend.append('\n');
        }
        part(out, "scopes", "Steps, operations and waits", legend);
        part(out, "callers", "Calling code, the nearest method first", numbered(callers, 'c'));
        part(out, "threads", "Threads", numbered(threads, 't'));
        part(out, "rows", "Number, start in ms, duration in ms, command, target, parameters, result, sent by, step or operation, "
                + "API call, calling code, thread", rows);
        out.append("</div>");
    }

    private static void part(StringBuilder out, String name, String title, StringBuilder lines) {
        if (lines.isEmpty()) return;
        out.append("<p class=\"tl-diag-note\">").append(escape(title)).append("</p><pre data-part=\"").append(name).append("\">")
                .append(escape(lines.toString())).append("</pre>");
    }

    private static StringBuilder numbered(Map<String, Integer> values, char letter) {
        StringBuilder out = new StringBuilder();
        values.forEach((value, number) -> {
            out.append(letter).append(number);
            column(out, value);
            out.append('\n');
        });
        return out;
    }

    private static int number(Map<String, Integer> values, String value) {
        Integer known = values.get(value);
        if (known == null) values.put(value, known = values.size() + 1);
        return known;
    }

    private static void column(StringBuilder out, String value) {
        out.append('\t');
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            out.append(current < ' ' ? ' ' : current);
        }
    }

    private static String millis(Duration duration) {
        long micros = duration.toNanos() / 1_000L;
        return micros % 1_000L == 0L ? String.valueOf(micros / 1_000L) : String.format(Locale.ROOT, "%.1f", micros / 1_000.0d);
    }

    /** The first and the last rows are kept: how the session began and how it ended. */
    private static boolean shown(int index, int size, int limit) {
        if (size <= limit) return true;
        int head = limit / 2;
        return index < head || index >= size - (limit - head);
    }

    private void appendFilters(StringBuilder out, List<CommandEntry> entries, String tableId) {
        Map<String, Integer> counts = new HashMap<>();
        for (CommandEntry entry : entries) {
            if (!onAxis.contains(entry.sequence())) continue;
            for (String tag : tags(entry).split(" ")) counts.merge(tag, 1, Integer::sum);
        }
        out.append("<div class=\"tl-flow-tools tl-js-only\" role=\"group\" aria-label=\"Command filters\">");
        chip(out, tableId, "all", "All", onAxis.size(), true);
        chip(out, tableId, "test", "Test", counts.getOrDefault("test", 0), false);
        chip(out, tableId, "lens-operation", "Lens operations", counts.getOrDefault("lens-operation", 0), false);
        chip(out, tableId, "lens-diagnostic", "Lens diagnostics", counts.getOrDefault("lens-diagnostic", 0), false);
        chip(out, tableId, "event", "Browser events", counts.getOrDefault("event", 0), false);
        chip(out, tableId, "poll", "Polling", counts.getOrDefault("poll", 0), false);
        chip(out, tableId, "outside", "Outside steps", counts.getOrDefault("outside", 0), false);
        chip(out, tableId, "error", "Errors", counts.getOrDefault("error", 0), false);
        out.append("<label class=\"tl-search\"><span class=\"tl-sr\">Search commands</span><input type=\"search\" data-command-search=\"")
                .append(escape(tableId)).append("\" placeholder=\"Search command, element, code, error\" autocomplete=\"off\"></label></div>");
    }

    private static void chip(StringBuilder out, String tableId, String filter, String label, int count, boolean pressed) {
        out.append("<button type=\"button\" class=\"tl-chip\" data-commands=\"").append(escape(tableId))
                .append("\" data-command-filter=\"").append(filter).append("\" aria-pressed=\"").append(pressed).append('"')
                .append(count == 0 ? " disabled" : "").append('>').append(label).append(" <span class=\"tl-count\">").append(count)
                .append("</span></button>");
    }

    private String tags(CommandEntry entry) {
        String origin = switch (entry.origin()) {
            case TEST -> "test";
            case LENS_OPERATION -> "lens-operation";
            case LENS_DIAGNOSTIC -> "lens-diagnostic";
            case BROWSER -> "event";
        };
        CommandScope scope = scopes.get(entry.scopeId());
        return origin + (scope != null && scope.kind() == CommandScopeKind.WAIT ? " poll" : "")
                + (!entry.event() && step(entry) == null ? " outside" : "") + (entry.failed() ? " error" : "");
    }

    private String where(CommandScope scope) {
        CommandScope step = step(scope.id());
        if (step != null) return step.kind() == CommandScopeKind.STAGE ? "Managed Auth State: " + step.name() : step.name();
        CommandScope phase = phase(scope.id());
        return phase == null ? "Outside every step" : "Outside every step, in " + phaseLabel(phase);
    }

    private static String thread(CommandEntry entry) {
        return entry.threadName().isEmpty() ? "Thread " + entry.threadId() : entry.threadName();
    }

    // --- Time and completeness ------------------------------------------------------------------------------------

    /** Lifecycle phases with their fixtures, and where the time of the test went. */
    void appendTiming(StringBuilder out) {
        if (!enabled()) return;
        CommandTiming timing = history.timing();
        List<CommandScope> phases = history.scopes().stream().filter(scope -> scope.kind() == CommandScopeKind.PHASE)
                .sorted(java.util.Comparator.comparing(CommandScope::offset)).toList();
        if (timing.commands() == 0 && phases.isEmpty()) return;
        String titleId = prefix + "tl-timing-title";
        out.append("<section class=\"tl-panel tl-section tl-timing\" aria-labelledby=\"").append(escape(titleId))
                .append("\"><div class=\"tl-panel-body\"><h2 class=\"tl-h2\" id=\"").append(escape(titleId)).append("\">Time</h2>")
                .append("<dl class=\"tl-op-facts\">");
        fact(out, "Session", duration(timing.total()), false);
        if (!timing.setup().isZero()) fact(out, "Set up", duration(timing.setup()), false);
        if (!timing.test().isZero()) fact(out, "Test body", duration(timing.test()), false);
        if (!timing.teardown().isZero()) fact(out, "Tear down", duration(timing.teardown()), false);
        spent(out, "Commands of the test", timing.testCommandTime(), timing.testCommands());
        spent(out, "Commands of Lens operations", timing.lensOperationTime(), timing.lensOperationCommands());
        spent(out, "Commands of Lens diagnostics", timing.lensDiagnosticTime(), timing.lensDiagnosticCommands());
        boolean oneThread = history.entries().stream().filter(entry -> !entry.event()).map(CommandEntry::threadId).distinct().count() == 1;
        Duration outside = timing.total().minus(timing.commandTime());
        // With several threads the sums overlap, so a difference would not be a measured time.
        if (oneThread && history.loss().none() && !outside.isNegative()) {
            fact(out, "Outside WebDriver commands", duration(outside) + " (test code, sleeps between polls, runner and report)", false);
        }
        out.append("</dl>");
        if (!phases.isEmpty()) {
            out.append("<div class=\"tl-table-scroll\"><table class=\"tl-table tl-phase-table\"><caption class=\"tl-sr\">Lifecycle phases</caption>")
                    .append("<thead><tr><th scope=\"col\">Start</th><th scope=\"col\">Phase</th><th scope=\"col\">Name</th><th scope=\"col\">Result</th>")
                    .append("<th scope=\"col\">Duration</th><th scope=\"col\">Commands</th></tr></thead><tbody>");
            for (CommandScope phase : phases) {
                boolean before = phase.offset().isNegative();
                out.append("<tr><td class=\"tl-time\">").append(before ? "before the session" : escape(ReportFormat.offset(phase.offset())))
                        .append("</td><td>").append(escape(phaseLabel(phase))).append("</td><td>").append(escape(phase.name()));
                if (phase.shared()) out.append(" <span class=\"tl-net-note\">shared by several tests</span>");
                String key = ReportParts.statusKey(phase.status());
                out.append("</td><td><span class=\"tl-status ").append(key).append("\">").append(escape(phaseStatus(phase.status())))
                        .append("</span></td><td class=\"tl-time\">").append(phase.duration() == null ? "&mdash;" : escape(duration(phase.duration())))
                        .append("</td><td class=\"tl-time\">").append(before ? "not observed" : String.valueOf(totals.getOrDefault(phase.id(), 0L)))
                        .append("</td></tr>");
            }
            out.append("</tbody></table></div>");
        }
        out.append("</div></section>");
    }

    /** States what is missing from the history. Without it an absent command would read as "was not sent". */
    void appendNotice(StringBuilder out) {
        if (!enabled()) return;
        List<String> lines = new ArrayList<>();
        CommandCaptureMode effective = history.coverage().effective();
        if (!history.coverage().complete()) {
            String scope = switch (effective) {
                case OFF -> "No WebDriver command could be recorded.";
                case FACADE -> "Only calls made through the driver returned by observeDriver() were recorded. "
                        + "Calls on other references to the driver and the commands of Lens operations are missing.";
                case SESSION -> "The command history is partial.";
            };
            String reason = history.coverage().reason();
            lines.add(reason.isEmpty() ? scope : scope + " Reason: " + reason + ".");
        }
        CommandLoss loss = history.loss();
        if (loss.evictedByCount() > 0) lines.add(loss.evictedByCount() + " oldest entries were dropped at the limit of "
                + options.maxEntries() + " entries.");
        if (loss.evictedByBytes() > 0) lines.add(loss.evictedByBytes() + " oldest entries were dropped at the limit of "
                + options.maxBytes() + " bytes.");
        if (loss.discardedByPolicy() > 0) lines.add(loss.discardedByPolicy()
                + " entries were discarded because passed sessions keep a summary only.");
        if (loss.afterClose() > 0) lines.add(loss.afterClose() + " entries arrived after the session had finished and were rejected.");
        if (loss.scopesNotRecorded() > 0) lines.add(loss.scopesNotRecorded()
                + " steps or operations could not be recorded, for example because of the scope limit; their commands are listed without a step.");
        if (loss.recorderFailures() > 0) lines.add(loss.recorderFailures() + " entries were lost to an internal error of the recorder.");
        if (lines.isEmpty()) return;
        out.append("<section class=\"tl-panel tl-section tl-capture-note tl-command-note\" id=\"").append(escape(prefix))
                .append("tl-command-note\"><h2>WebDriver command history is incomplete</h2>");
        for (String line : lines) out.append("<p>").append(escape(line)).append("</p>");
        out.append("</section>");
    }

    private static void spent(StringBuilder out, String term, Duration time, long commands) {
        if (commands > 0) fact(out, term, duration(time) + " in " + ReportFormat.plural(commands, "command", "commands"), false);
    }

    private static void fact(StringBuilder out, String term, String value, boolean code) {
        if (value.isEmpty()) return;
        out.append("<dt>").append(escape(term)).append("</dt><dd>").append(code ? "<code>" : "").append(escape(value))
                .append(code ? "</code>" : "").append("</dd>");
    }

    private static String phaseLabel(CommandScope phase) {
        TestPhase kind = phase.phase() == null ? TestPhase.TEST : phase.phase();
        return switch (kind) {
            case SETUP -> "Set up";
            case TEST -> "Test body";
            case TEARDOWN -> "Tear down";
        };
    }

    private static String phaseStatus(TraceStatus status) {
        return switch (status == null ? TraceStatus.STARTED : status) {
            case PASSED -> "Passed";
            case FAILED, ERROR -> "Failed";
            case SKIPPED -> "Skipped";
            default -> "Not reported";
        };
    }

    /** Commands are often faster than a millisecond, so short ones keep a fraction. */
    static String duration(Duration duration) {
        if (duration == null) return "";
        long micros = Math.max(0L, duration.toNanos() / 1_000L);
        return micros < 10_000L ? String.format(Locale.ROOT, "%.1f ms", micros / 1_000.0d) : ReportFormat.duration(duration);
    }
}
