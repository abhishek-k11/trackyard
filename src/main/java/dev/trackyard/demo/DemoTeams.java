package dev.trackyard.demo;

import dev.trackyard.account.Accounts;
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

/** Gives each visitor of the online demo a team with examples, and removes it after a day. */
@Component
public class DemoTeams {

    /** A new guest, and a workflow run that is already moving when they arrive. */
    public record Demo(UUID userId, UUID runId) {
    }

    private static final Logger log = LoggerFactory.getLogger(DemoTeams.class);

    private final Accounts accounts;
    private final Examples examples;
    private final WorkflowRepository workflows;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public DemoTeams(Accounts accounts, Examples examples, WorkflowRepository workflows, JdbcTemplate jdbc,
            TransactionTemplate transaction) {
        this.accounts = accounts;
        this.examples = examples;
        this.workflows = workflows;
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    public Demo create() {
        Accounts.Guest guest = accounts.createGuest();
        Workflow report = examples.addReport(guest.teamId(), "UTC").orElseThrow();
        examples.addBrokenImport(guest.teamId());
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
}
