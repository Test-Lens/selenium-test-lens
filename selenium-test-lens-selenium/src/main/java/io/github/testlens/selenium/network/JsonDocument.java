package io.github.testlens.selenium.network;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Strict JSON reader for response assertions. Objects become maps in document order, arrays lists, numbers
 * {@link BigDecimal}; a JSON {@code null} is a Java {@code null}. Error messages name a position, never content.
 */
final class JsonDocument {
    private static final int MAX_DEPTH = 256;
    private final String input;
    private int index;

    private JsonDocument(String input) {
        this.input = input;
    }

    static Object parse(String text) {
        JsonDocument reader = new JsonDocument(text == null ? "" : text);
        reader.whitespace();
        Object value = reader.value(0);
        reader.whitespace();
        if (reader.index != reader.input.length()) throw reader.invalid();
        return value;
    }

    private Object value(int depth) {
        if (depth > MAX_DEPTH || index >= input.length()) throw invalid();
        char c = input.charAt(index);
        switch (c) {
            case '{': return object(depth + 1);
            case '[': return array(depth + 1);
            case '"': return string();
            case 't': literal("true"); return Boolean.TRUE;
            case 'f': literal("false"); return Boolean.FALSE;
            case 'n': literal("null"); return null;
            default: return number();
        }
    }

    private Map<String, Object> object(int depth) {
        Map<String, Object> result = new LinkedHashMap<>();
        index++;
        whitespace();
        if (consume('}')) return result;
        while (true) {
            if (index >= input.length() || input.charAt(index) != '"') throw invalid();
            String key = string();
            whitespace();
            if (!consume(':')) throw invalid();
            whitespace();
            result.put(key, value(depth));
            whitespace();
            if (consume('}')) return result;
            if (!consume(',')) throw invalid();
            whitespace();
        }
    }

    private List<Object> array(int depth) {
        List<Object> result = new ArrayList<>();
        index++;
        whitespace();
        if (consume(']')) return result;
        while (true) {
            result.add(value(depth));
            whitespace();
            if (consume(']')) return result;
            if (!consume(',')) throw invalid();
            whitespace();
        }
    }

    private String string() {
        index++;
        StringBuilder out = new StringBuilder();
        while (index < input.length()) {
            char c = input.charAt(index++);
            if (c == '"') return out.toString();
            if (c < 0x20) throw invalid();
            if (c != '\\') {
                out.append(c);
                continue;
            }
            if (index >= input.length()) throw invalid();
            char escaped = input.charAt(index++);
            switch (escaped) {
                case '"': case '\\': case '/': out.append(escaped); break;
                case 'b': out.append('\b'); break;
                case 'f': out.append('\f'); break;
                case 'n': out.append('\n'); break;
                case 'r': out.append('\r'); break;
                case 't': out.append('\t'); break;
                case 'u':
                    if (index + 4 > input.length()) throw invalid();
                    int code = 0;
                    for (int i = 0; i < 4; i++) {
                        int digit = Character.digit(input.charAt(index++), 16);
                        if (digit < 0) throw invalid();
                        code = code * 16 + digit;
                    }
                    out.append((char) code);
                    break;
                default: throw invalid();
            }
        }
        throw invalid();
    }

    private BigDecimal number() {
        int start = index;
        if (index < input.length() && input.charAt(index) == '-') index++;
        if (index < input.length() && input.charAt(index) == '0') {
            index++;
            if (index < input.length() && Character.isDigit(input.charAt(index))) throw invalid();
        } else {
            digits();
        }
        if (index < input.length() && input.charAt(index) == '.') {
            index++;
            digits();
        }
        if (index < input.length() && (input.charAt(index) == 'e' || input.charAt(index) == 'E')) {
            index++;
            if (index < input.length() && (input.charAt(index) == '+' || input.charAt(index) == '-')) index++;
            int exponent = index;
            digits();
            // 1e999999999 is valid JSON and short, but writing such a number out in full takes gigabytes.
            if (index - exponent > 4) throw invalid();
        }
        if (index - start > 512) throw invalid();
        try {
            return new BigDecimal(input.substring(start, index));
        } catch (NumberFormatException | ArithmeticException failure) {
            throw invalid();
        }
    }

    private void digits() {
        int start = index;
        while (index < input.length() && input.charAt(index) >= '0' && input.charAt(index) <= '9') index++;
        if (start == index) throw invalid();
    }

    private void literal(String literal) {
        if (!input.startsWith(literal, index)) throw invalid();
        index += literal.length();
    }

    private void whitespace() {
        while (index < input.length()) {
            char c = input.charAt(index);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') return;
            index++;
        }
    }

    private boolean consume(char expected) {
        if (index >= input.length() || input.charAt(index) != expected) return false;
        index++;
        return true;
    }

    private IllegalArgumentException invalid() {
        return new IllegalArgumentException("Invalid JSON at character " + Math.min(index, input.length()));
    }

    /** One step of a path: a member name, or an array index. */
    record Step(String name, int position) {
        boolean isIndex() { return name == null; }
    }

    /** Reads {@code a.b[0].c}, with an optional leading {@code $}; an empty path is the document itself. */
    static List<Step> path(String path) {
        String value = path == null ? "" : path.trim();
        if (value.startsWith("$")) value = value.substring(1);
        List<Step> steps = new ArrayList<>();
        int at = 0;
        while (at < value.length()) {
            char c = value.charAt(at);
            if (c == '.') {
                at++;
                if (at >= value.length() || value.charAt(at) == '.' || value.charAt(at) == '[') {
                    throw new IllegalArgumentException("Invalid JSON path: " + path);
                }
            } else if (c == '[') {
                int end = value.indexOf(']', at);
                if (end < 0) throw new IllegalArgumentException("Invalid JSON path: " + path);
                String inner = value.substring(at + 1, end).trim();
                if (inner.isEmpty() || inner.length() > 9 || !inner.chars().allMatch(Character::isDigit)) {
                    throw new IllegalArgumentException("A JSON path index must be a number: " + path);
                }
                steps.add(new Step(null, Integer.parseInt(inner)));
                at = end + 1;
            } else {
                int end = at;
                while (end < value.length() && value.charAt(end) != '.' && value.charAt(end) != '[') end++;
                steps.add(new Step(value.substring(at, end), -1));
                at = end;
            }
        }
        return steps;
    }

    /** The value at a path, or {@link #ABSENT} when the document has nothing there. */
    static Object find(Object root, List<Step> steps) {
        Object current = root;
        for (Step step : steps) {
            if (step.isIndex()) {
                if (!(current instanceof List<?> list) || step.position() >= list.size()) return ABSENT;
                current = list.get(step.position());
            } else {
                if (!(current instanceof Map<?, ?> map) || !map.containsKey(step.name())) return ABSENT;
                current = map.get(step.name());
            }
        }
        return current;
    }

    static final Object ABSENT = new Object() {
        @Override public String toString() { return "<absent>"; }
    };

    /** Compact JSON text of a value, for a message. */
    static String write(Object value) {
        StringBuilder out = new StringBuilder();
        write(out, value);
        return out.toString();
    }

    private static void write(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) out.append(',');
                first = false;
                quote(out, String.valueOf(entry.getKey()));
                out.append(':');
                write(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                write(out, list.get(i));
            }
            out.append(']');
        } else if (value instanceof BigDecimal number) {
            out.append(number.toPlainString());
        } else if (value instanceof Number || value instanceof Boolean) {
            out.append(value);
        } else {
            quote(out, String.valueOf(value));
        }
    }

    static void quote(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
            }
        }
        out.append('"');
    }
}
