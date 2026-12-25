package dev.trackyard.job;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Deletes old finished jobs and runs, so the database doesn't grow forever. */
@Component
@ConditionalOnProperty(name = "trackyard.worker.enabled", havingValue = "true", matchIfMissing = true)
public class Cleanup {

    private static final Logger log = LoggerFactory.getLogger(Cleanup.class);
    private static final int BATCH = 1000;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final CleanupProperties settings;

    public Cleanup(JdbcTemplate jdbc, TransactionTemplate transaction, CleanupProperties settings) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.settings = settings;
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.HOURS)
    public void deleteOld() {
        int total = 0;
        int deleted;
        do {
            // Small batches, so the queue never has to wait long
            deleted = deleteJobs() + deleteRuns();
            total += deleted;
        } while (deleted > 0);
        if (total > 0) {
            log.info("Deleted {} old jobs and runs", total);
        }
    }

    private int deleteJobs() {
        return jdbc.update("""
                DELETE FROM jobs WHERE id IN (
                    SELECT id FROM jobs
                    WHERE workflow_run_id IS NULL AND status IN ('COMPLETED', 'DEAD', 'CANCELLED')
                      AND finished_at < now() - ? * interval '1 second'
                    LIMIT ? FOR UPDATE SKIP LOCKED)
                """, settings.keepFinished().toSeconds(), BATCH);
    }

    private int deleteRuns() {
        return transaction.execute(status -> {
            Object[] runs = jdbc.queryForList("""
                    SELECT id::text FROM workflow_runs
                    WHERE status <> 'RUNNING' AND finished_at < now() - ? * interval '1 second'
                    LIMIT ? FOR UPDATE SKIP LOCKED
                    """, String.class, settings.keepFinished().toSeconds(), BATCH / 10).toArray();
            for (Object run : runs) {
                jdbc.update("DELETE FROM jobs WHERE workflow_run_id = ?::uuid", run);
                jdbc.update("DELETE FROM workflow_runs WHERE id = ?::uuid", run);
            }
            return runs.length;
        });
    }
}
