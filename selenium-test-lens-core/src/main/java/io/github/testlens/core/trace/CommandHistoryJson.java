package io.github.testlens.core.trace;

import io.github.testlens.core.trace.command.CommandEntry;
import io.github.testlens.core.trace.command.CommandHistory;
import io.github.testlens.core.trace.command.CommandHistoryOptions;
import io.github.testlens.core.trace.command.CommandLoss;
import io.github.testlens.core.trace.command.CommandOutcome;
import io.github.testlens.core.trace.command.CommandScope;
import io.github.testlens.core.trace.command.CommandTiming;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON form of a command history. Times are microseconds; an absent field means empty or not measured. What many
 * entries share is stored once: scopes, calling code and thread names are referred to by their index or id, and the
 * category belongs to the command name. An absent outcome means {@code SUCCEEDED}. The start of an entry on the wall
 * clock is {@code startedAt} of the history plus {@code offsetMicros}.
 */
final class CommandHistoryJson {
    private CommandHistoryJson() { }

    static Map<String, Object> map(CommandHistory history, CommandHistoryOptions options) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("schemaVersion", 1);
        Map<String, Object> coverage = new LinkedHashMap<>();
        coverage.put("requested", history.coverage().requested().name());
        coverage.put("effective", history.coverage().effective().name());
        coverage.put("complete", history.coverage().complete());
        put(coverage, "reason", history.coverage().reason());
        out.put("coverage", coverage);
        out.put("timing", timing(history.timing()));
        out.put("loss", loss(history, options));
        Instant start = history.entries().isEmpty() ? history.scopes().isEmpty() ? null
                : history.scopes().get(0).startedAt().minus(history.scopes().get(0).offset())
                : history.entries().get(0).startedAt().minus(history.entries().get(0).offset());
        if (start != null) out.put("startedAt", start.toString());
        Map<String, Integer> scopeIndex = new HashMap<>();
        for (CommandScope scope : history.scopes()) scopeIndex.putIfAbsent(scope.id(), scopeIndex.size());
        Map<String, Integer> callers = new LinkedHashMap<>();
        Map<String, String> categories = new LinkedHashMap<>();
        Map<String, String> threads = new LinkedHashMap<>();
        List<Map<String, Object>> entries = new ArrayList<>(history.entries().size());
        for (CommandEntry entry : history.entries()) {
            categories.putIfAbsent(entry.name(), entry.category().name());
            if (!entry.event() && !entry.threadName().isEmpty()) {
                threads.putIfAbsent(String.valueOf(entry.threadId()), entry.threadName());
            }
            entries.add(entry(entry, scopeIndex, callers));
        }
        out.put("scopes", history.scopes().stream().map(CommandHistoryJson::scope).toList());
        out.put("threads", threads);
        out.put("categories", categories);
        out.put("callers", List.copyOf(callers.keySet()));
        out.put("entries", entries);
        return out;
    }

    private static Map<String, Object> timing(CommandTiming timing) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("totalMicros", micros(timing.total()));
        out.put("setupMicros", micros(timing.setup()));
        out.put("testMicros", micros(timing.test()));
        out.put("teardownMicros", micros(timing.teardown()));
        out.put("commandMicros", micros(timing.commandTime()));
        out.put("testCommandMicros", micros(timing.testCommandTime()));
        out.put("lensOperationMicros", micros(timing.lensOperationTime()));
        out.put("lensDiagnosticMicros", micros(timing.lensDiagnosticTime()));
        out.put("commands", timing.commands());
        out.put("testCommands", timing.testCommands());
        out.put("lensOperationCommands", timing.lensOperationCommands());
        out.put("lensDiagnosticCommands", timing.lensDiagnosticCommands());
        out.put("failedCommands", timing.failedCommands());
        out.put("events", timing.events());
        return out;
    }

    private static Map<String, Object> loss(CommandHistory history, CommandHistoryOptions options) {
        CommandLoss loss = history.loss();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("complete", loss.none());
        out.put("retainedEntries", history.entries().size());
        out.put("lostEntries", loss.lostEntries());
        out.put("evictedByCount", loss.evictedByCount());
        out.put("evictedByBytes", loss.evictedByBytes());
        out.put("discardedByPolicy", loss.discardedByPolicy());
        out.put("afterClose", loss.afterClose());
        out.put("scopesNotRecorded", loss.scopesNotRecorded());
        out.put("recorderFailures", loss.recorderFailures());
        out.put("issues", loss.issues());
        out.put("maxEntries", options.maxEntries());
        out.put("maxBytes", options.maxBytes());
        out.put("passedSessionRetention", options.passedSessionRetention().name());
        return out;
    }

    private static Map<String, Object> scope(CommandScope scope) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("id", scope.id());
        put(out, "parentId", scope.parentId());
        out.put("kind", scope.kind().name());
        if (scope.phase() != null) out.put("phase", scope.phase().name());
        if (scope.shared()) out.put("shared", true);
        out.put("name", scope.name());
        out.put("status", scope.status().name());
        out.put("threadId", scope.threadId());
        out.put("startedAt", scope.startedAt().toString());
        out.put("offsetMicros", micros(scope.offset()));
        if (scope.duration() != null) out.put("durationMicros", micros(scope.duration()));
        out.put("commands", scope.commands());
        out.put("failedCommands", scope.failedCommands());
        out.put("commandMicros", micros(scope.commandTime()));
        if (scope.polls() > 0) out.put("polls", scope.polls());
        return out;
    }

    private static Map<String, Object> entry(CommandEntry entry, Map<String, Integer> scopes, Map<String, Integer> callers) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sequence", entry.sequence());
        out.put("offsetMicros", micros(entry.offset()));
        if (entry.duration() != null) out.put("durationMicros", micros(entry.duration()));
        out.put("name", entry.name());
        put(out, "target", entry.target());
        put(out, "detail", entry.detail());
        if (entry.outcome() != CommandOutcome.SUCCEEDED) out.put("outcome", entry.outcome().name());
        put(out, "error", entry.error());
        put(out, "resultType", entry.resultType());
        out.put("origin", entry.origin().name());
        put(out, "via", entry.via());
        put(out, "api", entry.api());
        if (scopes.containsKey(entry.scopeId())) out.put("scope", scopes.get(entry.scopeId()));
        if (!entry.caller().isEmpty()) {
            Integer known = callers.get(entry.caller());
            if (known == null) callers.put(entry.caller(), known = callers.size());
            out.put("caller", known);
        }
        if (!entry.event()) out.put("thread", entry.threadId());
        return out;
    }

    private static long micros(Duration duration) { return duration.toNanos() / 1_000L; }

    private static void put(Map<String, Object> out, String key, String value) {
        if (value != null && !value.isEmpty()) out.put(key, value);
    }
}
