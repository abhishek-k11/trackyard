package dev.trackyard.demo;

import dev.trackyard.workflow.Schedule;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.Step.Position;
import dev.trackyard.workflow.Workflow;
import dev.trackyard.workflow.WorkflowRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Workflows to start from. The steps do real work on a small table of sample orders. */
@Component
public class Examples {

    private static final String ORDERS = """
            order,city,product,amount
            1001,Delhi,Keyboard,2499
            1002,Mumbai,Monitor,11999
            1003,Delhi,Monitor,11999
            1004,Pune,Mouse,799
            1005,Mumbai,Keyboard,2499
            1006,Delhi,Headset,3499
            1007,Bengaluru,Monitor,12499
            1008,Pune,Headset,3299
            1009,Delhi,Mouse,899
            1010,Bengaluru,Keyboard,2599""";

    private final WorkflowRepository workflows;
    private final JsonMapper json;

    public Examples(WorkflowRepository workflows, JsonMapper json) {
        this.workflows = workflows;
        this.json = json;
    }

    /** Orders are added up in two ways at once, and the last step writes a report. Empty if the name is taken. */
    public Optional<Workflow> addReport(UUID teamId, String zone) {
        return workflows.create(teamId, "Sales report", List.of(
                step("Wait for orders", "demo.sleep", Map.of("seconds", 2), 0, 0),
                step("City totals", "table.summary",
                        Map.of("table", ORDERS, "groupBy", "city", "sum", "amount"), 260, -110, "Wait for orders"),
                step("Product totals", "table.summary",
                        Map.of("table", ORDERS, "groupBy", "product", "sum", "amount"), 260, 0, "Wait for orders"),
                // Shows a retry: the first attempt fails, and the second one works
                step("Shaky network", "demo.flaky", Map.of("failures", 1), 260, 110, "Wait for orders"),
                step("Write report", "text.write", Map.of("text", """
                        {{City totals.rows}} orders brought in {{City totals.total}} rupees.
                        Best city: {{City totals.groups.0.name}} with {{City totals.groups.0.total}}.
                        Best product: {{Product totals.groups.0.name}} with {{Product totals.groups.0.total}}."""),
                        520, 0, "City totals", "Product totals", "Shaky network")),
                new Schedule("0 9 * * 1-5", zone));
    }

    /** One wrong row stops one branch, and the other branch still finishes. Empty if the name is taken. */
    public Optional<Workflow> addBrokenImport(UUID teamId) {
        return workflows.create(teamId, "Import with a mistake", List.of(
                step("Read orders", "text.write", Map.of("text", ORDERS.replace("1004,Pune,Mouse,799", "1004,Pune,Mouse,free")),
                        0, 0),
                step("Add up amounts", "table.summary",
                        Map.of("table", "{{Read orders}}", "groupBy", "city", "sum", "amount"), 260, -55, "Read orders"),
                step("Write totals", "text.write", Map.of("text", "Total: {{Add up amounts.total}}"),
                        520, -55, "Add up amounts"),
                step("Write log", "text.write", Map.of("text", "The orders were read."), 260, 55, "Read orders")),
                null);
    }

    private Step step(String name, String type, Map<String, Object> payload, double x, double y, String... dependsOn) {
        return new Step(name, type, json.readTree(json.writeValueAsString(payload)), List.of(dependsOn), 4,
                new Position(x, y));
    }
}
