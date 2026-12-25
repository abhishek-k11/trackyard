package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.worker.JobHandler;
import dev.trackyard.worker.PermanentJobException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Adds up a table, in total and per group. Payload:
 * {@code {"table": "city,amount\nDelhi,120\nPune,80", "groupBy": "city", "sum": "amount"}}.
 * The table is CSV text, or a list of objects such as the answer of a web request.
 *
 * <p>The result has rows, total, average and the groups, largest first.
 */
@Component
public class TableHandler implements JobHandler {

    private static final int MAX_GROUPS = 200;

    private final JsonMapper json;

    public TableHandler(JsonMapper json) {
        this.json = json;
    }

    @Override
    public String type() {
        return "table.summary";
    }

    @Override
    public String examplePayload() {
        return "{\"table\": \"city,amount\\nDelhi,120\\nPune,80\\nDelhi,60\", \"groupBy\": \"city\", \"sum\": \"amount\"}";
    }

    private static final class Group {
        private int rows;
        private BigDecimal total = BigDecimal.ZERO;

        void add(BigDecimal value) {
            rows++;
            total = total.add(value);
        }

        Map<String, Object> toResult(String name) {
            Map<String, Object> result = new LinkedHashMap<>();
            if (name != null) {
                result.put("name", name);
            }
            result.put("rows", rows);
            result.put("total", clean(total));
            result.put("average", clean(total.divide(BigDecimal.valueOf(Math.max(1, rows)), 2, RoundingMode.HALF_UP)));
            return result;
        }
    }

    @Override
    public Object run(Job job, JobLog log) {
        Map<?, ?> payload = json.readValue(job.payload(), Object.class) instanceof Map<?, ?> fields ? fields : Map.of();
        String sum = String.valueOf(payload.get("sum"));
        String groupBy = payload.get("groupBy") instanceof String name && !name.isBlank() ? name.strip() : null;
        List<Map<?, ?>> rows = rows(payload.get("table"));
        log.write("Read " + rows.size() + " rows with the columns " + rows.getFirst().keySet());

        Group all = new Group();
        Map<String, Group> groups = new LinkedHashMap<>();
        for (int i = 0; i < rows.size(); i++) {
            BigDecimal value = number(field(rows.get(i), sum.strip(), i), sum, i);
            all.add(value);
            if (groupBy != null) {
                String name = String.valueOf(field(rows.get(i), groupBy, i));
                groups.computeIfAbsent(name, key -> new Group()).add(value);
            }
        }
        if (groups.size() > MAX_GROUPS) {
            throw new PermanentJobException("The column '" + groupBy + "' has more than " + MAX_GROUPS + " different values");
        }
        log.write("Added up '" + sum.strip() + "'"
                + (groupBy == null ? "" : " for " + groups.size() + " different values of '" + groupBy + "'"));
        Map<String, Object> result = all.toResult(null);
        if (groupBy != null) {
            result.put("groups", groups.entrySet().stream()
                    .sorted(Comparator.comparing((Map.Entry<String, Group> group) -> group.getValue().total).reversed())
                    .map(group -> group.getValue().toResult(group.getKey())).toList());
        }
        return result;
    }

    private static Object field(Map<?, ?> row, String column, int index) {
        if (!row.containsKey(column)) {
            throw new PermanentJobException("Row " + (index + 1) + " has no column '" + column + "'. It has " + row.keySet());
        }
        return row.get(column);
    }

    private static BigDecimal number(Object value, String column, int index) {
        try {
            return new BigDecimal(String.valueOf(value).strip());
        } catch (NumberFormatException e) {
            throw new PermanentJobException(
                    "Row " + (index + 1) + ": '" + value + "' in column '" + column + "' isn't a number");
        }
    }

    /** 120 instead of 120.00 or 1.2E+2. */
    private static BigDecimal clean(BigDecimal number) {
        BigDecimal shortest = number.stripTrailingZeros();
        return shortest.scale() < 0 ? shortest.setScale(0) : shortest;
    }

    private static List<Map<?, ?>> rows(Object table) {
        List<Map<?, ?>> rows = new ArrayList<>();
        if (table instanceof List<?> items) {
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> row)) {
                    throw new PermanentJobException("The table must be a list of objects, or CSV text");
                }
                rows.add(row);
            }
        } else if (table instanceof String text && !text.isBlank()) {
            List<List<String>> lines = parseCsv(text);
            List<String> names = lines.getFirst();
            for (List<String> line : lines.subList(1, lines.size())) {
                Map<String, String> row = new LinkedHashMap<>();
                for (int i = 0; i < Math.min(names.size(), line.size()); i++) {
                    row.put(names.get(i), line.get(i));
                }
                rows.add(row);
            }
        }
        if (rows.isEmpty()) {
            throw new PermanentJobException("The table is empty. The first line of CSV text holds the column names");
        }
        return rows;
    }

    /** Fields may be in quotes, and then hold commas, line breaks and doubled quotes. */
    static List<List<String>> parseCsv(String text) {
        List<List<String>> lines = new ArrayList<>();
        List<String> line = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        String input = text.strip() + "\n";
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (quoted) {
                if (c != '"') {
                    field.append(c);
                } else if (i + 1 < input.length() && input.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else {
                    quoted = false;
                }
            } else if (c == '"' && field.toString().isBlank()) {
                field.setLength(0);
                quoted = true;
            } else if (c == ',' || c == '\n') {
                line.add(field.toString().strip());
                field.setLength(0);
                if (c == '\n') {
                    if (line.size() > 1 || !line.getFirst().isEmpty()) {
                        lines.add(line);
                    }
                    line = new ArrayList<>();
                }
            } else {
                field.append(c);
            }
        }
        if (quoted) {
            throw new PermanentJobException("A quote in the table is never closed");
        }
        return lines;
    }
}
