package io.github.testlens.core.redaction;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Rules for the content of a request or response body that is about to be written to a report, a trace or another
 * artifact. They add to the central {@link RedactionPolicy}, whose sensitive keys and secret patterns always apply and
 * cannot be allowed back by a rule here.
 *
 * <p>A rule selects a field by its name, compared without case, {@code _} and {@code -}, or by a JSON path such as
 * {@code $.customer.address.city} or {@code $.items[*].owner}. An index selects every element of the array. A masked
 * field loses its whole value, including nested objects and arrays. The defaults mask fields whose name says that
 * they hold personal or financial data, and e-mail addresses, IBANs and numbers of nine or more digits wherever they
 * appear in a value.
 *
 * @since 0.8.0
 */
public final class PayloadRedactionRules {
    /** A field is personal data when its normalized name contains one of these. */
    private static final List<String> PERSONAL_PARTS = List.of(
            "email", "phone", "mobile", "msisdn", "pesel", "passport", "iban", "address", "street", "postal",
            "zipcode", "birth", "surname", "firstname", "lastname", "fullname", "middlename", "maidenname",
            "cardnumber", "accountnumber", "customerid", "clientid", "userid", "personalid", "nationalid",
            "identitynumber", "idnumber", "documentnumber", "taxid", "salary", "balance", "username", "login");
    /** Short names that are personal data only as the whole name. */
    private static final Set<String> PERSONAL_NAMES = Set.of(
            "ssn", "nip", "regon", "pan", "dob", "tel", "fax", "mail", "cvv", "cvc");

    private final boolean personalDataDefaults;
    private final boolean allowListOnly;
    private final Set<String> maskedFields;
    private final Set<String> allowedFields;
    private final List<String> maskedPaths;
    private final List<String> allowedPaths;
    private final List<Pattern> valuePatterns;

    private PayloadRedactionRules(Builder builder) {
        this.personalDataDefaults = builder.personalDataDefaults;
        this.allowListOnly = builder.allowListOnly;
        this.maskedFields = Set.copyOf(builder.maskedFields);
        this.allowedFields = Set.copyOf(builder.allowedFields);
        this.maskedPaths = List.copyOf(builder.maskedPaths);
        this.allowedPaths = List.copyOf(builder.allowedPaths);
        this.valuePatterns = List.copyOf(builder.valuePatterns);
    }

    /** The personal data defaults and no rule of the project. */
    public static PayloadRedactionRules defaults() {
        return builder().build();
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Whether the built-in names and value patterns for personal and financial data apply. */
    public boolean personalDataDefaults() {
        return personalDataDefaults;
    }

    /** Whether every value outside the allowed fields and paths is masked. */
    public boolean allowListOnly() {
        return allowListOnly;
    }

    /** Patterns of the project whose matches are masked inside values. */
    public List<Pattern> valuePatterns() {
        return valuePatterns;
    }

    /** Whether the field at this path is named by an allow rule, itself or through an object that contains it. */
    boolean allowed(String path, String key) {
        return allowedFields.contains(normalize(key)) || matches(allowedPaths, path, true);
    }

    /** Whether a path lies inside an allowed field, which the caller tracks for names and this answers for paths. */
    boolean allowedPath(String path) {
        return matches(allowedPaths, path, true);
    }

    /** Whether a deny rule or a personal data default names the field. */
    boolean masked(String path, String key) {
        String name = normalize(key);
        if (maskedFields.contains(name) || matches(maskedPaths, path, false)) return true;
        if (!personalDataDefaults) return false;
        if (PERSONAL_NAMES.contains(name)) return true;
        for (String part : PERSONAL_PARTS) if (name.contains(part)) return true;
        return false;
    }

    private static boolean matches(List<String> rules, String path, boolean inside) {
        for (String rule : rules) {
            if (path.equals(rule)) return true;
            if (inside && path.startsWith(rule) && path.length() > rule.length()) {
                char next = path.charAt(rule.length());
                if (next == '.' || next == '[') return true;
            }
        }
        return false;
    }

    static String normalize(String name) {
        if (name == null) return "";
        StringBuilder out = new StringBuilder(name.length());
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c != '_' && c != '-' && c != ' ') out.append(c);
        }
        return out.toString().toLowerCase(Locale.ROOT);
    }

    /** {@code $.a[3].b}, {@code a[*].b} and {@code $.a[].b} all become {@code $.a[].b}, the form the scanner reports. */
    static String normalizePath(String path) {
        String value = path == null ? "" : path.trim();
        if (value.isEmpty()) throw new IllegalArgumentException("JSON path must not be blank");
        if (value.contains("..")) {
            throw new IllegalArgumentException("Recursive descent is not supported in a JSON path: " + path);
        }
        if (value.startsWith("$")) value = value.substring(1);
        if (value.startsWith(".")) value = value.substring(1);
        StringBuilder out = new StringBuilder("$");
        int index = 0;
        boolean member = true;
        while (index < value.length()) {
            char c = value.charAt(index);
            if (c == '[') {
                int end = value.indexOf(']', index);
                if (end < 0) throw new IllegalArgumentException("JSON path has an unclosed index: " + path);
                String inner = value.substring(index + 1, end).trim();
                if (!inner.isEmpty() && !inner.equals("*") && !inner.chars().allMatch(Character::isDigit)) {
                    throw new IllegalArgumentException("JSON path index must be a number or *: " + path);
                }
                out.append("[]");
                index = end + 1;
                member = false;
            } else if (c == '.') {
                index++;
                member = true;
            } else {
                int end = index;
                while (end < value.length() && value.charAt(end) != '.' && value.charAt(end) != '[') end++;
                if (!member) throw new IllegalArgumentException("JSON path is missing a separator: " + path);
                out.append('.').append(value, index, end);
                index = end;
                member = false;
            }
        }
        if (out.length() == 1) throw new IllegalArgumentException("JSON path must name a field: " + path);
        return out.toString();
    }

    /** @since 0.8.0 */
    public static final class Builder {
        private boolean personalDataDefaults = true;
        private boolean allowListOnly;
        private final Set<String> maskedFields = new LinkedHashSet<>();
        private final Set<String> allowedFields = new LinkedHashSet<>();
        private final List<String> maskedPaths = new ArrayList<>();
        private final List<String> allowedPaths = new ArrayList<>();
        private final List<Pattern> valuePatterns = new ArrayList<>();

        private Builder() {}

        /** Turns the built-in rules for personal and financial data on or off; they are on by default. */
        public Builder personalDataDefaults(boolean value) {
            personalDataDefaults = value;
            return this;
        }

        /** Masks every field with one of these names, at any depth. */
        public Builder maskField(String... names) {
            for (String name : names) maskedFields.add(requireName(name));
            return this;
        }

        /** Masks the field at each of these JSON paths. */
        public Builder maskJsonPath(String... paths) {
            for (String path : paths) maskedPaths.add(normalizePath(path));
            return this;
        }

        /**
         * Exempts fields with these names from the deny rules, the personal data defaults and the value patterns.
         * A sensitive key of the central policy stays masked.
         */
        public Builder allowField(String... names) {
            for (String name : names) allowedFields.add(requireName(name));
            return this;
        }

        /** Exempts the field at each of these JSON paths, with everything inside it. */
        public Builder allowJsonPath(String... paths) {
            for (String path : paths) allowedPaths.add(normalizePath(path));
            return this;
        }

        /**
         * Masks every value that no allow rule names, so that only the listed fields are published. Content without
         * fields, such as plain text, cannot be published under this rule.
         */
        public Builder allowListOnly(boolean value) {
            allowListOnly = value;
            return this;
        }

        /** Masks every match of the pattern inside a value. */
        public Builder maskValuesMatching(Pattern pattern) {
            if (pattern == null) throw new IllegalArgumentException("pattern must not be null");
            valuePatterns.add(pattern);
            return this;
        }

        /** Masks every match of the regular expression inside a value. */
        public Builder maskValuesMatching(String regex) {
            if (regex == null || regex.isEmpty()) throw new IllegalArgumentException("regex must not be empty");
            return maskValuesMatching(Pattern.compile(regex));
        }

        public PayloadRedactionRules build() {
            return new PayloadRedactionRules(this);
        }

        private static String requireName(String name) {
            String normalized = normalize(name);
            if (normalized.isEmpty()) throw new IllegalArgumentException("field name must not be blank");
            return normalized;
        }
    }
}
