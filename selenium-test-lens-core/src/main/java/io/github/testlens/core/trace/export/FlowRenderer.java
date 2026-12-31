package io.github.testlens.core.trace.export;

import static io.github.testlens.core.trace.export.TraceHtmlEscaper.escape;

import io.github.testlens.core.trace.TraceArtifact;
import io.github.testlens.core.trace.TraceEvent;
import io.github.testlens.core.trace.TraceFailure;
import io.github.testlens.core.trace.TraceStatus;
import io.github.testlens.core.trace.UiTestLensSession;
import io.github.testlens.core.trace.export.StepTimelineModel.Kind;
import io.github.testlens.core.trace.export.StepTimelineModel.Row;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * The test flow: steps and the operations executed inside them, in execution order. The flow is the primary
 * narrative of the report; network, locator, screenshot, exception and retry diagnostics sit collapsed under the
 * step or operation they belong to. The failed path is open on load and passed steps stay one line.
 *
 * <p>Every event is rendered in one place. A request is stored under the step that was open when it started;
 * operations and the session telemetry view only link to it.
 */
final class FlowRenderer {
    private final TraceHtmlExportOptions options;
    private final ReportArtifacts artifacts;
    private final LegacyReportSections legacy = new LegacyReportSections();
    /** Prefix that keeps element ids unique when several sessions share one document. */
    private final String scope;
    private final CommandReport commands;
    /** Whether passed steps start closed. Always true in a failed session, so the failed path stands out. */
    private boolean collapsePassed = true;

    FlowRenderer(TraceHtmlExportOptions options, ReportArtifacts artifacts, String scope, CommandReport commands) {
        this.commands = commands;
        this.options = options;
        this.artifacts = artifacts;
        this.scope = scope == null ? "" : scope;
    }

    String rowId(Row row) {
        return scope + "tl-" + row.id;
    }

    String networkId(Row request) {
        return scope + "tl-net-" + request.ordinal;
    }

    String telemetryId(Row request) {
        return scope + "tl-tel-" + request.ordinal;
    }

    /**
     * @param focus the failed operation or, when none was recorded, the failed step: the failure screenshots are
     *              shown inside this node
     * @param failureShots failure screenshots of the session, already resolved
     * @param whyAnchor id of the element that shows the large failure screenshot, or empty
     */
    void render(StringBuilder out, UiTestLensSession session, StepTimelineModel model, Row focus,
                List<ReportArtifacts.Entry> failureShots, String whyAnchor, boolean toolbar) {
        String titleId = scope + "tl-flow-title";
        TraceStatus sessionStatus = session.metadata().status();
        collapsePassed = options.collapsePassedEvents() || sessionStatus == TraceStatus.FAILED || sessionStatus == TraceStatus.ERROR;
        // Inside a suite the surrounding "Test executions" section is the flow root and owns the controls.
        out.append(toolbar ? "<section class=\"tl-panel tl-steps-panel tl-flow\" data-flow aria-labelledby=\""
                        : "<section class=\"tl-flow tl-flow-embedded\" aria-labelledby=\"").append(titleId).append("\">")
                .append("<div class=\"tl-flow-head\"><h").append(toolbar ? "2 class=\"tl-h2\"" : "3 class=\"tl-h3\"").append(" id=\"")
                .append(titleId).append("\">Test flow</h").append(toolbar ? "2>" : "3>");
        List<Object> roots = items(model.roots, "");
        if (roots.isEmpty()) {
            out.append("</div><p class=\"tl-empty\">No steps or operations were recorded.</p>");
            appendUnassigned(out, model);
            out.append("</section>");
            return;
        }
        if (toolbar) appendToolbar(out, model);
        out.append("</div><p class=\"tl-flow-none tl-empty\" role=\"status\" hidden>No step or operation matches.</p>")
                .append("<ol class=\"tl-tree\">");
        boolean hasContainers = model.roots.stream().anyMatch(Row::container);
        List<Object> loose = new ArrayList<>();
        int groups = 0;
        boolean containerSeen = false;
        for (Object item : roots) {
            boolean container = item instanceof Row row && row.container();
            if (hasContainers && !container) {
                loose.add(item);
                continue;
            }
            if (!loose.isEmpty()) {
                appendLooseGroup(out, session, model, loose, containerSeen ? "Between steps" : "Before the first step",
                        ++groups, focus, failureShots, whyAnchor);
                loose.clear();
            }
            containerSeen = containerSeen || container;
            appendItem(out, session, model, item, focus, failureShots, whyAnchor);
        }
        if (!loose.isEmpty()) {
            appendLooseGroup(out, session, model, loose, "After the last step", ++groups, focus, failureShots, whyAnchor);
        }
        out.append("</ol>");
        commands.appendOmittedActions(out);
        appendUnassigned(out, model);
        out.append("</section>");
    }

    /** Lens rows and the native actions of the same step in the order they started. */
    private List<Object> items(List<Row> rows, String stepId) {
        List<CommandReport.Native> natives = commands.nativeActions(stepId);
        List<Object> items = new ArrayList<>(rows.size() + natives.size());
        int next = 0;
        for (Row row : rows) {
            while (next < natives.size() && natives.get(next).offset().compareTo(commands.offset(row)) < 0) {
                items.add(natives.get(next++));
            }
            items.add(row);
        }
        items.addAll(natives.subList(next, natives.size()));
        return items;
    }

    private List<Object> children(Row row) {
        String id = row.operationId();
        return id.isEmpty() ? new ArrayList<>(row.children) : items(row.children, id);
    }

    private void appendItem(StringBuilder out, UiTestLensSession session, StepTimelineModel model, Object item, Row focus,
                            List<ReportArtifacts.Entry> failureShots, String whyAnchor) {
        if (item instanceof Row row) appendNode(out, session, model, row, focus, failureShots, whyAnchor);
        else commands.appendNative(out, (CommandReport.Native) item, model);
    }

    private void appendToolbar(StringBuilder out, StepTimelineModel model) {
        long failures = model.count(row -> row.kind != Kind.NETWORK && row.failed());
        long retried = model.count(row -> row.kind != Kind.NETWORK && row.retries() > 0);
        out.append("<div class=\"tl-flow-tools tl-js-only\" role=\"group\" aria-label=\"Test flow controls\">")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-action=\"expand\">Expand all</button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-action=\"collapse\">Collapse all</button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"failures\" aria-pressed=\"false\"")
                .append(failures == 0 ? " disabled" : "").append(">Failures only <span class=\"tl-count\">").append(failures)
                .append("</span></button>");
        // Offered only when the test actually retried something.
        if (retried > 0) {
            out.append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"retries\" aria-pressed=\"false\">Retries only ")
                    .append("<span class=\"tl-count\">").append(retried).append("</span></button>");
        }
        out.append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"diagnostics\" aria-pressed=\"true\">Diagnostics</button>")
                .append("<button type=\"button\" class=\"tl-chip\" data-flow-toggle=\"network\" aria-pressed=\"true\">Network events <span class=\"tl-count\">")
                .append(model.networkRows.size()).append("</span></button>")
                .append("<label class=\"tl-search\"><span class=\"tl-sr\">Search steps, operations and selectors</span>")
                .append("<input type=\"search\" data-flow-search placeholder=\"Search step, operation, selector\" autocomplete=\"off\"></label>")
                .append("</div>");
    }

    /** Operations executed outside every step, kept together where they happened instead of being flattened. */
    private void appendLooseGroup(StringBuilder out, UiTestLensSession session, StepTimelineModel model, List<Object> items,
                                  String position, int number, Row focus, List<ReportArtifacts.Entry> failureShots,
                                  String whyAnchor) {
        boolean failed = items.stream().anyMatch(item -> item instanceof Row row && row.subtreeFailed());
        boolean commandFailed = items.stream().anyMatch(item -> item instanceof CommandReport.Native action && action.failed());
        StringBuilder search = new StringBuilder("unassigned actions ");
        for (Object item : items) {
            search.append(item instanceof Row row ? searchText(row)
                    : ((CommandReport.Native) item).name().toLowerCase(Locale.ROOT)).append(' ');
        }
        out.append("<li class=\"tl-node is-group ").append(failed ? "failed" : "passed").append("\" id=\"").append(scope)
                .append("tl-group-").append(number).append("\" data-kind=\"group\" data-failed=\"").append(failed)
                .append("\" data-search=\"").append(escape(search.toString().trim())).append("\"><details")
                .append(failed || commandFailed ? " open" : "").append("><summary class=\"tl-node-sum\"><span class=\"tl-node-main\">")
                .append(ReportParts.ICON_CHEVRON).append("<span class=\"tl-kind\">Technical context</span>")
                .append("<span class=\"tl-node-name\">Unassigned actions</span><span class=\"tl-node-note\">")
                .append(escape(position)).append(" &middot; outside every step</span></span><span class=\"tl-node-meta\">")
                .append("<span class=\"tl-counter\">").append(escape(ReportFormat.plural(items.size(), "operation", "operations")))
                .append("</span><span class=\"tl-status ").append(failed ? "failed" : commandFailed ? "warning" : "passed").append("\">")
                .append(failed ? "Failed" : commandFailed ? "Command failed" : "Passed").append("</span></span></summary><div class=\"tl-node-body\"><ol class=\"tl-tree\">");
        for (Object item : items) appendItem(out, session, model, item, focus, failureShots, whyAnchor);
        out.append("</ol></div></details></li>");
    }

    private void appendNode(StringBuilder out, UiTestLensSession session, StepTimelineModel model, Row row, Row focus,
                            List<ReportArtifacts.Entry> failureShots, String whyAnchor) {
        boolean failed = row.subtreeFailed();
        boolean retried = row.retries() > 0;
        // The failed path is open. A passed step is open only in a passed session that did not ask to collapse it;
        // operations always start as one line.
        boolean open = failed || row.container() && !collapsePassed && !children(row).isEmpty();
        String status = ReportParts.statusKey(row.status);
        String statusClass = retried && row.status == TraceStatus.PASSED ? "retried" : status;
        out.append("<li class=\"tl-node ").append(row.container() ? "is-step" : "is-op").append(' ').append(status)
                .append("\" id=\"").append(rowId(row)).append("\" data-kind=\"").append(kindKey(row.kind))
                .append("\" data-failed=\"").append(failed).append("\" data-retried=\"").append(retried)
                .append("\" data-search=\"").append(escape(searchText(row))).append("\"><details").append(open ? " open" : "")
                .append("><summary class=\"tl-node-sum\"><span class=\"tl-node-main\">").append(ReportParts.ICON_CHEVRON)
                .append("<span class=\"tl-kind\">").append(kindLabel(row.kind)).append("</span><span class=\"tl-node-name")
                .append(row.monospace() ? " tl-op-name" : "").append("\">").append(escape(row.name())).append("</span></span>")
                .append("<span class=\"tl-node-meta\">");
        appendCounters(out, row);
        out.append("<span class=\"tl-status ").append(statusClass).append("\">").append(escape(statusText(row))).append("</span>")
                .append("<span class=\"tl-time\">");
        if (row.duration == null) {
            out.append("<span title=\"Not measured\">&mdash;</span><span class=\"tl-sr\">not measured</span>");
        } else {
            out.append(escape(ReportFormat.duration(row.duration)));
        }
        // Position and length on the session time axis: where in the test this node ran and for how long.
        out.append("</span><span class=\"tl-track\" aria-hidden=\"true\"><span class=\"tl-bar ").append(statusClass)
                .append(row.container() ? " is-step" : "").append(row.duration == null ? " unmeasured" : "")
                .append("\" style=\"left:").append(ReportFormat.percent(model.leftPercent(row)))
                .append(";width:").append(ReportFormat.percent(model.widthPercent(row))).append("\"></span></span>");
        out.append("</span></summary><div class=\"tl-node-body\">");
        if (row.container()) appendStepBody(out, session, model, row, focus, failureShots, whyAnchor);
        else appendOperationBody(out, session, model, row, focus, failureShots, whyAnchor);
        out.append("</div></details></li>");
    }

    /** Collapsed-line counters: how much happened below a step, without opening it. */
    private void appendCounters(StringBuilder out, Row row) {
        if (row.container()) {
            long operations = countOperations(row);
            if (operations > 0) {
                out.append("<span class=\"tl-counter\">").append(escape(ReportFormat.plural(operations, "operation", "operations")))
                        .append("</span>");
            }
            int requests = row.networkTotal();
            if (requests > 0) {
                int failedRequests = row.networkFailed();
                out.append("<span class=\"tl-counter").append(failedRequests > 0 ? " has-failed" : "").append("\" data-diag=\"network\">Network ")
                        .append(requests).append(failedRequests > 0 ? " &middot; " + failedRequests + " failed" : "").append("</span>");
            }
        } else if (!row.networkRefs.isEmpty()) {
            long failedRefs = row.networkRefs.stream().filter(Row::failed).count();
            out.append("<span class=\"tl-counter").append(failedRefs > 0 ? " has-failed" : "").append("\" data-diag=\"network\">Network ")
                    .append(row.networkRefs.size()).append(failedRefs > 0 ? " &middot; " + failedRefs + " failed" : "").append("</span>");
        }
        commands.appendCounter(out, row);
        int shots = row.screenshots.size();
        if (shots > 0) {
            out.append("<span class=\"tl-counter\" data-diag=\"artifacts\">").append(ReportParts.ICON_CAMERA).append(shots).append("</span>");
        }
    }

    private long countOperations(Row row) {
        long count = row.operationId().isEmpty() ? 0 : commands.nativeActions(row.operationId()).size();
        for (Row child : row.children) count += child.container() ? countOperations(child) : 1;
        return count;
    }

    private void appendStepBody(StringBuilder out, UiTestLensSession session, StepTimelineModel model, Row row, Row focus,
                                List<ReportArtifacts.Entry> failureShots, String whyAnchor) {
        TraceFailure failure = row.terminal == null ? null : row.terminal.failure();
        if (row.failed()) appendError(out, row, failure);
        if (row == focus) appendFailureShots(out, failureShots, whyAnchor);
        out.append("<p class=\"tl-diag-note\">Started ").append(escape(ReportFormat.offset(commands.offset(row)))).append("</p>");
        List<Object> children = children(row);
        if (children.isEmpty()) {
            out.append("<p class=\"tl-node-empty\">No Test Lens operation was recorded inside this ")
                    .append(row.kind == Kind.STAGE ? "stage" : "step").append(".");
            if (commands.total(row) > 0) {
                out.append(" The WebDriver commands sent in it are listed below.");
            } else if (commands.observed(row)) {
                out.append(" No WebDriver command was sent on its thread either.");
            } else if (row.failed()) {
                out.append(" The failing command ran outside the Lens observability boundary, for example through the raw WebDriver.");
            }
            out.append("</p>");
        } else {
            out.append("<ol class=\"tl-tree\">");
            for (Object child : children) appendItem(out, session, model, child, focus, failureShots, whyAnchor);
            out.append("</ol>");
        }
        out.append("<div class=\"tl-diags\">");
        commands.appendNode(out, row);
        appendNetworkCanonical(out, row);
        appendLifecycle(out, row);
        appendScreenshots(out, session, row);
        appendException(out, failure);
        appendRetries(out, row);
        out.append("</div>");
    }

    private void appendOperationBody(StringBuilder out, UiTestLensSession session, StepTimelineModel model, Row row,
                                     Row focus, List<ReportArtifacts.Entry> failureShots, String whyAnchor) {
        TraceEvent source = row.terminal != null ? row.terminal : row.primary;
        TraceFailure failure = source.failure();
        OperationDiagnostics diagnostics = OperationDiagnostics.of(row, failure);
        out.append("<dl class=\"tl-op-facts\">");
        fact(out, "Action", diagnostics.action.isEmpty() ? row.verb() : diagnostics.action, true);
        String label = row.targetLabel();
        if (!label.isEmpty()) fact(out, "Element", label, false);
        if (!diagnostics.locator.isEmpty()) fact(out, "Locator", diagnostics.locator, true);
        String context = searchContext(source.attributes());
        if (!context.isEmpty()) fact(out, "Search context", context, true);
        if (!diagnostics.expected.isEmpty()) fact(out, "Expected", diagnostics.expected, false);
        if (diagnostics.timeoutMs >= 0) fact(out, "Timeout", diagnostics.timeoutMs + " ms", false);
        if (diagnostics.elapsedMs >= 0) fact(out, "Elapsed", diagnostics.elapsedMs + " ms", false);
        else fact(out, "Elapsed", "not measured", false);
        String outcome = diagnostics.outcome.isEmpty() ? statusText(row) : OperationDiagnostics.outcomeText(diagnostics.outcome);
        fact(out, "Outcome", outcome, false);
        fact(out, "Started", ReportFormat.offset(row.offset), false);
        out.append("</dl>");
        if (diagnostics.hasObservation()) {
            out.append("<div class=\"tl-observed\"><h4>Last observed state</h4><dl class=\"tl-op-facts\">");
            if (!diagnostics.lastState.isEmpty()) fact(out, "State", diagnostics.lastStateText(), false);
            if (!diagnostics.matched.isEmpty()) fact(out, "Matched elements", diagnostics.matched, false);
            if (!diagnostics.firstMatchVisible.isEmpty()) {
                fact(out, "First match visible", "true".equals(diagnostics.firstMatchVisible) ? "yes" : "no", false);
            }
            if (!diagnostics.firstMatchEnabled.isEmpty()) {
                fact(out, "First match enabled", "true".equals(diagnostics.firstMatchEnabled) ? "yes" : "no", false);
            }
            if (!diagnostics.polls.isEmpty()) fact(out, "Polls", diagnostics.polls, false);
            out.append("</dl></div>");
        }
        if (row.failed()) appendError(out, row, failure);
        if (row == focus) appendFailureShots(out, failureShots, whyAnchor);
        out.append("<div class=\"tl-diags\">");
        commands.appendNode(out, row);
        appendLocatorDiagnostics(out, row, source, diagnostics);
        appendNetworkReferences(out, row);
        appendScreenshots(out, session, row);
        appendException(out, failure);
        appendRetries(out, row);
        appendAttributes(out, source);
        out.append("</div>");
    }

    private static void fact(StringBuilder out, String term, String value, boolean code) {
        out.append("<dt>").append(escape(term)).append("</dt><dd>");
        if (code) out.append("<code>").append(escape(value)).append("</code>"); else out.append(escape(value));
        out.append("</dd>");
    }

    /** The real exception of the failed node and the root of its cause chain, visible without a click. */
    private void appendError(StringBuilder out, Row row, TraceFailure failure) {
        out.append("<div class=\"tl-node-error\" role=\"note\">");
        if (failure == null) {
            String message = row.terminal == null ? "" : row.terminal.message();
            out.append("<p><strong>Failed</strong>").append(message == null || message.isBlank() ? "" : ": " + escape(
                    ReportFormat.preview(message, options.maxMessageLength()))).append("</p></div>");
            return;
        }
        out.append("<p><span class=\"tl-exception-type\">").append(escape(simpleName(failure.exceptionType()))).append("</span>");
        String message = firstLine(failure.message());
        if (!message.isEmpty()) out.append(": ").append(escape(ReportFormat.preview(message, options.maxMessageLength())));
        out.append("</p>");
        failure.rootCause().ifPresent(root -> {
            out.append("<p class=\"tl-root-cause\"><span class=\"tl-root-label\">Cause</span> <span class=\"tl-exception-type\">")
                    .append(escape(simpleName(root.exceptionType()))).append("</span>");
            String rootMessage = firstLine(root.message());
            if (!rootMessage.isEmpty() && !rootMessage.equals(simpleName(root.exceptionType()))) {
                out.append(": ").append(escape(ReportFormat.preview(rootMessage, options.maxMessageLength())));
            }
            out.append("</p>");
        });
        out.append("</div>");
    }

    private void appendFailureShots(StringBuilder out, List<ReportArtifacts.Entry> shots, String whyAnchor) {
        if (!options.includeArtifacts()) return;
        out.append("<div class=\"tl-node-shots\"><h4>Screenshot at failure</h4>");
        if (shots.isEmpty()) {
            out.append("<p class=\"tl-artifact-missing\">No failure screenshot was recorded for this test.</p></div>");
            return;
        }
        boolean embeddedElsewhere = shots.stream().anyMatch(ReportArtifacts.Entry::embedded) && !whyAnchor.isEmpty();
        if (embeddedElsewhere) {
            // An embedded image is stored once, in the failure panel; the operation links to it.
            out.append("<p><a href=\"#").append(escape(whyAnchor)).append("\">Show the failure screenshot</a></p></div>");
            return;
        }
        out.append("<div class=\"tl-shot-row\">");
        for (ReportArtifacts.Entry shot : shots) ArtifactMarkup.figure(out, shot, options.includeArtifactPreview(), "is-thumb");
        out.append("</div></div>");
    }

    /** Requests whose canonical place is this step, plus references to requests that finished here. */
    private void appendNetworkCanonical(StringBuilder out, Row row) {
        if (row.network.isEmpty() && row.networkRefs.isEmpty()) return;
        long failed = row.network.stream().filter(Row::failed).count();
        out.append("<details class=\"tl-diag\" data-diag=\"network\"><summary>Network / BiDi <span class=\"tl-diag-count\">")
                .append(escape(ReportFormat.plural(row.network.size(), "request", "requests")))
                .append(failed > 0 ? ", " + failed + " failed" : "").append("</span></summary>");
        if (!row.network.isEmpty()) {
            out.append("<ul class=\"tl-net-list\">");
            for (Row request : row.network) {
                out.append("<li class=\"tl-net ").append(request.failed() ? "failed" : ReportParts.statusKey(request.status))
                        .append("\" id=\"").append(networkId(request)).append("\" data-failed=\"").append(request.failed()).append("\">");
                appendRequestLine(out, request);
                out.append("<a class=\"tl-ref\" href=\"#").append(telemetryId(request)).append("\">in session telemetry</a>");
                appendExchangeDetails(out, request);
                out.append("</li>");
            }
            out.append("</ul>");
        }
        if (!row.networkRefs.isEmpty()) {
            out.append("<p class=\"tl-diag-note\">Started in another step and finished here:</p><ul class=\"tl-net-list\">");
            for (Row request : row.networkRefs) appendRequestReference(out, request);
            out.append("</ul>");
        }
        out.append("</details>");
    }

    /** How many overlapping requests an operation lists before pointing to the step that stores them all. */
    private static final int MAX_REFERENCES = 30;

    /** Requests that overlapped an operation: links to their canonical place, never copies. */
    private void appendNetworkReferences(StringBuilder out, Row row) {
        if (row.networkRefs.isEmpty()) return;
        long failed = row.networkRefs.stream().filter(Row::failed).count();
        // Failed requests first, then chronological; the list is a pointer, so it stays short.
        List<Row> listed = new ArrayList<>(row.networkRefs.stream().filter(Row::failed).limit(MAX_REFERENCES).toList());
        for (Row request : row.networkRefs) {
            if (listed.size() >= MAX_REFERENCES) break;
            if (!request.failed()) listed.add(request);
        }
        listed.sort(java.util.Comparator.comparingInt(request -> request.ordinal));
        out.append("<details class=\"tl-diag\" data-diag=\"network\"><summary>Network / BiDi <span class=\"tl-diag-count\">")
                .append(escape(ReportFormat.plural(row.networkRefs.size(), "request", "requests")))
                .append(failed > 0 ? ", " + failed + " failed" : "").append("</span></summary>")
                .append("<p class=\"tl-diag-note\">Requests in flight while this operation ran. They overlap it in time; ")
                .append("none of them is a confirmed cause.</p><ul class=\"tl-net-list\">");
        for (Row request : listed) appendRequestReference(out, request);
        out.append("</ul>");
        int more = row.networkRefs.size() - listed.size();
        if (more > 0) {
            Row owner = row.parent;
            while (owner != null && !owner.container()) owner = owner.parent;
            out.append("<p class=\"tl-diag-note\">").append(more).append(" more ");
            if (owner != null) {
                out.append("in the Network section of <a href=\"#").append(rowId(owner)).append("\">")
                        .append(escape(owner.name())).append("</a>.");
            } else {
                out.append("in the session telemetry view.");
            }
            out.append("</p>");
        }
        out.append("</details>");
    }

    private void appendRequestReference(StringBuilder out, Row request) {
        String target = request.owner == null ? telemetryId(request) : networkId(request);
        out.append("<li class=\"tl-net is-ref ").append(request.failed() ? "failed" : ReportParts.statusKey(request.status))
                .append("\" data-failed=\"").append(request.failed()).append("\"><a href=\"#").append(target).append("\">");
        out.append("<code>").append(escape(requestName(request))).append("</code></a> ");
        appendRequestOutcome(out, request);
        out.append("</li>");
    }

    void appendRequestLine(StringBuilder out, Row request) {
        out.append("<span class=\"tl-net-time\">").append(escape(ReportFormat.offset(request.offset))).append("</span><code>")
                .append(escape(requestName(request))).append("</code> ");
        appendRequestOutcome(out, request);
        String type = request.attribute("metadata.resourceType");
        if (!type.isEmpty()) out.append("<span class=\"tl-net-type\">").append(escape(type)).append("</span>");
        if (request.duration != null) {
            out.append("<span class=\"tl-time\">").append(escape(ReportFormat.duration(request.duration))).append("</span>");
        }
    }

    /**
     * Headers, query parameters, bodies, timing and capture status of one exchange. It is written once, at the place
     * that owns the request; every other mention of the request links here. A part without data is not rendered as
     * an empty field: the capture status says why it is missing.
     */
    private void appendExchangeDetails(StringBuilder out, Row request) {
        boolean answered = !request.httpStatus.isEmpty();
        String requestBody = bodyState(request, "request", answered);
        String responseBody = bodyState(request, "response", answered);
        out.append("<details class=\"tl-net-details\"><summary>Details <span class=\"tl-diag-count\">")
                .append(escape(answered ? "response body: " + responseBody : request.failed() ? "no response" : "pending"))
                .append("</span></summary>");
        appendTextPart(out, "Request headers", request.attribute("metadata.requestHeaders"), "");
        String query = request.attribute("metadata.queryParameters");
        if (!query.isEmpty()) {
            boolean values = "RECORDED".equals(request.attribute("metadata.queryStatus"));
            appendTextPart(out, "Query parameters", query, values ? "values redacted" : "names only, values not recorded");
        }
        appendBodyPart(out, request, "request", "Request body");
        appendTextPart(out, "Response headers", request.attribute("metadata.responseHeaders"), "");
        appendBodyPart(out, request, "response", "Response body");
        out.append("<dl class=\"tl-attr-list\">");
        attribute(out, "Network timing", timing(request));
        attribute(out, "Window / tab", request.attribute("metadata.browsingContext"));
        attribute(out, "Media type", request.attribute("metadata.mimeType"));
        List<String> status = new ArrayList<>();
        status.add("request body: " + requestBody);
        status.add("response body: " + responseBody);
        status.add("headers: " + ("true".equals(request.attribute("metadata.headersRecorded")) ? "recorded, sensitive values masked"
                : "not recorded"));
        if ("WITHHELD".equals(request.attribute("metadata.queryStatus"))) status.add("query parameters: withheld for security");
        attribute(out, "Capture status", String.join(" · ", status));
        out.append("</dl></details>");
    }

    private static void appendTextPart(StringBuilder out, String title, String text, String note) {
        if (text.isEmpty()) return;
        out.append("<details class=\"tl-net-part\"><summary>").append(escape(title));
        if (!note.isEmpty()) out.append(" <span class=\"tl-diag-count\">").append(escape(note)).append("</span>");
        out.append("</summary><pre class=\"tl-code\">").append(escape(text)).append("</pre></details>");
    }

    private static void appendBodyPart(StringBuilder out, Row request, String side, String title) {
        String text = request.latestAttribute("metadata." + side + "BodyText");
        if (text.isEmpty()) return;
        List<String> facts = new ArrayList<>();
        facts.add("REDACTED".equals(request.latestAttribute("metadata." + side + "BodyCapture")) ? "values redacted" : "no value needed redaction");
        String type = request.latestAttribute("metadata." + side + "BodyContentType");
        if (!type.isEmpty()) facts.add(type);
        String bytes = request.latestAttribute("metadata." + side + "BodyBytes");
        if (!bytes.isEmpty()) facts.add(bytes + " bytes");
        if ("true".equals(request.latestAttribute("metadata." + side + "BodyTruncated"))) facts.add("truncated");
        out.append("<details class=\"tl-net-part\"><summary>").append(escape(title)).append(" <span class=\"tl-diag-count\">")
                .append(escape(String.join(" · ", facts))).append("</span></summary><pre class=\"tl-code\">")
                .append(escape(type.contains("json") ? ReportFormat.indentJson(text) : text)).append("</pre></details>");
    }

    /** What is known about a body, in the words of the report. */
    private static String bodyState(Row request, String side, boolean answered) {
        String status = request.latestAttribute("metadata." + side + "BodyCapture");
        String reason = request.latestAttribute("metadata." + side + "BodyCaptureReason");
        String label = switch (status) {
            case "AVAILABLE" -> "available";
            case "REDACTED" -> "available, values redacted";
            case "EMPTY" -> "empty";
            case "FILTERED" -> "not captured";
            case "UNAVAILABLE" -> "unavailable";
            case "TOO_LARGE" -> "skipped, over the size limit";
            case "UNSUPPORTED_FORMAT" -> "skipped, unsupported format";
            case "WITHHELD" -> "withheld for security";
            case "PENDING" -> "not read before the capture ended";
            case "DISABLED", "" -> answered || !status.isEmpty() ? "capture disabled" : "no response";
            default -> status.toLowerCase(java.util.Locale.ROOT);
        };
        if ("true".equals(request.latestAttribute("metadata." + side + "BodyTruncated"))) label += ", truncated";
        return reason.isEmpty() || status.equals("DISABLED") ? label : label + " (" + reason + ")";
    }

    private static String timing(Row request) {
        List<String> phases = new ArrayList<>();
        String[][] names = {{"timingDnsMs", "DNS"}, {"timingConnectMs", "connect"}, {"timingTlsMs", "TLS"},
                {"timingWaitMs", "waiting"}, {"timingDownloadMs", "download"}};
        for (String[] name : names) {
            String value = request.attribute("metadata." + name[0]);
            if (!value.isEmpty()) phases.add(name[1] + " " + value + " ms");
        }
        if (request.duration != null) phases.add("total " + ReportFormat.duration(request.duration));
        if ("true".equals(request.attribute("metadata.fromCache"))) phases.add("from cache");
        return String.join(" · ", phases);
    }

    private static void appendRequestOutcome(StringBuilder out, Row request) {
        String text = !request.httpStatus.isEmpty() ? request.httpStatus
                : request.failed() ? "failed" : request.status == TraceStatus.STARTED ? "pending" : "";
        if (text.isEmpty()) return;
        out.append("<span class=\"tl-status ").append(request.failed() ? "failed" : request.status == TraceStatus.STARTED ? "started" : "passed")
                .append("\">").append(escape(text)).append("</span>");
    }

    static String requestName(Row request) {
        String method = request.attribute("metadata.method");
        String url = StepTimelineModel.displayUrl(request.attribute("metadata.url"));
        String name = (method + " " + url).trim();
        return name.isEmpty() ? request.name() : name;
    }

    /** Page navigations and page health observations recorded while the step was open. */
    private void appendLifecycle(StringBuilder out, Row row) {
        List<Row> navigations = row.network.stream()
                .filter(request -> "document".equalsIgnoreCase(request.attribute("metadata.resourceType"))).toList();
        List<Row> health = row.children.stream().filter(child -> child.kind == Kind.PAGE_HEALTH).toList();
        if (navigations.isEmpty() && health.isEmpty()) return;
        out.append("<details class=\"tl-diag\" data-diag=\"lifecycle\"><summary>Browser lifecycle <span class=\"tl-diag-count\">");
        List<String> counts = new ArrayList<>();
        if (!navigations.isEmpty()) counts.add(ReportFormat.plural(navigations.size(), "navigation", "navigations"));
        if (!health.isEmpty()) counts.add(ReportFormat.plural(health.size(), "page health check", "page health checks"));
        out.append(escape(String.join(", ", counts))).append("</span></summary><ul class=\"tl-net-list\">");
        for (Row navigation : navigations) {
            out.append("<li class=\"tl-net is-ref\"><span class=\"tl-net-time\">").append(escape(ReportFormat.offset(navigation.offset)))
                    .append("</span>Document navigation <a href=\"#").append(networkId(navigation)).append("\"><code>")
                    .append(escape(requestName(navigation))).append("</code></a> ");
            appendRequestOutcome(out, navigation);
            out.append("</li>");
        }
        for (Row check : health) {
            out.append("<li class=\"tl-net is-ref\"><span class=\"tl-net-time\">").append(escape(ReportFormat.offset(check.offset)))
                    .append("</span><a href=\"#").append(rowId(check)).append("\">").append(escape(check.name())).append("</a></li>");
        }
        out.append("</ul></details>");
    }

    private void appendScreenshots(StringBuilder out, UiTestLensSession session, Row row) {
        if (row.screenshots.isEmpty() || !options.includeArtifacts()) return;
        out.append("<details class=\"tl-diag\" data-diag=\"artifacts\"><summary>Screenshots <span class=\"tl-diag-count\">")
                .append(row.screenshots.size()).append("</span></summary><div class=\"tl-shot-row\">");
        for (TraceArtifact shot : row.screenshots) {
            ArtifactMarkup.figure(out, artifacts.entry(session, shot), options.includeArtifactPreview(), "is-thumb");
        }
        out.append("</div></details>");
    }

    private void appendException(StringBuilder out, TraceFailure failure) {
        if (failure == null) return;
        out.append("<details class=\"tl-diag\" data-diag=\"exception\"><summary>Exception details <span class=\"tl-diag-count\">")
                .append(escape(simpleName(failure.exceptionType()))).append("</span></summary><dl class=\"tl-attr-list\">");
        attribute(out, "Exception", failure.exceptionType());
        attribute(out, "Message", ReportFormat.preview(failure.message(), options.maxMessageLength()));
        int depth = 0;
        for (TraceFailure.Cause cause : failure.causes()) {
            attribute(out, "Caused by (" + (++depth) + ")", cause.exceptionType()
                    + (cause.message().isBlank() ? "" : ": " + ReportFormat.preview(cause.message(), options.maxMessageLength())));
        }
        for (Map.Entry<String, String> detail : new TreeMap<>(failure.details()).entrySet()) {
            attribute(out, detail.getKey(), detail.getValue());
        }
        out.append("</dl>");
        if (options.includeStackTraces() && !failure.stackTrace().isBlank()) {
            out.append("<details class=\"tl-stack\"><summary>Stack trace</summary><pre class=\"tl-code\">")
                    .append(escape(failure.stackTrace())).append("</pre></details>");
        }
        out.append("</details>");
    }

    private void appendRetries(StringBuilder out, Row row) {
        if (row.retryEvents.isEmpty()) return;
        out.append("<details class=\"tl-diag\" data-diag=\"retry\"><summary>Retry &amp; recovery <span class=\"tl-diag-count\">")
                .append(escape(ReportFormat.plural(row.retryEvents.size(), "retry", "retries"))).append("</span></summary><ol class=\"tl-states\">");
        for (TraceEvent retry : row.retryEvents) {
            String exception = retry.attributes().getOrDefault("retry.exceptionType", "");
            String attempt = retry.attributes().getOrDefault("retry.attempt", "");
            out.append("<li>").append(attempt.isEmpty() ? "Attempt" : "Attempt " + escape(attempt)).append(" failed");
            if (!exception.isEmpty()) out.append(" with <code>").append(escape(simpleName(exception))).append("</code>");
            if (TraceReportSupport.hasMeasuredDuration(retry)) out.append(" after ").append(escape(ReportFormat.duration(retry.duration())));
            out.append(", then retried</li>");
        }
        out.append("</ol></details>");
    }

    private void appendLocatorDiagnostics(StringBuilder out, Row row, TraceEvent source, OperationDiagnostics diagnostics) {
        boolean selector = source.attributes().keySet().stream().anyMatch(key -> key.startsWith(LegacyReportSections.SELECTOR_PREFIX)
                || key.startsWith(LegacyReportSections.DIRECT_SELECTOR_PREFIX));
        if (diagnostics.history.isEmpty() && !selector && diagnostics.locator.isEmpty()) return;
        String summary = diagnostics.timedOut() ? "timeout" : !diagnostics.outcome.isEmpty()
                ? diagnostics.outcome.toLowerCase(Locale.ROOT).replace('_', ' ')
                : diagnostics.history.isEmpty() ? "selector" : ReportFormat.plural(diagnostics.history.size(), "state change", "state changes");
        out.append("<details class=\"tl-diag\" data-diag=\"locator\"").append(row.failed() && !diagnostics.history.isEmpty() ? " open" : "")
                .append("><summary>Locator diagnostics <span class=\"tl-diag-count\">").append(escape(summary)).append("</span></summary>");
        if (!diagnostics.history.isEmpty()) {
            out.append("<h4>State history</h4><ol class=\"tl-states\">");
            out.append("<li><span class=\"tl-net-time\">").append(OperationDiagnostics.stateOffset(0)).append("</span>")
                    .append(escape(diagnostics.expected.isEmpty() ? "Waiting" : "Waiting for " + diagnostics.expected)).append("</li>");
            int index = 0;
            int half = diagnostics.history.size() / 2;
            for (OperationDiagnostics.StateChange change : diagnostics.history) {
                if (diagnostics.omittedStateChanges > 0 && index == half) {
                    out.append("<li class=\"tl-states-gap\">").append(diagnostics.omittedStateChanges)
                            .append(" state changes omitted to keep the history bounded</li>");
                }
                index++;
                out.append("<li><span class=\"tl-net-time\">").append(OperationDiagnostics.stateOffset(change.elapsedMs()))
                        .append("</span>").append(escape(OperationDiagnostics.describe(change.state())));
                if (!change.matched().isEmpty()) out.append(" (").append(escape(change.matched())).append(" matched)");
                out.append("</li>");
            }
            if (diagnostics.elapsedMs >= 0 && !diagnostics.outcome.isEmpty() && !"SATISFIED".equals(diagnostics.outcome)) {
                out.append("<li class=\"tl-states-end\"><span class=\"tl-net-time\">").append(OperationDiagnostics.stateOffset(diagnostics.elapsedMs))
                        .append("</span>").append(escape(diagnostics.timedOut() ? "Timeout" : OperationDiagnostics.outcomeText(diagnostics.outcome)))
                        .append("</li>");
            }
            out.append("</ol><p class=\"tl-diag-note\">Only state changes are recorded, not every poll. A state is taken from what ")
                    .append("the operation itself read from the browser; nothing is queried for the report.</p>");
        }
        if (selector) legacy.appendLocatorObservation(out, source.attributes());
        out.append("</details>");
    }

    private void appendAttributes(StringBuilder out, TraceEvent source) {
        if (!options.includeAttributes() || options.compactTimeline()) return;
        Map<String, String> visible = legacy.visibleAttributes(source.attributes());
        if (visible.isEmpty() && (source.message() == null || source.message().isBlank())) return;
        out.append("<details class=\"tl-diag\" data-diag=\"attributes\"><summary>Recorded attributes <span class=\"tl-diag-count\">")
                .append(visible.size()).append("</span></summary><dl class=\"tl-attr-list\">");
        if (source.message() != null && !source.message().isBlank()) {
            attribute(out, "Message", ReportFormat.preview(source.message(), options.maxMessageLength()));
        }
        for (Map.Entry<String, String> entry : new TreeMap<>(visible).entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) continue;
            attribute(out, entry.getKey(), entry.getValue());
        }
        out.append("</dl></details>");
    }

    /** Requests no step owns. They are listed with the reason instead of being attached to the nearest step. */
    private void appendUnassigned(StringBuilder out, StepTimelineModel model) {
        if (model.unassignedNetwork.isEmpty()) return;
        long failed = model.unassignedNetwork.stream().filter(Row::failed).count();
        out.append("<details class=\"tl-unassigned\" data-diag=\"network\" id=\"").append(scope).append("tl-unassigned\"><summary>")
                .append("Background / Unassigned events <span class=\"tl-diag-count\">")
                .append(escape(ReportFormat.plural(model.unassignedNetwork.size(), "request", "requests")))
                .append(failed > 0 ? ", " + failed + " failed" : "").append("</span></summary>")
                .append("<p class=\"tl-diag-note\">These requests could not be assigned to a step from the recorded execution context, ")
                .append("so they are not attributed to one.</p><ul class=\"tl-net-list\">");
        for (Row request : model.unassignedNetwork) {
            out.append("<li class=\"tl-net ").append(request.failed() ? "failed" : ReportParts.statusKey(request.status))
                    .append("\" id=\"").append(networkId(request)).append("\" data-failed=\"").append(request.failed()).append("\">");
            appendRequestLine(out, request);
            out.append("<span class=\"tl-net-note\">").append(escape(request.unassignedReason)).append("</span>")
                    .append("<a class=\"tl-ref\" href=\"#").append(telemetryId(request)).append("\">in session telemetry</a>");
            appendExchangeDetails(out, request);
            out.append("</li>");
        }
        out.append("</ul></details>");
    }

    private static void attribute(StringBuilder out, String term, String value) {
        if (value == null || value.isBlank()) return;
        out.append("<dt>").append(escape(term)).append("</dt><dd>").append(escape(value)).append("</dd>");
    }

    private static String searchContext(Map<String, String> attributes) {
        List<String> segments = new ArrayList<>();
        for (Map.Entry<String, String> entry : new TreeMap<>(attributes).entrySet()) {
            String key = entry.getKey();
            if (!key.contains("selector.context") || entry.getValue() == null || entry.getValue().isBlank()) continue;
            if (key.endsWith(".display") || key.endsWith(".value")) segments.add(entry.getValue());
        }
        return String.join(" › ", segments);
    }

    private static String searchText(Row row) {
        StringBuilder text = new StringBuilder(row.name());
        text.append(' ').append(row.attribute("metadata.locator")).append(' ').append(row.apiMethod())
                .append(' ').append(row.attribute("target.selector"));
        return text.toString().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    private String statusText(Row row) {
        String word = switch (row.status == null ? TraceStatus.STARTED : row.status) {
            case PASSED -> "Passed";
            case FAILED, ERROR -> "Failed";
            case SKIPPED -> "Skipped";
            case WARNING -> "Warning";
            case INFO -> "Info";
            case STARTED -> "Not finished";
        };
        int retries = row.retries();
        return retries > 0 ? word + " · " + ReportFormat.plural(retries, "retry", "retries") : word;
    }

    private static String kindKey(Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    private static String kindLabel(Kind kind) {
        return switch (kind) {
            case STEP -> "Step";
            case STAGE -> "Stage";
            case ACTION -> "Action";
            case ASSERTION -> "Assertion";
            case WAIT -> "Wait";
            case NETWORK -> "Request";
            case SCREENSHOT -> "Screenshot";
            case PAGE_HEALTH -> "Page health";
        };
    }

    static String simpleName(String type) {
        if (type == null) return "";
        int dot = type.lastIndexOf('.');
        String simple = dot >= 0 ? type.substring(dot + 1) : type;
        int nested = simple.lastIndexOf('$');
        return nested >= 0 ? simple.substring(nested + 1) : simple;
    }

    private static String firstLine(String value) {
        if (value == null) return "";
        String trimmed = value.strip();
        int newline = trimmed.indexOf('\n');
        return (newline >= 0 ? trimmed.substring(0, newline) : trimmed).strip();
    }

    /** Duration helper kept here so callers do not depend on the model for a display string. */
    static String duration(Duration duration) {
        return duration == null ? "" : ReportFormat.duration(duration);
    }
}
