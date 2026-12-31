package io.github.testlens;

import io.github.testlens.core.trace.command.CommandCallSite;
import io.github.testlens.core.trace.command.CommandTimeline;
import org.openqa.selenium.Alert;
import org.openqa.selenium.SearchContext;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.interactions.Actions;
import org.openqa.selenium.remote.CommandExecutor;
import org.openqa.selenium.remote.RemoteWebDriver;
import org.openqa.selenium.support.ui.FluentWait;

import java.lang.reflect.Proxy;
import java.security.CodeSource;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * Reads from the call stack which API call of the test sent a command, from which Page Object or test method, and
 * whether a Selenium wait was polling. It sends nothing. Known places are cached, so names are built once per place.
 */
final class CallSites {
    private static final int MAX_FRAMES = 160;
    private static final int MAX_CALLERS = 4;
    private static final int MAX_CACHED = 2_048;
    private static final StackWalker WALKER = StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);

    /** What a class on the stack stands for. */
    private enum Kind { USER, API, PROXY, WAIT, PAGE_FACTORY, BROWSERSTACK, INFRASTRUCTURE, RUNNER }

    private static final String[] RUNNERS = {"org.junit.", "junit.", "org.testng.", "io.cucumber.", "cucumber.",
            "org.apache.maven.", "org.gradle.", "com.intellij.", "org.eclipse."};
    private static final String[] INFRASTRUCTURE = {"java.", "javax.", "jdk.", "sun.", "com.sun.", "org.openqa.selenium.",
            "net.bytebuddy.", "kotlin.", "groovy.", "org.codehaus.groovy.", "scala.", "browserstack.shaded.",
            "com.codeborne.selenide.", "io.qameta.", "org.aspectj.", "org.springframework.", "com.google.common.",
            "dev.failsafe.", "io.github.testlens.junit5.TestLensExtension",
            "io.github.testlens.testng.TestLensTestNgListener"};
    private static final Set<CodeSource> LENS = lensSources();

    private static final ClassValue<Kind> KINDS = new ClassValue<>() {
        @Override protected Kind computeValue(Class<?> type) { return classify(type); }
    };

    private final Map<Long, CommandCallSite> known = new LinkedHashMap<>(64, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Long, CommandCallSite> eldest) {
            return size() > MAX_CACHED;
        }
    };

    CommandCallSite current() {
        try {
            return WALKER.walk(this::read);
        } catch (RuntimeException | LinkageError unavailable) {
            return CommandCallSite.UNKNOWN;
        }
    }

    private CommandCallSite read(Stream<StackWalker.StackFrame> stack) {
        StackWalker.StackFrame api = null;
        boolean pageFactory = false;
        boolean browserStack = false;
        StackWalker.StackFrame wait = null;
        List<StackWalker.StackFrame> callers = new ArrayList<>(MAX_CALLERS);
        long path = 1L;
        long waitPath = 1L;
        int frames = 0;
        boolean relevant = false;
        for (Iterator<StackWalker.StackFrame> rest = stack.iterator(); rest.hasNext() && frames < MAX_FRAMES; ) {
            StackWalker.StackFrame frame = rest.next();
            Kind kind = kind(frame);
            // The frames of the tap itself come first.
            if (!relevant && kind == Kind.INFRASTRUCTURE) continue;
            relevant = true;
            frames++;
            if (kind == Kind.RUNNER) break;
            path = mix(path, frame);
            if (wait != null) waitPath = mix(waitPath, frame);
            switch (kind) {
                case API, PROXY -> {
                    // What ran below a proxy of a driver or element is the handler of the proxy, not the test.
                    if (kind == Kind.PROXY && wait == null) callers.clear();
                    if (callers.isEmpty() && wait == null) {
                        api = frame;
                        // How Selenium works inside its own call varies, for example it remembers how it found an
                        // element before. The place of a command starts at the call the test made.
                        path = frame.getDeclaringClass().hashCode() * 31L + frame.getMethodName().hashCode();
                    }
                }
                case PAGE_FACTORY -> pageFactory |= callers.isEmpty();
                case BROWSERSTACK -> browserStack |= callers.isEmpty();
                case WAIT -> {
                    if (wait == null) {
                        wait = frame;
                        // The interesting place is where the test waits, not the condition it passed to the wait.
                        callers.clear();
                    }
                }
                case USER -> { if (callers.size() < MAX_CALLERS) callers.add(frame); }
                default -> { }
            }
        }
        synchronized (known) {
            CommandCallSite site = known.get(path);
            if (site == null) {
                site = new CommandCallSite(api == null ? "" : apiName(api),
                        browserStack ? "BrowserStack SDK" : pageFactory ? "PageFactory" : "", callers(callers), wait == null ? 0L : waitPath | 1L, path);
                known.put(path, site);
            }
            return site;
        }
    }

    private static Kind kind(StackWalker.StackFrame frame) {
        Class<?> type = frame.getDeclaringClass();
        Kind kind = KINDS.get(type);
        // A driver or executor of the project that overrides the transport is on the way of every command. It did not
        // decide to send this one.
        return kind == Kind.USER && frame.getMethodName().equals("execute")
                && (RemoteWebDriver.class.isAssignableFrom(type) || CommandExecutor.class.isAssignableFrom(type))
                ? Kind.INFRASTRUCTURE : kind;
    }

    private static long mix(long hash, StackWalker.StackFrame frame) {
        long value = frame.getDeclaringClass().hashCode() * 31L + frame.getMethodName().hashCode();
        value = value * 31L + frame.getByteCodeIndex();
        hash = (hash ^ value) * 0x9E3779B97F4A7C15L;
        return hash ^ hash >>> 29;
    }

    private static String callers(List<StackWalker.StackFrame> frames) {
        StringBuilder out = new StringBuilder();
        for (StackWalker.StackFrame frame : frames) {
            if (!out.isEmpty()) out.append(" < ");
            String type = frame.getClassName();
            out.append(type.substring(type.lastIndexOf('.') + 1).replace('$', '.')).append('.').append(method(frame.getMethodName()));
            if (frame.getLineNumber() > 0) out.append(':').append(frame.getLineNumber());
        }
        return out.toString();
    }

    /** {@code lambda$openForm$0} is code of {@code openForm}. */
    private static String method(String name) {
        if (!name.startsWith("lambda$")) return name;
        int end = name.lastIndexOf('$');
        return end > 7 ? name.substring(7, end) : name;
    }

    private static String apiName(StackWalker.StackFrame frame) {
        Class<?> type = frame.getDeclaringClass();
        String name = WebDriver.class.isAssignableFrom(type) ? "WebDriver"
                : WebElement.class.isAssignableFrom(type) ? "WebElement"
                : WebDriver.Navigation.class.isAssignableFrom(type) ? "Navigation"
                : WebDriver.TargetLocator.class.isAssignableFrom(type) ? "TargetLocator"
                : WebDriver.Options.class.isAssignableFrom(type) ? "Options"
                : WebDriver.Timeouts.class.isAssignableFrom(type) ? "Timeouts"
                : WebDriver.Window.class.isAssignableFrom(type) ? "Window"
                : Alert.class.isAssignableFrom(type) ? "Alert"
                : Actions.class.isAssignableFrom(type) ? "Actions"
                : SearchContext.class.isAssignableFrom(type) ? "ShadowRoot" : type.getSimpleName();
        return name + "." + frame.getMethodName();
    }

    private static Kind classify(Class<?> type) {
        String name = type.getName();
        if (FluentWait.class.isAssignableFrom(type)) return name.startsWith("org.openqa.selenium.") ? Kind.WAIT : Kind.USER;
        if (Proxy.isProxyClass(type)) return SearchContext.class.isAssignableFrom(type) ? Kind.PROXY : Kind.INFRASTRUCTURE;
        if (name.contains("$ByteBuddy$") || name.contains("$$")) return Kind.INFRASTRUCTURE;
        for (String prefix : RUNNERS) if (name.startsWith(prefix)) return Kind.RUNNER;
        if (name.startsWith("org.openqa.selenium.support.pagefactory.")) return Kind.PAGE_FACTORY;
        if (name.startsWith("org.openqa.selenium.") && api(type, name)) return Kind.API;
        if (name.startsWith("com.browserstack.")) return Kind.BROWSERSTACK;
        for (String prefix : INFRASTRUCTURE) if (name.startsWith(prefix)) return Kind.INFRASTRUCTURE;
        // Tests and Lens can be in one jar, and a test can use the package name of Lens.
        if (!name.startsWith("io.github.testlens.")) return Kind.USER;
        ProtectionDomain domain = type.getProtectionDomain();
        return domain != null && domain.getCodeSource() != null && LENS.contains(domain.getCodeSource())
                ? Kind.INFRASTRUCTURE : Kind.USER;
    }

    private static boolean api(Class<?> type, String name) {
        return SearchContext.class.isAssignableFrom(type) || WebDriver.Navigation.class.isAssignableFrom(type)
                || WebDriver.TargetLocator.class.isAssignableFrom(type) || WebDriver.Options.class.isAssignableFrom(type)
                || WebDriver.Timeouts.class.isAssignableFrom(type) || WebDriver.Window.class.isAssignableFrom(type)
                || Alert.class.isAssignableFrom(type) || Actions.class.isAssignableFrom(type)
                || name.equals("org.openqa.selenium.support.ui.Select");
    }

    /** The jars or class directories of Lens. A test can use the same package name, so the name alone does not decide. */
    private static Set<CodeSource> lensSources() {
        Set<CodeSource> sources = new java.util.HashSet<>();
        for (Class<?> type : List.of(CallSites.class, CommandTimeline.class, OverlayConfig.class)) {
            ProtectionDomain domain = type.getProtectionDomain();
            if (domain != null && domain.getCodeSource() != null) sources.add(domain.getCodeSource());
        }
        return Set.copyOf(sources);
    }
}
