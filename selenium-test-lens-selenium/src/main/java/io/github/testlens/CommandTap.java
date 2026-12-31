package io.github.testlens;

import io.github.testlens.core.redaction.RedactionPolicy;
import io.github.testlens.core.trace.command.CommandCallSite;
import io.github.testlens.core.trace.command.CommandCaptureMode;
import io.github.testlens.core.trace.command.CommandDescription;
import io.github.testlens.core.trace.command.CommandOutcome;
import io.github.testlens.core.trace.command.CommandTimeline;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.remote.Command;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.CommandInfo;
import org.openqa.selenium.remote.HttpCommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.remote.Response;
import org.openqa.selenium.remote.http.ClientConfig;

import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Observes the commands of one {@link RemoteWebDriver} at its command executor, the single point every command passes
 * whichever API issued it. The tap forwards the same command object once, returns the same response and lets every
 * throwable pass unchanged. It sends nothing itself.
 *
 * <p>While no session is recorded the original executor is back in place. If another tool wrapped the tap in the
 * meantime, its wrapper is left alone and the tap only forwards.
 */
final class CommandTap {
    private static final Object INSTALLATION = new Object();
    /**
     * The tap of each executor while anything still uses it. Selenium's {@code Augmenter} copies the executor of a
     * driver, so a copy made during one session keeps the tap and has to be observed in the next session as well.
     */
    private static final Map<CommandExecutor, WeakReference<CommandTap>> TAPS = new WeakHashMap<>();
    private static final String REDIRECTED = "Another tool redirects the calls of this driver object to a different driver,"
            + " as the BrowserStack SDK does with a driver kept in a static field, so its commands are not sent by the"
            + " executor of this driver";
    private static final String AUGMENTED = "The driver was created by Selenium's Augmenter, so commands of the driver it was"
            + " created from and of the interfaces it added, such as HasCdp, are not observed";

    private final CommandExecutor original;
    private final List<Recorder> recorders = new CopyOnWriteArrayList<>();
    private final CommandExecutor executor;

    private CommandTap(CommandExecutor original) {
        this.original = original;
        this.executor = executor();
    }

    private static CommandTap of(CommandExecutor original) {
        WeakReference<CommandTap> known = TAPS.get(original);
        CommandTap tap = known == null ? null : known.get();
        if (tap == null) {
            tap = new CommandTap(original);
            TAPS.put(original, new WeakReference<>(tap));
        }
        return tap;
    }

    /**
     * Starts recording into the timeline and states its coverage.
     *
     * @return the installation to close when the session ends, or {@code null} when the driver cannot be tapped
     */
    static Installation install(WebDriver driver, CommandTimeline timeline, RedactionPolicy redaction) {
        String reason;
        try {
            if (!(driver instanceof RemoteWebDriver remote)) {
                reason = "The driver is not a Selenium RemoteWebDriver and names none through WrapsDriver,"
                        + " so its commands have no common executor";
            } else {
                synchronized (INSTALLATION) {
                    CommandExecutor current = executorOf(remote);
                    // Installing into this driver what the other driver answered would mix two browser sessions.
                    reason = current != remote.getCommandExecutor() ? REDIRECTED : unsupported(current);
                    if (reason.isEmpty()) {
                        CommandExecutor installed = current;
                        CommandTap tap;
                        if (current instanceof Tapped tapped) {
                            tap = tapped.tap();
                        } else {
                            tap = of(current);
                            installed = tap.executor;
                            setExecutor(remote, installed);
                        }
                        Recorder recorder = new Recorder(timeline, new ProtocolCommands(redaction));
                        tap.recorders.add(recorder);
                        timeline.coverage(CommandCaptureMode.SESSION,
                                remote.getClass().getName().contains("$ByteBuddy$") ? AUGMENTED : "");
                        Installation installation = new Installation(remote, installed, tap, recorder);
                        timeline.onClose(installation::close);
                        return installation;
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            reason = "The command executor of the driver could not be observed: " + failure.getClass().getSimpleName();
        }
        timeline.coverage(CommandCaptureMode.FACADE, reason);
        return null;
    }

    private static String unsupported(CommandExecutor executor) {
        if (executor == null) return "The driver has no command executor";
        for (Class<?> type = executor.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().startsWith("io.appium.")) {
                return "The Appium client requires its own command executor type";
            }
        }
        return "";
    }

    /**
     * The executor this object sends its commands with. The public getter can be redirected to another driver by an
     * agent, the setter is not public and is not redirected.
     */
    private static CommandExecutor executorOf(RemoteWebDriver driver) {
        try {
            Field field = RemoteWebDriver.class.getDeclaredField("executor");
            field.setAccessible(true);
            return (CommandExecutor) field.get(driver);
        } catch (ReflectiveOperationException | RuntimeException renamed) {
            return driver.getCommandExecutor();
        }
    }

    private static void setExecutor(RemoteWebDriver driver, CommandExecutor executor)
            throws ReflectiveOperationException {
        Method setter = RemoteWebDriver.class.getDeclaredMethod("setCommandExecutor", CommandExecutor.class);
        setter.setAccessible(true);
        setter.invoke(driver, executor);
    }

    /** Keeps {@code (HttpCommandExecutor) driver.getCommandExecutor()} working where it worked before. */
    private CommandExecutor executor() {
        return original instanceof HttpCommandExecutor http && http.client != null && http.getAddressOfRemoteServer() != null
                ? new HttpTapped(this, http) : new PlainTapped(this);
    }

    private Response execute(Command command) throws IOException {
        Recorder[] active = recorders.toArray(new Recorder[0]);
        if (active.length == 0) return original.execute(command);
        Sent[] sent = new Sent[active.length];
        for (int i = 0; i < active.length; i++) sent[i] = active[i].begin(command);
        Response response;
        try {
            response = original.execute(command);
        } catch (Throwable failure) {
            long finished = System.nanoTime();
            for (int i = 0; i < active.length; i++) active[i].failed(sent[i], finished, failure);
            throw failure;
        }
        long finished = System.nanoTime();
        for (int i = 0; i < active.length; i++) active[i].answered(sent[i], finished, response);
        return response;
    }

    /** Removes one recorder; the last one puts the original executor back. */
    static final class Installation {
        private final RemoteWebDriver driver;
        private final CommandExecutor installed;
        private final CommandTap tap;
        private final Recorder recorder;

        private Installation(RemoteWebDriver driver, CommandExecutor installed, CommandTap tap, Recorder recorder) {
            this.driver = driver;
            this.installed = installed;
            this.tap = tap;
            this.recorder = recorder;
        }

        void close() {
            synchronized (INSTALLATION) {
                tap.recorders.remove(recorder);
                if (!tap.recorders.isEmpty()) return;
                try {
                    if (executorOf(driver) == installed) setExecutor(driver, tap.original);
                } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {
                    // Without a recorder the tap forwards every command unchanged.
                }
            }
        }
    }

    private static final class Recorder {
        private final CommandTimeline timeline;
        private final ProtocolCommands commands;
        private final CallSites sites = new CallSites();

        private Recorder(CommandTimeline timeline, ProtocolCommands commands) {
            this.timeline = timeline;
            this.commands = commands;
        }

        private Sent begin(Command command) {
            CommandDescription description;
            try {
                description = commands.describe(command.getName(), command.getParameters());
            } catch (RuntimeException | LinkageError unreadable) {
                description = new CommandDescription(command.getName(), ProtocolCommands.category(command.getName()),
                        "", "parameters could not be described");
            }
            return new Sent(command.getName(), description, timeline.begin(description,
                    timeline.wantsCallSite() ? sites.current() : CommandCallSite.UNKNOWN));
        }

        private void answered(Sent sent, long finished, Response response) {
            try {
                String error = error(response);
                Object value = response == null || !error.isEmpty() ? null : response.getValue();
                if (value != null) commands.learn(sent.name, sent.description, value);
                timeline.finish(sent.pending, finished,
                        error.isEmpty() ? CommandOutcome.SUCCEEDED : CommandOutcome.FAILED, error,
                        ProtocolCommands.resultType(value));
            } catch (RuntimeException | LinkageError diagnosticFailure) {
                timeline.finish(sent.pending, finished, CommandOutcome.SUCCEEDED, "", "");
            }
        }

        private void failed(Sent sent, long finished, Throwable failure) {
            timeline.finish(sent.pending, finished, CommandOutcome.FAILED,
                    failure.getClass().getSimpleName(), "");
        }

        private static String error(Response response) {
            if (response == null) return "";
            String state = response.getState();
            if (state != null && !state.isBlank()) return "success".equals(state) ? "" : state;
            return response.getValue() instanceof Throwable failure ? failure.getClass().getSimpleName() : "";
        }
    }

    /** Newer Selenium versions close the executor of a driver; the tap has nothing of its own to close. */
    private void close() throws IOException {
        if (original instanceof Closeable closeable) closeable.close();
    }

    private record Sent(String name, CommandDescription description, CommandTimeline.Pending pending) { }

    private interface Tapped { CommandTap tap(); }

    private static final class PlainTapped implements CommandExecutor, Closeable, Tapped {
        private final CommandTap tap;

        private PlainTapped(CommandTap tap) { this.tap = tap; }

        @Override public CommandTap tap() { return tap; }
        @Override public Response execute(Command command) throws IOException { return tap.execute(command); }
        @Override public void close() {
            try {
                tap.close();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }

    private static final class HttpTapped extends HttpCommandExecutor implements Closeable, Tapped {
        private final CommandTap tap;
        private final HttpCommandExecutor original;

        private HttpTapped(CommandTap tap, HttpCommandExecutor original) {
            // Shares the client of the original executor; no connection is opened.
            super(Map.of(), ClientConfig.defaultConfig().baseUrl(original.getAddressOfRemoteServer()),
                    config -> original.client);
            this.tap = tap;
            this.original = original;
        }

        @Override public CommandTap tap() { return tap; }
        @Override public Response execute(Command command) throws IOException { return tap.execute(command); }
        @Override public void close() {
            try {
                tap.close();
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
        // An agent may change what the constructor stored, and the original may be moved to another server later.
        @Override public java.net.URL getAddressOfRemoteServer() {
            return original == null ? super.getAddressOfRemoteServer() : original.getAddressOfRemoteServer();
        }
        @Override public Map<String, CommandInfo> getAdditionalCommands() { return original.getAdditionalCommands(); }
    }
}
