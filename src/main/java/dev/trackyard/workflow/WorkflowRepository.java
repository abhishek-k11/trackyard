package dev.trackyard.workflow;

import dev.trackyard.job.JobNews;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.JobStatus;
import dev.trackyard.workflow.WorkflowRun.StepRun;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Saves workflows and starts runs of them. JobRepository moves a run forward from there. */
@Repository
public class WorkflowRepository {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final JobRepository jobs;
    private final JobNews news;
    private final JsonMapper json;

    public WorkflowRepository(
            JdbcTemplate jdbc, TransactionTemplate transaction, JobRepository jobs, JobNews news, JsonMapper json) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.jobs = jobs;
        this.news = news;
        this.json = json;
    }

    /** Empty if the name is already taken. The schedule may be null. */
    public Optional<Workflow> create(UUID teamId, String name, List<Step> steps, Schedule schedule) {
        return jdbc.query("""
                INSERT INTO workflows (team_id, name, steps, schedule_cron, schedule_zone, next_run_at)
                VALUES (?, ?, ?::jsonb, ?, ?, ?)
                ON CONFLICT (team_id, name) DO NOTHING
                RETURNING *
                """, this::toWorkflow, teamId, name, json.writeValueAsString(steps),
                cron(schedule), zone(schedule), next(schedule)).stream().findFirst();
    }

    /**
     * Replaces a workflow. Runs that already started keep their old steps.
     *
     * @throws org.springframework.dao.DuplicateKeyException if another workflow has this name
     */
    public Optional<Workflow> update(UUID teamId, UUID id, String name, List<Step> steps, Schedule schedule) {
        return jdbc.query("""
                UPDATE workflows
                SET name = ?, steps = ?::jsonb, schedule_cron = ?, schedule_zone = ?, next_run_at = ?
                WHERE id = ? AND team_id = ?
                RETURNING *
                """, this::toWorkflow, name, json.writeValueAsString(steps),
                cron(schedule), zone(schedule), next(schedule), id, teamId).stream().findFirst();
    }

    /** Deletes a workflow with all its runs, also ones that are still going. */
    public boolean delete(UUID teamId, UUID id) {
        boolean deleted = transaction.execute(status -> {
            // Stops new runs from starting while the old ones are deleted
            if (jdbc.queryForList("SELECT id FROM workflows WHERE id = ? AND team_id = ? FOR UPDATE", id, teamId)
                    .isEmpty()) {
                return false;
            }
            jdbc.queryForList("SELECT id FROM workflow_runs WHERE workflow_id = ? ORDER BY id FOR UPDATE", id);
            jdbc.update("""
                    DELETE FROM jobs WHERE workflow_run_id IN (SELECT id FROM workflow_runs WHERE workflow_id = ?)
                    """, id);
            jdbc.update("DELETE FROM workflow_runs WHERE workflow_id = ?", id);
            return jdbc.update("DELETE FROM workflows WHERE id = ?", id) == 1;
        });
        news.changed(teamId);
        return deleted;
    }

    public Optional<Workflow> find(UUID teamId, UUID id) {
        return jdbc.query("SELECT * FROM workflows WHERE id = ? AND team_id = ?", this::toWorkflow, id, teamId)
                .stream().findFirst();
    }

    public List<Workflow> list(UUID teamId) {
        return jdbc.query("SELECT * FROM workflows WHERE team_id = ? ORDER BY name LIMIT 200", this::toWorkflow, teamId);
    }

    public UUID start(UUID teamId, Workflow workflow) {
        UUID runId = transaction.execute(status -> addRun(teamId, workflow, false));
        news.ready(teamId);
        return runId;
    }

    /**
     * Starts one workflow whose time has come, and works out its next time in
     * the same transaction. So each time counts once, even if a worker crashes
     * here. Times that passed while no worker was running count as one.
     *
     * <p>It is skipped while its last run is still going, so slow runs don't
     * pile up. Demo teams stop before they reach the limit for jobs.
     *
     * @return false if nothing is due
     */
    public boolean startNextDue() {
        List<UUID> team = transaction.execute(status -> jdbc.query("""
                SELECT * FROM workflows WHERE next_run_at <= now()
                ORDER BY next_run_at LIMIT 1 FOR UPDATE SKIP LOCKED
                """, (rs, row) -> {
                    UUID teamId = rs.getObject("team_id", UUID.class);
                    startScheduled(teamId, toWorkflow(rs, row));
                    return teamId;
                }));
        team.forEach(news::ready);
        return !team.isEmpty();
    }

    private void startScheduled(UUID teamId, Workflow workflow) {
        jdbc.update("UPDATE workflows SET next_run_at = ? WHERE id = ?", next(workflow.schedule()), workflow.id());
        boolean skip = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM workflow_runs WHERE workflow_id = ? AND status = 'RUNNING')
                    OR (SELECT is_demo AND (SELECT count(*) FROM jobs WHERE team_id = teams.id) > 400
                        FROM teams WHERE id = ?)
                """, Boolean.class, workflow.id(), teamId);
        if (!skip) {
            addRun(teamId, workflow, true);
        }
    }

    /**
     * Adds one job per step. Every step starts as BLOCKED, and updateRun then
     * releases the ones that wait for nothing. Call it inside a transaction.
     */
    private UUID addRun(UUID teamId, Workflow workflow, boolean scheduled) {
        UUID runId = jdbc.queryForObject(
                "INSERT INTO workflow_runs (workflow_id, scheduled) VALUES (?, ?) RETURNING id",
                UUID.class, workflow.id(), scheduled);
        for (Step step : workflow.steps()) {
            jdbc.update("""
                    INSERT INTO jobs (team_id, workflow_run_id, step_name, type, payload, max_attempts, status)
                    VALUES (?, ?, ?, ?, ?::jsonb, ?, 'BLOCKED')
                    """, teamId, runId, step.name(), step.type(), step.payloadJson(), step.maxAttempts());
        }
        for (Step step : workflow.steps()) {
            for (String parent : step.dependsOn()) {
                jdbc.update("""
                        INSERT INTO job_dependencies (job_id, depends_on)
                        SELECT child.id, parent.id
                        FROM jobs child JOIN jobs parent USING (workflow_run_id)
                        WHERE workflow_run_id = ? AND child.step_name = ? AND parent.step_name = ?
                        """, runId, step.name(), parent);
            }
        }
        jobs.updateRun(runId);
        return runId;
    }

    /** Stops a run. Steps that are running now are stopped at their worker's next heartbeat. */
    public boolean cancelRun(UUID teamId, UUID runId) {
        boolean cancelled = transaction.execute(status -> {
            jobs.lockRun(runId);
            boolean updated = jdbc.update("""
                    UPDATE workflow_runs run SET status = 'CANCELLED', finished_at = now()
                    FROM workflows w
                    WHERE run.id = ? AND run.status = 'RUNNING' AND w.id = run.workflow_id AND w.team_id = ?
                    """, runId, teamId) == 1;
            if (updated) {
                jdbc.update("""
                        UPDATE jobs
                        SET status = 'CANCELLED', finished_at = now(), locked_by = NULL, heartbeat_at = NULL
                        WHERE workflow_run_id = ? AND status IN ('BLOCKED', 'PENDING', 'RUNNING')
                        """, runId);
            }
            return updated;
        });
        news.changed(teamId);
        return cancelled;
    }

    public Optional<WorkflowRun> findRun(UUID teamId, UUID runId) {
        List<StepRun> steps = jdbc.query("""
                SELECT job.*, ARRAY(
                    SELECT parent.step_name
                    FROM job_dependencies d JOIN jobs parent ON parent.id = d.depends_on
                    WHERE d.job_id = job.id
                    ORDER BY parent.step_name) AS parents,
                    CASE WHEN status = 'RUNNING' THEN (
                        SELECT line FROM job_logs WHERE job_id = job.id ORDER BY id DESC LIMIT 1) END AS now
                FROM jobs job
                WHERE workflow_run_id = ? AND team_id = ?
                ORDER BY started_at NULLS LAST, step_name
                """, WorkflowRepository::toStepRun, runId, teamId);
        return jdbc.query("""
                SELECT run.* FROM workflow_runs run JOIN workflows w ON w.id = run.workflow_id
                WHERE run.id = ? AND w.team_id = ?
                """, (rs, row) -> toRun(rs, steps), runId, teamId)
                .stream().findFirst();
    }

    /** Newest runs first, without their steps. */
    public List<WorkflowRun> listRuns(UUID teamId, UUID workflowId) {
        return jdbc.query("""
                SELECT run.* FROM workflow_runs run JOIN workflows w ON w.id = run.workflow_id
                WHERE w.id = ? AND w.team_id = ?
                ORDER BY run.created_at DESC LIMIT 50
                """, (rs, row) -> toRun(rs, List.of()), workflowId, teamId);
    }

    /** The newest runs of each workflow, newest first and without steps. */
    public List<WorkflowRun> listLatestRuns(UUID teamId, int perWorkflow) {
        return jdbc.query("""
                SELECT latest.* FROM workflows w CROSS JOIN LATERAL (
                    SELECT * FROM workflow_runs WHERE workflow_id = w.id ORDER BY created_at DESC LIMIT ?) latest
                WHERE w.team_id = ?
                ORDER BY latest.created_at DESC
                """, (rs, row) -> toRun(rs, List.of()), perWorkflow, teamId);
    }

    private static String cron(Schedule schedule) {
        return schedule == null ? null : schedule.cron().strip();
    }

    private static String zone(Schedule schedule) {
        return schedule == null ? null : schedule.zone();
    }

    private static Timestamp next(Schedule schedule) {
        Instant next = schedule == null ? null : schedule.nextAfter(Instant.now());
        return next == null ? null : Timestamp.from(next);
    }

    private Workflow toWorkflow(ResultSet rs, int row) throws SQLException {
        String cron = rs.getString("schedule_cron");
        return new Workflow(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                List.of(json.readValue(rs.getString("steps"), Step[].class)),
                cron == null ? null : new Schedule(cron, rs.getString("schedule_zone")),
                instant(rs, "next_run_at"),
                instant(rs, "created_at"));
    }

    private static WorkflowRun toRun(ResultSet rs, List<StepRun> steps) throws SQLException {
        return new WorkflowRun(
                rs.getObject("id", UUID.class),
                rs.getObject("workflow_id", UUID.class),
                WorkflowRun.Status.valueOf(rs.getString("status")),
                rs.getBoolean("scheduled"),
                instant(rs, "created_at"),
                instant(rs, "finished_at"),
                steps);
    }

    private static StepRun toStepRun(ResultSet rs, int row) throws SQLException {
        return new StepRun(
                rs.getObject("id", UUID.class),
                rs.getString("step_name"),
                rs.getString("type"),
                JobStatus.valueOf(rs.getString("status")),
                rs.getInt("attempts"),
                rs.getString("result"),
                rs.getString("last_error"),
                rs.getString("now"),
                List.of((String[]) rs.getArray("parents").getArray()),
                instant(rs, "started_at"),
                instant(rs, "finished_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
