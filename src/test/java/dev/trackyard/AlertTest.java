package dev.trackyard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import dev.trackyard.alert.AlertHandler;
import dev.trackyard.alert.AlertProperties;
import dev.trackyard.alert.Alerts;
import dev.trackyard.alert.Alerts.Settings;
import dev.trackyard.email.EmailProperties;
import dev.trackyard.email.Mailer;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.job.JobNews;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.JobStatus;
import dev.trackyard.worker.PermanentJobException;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.WorkflowRepository;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** Fails real workflow runs and checks what arrives at a small server that plays Slack. */
class AlertTest {

    private static final UUID TEAM = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final JsonMapper JSON = new JsonMapper();

    private static JdbcTemplate jdbc;
    private static JobRepository jobs;
    private static WorkflowRepository workflows;
    private static Alerts alerts;

    private final List<String> messages = new CopyOnWriteArrayList<>();
    private final List<String> lines = new ArrayList<>();
    private final JobLog log = lines::add;
    private HttpServer slack;
    private int answer = 200;
    private String address;

    @BeforeAll
    static void startDatabase() {
        DataSource dataSource = TestDatabase.create();
        jdbc = new JdbcTemplate(dataSource);
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        JobNews news = new JobNews(jdbc);
        jobs = new JobRepository(jdbc, transaction, news);
        workflows = new WorkflowRepository(jdbc, transaction, jobs, news, JSON);
        alerts = new Alerts(jdbc, jobs);
    }

    @BeforeEach
    void start() throws IOException {
        jdbc.update("DELETE FROM jobs");
        jdbc.update("DELETE FROM workflow_runs");
        jdbc.update("DELETE FROM workflows");
        alerts.save(TEAM, new Settings(null, null));
        slack = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        slack.createContext("/", exchange -> {
            messages.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(answer, -1);
            exchange.close();
        });
        slack.start();
        address = "http://127.0.0.1:" + slack.getAddress().getPort() + "/";
    }

    @AfterEach
    void stop() {
        slack.stop(0);
    }

    @Test
    void failedRunAddsOneAlertPerPlace() {
        alerts.save(TEAM, new Settings("ann@example.com", address + "T1/secret"));
        UUID run = startRun();
        assertTrue(waitingAlerts().isEmpty());
        bury("a", "Broken <!channel>");
        assertTrue(waitingAlerts().isEmpty()); // b still runs, so the run isn't over
        bury("b", "Also broken");
        List<Job> added = waitingAlerts();
        assertEquals(2, added.size());
        for (Job job : added) {
            assertEquals(run.toString(), JSON.readTree(job.payload()).path("runId").asString(""));
            assertFalse(job.payload().contains("secret"), job.payload());
        }
        // Failing again after a retry is news again
        jobs.revive(TEAM, find("a").id());
        assertEquals(2, waitingAlerts().size());
        bury("a", "Still broken");
        assertEquals(4, waitingAlerts().size());
    }

    @Test
    void nothingIsSentWithoutAFailureOrWithoutAPlace() {
        startRun();
        bury("a", "x");
        bury("b", "x");
        assertTrue(waitingAlerts().isEmpty());

        alerts.save(TEAM, new Settings(null, address));
        jdbc.update("DELETE FROM jobs");
        startRun();
        for (Job job : jobs.claim("w", 10)) {
            assertTrue(jobs.complete(job, null));
        }
        assertTrue(waitingAlerts().isEmpty());
    }

    @Test
    void slackMessageSaysWhatFailed() throws Exception {
        alerts.save(TEAM, new Settings(null, address + "T1"));
        UUID run = startRun();
        bury("a", "Broken <!channel> & more");
        bury("b", "x".repeat(1000));
        assertNull(handler(address).run(waitingAlerts().getFirst(), log));
        String text = JSON.readTree(messages.getFirst()).path("text").asString("");
        assertTrue(text.contains("*Two &lt;steps&gt;* failed"), text);
        assertTrue(text.contains("a: Broken &lt;!channel&gt; &amp; more"), text);
        assertTrue(text.contains("<http://trackyard.test/runs/" + run + "|Open the run>"), text);
        assertTrue(text.length() < 700, text);
        assertEquals(List.of("Sent a message to Slack"), lines);
    }

    @Test
    void onlyProblemsOfSlackAreWorthARetry() {
        alerts.save(TEAM, new Settings(null, address));
        Job test = alerts.sendTest(TEAM).getFirst();
        assertEquals(1, test.maxAttempts());
        answer = 503;
        assertThrows(IOException.class, () -> handler(address).run(test, log));
        answer = 404;
        String message = assertThrows(PermanentJobException.class, () -> handler(address).run(test, log)).getMessage();
        assertTrue(message.contains("404"), message);
        answer = 302;
        assertThrows(PermanentJobException.class, () -> handler(address).run(test, log));
        // An address that isn't Slack's is never called
        messages.clear();
        assertThrows(PermanentJobException.class, () -> handler("https://hooks.slack.com/").run(test, log));
        assertTrue(messages.isEmpty());
    }

    @Test
    void deletedRunsAndSwitchedOffAlertsAreSkipped() throws Exception {
        alerts.save(TEAM, new Settings(null, address));
        UUID run = startRun();
        bury("a", "x");
        bury("b", "x");
        Job alert = waitingAlerts().getFirst();
        alerts.save(TEAM, new Settings(null, null));
        handler(address).run(alert, log);
        jdbc.update("DELETE FROM jobs WHERE workflow_run_id = ?", run);
        jdbc.update("DELETE FROM workflow_runs WHERE id = ?", run);
        handler(address).run(alert, log);
        assertTrue(messages.isEmpty());
        assertEquals(2, lines.size());
    }

    private AlertHandler handler(String allowed) {
        EmailProperties app = new EmailProperties("", 587, "", "", "", "http://trackyard.test");
        return new AlertHandler(alerts, new Mailer(app), app, new AlertProperties(allowed), JSON);
    }

    private UUID startRun() {
        jdbc.update("DELETE FROM workflow_runs");
        jdbc.update("DELETE FROM workflows");
        List<Step> steps = List.of("a", "b").stream()
                .map(name -> new Step(name, "x", JSON.readTree("{}"), List.of(), 1, null)).toList();
        return workflows.start(TEAM, workflows.create(TEAM, "Two <steps>", steps, null).orElseThrow());
    }

    private static Job find(String step) {
        return jobs.list(TEAM, null, "x", 10).stream()
                .filter(job -> step.equals(job.stepName())).collect(Collectors.toList()).getFirst();
    }

    /** Runs a step the way a worker would, and lets it fail. */
    private static void bury(String step, String error) {
        jdbc.update("UPDATE jobs SET status = 'RUNNING', attempts = 1, locked_by = 'w' WHERE id = ?", find(step).id());
        assertTrue(jobs.bury(find(step), error));
    }

    private static List<Job> waitingAlerts() {
        return jobs.list(TEAM, JobStatus.PENDING, AlertHandler.TYPE, 10);
    }
}
