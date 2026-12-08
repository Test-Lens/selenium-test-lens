package io.github.testlens.core.trace;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

/** Private evidence retained with its assertion event, never serialized as trace attributes. */
final class StepEvidence {
    record Link(String executionId, WeakReference<TraceEvent> start) { }
    record Resolved(List<SensorFailure.StepExecution> path, boolean complete) { }
    private final List<Link> links;

    StepEvidence(List<Link> links) { this.links = List.copyOf(links); }

    Resolved resolve(List<TraceEvent> events, String replacement) {
        Set<TraceEvent> retained = Collections.newSetFromMap(new IdentityHashMap<>());
        retained.addAll(events);
        var path = new ArrayList<SensorFailure.StepExecution>();
        for (int i = links.size() - 1; i >= 0; i--) {
            Link link = links.get(i);
            TraceEvent start = link.start() == null ? null : link.start().get();
            if (start == null || !retained.contains(start) || start.type() != TraceEventType.STEP_STARTED
                    || start.status() != TraceStatus.STARTED
                    || !"STEP_STARTED".equals(start.attributes().get("uiEventType"))) break;
            String name = start.attributes().get("metadata.stepName");
            if (name == null || name.isBlank() || name.equals(replacement)
                    || name.equals("[REDACTION_FAILED]") || name.equals("***")) break;
            path.add(new SensorFailure.StepExecution(link.executionId(),
                    name.length() <= 512 ? name : name.substring(0, 512)));
        }
        Collections.reverse(path);
        return new Resolved(List.copyOf(path), !path.isEmpty() && path.size() == links.size());
    }
}
