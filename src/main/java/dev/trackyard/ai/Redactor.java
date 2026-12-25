package dev.trackyard.ai;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Hides what looks like a password or key before a job is sent to another company. */
final class Redactor {

    private static final String HIDDEN = "(hidden)";
    private static final String NAMES =
            "auth|token|secret|passw|pwd|cookie|credential|signature|session|api[-_]?key|access[-_]?key|private[-_]?key";
    private static final Pattern SECRET_NAME = Pattern.compile(NAMES, Pattern.CASE_INSENSITIVE);
    /** "Bearer abc" */
    private static final Pattern SCHEME = Pattern.compile("(?i)\\b(bearer|basic)\\s+[^\\s\"',]+");
    /** "https://user:password@host" */
    private static final Pattern LOGIN_IN_URL = Pattern.compile("(://)[^/\\s@]+@");
    /** "token=abc", "?key=abc" or "password": "abc" */
    private static final Pattern ASSIGNMENT = Pattern.compile(
            "(?i)([\\w-]*(?:" + NAMES + "|\\bkey|\\bsig)[\\w-]*[\"']?\\s*[=:]\\s*[\"']?)(?!\\(hidden\\))[^\\s\"'&,;}]+");

    private Redactor() {
    }

    static Object hide(Object value) {
        return switch (value) {
            case Map<?, ?> fields -> {
                Map<Object, Object> safe = new LinkedHashMap<>();
                fields.forEach((name, field) -> safe.put(name,
                        SECRET_NAME.matcher(name.toString()).find() ? HIDDEN : hide(field)));
                yield safe;
            }
            case List<?> items -> items.stream().map(Redactor::hide).toList();
            case String text -> hideInText(text);
            case null, default -> value;
        };
    }

    static String hideInText(String text) {
        String safe = SCHEME.matcher(text).replaceAll("$1 " + HIDDEN);
        safe = LOGIN_IN_URL.matcher(safe).replaceAll("$1" + HIDDEN + "@");
        return ASSIGNMENT.matcher(safe).replaceAll("$1" + HIDDEN);
    }
}
