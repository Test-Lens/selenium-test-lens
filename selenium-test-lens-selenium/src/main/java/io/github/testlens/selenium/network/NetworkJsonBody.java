package io.github.testlens.selenium.network;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Assertions and accessors for a JSON request or response body. A path names a field from the root, such as
 * {@code result}, {@code customer.address.city} or {@code validationErrors[0].code}; a leading {@code $} is optional.
 *
 * <p>The message of a failed assertion names the field and shows a value only when the body rules of
 * {@link NetworkBodyCaptureOptions#redaction()} and the central redaction policy allow that field to be published.
 * Otherwise the value is replaced, for the expected and for the actual side.
 *
 * @since 0.8.0
 */
public final class NetworkJsonBody {
    private static final Object RELEASED = new Object();
    private volatile Object root;
    private final String subject;
    private final NetworkAssertionContext context;

    NetworkJsonBody(Object root, String subject, NetworkAssertionContext context) {
        this.root = root;
        this.subject = subject;
        this.context = context;
    }

    /** Drops the parsed document. A reference the test still holds can then read nothing. */
    void release() {
        root = RELEASED;
    }

    private Object root() {
        Object current = root;
        if (current == RELEASED) throw context.failed(subject + " was released after use");
        return current;
    }

    /** Whether the document has a value at the path; a JSON {@code null} is a value. */
    public boolean has(String path) {
        return JsonDocument.find(root(), JsonDocument.path(path)) != JsonDocument.ABSENT;
    }

    /**
     * The value at the path: a {@link String}, a {@link BigDecimal}, a {@link Boolean}, a {@link List}, a
     * {@link Map}, or {@code null} for a JSON {@code null}.
     *
     * @throws NetworkAssertionError when the document has nothing at the path
     */
    public Object value(String path) {
        return present(path, JsonDocument.path(path));
    }

    /** The string at the path. */
    public String string(String path) {
        Object value = value(path);
        if (value instanceof String text) return text;
        throw context.failed(subject + ": field '" + path + "' is not a string");
    }

    /** The number at the path. */
    public BigDecimal number(String path) {
        Object value = value(path);
        if (value instanceof BigDecimal number) return number;
        throw context.failed(subject + ": field '" + path + "' is not a number");
    }

    /** The boolean at the path. */
    public boolean bool(String path) {
        Object value = value(path);
        if (value instanceof Boolean flag) return flag;
        throw context.failed(subject + ": field '" + path + "' is not a boolean");
    }

    /** The number of elements of the array, members of the object or characters of the string at the path. */
    public int size(String path) {
        Object value = value(path);
        if (value instanceof Collection<?> collection) return collection.size();
        if (value instanceof Map<?, ?> map) return map.size();
        if (value instanceof String text) return text.length();
        throw context.failed(subject + ": field '" + path + "' has no size");
    }

    /**
     * Asserts the value at the path. Numbers are compared by value, so {@code 1} equals {@code 1.0}; {@code null}
     * expects a JSON {@code null}; lists and maps are compared with their contents.
     */
    public NetworkJsonBody assertValue(String path, Object expected) {
        List<JsonDocument.Step> steps = JsonDocument.path(path);
        Object actual = JsonDocument.find(root(), steps);
        if (actual == JsonDocument.ABSENT) {
            throw context.failed(subject + ": field '" + path + "' is absent; expected "
                    + context.shown(steps, normalize(expected)));
        }
        Object wanted = normalize(expected);
        if (!same(wanted, actual)) {
            throw context.failed(subject + ": field '" + path + "' expected " + context.shown(steps, wanted)
                    + " but was " + context.shown(steps, actual));
        }
        context.passed(subject + ": field '" + path + "' has the expected value");
        return this;
    }

    /** Asserts that the document has a value at the path. */
    public NetworkJsonBody assertPresent(String path) {
        present(path, JsonDocument.path(path));
        context.passed(subject + ": field '" + path + "' is present");
        return this;
    }

    /** Asserts that the document has nothing at the path. */
    public NetworkJsonBody assertAbsent(String path) {
        if (has(path)) throw context.failed(subject + ": field '" + path + "' is present; expected it to be absent");
        context.passed(subject + ": field '" + path + "' is absent");
        return this;
    }

    /**
     * Asserts that the value at the path is an empty array, an empty object, an empty string or {@code null}. A field
     * that is absent fails the assertion.
     */
    public NetworkJsonBody assertEmpty(String path) {
        List<JsonDocument.Step> steps = JsonDocument.path(path);
        Object actual = present(path, steps);
        if (!empty(actual)) {
            throw context.failed(subject + ": field '" + path + "' expected to be empty but was "
                    + context.shown(steps, actual));
        }
        context.passed(subject + ": field '" + path + "' is empty");
        return this;
    }

    /** Asserts that the value at the path is present and not empty. */
    public NetworkJsonBody assertNotEmpty(String path) {
        Object actual = present(path, JsonDocument.path(path));
        if (empty(actual)) throw context.failed(subject + ": field '" + path + "' is empty");
        context.passed(subject + ": field '" + path + "' is not empty");
        return this;
    }

    /** Asserts the number of elements, members or characters of the value at the path. */
    public NetworkJsonBody assertSize(String path, int expected) {
        int actual = size(path);
        if (actual != expected) {
            throw context.failed(subject + ": field '" + path + "' expected size " + expected + " but was " + actual);
        }
        context.passed(subject + ": field '" + path + "' has size " + expected);
        return this;
    }

    private Object present(String path, List<JsonDocument.Step> steps) {
        Object actual = JsonDocument.find(root(), steps);
        if (actual == JsonDocument.ABSENT) throw context.failed(subject + ": field '" + path + "' is absent");
        return actual;
    }

    private static boolean empty(Object value) {
        return value == null || value instanceof Collection<?> collection && collection.isEmpty()
                || value instanceof Map<?, ?> map && map.isEmpty() || value instanceof String text && text.isEmpty();
    }

    /** Brings a value of the test into the model the reader produces. */
    private static Object normalize(Object value) {
        if (value == null || value instanceof Boolean || value instanceof BigDecimal) return value;
        if (value instanceof Number number) {
            try {
                return new BigDecimal(number.toString());
            } catch (NumberFormatException notFinite) {
                return number.toString();
            }
        }
        if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            map.forEach((key, member) -> copy.put(String.valueOf(key), normalize(member)));
            return copy;
        }
        if (value instanceof Collection<?> collection) {
            List<Object> copy = new ArrayList<>();
            for (Object element : collection) copy.add(normalize(element));
            return copy;
        }
        if (value instanceof Object[] array) {
            List<Object> copy = new ArrayList<>();
            for (Object element : array) copy.add(normalize(element));
            return copy;
        }
        return String.valueOf(value);
    }

    private static boolean same(Object left, Object right) {
        if (left == null || right == null) return left == right;
        if (left instanceof BigDecimal a && right instanceof BigDecimal b) return a.compareTo(b) == 0;
        if (left instanceof Map<?, ?> a && right instanceof Map<?, ?> b) {
            if (a.size() != b.size()) return false;
            for (Map.Entry<?, ?> entry : a.entrySet()) {
                if (!b.containsKey(entry.getKey()) || !same(entry.getValue(), b.get(entry.getKey()))) return false;
            }
            return true;
        }
        if (left instanceof List<?> a && right instanceof List<?> b) {
            if (a.size() != b.size()) return false;
            for (int i = 0; i < a.size(); i++) if (!same(a.get(i), b.get(i))) return false;
            return true;
        }
        return left.equals(right);
    }

    /** Names the document, never its content. */
    @Override
    public String toString() {
        return "NetworkJsonBody[" + subject + "]";
    }
}
