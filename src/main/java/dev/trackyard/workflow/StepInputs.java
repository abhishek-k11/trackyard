package dev.trackyard.workflow;

import dev.trackyard.job.Job;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Puts results of earlier steps into the payload of a later one. A payload can
 * say {@code {{Fetch data}}} for the whole result of that step, or
 * {@code {{Fetch data.rows}}} for one field of it.
 */
@Component
public class StepInputs {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{\\{(.+?)}}");

    private final JdbcTemplate jdbc;
    private final JsonMapper json;

    public StepInputs(JdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** @throws IllegalArgumentException if a result doesn't have the field */
    public Job fill(Job job) {
        if (job.workflowRunId() == null || !job.payload().contains("{{")) {
            return job;
        }
        Map<String, Object> results = new HashMap<>();
        jdbc.query("""
                SELECT step_name, coalesce(result, 'null') AS result FROM jobs
                WHERE workflow_run_id = ? AND status = 'COMPLETED'
                """, (rs, row) -> results.put(
                        rs.getString("step_name"), json.readValue(rs.getString("result"), Object.class)),
                job.workflowRunId());
        Object filled = fill(json.readValue(job.payload(), Object.class), results);
        return job.withPayload(json.writeValueAsString(filled));
    }

    private Object fill(Object value, Map<String, Object> results) {
        return switch (value) {
            case Map<?, ?> fields -> {
                Map<Object, Object> filled = new LinkedHashMap<>();
                fields.forEach((name, field) -> filled.put(name, fill(field, results)));
                yield filled;
            }
            case List<?> items -> items.stream().map(item -> fill(item, results)).toList();
            case String text -> fillText(text, results);
            case null, default -> value;
        };
    }

    private Object fillText(String text, Map<String, Object> results) {
        Matcher matcher = PLACEHOLDER.matcher(text);
        if (matcher.matches() && !matcher.group(1).contains("{{")) {
            return find(matcher.group(1), results); // nothing around it, so a number stays a number
        }
        return PLACEHOLDER.matcher(text).replaceAll(match -> {
            Object found = find(match.group(1), results);
            return Matcher.quoteReplacement(found instanceof String s ? s : json.writeValueAsString(found));
        });
    }

    private static Object find(String placeholder, Map<String, Object> results) {
        String wanted = placeholder.strip();
        String step = stepIn(wanted, results.keySet())
                .orElseThrow(() -> new IllegalArgumentException("No earlier step has a result for {{" + wanted + "}}"));
        Object value = results.get(step);
        if (wanted.equals(step)) {
            return value;
        }
        for (String field : wanted.substring(step.length() + 1).split("\\.")) {
            if (value instanceof Map<?, ?> fields && fields.containsKey(field)) {
                value = fields.get(field);
            } else if (value instanceof List<?> items && field.matches("\\d{1,6}")
                    && Integer.parseInt(field) < items.size()) {
                value = items.get(Integer.parseInt(field));
            } else {
                throw new IllegalArgumentException(
                        "The result of '" + step + "' has no '" + field + "', which {{" + wanted + "}} asks for");
            }
        }
        return value;
    }

    /** The placeholders in a payload, for checking a workflow before it is saved. */
    static Set<String> placeholders(String payload) {
        Set<String> found = new LinkedHashSet<>();
        PLACEHOLDER.matcher(payload).results().forEach(match -> found.add(match.group(1).strip()));
        return found;
    }

    /** Which step a placeholder means. Step names may contain dots, so the longest match wins. */
    static Optional<String> stepIn(String placeholder, Set<String> names) {
        return names.stream()
                .filter(name -> placeholder.equals(name) || placeholder.startsWith(name + "."))
                .max(Comparator.comparingInt(String::length));
    }
}
