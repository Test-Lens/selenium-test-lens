package io.github.testlens.testng;

import io.github.testlens.core.trace.UiTestLensSession;
import org.testng.ITestResult;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Labels a session with the test it belongs to and the number of the attempt, so a report can group a retried test
 * as attempts of the same test.
 *
 * <p>An execution is another attempt only when TestNG marked the previous execution of the same method on the same
 * thread as retried, which is how a {@code RetryAnalyzer} retry is reported. Every other execution of the method, such
 * as a DataProvider row or an {@code invocationCount} repetition, is a test of its own and is numbered in the order
 * the run started it. Parameter values are neither recorded nor compared.
 */
final class TestAttempts {
    /** Executions of a method that were not retries, in the order they started. */
    private static final Map<String, AtomicInteger> EXECUTIONS = new ConcurrentHashMap<>();
    /** The last labelled execution of a method on a thread; a retry runs on the thread of the execution it repeats. */
    private static final Map<String, Last> LAST = new ConcurrentHashMap<>();

    private record Last(WeakReference<ITestResult> result, String testId, int attempt, int execution) {}

    private TestAttempts() {}

    static void describe(UiTestLensSession session, ITestResult result) {
        if (session == null || result == null || result.getMethod() == null) return;
        try {
            String method = result.getMethod().getRealClass().getName() + "#" + result.getMethod().getMethodName();
            String slot = method + "@" + Thread.currentThread().getId();
            Last last = LAST.get(slot);
            ITestResult previous = last == null ? null : last.result().get();
            String testId;
            int attempt;
            int execution;
            if (previous == result) {
                testId = last.testId();
                attempt = last.attempt();
                execution = last.execution();
            } else if (previous != null && previous.wasRetried()) {
                testId = last.testId();
                attempt = last.attempt() + 1;
                execution = last.execution();
            } else {
                execution = EXECUTIONS.computeIfAbsent(method, ignored -> new AtomicInteger()).incrementAndGet();
                testId = testId(method, result, execution);
                attempt = 1;
            }
            LAST.put(slot, new Last(new WeakReference<>(result), testId, attempt, execution));
            session.describeAttempt(testId, attempt);
        } catch (RuntimeException ignored) {
            // The attempt label is report metadata only and must never fail a test start.
        }
    }

    /**
     * Continues a label that was given before TestNG published the result, which happens when a {@code BeforeMethod}
     * opens the session. Only the published result knows its parameters and whether it is retried later.
     */
    static void publish(UiTestLensSession session, ITestResult result) {
        if (session == null || result == null || result.getMethod() == null) return;
        try {
            String method = result.getMethod().getRealClass().getName() + "#" + result.getMethod().getMethodName();
            String slot = method + "@" + Thread.currentThread().getId();
            Last last = LAST.get(slot);
            if (last == null || !(last.result().get() instanceof InvocationResultView)) return;
            String testId = last.attempt() > 1 ? last.testId() : testId(method, result, last.execution());
            LAST.put(slot, new Last(new WeakReference<>(result), testId, last.attempt(), last.execution()));
            session.describeAttempt(testId, last.attempt());
        } catch (RuntimeException ignored) {
            // See describe: a label never fails a test.
        }
    }

    private static String testId(String method, ITestResult result, int execution) {
        Object[] parameters = result.getParameters();
        if (parameters != null && parameters.length > 0) return method + " [data set " + execution + "]";
        if (result.getMethod().getInvocationCount() > 1) return method + " [invocation " + execution + "]";
        return execution > 1 ? method + " [execution " + execution + "]" : method;
    }
}
