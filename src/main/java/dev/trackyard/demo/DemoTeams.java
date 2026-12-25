package dev.trackyard.demo;

import dev.trackyard.account.Accounts;
import dev.trackyard.workflow.Schedule;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.Step.Position;
import dev.trackyard.workflow.Workflow;
import dev.trackyard.workflow.WorkflowRepository;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Gives each visitor of the online demo a team with examples, and removes it after a day. */
@Component
public class DemoTeams {

    /** A new guest, and a workflow run that is already moving when they arrive. */
    public record Demo(UUID userId, UUID runId) {
    }

    private static final Logger log = LoggerFactory.getLogger(DemoTeams.class);

    private final Accounts accounts;
    private final WorkflowRepository workflows;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JsonMapper json;

    public DemoTeams(Accounts accounts, WorkflowRepository workflows, JdbcTemplate jdbc,
            TransactionTemplate transaction, JsonMapper json) {
        this.accounts = accounts;
        this.workflows = workflows;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.json = json;
    }

    public Demo create() {
        Accounts.Guest guest = accounts.createGuest();
        Workflow report = workflows.create(guest.teamId(), "Daily report", List.of(
                step("Fetch data", "demo.sleep", "{\"seconds\": 3, \"result\": {\"rows\": 1200}}", 4, 0, 0),
                sleep("Clean rows", 5, 260, -55, "Fetch data"),
                // Fails once, so visitors see a retry
                step("Build charts", "demo.flaky", "{\"failures\": 1}", 4, 260, 55, "Fetch data"),
                // Uses the result of the first step
                step("Send email", "demo.sleep", """
                        {"seconds": 2, "result": "Sent a report about {{Fetch data.rows}} rows"}""",
                        4, 520, 0, "Clean rows", "Build charts")),
                new Schedule("0 9 * * 1-5", "UTC")).orElseThrow();
        workflows.create(guest.teamId(), "Import that fails", List.of(
                sleep("Download file", 2, 0, 0),
                step("Read file", "demo.flaky", "{\"failures\": 9}", 1, 260, -55, "Download file"),
                sleep("Save rows", 2, 520, -55, "Read file"),
                sleep("Write log", 2, 260, 55, "Download file")), null);
        return new Demo(guest.userId(), workflows.start(guest.teamId(), report));
    }

    /** Every process does this. That's harmless, because deleting twice changes nothing. */
    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void deleteOld() {
        List<UUID> old = jdbc.queryForList(
                "SELECT id FROM teams WHERE is_demo AND created_at < now() - interval '1 day'", UUID.class);
        old.forEach(this::delete);
        if (!old.isEmpty()) {
            log.info("Deleted {} demo teams", old.size());
        }
    }

    private void delete(UUID teamId) {
        transaction.executeWithoutResult(status -> {
            // In this order, because later tables are referenced by earlier ones
            jdbc.update("DELETE FROM jobs WHERE team_id = ?", teamId);
            jdbc.update("""
                    DELETE FROM workflow_runs WHERE workflow_id IN (SELECT id FROM workflows WHERE team_id = ?)
                    """, teamId);
            for (String table : List.of("workflows", "api_keys", "invites", "users")) {
                jdbc.update("DELETE FROM " + table + " WHERE team_id = ?", teamId);
            }
            jdbc.update("DELETE FROM teams WHERE id = ?", teamId);
        });
    }

    private Step sleep(String name, int seconds, double x, double y, String... dependsOn) {
        return step(name, "demo.sleep", "{\"seconds\": " + seconds + "}", 4, x, y, dependsOn);
    }

    private Step step(String name, String type, String payload, int attempts, double x, double y, String... dependsOn) {
        return new Step(name, type, json.readTree(payload), List.of(dependsOn), attempts, new Position(x, y));
    }
}
