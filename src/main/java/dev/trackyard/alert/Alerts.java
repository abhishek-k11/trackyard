package dev.trackyard.alert;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.NewJob;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Who hears about failed workflows, and what happened in a failed run.
 *
 * <p>An alert is an ordinary job. JobRepository.updateRun adds it in the same
 * transaction that marks the run as failed, so none gets lost in a crash, and it
 * is tried again when Slack or the email server doesn't answer.
 */
@Repository
public class Alerts {

    /** Both can be null. */
    public record Settings(String emails, String slackUrl) {
    }

    public record FailedStep(String name, String error) {
    }

    public record FailedRun(UUID id, String workflow, String team, List<FailedStep> steps) {
    }

    private final JdbcTemplate jdbc;
    private final JobRepository jobs;

    public Alerts(JdbcTemplate jdbc, JobRepository jobs) {
        this.jdbc = jdbc;
        this.jobs = jobs;
    }

    public Settings settings(UUID teamId) {
        return jdbc.queryForObject("SELECT alert_emails, alert_slack_url FROM teams WHERE id = ?",
                (rs, row) -> new Settings(rs.getString("alert_emails"), rs.getString("alert_slack_url")), teamId);
    }

    public void save(UUID teamId, Settings settings) {
        jdbc.update("UPDATE teams SET alert_emails = ?, alert_slack_url = ? WHERE id = ?",
                settings.emails(), settings.slackUrl(), teamId);
    }

    /** Adds one job for each place that is set. They run only once, so a mistake shows at once. */
    public List<Job> sendTest(UUID teamId) {
        Settings settings = settings(teamId);
        List<Job> tests = new ArrayList<>();
        if (settings.emails() != null) {
            tests.add(test(teamId, AlertHandler.EMAIL));
        }
        if (settings.slackUrl() != null) {
            tests.add(test(teamId, AlertHandler.SLACK));
        }
        return tests;
    }

    private Job test(UUID teamId, String to) {
        return jobs.add(teamId, new NewJob(AlertHandler.TYPE, "{\"to\": \"" + to + "\"}", 0, 1, null, null)).job();
    }

    /** Empty if the run was deleted since. */
    public Optional<FailedRun> find(UUID teamId, UUID runId) {
        List<FailedStep> steps = jdbc.query("""
                SELECT step_name, last_error FROM jobs
                WHERE workflow_run_id = ? AND team_id = ? AND status = 'DEAD'
                ORDER BY finished_at
                """, (rs, row) -> new FailedStep(rs.getString("step_name"), rs.getString("last_error")), runId, teamId);
        return jdbc.query("""
                SELECT w.name AS workflow, t.name AS team
                FROM workflow_runs run JOIN workflows w ON w.id = run.workflow_id JOIN teams t ON t.id = w.team_id
                WHERE run.id = ? AND w.team_id = ?
                """, (rs, row) -> new FailedRun(runId, rs.getString("workflow"), rs.getString("team"), steps),
                runId, teamId).stream().findFirst();
    }

    /** "a@b.cc, d@e.ff" as a list. */
    public static List<String> addresses(String emails) {
        return emails == null ? List.of()
                : Stream.of(emails.split(",")).map(String::strip).filter(address -> !address.isEmpty()).distinct().toList();
    }
}
