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

    /** Empty if the name is already taken. */
    public Optional<Workflow> create(UUID teamId, String name, List<Step> steps) {
        return jdbc.query("""
                INSERT INTO workflows (team_id, name, steps) VALUES (?, ?, ?::jsonb)
                ON CONFLICT (team_id, name) DO NOTHING
                RETURNING *
                """, this::toWorkflow, teamId, name, json.writeValueAsString(steps)).stream().findFirst();
    }

    /**
     * Replaces a workflow. Runs that already started keep their old steps.
     *
     * @throws org.springframework.dao.DuplicateKeyException if another workflow has this name
     */
    public Optional<Workflow> update(UUID teamId, UUID id, String name, List<Step> steps) {
        return jdbc.query(
                "UPDATE workflows SET name = ?, steps = ?::jsonb WHERE id = ? AND team_id = ? RETURNING *",
                this::toWorkflow, name, json.writeValueAsString(steps), id, teamId).stream().findFirst();
    }

    public Optional<Workflow> find(UUID teamId, UUID id) {
        return jdbc.query("SELECT * FROM workflows WHERE id = ? AND team_id = ?", this::toWorkflow, id, teamId)
                .stream().findFirst();
    }

    public List<Workflow> list(UUID teamId) {
        return jdbc.query("SELECT * FROM workflows WHERE team_id = ? ORDER BY name LIMIT 200", this::toWorkflow, teamId);
    }

    /**
     * Adds one job per step, all or nothing. Every step starts as BLOCKED, and
     * updateRun then releases the ones that wait for nothing.
     */
    public UUID start(UUID teamId, Workflow workflow) {
        UUID started = transaction.execute(status -> {
            UUID runId = jdbc.queryForObject(
                    "INSERT INTO workflow_runs (workflow_id) VALUES (?) RETURNING id", UUID.class, workflow.id());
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
        });
        news.ready(teamId);
        return started;
    }

    public Optional<WorkflowRun> findRun(UUID teamId, UUID runId) {
        List<StepRun> steps = jdbc.query("""
                SELECT job.*, ARRAY(
                    SELECT parent.step_name
                    FROM job_dependencies d JOIN jobs parent ON parent.id = d.depends_on
                    WHERE d.job_id = job.id
                    ORDER BY parent.step_name) AS parents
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

    private Workflow toWorkflow(ResultSet rs, int row) throws SQLException {
        return new Workflow(
                rs.getObject("id", UUID.class),
                rs.getString("name"),
                List.of(json.readValue(rs.getString("steps"), Step[].class)),
                instant(rs, "created_at"));
    }

    private static WorkflowRun toRun(ResultSet rs, List<StepRun> steps) throws SQLException {
        return new WorkflowRun(
                rs.getObject("id", UUID.class),
                rs.getObject("workflow_id", UUID.class),
                WorkflowRun.Status.valueOf(rs.getString("status")),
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
                rs.getString("last_error"),
                List.of((String[]) rs.getArray("parents").getArray()),
                instant(rs, "started_at"),
                instant(rs, "finished_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp value = rs.getTimestamp(column);
        return value == null ? null : value.toInstant();
    }
}
