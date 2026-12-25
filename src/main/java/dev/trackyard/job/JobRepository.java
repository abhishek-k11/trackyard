package dev.trackyard.job;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.IntSupplier;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The queue itself. It uses plain SQL because the locking matters here.
 *
 * <p>Everything the API calls takes the team and never reaches other teams' jobs.
 * Workers serve all teams, so their methods don't.
 *
 * <p>All times come from the database clock, so workers on machines with
 * slightly different clocks still agree.
 */
@Repository
public class JobRepository {

    private static final int MAX_ERROR_LENGTH = 4000;

    /**
     * True only for the exact run that a worker claimed. If the job was taken
     * away and started again, even by the same worker, the attempt number has
     * changed and the old run can no longer touch it.
     */
    private static final String STILL_MINE =
            " WHERE id = ? AND status = 'RUNNING' AND locked_by = ? AND attempts = ?";

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JobNews news;

    public JobRepository(JdbcTemplate jdbc, TransactionTemplate transaction, JobNews news) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.news = news;
    }

    public record AddResult(Job job, boolean created) {
    }

    /** Adds a job, or returns the existing one if its idempotency key was already used. */
    public AddResult add(UUID teamId, NewJob job) {
        List<Job> added = jdbc.query("""
                INSERT INTO jobs (team_id, type, payload, priority, max_attempts, run_at, idempotency_key)
                VALUES (?, ?, ?::jsonb, ?, ?, coalesce(?::timestamptz, now()), ?)
                ON CONFLICT (team_id, idempotency_key) DO NOTHING
                RETURNING *
                """, JobRepository::toJob,
                teamId, job.type(), job.payload(), job.priority(), job.maxAttempts(),
                job.runAt() == null ? null : Timestamp.from(job.runAt()), job.idempotencyKey());
        if (!added.isEmpty()) {
            news.ready(teamId);
            return new AddResult(added.getFirst(), true);
        }
        Job existing = jdbc.query("SELECT * FROM jobs WHERE team_id = ? AND idempotency_key = ?",
                JobRepository::toJob, teamId, job.idempotencyKey()).getFirst();
        return new AddResult(existing, false);
    }

    /**
     * Takes up to {@code limit} waiting jobs for this worker.
     *
     * <p>FOR UPDATE locks the chosen rows, and SKIP LOCKED makes other workers
     * step over them instead of waiting. That is what stops two workers from
     * taking the same job.
     *
     * <p>MATERIALIZED makes PostgreSQL choose the jobs only once. With a plain
     * subquery it is free to repeat the choice while it updates, and then a
     * worker sometimes got more jobs than it has room for.
     */
    public List<Job> claim(String workerId, int limit) {
        List<Job> claimed = jdbc.query("""
                WITH chosen AS MATERIALIZED (
                    SELECT id FROM jobs
                    WHERE status = 'PENDING' AND run_at <= now()
                    ORDER BY priority DESC, run_at
                    LIMIT ?
                    FOR UPDATE SKIP LOCKED)
                UPDATE jobs
                SET status = 'RUNNING', attempts = attempts + 1, locked_by = ?,
                    heartbeat_at = now(), started_at = now()
                FROM chosen
                WHERE jobs.id = chosen.id
                RETURNING jobs.*
                """, JobRepository::toJob, limit, workerId);
        claimed.forEach(job -> news.changed(job.teamId()));
        return claimed;
    }

    /** Says "still working on it". Returns false if the job is no longer ours. */
    public boolean heartbeat(Job job) {
        return jdbc.update("UPDATE jobs SET heartbeat_at = now()" + STILL_MINE,
                job.id(), job.lockedBy(), job.attempts()) == 1;
    }

    /** @param result what the job returned, as JSON */
    public boolean complete(Job job, String result) {
        return finish(job, () -> jdbc.update("""
                UPDATE jobs
                SET status = 'COMPLETED', finished_at = now(), locked_by = NULL,
                    heartbeat_at = NULL, last_error = NULL, result = ?::jsonb
                """ + STILL_MINE, result, job.id(), job.lockedBy(), job.attempts()));
    }

    /** Queues the job to run again after the delay. */
    public boolean retryLater(Job job, String error, Duration delay) {
        boolean saved = jdbc.update("""
                UPDATE jobs
                SET status = 'PENDING', run_at = now() + ? * interval '1 millisecond',
                    locked_by = NULL, heartbeat_at = NULL, last_error = ?
                """ + STILL_MINE,
                delay.toMillis(), clean(error), job.id(), job.lockedBy(), job.attempts()) == 1;
        news.changed(job.teamId());
        return saved;
    }

    /** Gives up on the job and moves it to the dead-letter list. */
    public boolean bury(Job job, String error) {
        return finish(job, () -> jdbc.update("""
                UPDATE jobs
                SET status = 'DEAD', finished_at = now(), locked_by = NULL,
                    heartbeat_at = NULL, last_error = ?
                """ + STILL_MINE, clean(error), job.id(), job.lockedBy(), job.attempts()));
    }

    /**
     * Saves a final result. For a workflow step, the steps after it are updated
     * in the same transaction, so a crash can't leave a run half updated.
     */
    private boolean finish(Job job, IntSupplier save) {
        if (job.workflowRunId() == null) {
            boolean saved = save.getAsInt() == 1;
            news.changed(job.teamId());
            return saved;
        }
        boolean saved = transaction.execute(status -> {
            lockRun(job.workflowRunId());
            boolean updated = save.getAsInt() == 1;
            if (updated) {
                updateRun(job.workflowRunId());
            }
            return updated;
        });
        news.ready(job.teamId()); // the next step may be able to start
        return saved;
    }

    /**
     * Works out what a workflow run should do next, from the state of its steps:
     * which steps can start, which never will, and whether the run is over.
     *
     * <p>Call it inside a transaction, after lockRun.
     */
    public void updateRun(UUID runId) {
        jdbc.update("""
                WITH RECURSIVE after_dead AS (
                    SELECT d.job_id
                    FROM job_dependencies d JOIN jobs parent ON parent.id = d.depends_on
                    WHERE parent.workflow_run_id = ? AND parent.status = 'DEAD'
                    UNION
                    SELECT d.job_id
                    FROM job_dependencies d JOIN after_dead ON after_dead.job_id = d.depends_on)
                UPDATE jobs
                SET run_at = now(), status = CASE
                    WHEN id IN (SELECT job_id FROM after_dead) THEN 'CANCELLED'
                    WHEN EXISTS (
                        SELECT 1 FROM job_dependencies d JOIN jobs parent ON parent.id = d.depends_on
                        WHERE d.job_id = jobs.id AND parent.status <> 'COMPLETED') THEN 'BLOCKED'
                    ELSE 'PENDING' END
                WHERE workflow_run_id = ? AND status IN ('BLOCKED', 'CANCELLED')
                """, runId, runId);
        // When the run fails, its team's alerts are added as jobs in the same transaction, so a crash can't lose them
        jdbc.update("""
                WITH changed AS (
                    UPDATE workflow_runs run
                    SET status = steps.status, finished_at = CASE WHEN steps.status <> 'RUNNING' THEN now() END
                    FROM (SELECT CASE
                              WHEN bool_or(status IN ('BLOCKED', 'PENDING', 'RUNNING')) THEN 'RUNNING'
                              WHEN bool_or(status = 'DEAD') THEN 'FAILED'
                              ELSE 'COMPLETED' END AS status
                          FROM jobs WHERE workflow_run_id = ?) steps
                    WHERE run.id = ? AND run.status <> steps.status
                    RETURNING run.*)
                INSERT INTO jobs (team_id, type, payload)
                SELECT t.id, 'alert.send', jsonb_build_object('to', place.name, 'runId', changed.id)
                FROM changed JOIN workflows w ON w.id = changed.workflow_id JOIN teams t ON t.id = w.team_id
                    CROSS JOIN LATERAL (VALUES ('email', t.alert_emails), ('slack', t.alert_slack_url)) place (name, address)
                WHERE changed.status = 'FAILED' AND place.address IS NOT NULL
                """, runId, runId);
    }

    /**
     * Makes everyone who changes this run take turns. Without that, two parents
     * that finish at the same moment could each think the other is still running,
     * and the step after them would never start.
     *
     * <p>Always lock the run before its jobs. A fixed order means two
     * transactions can never wait for each other.
     */
    public void lockRun(UUID runId) {
        jdbc.queryForList("SELECT id FROM workflow_runs WHERE id = ? FOR UPDATE", runId);
    }

    /** Hands a job back because this worker is shutting down. It doesn't count as an attempt. */
    public boolean release(Job job) {
        boolean saved = jdbc.update("""
                UPDATE jobs
                SET status = 'PENDING', attempts = attempts - 1, run_at = now(),
                    locked_by = NULL, heartbeat_at = NULL
                """ + STILL_MINE, job.id(), job.lockedBy(), job.attempts()) == 1;
        news.ready(job.teamId());
        return saved;
    }

    /**
     * Takes jobs back from workers that stopped sending heartbeats. The lost run
     * counts as an attempt, so a job that keeps crashing its worker ends up DEAD
     * instead of crashing workers forever.
     */
    public List<Job> recoverAbandoned(Duration silentFor) {
        List<Job> recovered = transaction.execute(status -> {
            List<Job> taken = takeBackAbandoned(silentFor);
            taken.stream()
                    .filter(job -> job.status() == JobStatus.DEAD)
                    .map(Job::workflowRunId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .forEach(this::updateRun);
            return taken;
        });
        recovered.forEach(job -> news.ready(job.teamId()));
        return recovered;
    }

    private List<Job> takeBackAbandoned(Duration silentFor) {
        // Runs that someone else is changing right now are left for the next round
        String[] runs = jdbc.queryForList("""
                SELECT id::text FROM workflow_runs
                WHERE id IN (
                    SELECT workflow_run_id FROM jobs
                    WHERE status = 'RUNNING' AND heartbeat_at < now() - ? * interval '1 millisecond')
                FOR UPDATE SKIP LOCKED
                """, String.class, silentFor.toMillis()).toArray(String[]::new);
        return jdbc.query("""
                UPDATE jobs
                SET status = CASE WHEN attempts >= max_attempts THEN 'DEAD' ELSE 'PENDING' END,
                    finished_at = CASE WHEN attempts >= max_attempts THEN now() END,
                    run_at = now(),
                    last_error = 'Worker ' || locked_by || ' stopped responding',
                    locked_by = NULL, heartbeat_at = NULL
                WHERE id IN (
                    SELECT id FROM jobs
                    WHERE status = 'RUNNING' AND heartbeat_at < now() - ? * interval '1 millisecond'
                      AND (workflow_run_id IS NULL OR workflow_run_id = ANY (?::uuid[]))
                    FOR UPDATE SKIP LOCKED)
                RETURNING *
                """, JobRepository::toJob, silentFor.toMillis(), "{" + String.join(",", runs) + "}");
    }

    /**
     * Gives a dead job a fresh set of attempts. Empty if the job isn't dead. In
     * a workflow, this also brings back the steps that were cancelled after it.
     */
    public Optional<Job> revive(UUID teamId, UUID id) {
        Optional<Job> revived = transaction.execute(status -> {
            find(teamId, id).map(Job::workflowRunId).ifPresent(this::lockRun);
            Optional<Job> reset = resetDead(teamId, id);
            reset.map(Job::workflowRunId).ifPresent(this::updateRun);
            return reset;
        });
        news.ready(teamId);
        return revived;
    }

    private Optional<Job> resetDead(UUID teamId, UUID id) {
        return jdbc.query("""
                UPDATE jobs
                SET status = 'PENDING', attempts = 0, run_at = now(), finished_at = NULL
                WHERE id = ? AND team_id = ? AND status = 'DEAD'
                RETURNING *
                """, JobRepository::toJob, id, teamId).stream().findFirst();
    }

    /**
     * Stops a job that isn't finished. If it is running, its worker notices at
     * the next heartbeat. Empty if there is nothing to cancel, or if the job is
     * a workflow step, because then the whole run has to be cancelled.
     */
    public Optional<Job> cancel(UUID teamId, UUID id) {
        Optional<Job> cancelled = jdbc.query("""
                UPDATE jobs
                SET status = 'CANCELLED', finished_at = now(), locked_by = NULL, heartbeat_at = NULL
                WHERE id = ? AND team_id = ? AND workflow_run_id IS NULL AND status IN ('PENDING', 'RUNNING')
                RETURNING *
                """, JobRepository::toJob, id, teamId).stream().findFirst();
        news.changed(teamId);
        return cancelled;
    }

    public Optional<Job> find(UUID teamId, UUID id) {
        return jdbc.query("SELECT * FROM jobs WHERE id = ? AND team_id = ?", JobRepository::toJob, id, teamId)
                .stream().findFirst();
    }

    /** Newest jobs first, without their results, which can be large. A null filter matches everything. */
    public List<Job> list(UUID teamId, JobStatus status, String type, int limit) {
        String statusName = status == null ? null : status.name();
        return jdbc.query("""
                SELECT *, NULL AS no_result FROM jobs
                WHERE team_id = ? AND (?::text IS NULL OR status = ?) AND (?::text IS NULL OR type = ?)
                ORDER BY created_at DESC
                LIMIT ?
                """, (rs, row) -> toJob(rs, "no_result"), teamId, statusName, statusName, type, type, limit);
    }

    public Map<JobStatus, Long> countByStatus(UUID teamId) {
        Map<JobStatus, Long> counts = new EnumMap<>(JobStatus.class);
        for (JobStatus status : JobStatus.values()) {
            counts.put(status, 0L);
        }
        jdbc.query("SELECT status, count(*) AS total FROM jobs WHERE team_id = ? GROUP BY status",
                (rs, row) -> counts.put(JobStatus.valueOf(rs.getString("status")), rs.getLong("total")), teamId);
        return counts;
    }

    /** PostgreSQL text can't hold a zero character, and one must not stop a failure being saved. */
    private static String clean(String error) {
        String text = error.replace("\0", "");
        return text.length() <= MAX_ERROR_LENGTH ? text : text.substring(0, MAX_ERROR_LENGTH);
    }

    private static Job toJob(ResultSet rs, int row) throws SQLException {
        return toJob(rs, "result");
    }

    private static Job toJob(ResultSet rs, String resultColumn) throws SQLException {
        return new Job(
                rs.getObject("id", UUID.class),
                rs.getString("type"),
                rs.getString("payload"),
                JobStatus.valueOf(rs.getString("status")),
                rs.getInt("priority"),
                rs.getInt("attempts"),
                rs.getInt("max_attempts"),
                instant(rs, "run_at"),
                rs.getString("idempotency_key"),
                rs.getString("locked_by"),
                rs.getString(resultColumn),
                rs.getString("last_error"),
                instant(rs, "created_at"),
                instant(rs, "started_at"),
                instant(rs, "finished_at"),
                rs.getObject("workflow_run_id", UUID.class),
                rs.getString("step_name"),
                rs.getObject("team_id", UUID.class));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
