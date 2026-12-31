package io.github.testlens.core.trace.export;

import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandCategory;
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
 */
final class CommandReport {
    /** Largest list under one step or operation; the axis and trace.json hold the rest. */
    private static final int MAX_NODE_ROWS = 500;

    private final CommandHistory history;
    private final CommandHistoryOptions options;
    private final String prefix;
    private final int maxRows;
    private int nodeRows;
    private final int omittedActions;
    private final Map<String, CommandScope> scopes = new HashMap<>();
    private final Map<String, List<CommandEntry>> direct = new HashMap<>();
    private final Map<String, Long> totals = new HashMap<>();
    /** Native actions by the step that shows them; the empty key holds those that ran outside every step. */
    private final Map<String, List<CommandEntry>> promoted = new HashMap<>();
    /** Entries that have a row on the axis and can be linked. */
    private final Set<Long> onAxis = new HashSet<>();

    private CommandReport(CommandHistory history, CommandHistoryOptions options, String prefix, int maxRows) {
        this.history = history;
        this.options = options;
        this.prefix = prefix == null ? "" : prefix;
        this.maxRows = maxRows;
        for (CommandScope scope : history.scopes()) scopes.put(scope.id(), scope);
        for (CommandScope scope : history.scopes()) {
            // Every scope adds its direct commands to itself and to each scope around it.
            Set<String> visited = new HashSet<>();
            for (CommandScope at = scope; at != null && visited.add(at.id()); at = scopes.get(at.parentId())) {
                totals.merge(at.id(), scope.commands(), Long::sum);
            }
        }
        List<CommandEntry> actions = new ArrayList<>();
        for (CommandEntry entry : history.entries()) {
            if (entry.event()) continue;
            direct.computeIfAbsent(entry.scopeId(), ignored -> new ArrayList<>()).add(entry);
            CommandScope scope = scopes.get(entry.scopeId());
            boolean inOperation = scope != null && scope.kind() == CommandScopeKind.OPERATION;
            if (entry.origin() == CommandOrigin.TEST && !inOperation && actionLike(entry)) actions.add(entry);
        }
        for (int index = 0; index < actions.size(); index++) {
            if (!shown(index, actions.size())) continue;
            CommandScope step = step(actions.get(index));
            promoted.computeIfAbsent(step == null ? "" : step.id(), ignored -> new ArrayList<>()).add(actions.get(index));
        }
        omittedActions = Math.max(0, actions.size() - maxRows);
        int size = history.entries().size();
        for (int index = 0; index < size; index++) {
            if (shown(index, size)) onAxis.add(history.entries().get(index).sequence());
        }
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

    /** Position on the session axis; the monotonic one when the row has a recorded scope. */
    Duration offset(Row row) {
        CommandScope scope = scopes.get(row.operationId());
        return scope == null ? row.offset : scope.offset();
    }

    /** Native actions of the test that no Lens operation describes, for the step with this id or outside every step. */
    List<CommandEntry> nativeActions(String stepId) {
        return enabled() ? promoted.getOrDefault(stepId, List.of()) : List.of();
    }

    /** The flow leaves out actions between the first and the last ones, and says so. */
    void appendOmittedActions(StringBuilder out) {
        if (!enabled() || omittedActions == 0) return;
        out.append("<p class=\"tl-diag-note\">").append(escape(ReportFormat.plural(omittedActions, "native Selenium action is", "native Selenium actions are")))
                .append(" not shown in the test flow because of the row limit of this page. They are recorded in the JSON trace.</p>");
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

    private CommandScope step(CommandEntry entry) {
        Set<String> visited = new HashSet<>();
        for (CommandScope at = scopes.get(entry.scopeId()); at != null && visited.add(at.id()); at = scopes.get(at.parentId())) {
            if (at.kind() == CommandScopeKind.STEP || at.kind() == CommandScopeKind.STAGE) return at;
        }
        return null;
    }

    private CommandScope phase(CommandEntry entry) {
        Set<String> visited = new HashSet<>();
        for (CommandScope at = scopes.get(entry.scopeId()); at != null && visited.add(at.id()); at = scopes.get(at.parentId())) {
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
        List<CommandEntry> own = direct.getOrDefault(scope.id(), List.of());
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
        int limit = Math.max(0, Math.min(Math.min(own.size(), MAX_NODE_ROWS), maxRows - nodeRows));
        nodeRows += limit;
        if (limit > 0) {
            out.append("<ol class=\"tl-net-list tl-command-list\">");
            for (CommandEntry entry : own.subList(0, limit)) appendLine(out, entry);
            out.append("</ol>");
        }
        long missing = scope.commands() - limit;
        if (missing > 0) {
            long cut = own.size() - limit;
            out.append("<p class=\"tl-diag-note\">").append(escape(ReportFormat.plural(missing, "command is", "commands are")))
                    .append(" not listed here");
            if (cut > 0) out.append(": ").append(cut).append(" omitted by the row limit of this page");
            if (missing - cut > 0) out.append(cut > 0 ? ", " : ": ").append(missing - cut).append(" not kept in the history");
            out.append(". See <a href=\"#").append(escape(prefix)).append("tl-commands\">WebDriver commands</a>.</p>");
        }
        out.append("</details>");
    }

    private void appendLine(StringBuilder out, CommandEntry entry) {
        out.append("<li class=\"tl-net\" data-failed=\"").append(entry.failed()).append("\"><span class=\"tl-net-time\">")
                .append(escape(ReportFormat.offset(entry.offset()))).append("</span>");
        appendCommand(out, entry);
        out.append("<span class=\"tl-net-note\">").append(escape(duration(entry.duration()))).append("</span>");
        appendOutcome(out, entry);
        if (entry.origin() == CommandOrigin.LENS_DIAGNOSTIC) {
            out.append("<span class=\"tl-net-note\">").append(escape(origin(entry))).append("</span>");
        }
        appendAxisLink(out, entry);
        out.append("</li>");
    }

    /** A native action as a node of the flow, next to the Lens operations around it. */
    void appendNativeAction(StringBuilder out, CommandEntry entry, StepTimelineModel model) {
        String status = entry.failed() ? "failed" : entry.outcome() == CommandOutcome.UNFINISHED ? "started" : "passed";
        double left = 100.0d * Math.max(0L, entry.offset().toNanos()) / model.total.toNanos();
        double width = entry.duration() == null ? 0.0d
                : Math.min(100.0d - Math.min(100.0d, left), 100.0d * entry.duration().toNanos() / model.total.toNanos());
        out.append("<li class=\"tl-node is-op is-native ").append(status).append("\" id=\"").append(escape(prefix)).append("tl-native-")
                .append(entry.sequence()).append("\" data-kind=\"command\" data-failed=\"").append(entry.failed())
                .append("\" data-retried=\"false\" data-search=\"").append(escape(search(entry)))
                .append("\"><details><summary class=\"tl-node-sum\"><span class=\"tl-node-main\">").append(ReportParts.ICON_CHEVRON)
                .append("<span class=\"tl-kind\">Selenium</span><span class=\"tl-node-name tl-op-name\">").append(escape(actionName(entry)))
                .append("</span></span><span class=\"tl-node-meta\"><span class=\"tl-status ").append(status).append("\">")
                .append(entry.failed() ? "Command failed" : status.equals("started") ? "Not finished" : "Sent")
                .append("</span><span class=\"tl-time\">").append(escape(duration(entry.duration())))
                .append("</span><span class=\"tl-track\" aria-hidden=\"true\"><span class=\"tl-bar ").append(status).append("\" style=\"left:")
                .append(ReportFormat.percent(left)).append(";width:").append(ReportFormat.percent(width))
                .append("\"></span></span></span></summary><div class=\"tl-node-body\"><dl class=\"tl-op-facts\">");
        fact(out, "Command", entry.name(), true);
        fact(out, "Target", entry.target(), true);
        fact(out, "Parameters", entry.detail(), false);
        fact(out, "Error", entry.error(), true);
        fact(out, "Started", ReportFormat.offset(entry.offset()), false);
        fact(out, "Thread", thread(entry), false);
        out.append("</dl>");
        appendAxisLink(out, entry);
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
        boolean threads = entries.stream().filter(entry -> !entry.event()).map(CommandEntry::threadId).distinct().count() > 1;
        appendFilters(out, entries, tableId);
        out.append("<div class=\"tl-table-scroll\"><table class=\"tl-table tl-command-table\" id=\"").append(escape(tableId))
                .append("\"><caption class=\"tl-sr\">WebDriver commands and browser events in chronological order</caption><thead><tr>")
                .append("<th scope=\"col\">Time</th><th scope=\"col\">Command</th><th scope=\"col\">Result</th><th scope=\"col\">Duration</th>")
                .append("<th scope=\"col\">Sent by</th><th scope=\"col\">Where</th>").append(threads ? "<th scope=\"col\">Thread</th>" : "")
                .append("</tr></thead><tbody>");
        int columns = threads ? 7 : 6;
        int omitted = entries.size() - onAxis.size();
        boolean gap = false;
        for (CommandEntry entry : entries) {
            if (!onAxis.contains(entry.sequence())) {
                if (!gap) {
                    gap = true;
                    out.append("<tr class=\"tl-command-gap\"><td colspan=\"").append(columns).append("\"><strong>").append(omitted)
                            .append(" entries are not shown on this page</strong> because of its row limit. ")
                            .append("They are recorded in the JSON trace.</td></tr>");
                }
                continue;
            }
            appendRow(out, entry, threads);
        }
        out.append("</tbody></table></div></div></details>");
    }

    /** The first and the last rows are kept: how the session began and how it ended. */
    private boolean shown(int index, int size) {
        if (size <= maxRows) return true;
        int head = maxRows / 2;
        return index < head || index >= size - (maxRows - head);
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
        chip(out, tableId, "outside", "Outside steps", counts.getOrDefault("outside", 0), false);
        chip(out, tableId, "error", "Errors", counts.getOrDefault("error", 0), false);
        out.append("<label class=\"tl-search\"><span class=\"tl-sr\">Search commands</span><input type=\"search\" data-telemetry-search=\"")
                .append(escape(tableId)).append("\" placeholder=\"Search command, element, error\" autocomplete=\"off\"></label></div>");
    }

    private static void chip(StringBuilder out, String tableId, String filter, String label, int count, boolean pressed) {
        out.append("<button type=\"button\" class=\"tl-chip\" data-telemetry=\"").append(escape(tableId))
                .append("\" data-telemetry-filter=\"").append(filter).append("\" aria-pressed=\"").append(pressed).append('"')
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
        return origin + (!entry.event() && step(entry) == null ? " outside" : "") + (entry.failed() ? " error" : "");
    }

    private void appendRow(StringBuilder out, CommandEntry entry, boolean threads) {
        out.append("<tr id=\"").append(escape(prefix)).append("tl-cmd-").append(entry.sequence()).append("\" data-failed=\"")
                .append(entry.failed()).append("\" data-tags=\"").append(tags(entry)).append("\" data-search=\"")
                .append(escape(search(entry))).append("\"><td class=\"tl-time\">").append(escape(ReportFormat.offset(entry.offset())))
                .append("</td><td>");
        appendCommand(out, entry);
        out.append("</td><td>");
        appendOutcome(out, entry);
        out.append("</td><td class=\"tl-time\">").append(entry.duration() == null ? "&mdash;" : escape(duration(entry.duration())))
                .append("</td><td>").append(escape(origin(entry))).append("</td><td>").append(escape(where(entry))).append("</td>");
        if (threads) out.append("<td>").append(entry.event() ? "" : escape(thread(entry))).append("</td>");
        out.append("</tr>");
    }

    private static void appendCommand(StringBuilder out, CommandEntry entry) {
        out.append("<code>").append(escape(entry.name())).append("</code>");
        if (!entry.target().isEmpty()) out.append(" <code class=\"tl-command-target\">").append(escape(entry.target())).append("</code>");
        if (!entry.detail().isEmpty()) out.append(" <span class=\"tl-net-note\">").append(escape(entry.detail())).append("</span>");
    }

    private static void appendOutcome(StringBuilder out, CommandEntry entry) {
        if (entry.failed()) {
            // A lookup that found nothing is how a wait polls; only other errors stand out.
            boolean lookup = entry.category() == CommandCategory.FIND;
            out.append("<span class=\"tl-status ").append(lookup ? "started" : "failed").append("\">")
                    .append(escape(entry.error().isEmpty() ? "error" : entry.error())).append("</span>");
        } else if (entry.outcome() == CommandOutcome.UNFINISHED) {
            out.append("<span class=\"tl-status started\">no answer recorded</span>");
        } else if (!entry.resultType().isEmpty()) {
            out.append("<span class=\"tl-net-note\">").append(escape(entry.resultType())).append("</span>");
        }
    }

    private void appendAxisLink(StringBuilder out, CommandEntry entry) {
        if (!onAxis.contains(entry.sequence())) return;
        out.append("<a class=\"tl-ref\" href=\"#").append(escape(prefix)).append("tl-cmd-").append(entry.sequence()).append("\">on the time axis</a>");
    }

    private static String origin(CommandEntry entry) {
        String name = switch (entry.origin()) {
            case TEST -> "Test";
            case LENS_OPERATION -> "Lens operation";
            case LENS_DIAGNOSTIC -> "Lens diagnostics";
            case BROWSER -> "Browser (BiDi)";
        };
        return entry.via().isEmpty() ? name : name + ": " + entry.via();
    }

    private String where(CommandEntry entry) {
        if (entry.event()) return "Not attributed";
        CommandScope step = step(entry);
        if (step != null) return step.kind() == CommandScopeKind.STAGE ? "Managed Auth State: " + step.name() : step.name();
        CommandScope phase = phase(entry);
        return phase == null ? "Outside every step" : "Outside every step, in " + phaseLabel(phase);
    }

    private static String thread(CommandEntry entry) {
        return entry.threadName().isEmpty() ? "Thread " + entry.threadId() : entry.threadName();
    }

    private static String search(CommandEntry entry) {
        return (entry.name() + " " + actionName(entry) + " " + entry.detail() + " " + entry.error()).toLowerCase(Locale.ROOT)
                .replaceAll("\\s+", " ").trim();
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
