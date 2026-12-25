package dev.trackyard.alert;

import dev.trackyard.alert.Alerts.FailedRun;
import dev.trackyard.alert.Alerts.FailedStep;
import dev.trackyard.alert.Alerts.Settings;
import dev.trackyard.email.EmailProperties;
import dev.trackyard.email.Mailer;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.worker.JobHandler;
import dev.trackyard.worker.PermanentJobException;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Tells a team that a workflow failed. Payload: {@code {"to": "slack", "runId": "..."}}.
 * Without a run it sends a test. The Slack address isn't in the payload, because
 * everyone in the team can read payloads.
 */
@Component
public class AlertHandler implements JobHandler {

    /** Also written in JobRepository.updateRun, as are the two names below. */
    public static final String TYPE = "alert.send";
    static final String EMAIL = "email";
    static final String SLACK = "slack";
    private static final int MAX_STEPS = 5;
    private static final int MAX_ERROR = 300;

    private final Alerts alerts;
    private final Mailer mailer;
    private final EmailProperties app;
    private final AlertProperties settings;
    private final JsonMapper json;
    /** Doesn't follow redirects, because they could lead away from Slack. */
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

    public AlertHandler(Alerts alerts, Mailer mailer, EmailProperties app, AlertProperties settings, JsonMapper json) {
        this.alerts = alerts;
        this.mailer = mailer;
        this.app = app;
        this.settings = settings;
        this.json = json;
    }

    @Override
    public String type() {
        return TYPE;
    }

    /** Trackyard adds these jobs itself, so nobody needs to pick this type. */
    @Override
    public boolean isReady() {
        return false;
    }

    @Override
    public Object run(Job job, JobLog log) throws Exception {
        JsonNode payload = json.readTree(job.payload());
        String runId = payload.path("runId").asString("");
        FailedRun run = null;
        if (!runId.isEmpty()) {
            run = alerts.find(job.teamId(), uuid(runId)).orElse(null);
            if (run == null) {
                log.write("The run was deleted, so there is nothing to tell");
                return null;
            }
        }
        Settings to = alerts.settings(job.teamId());
        switch (payload.path("to").asString("")) {
            case EMAIL -> email(Alerts.addresses(to.emails()), run, log);
            case SLACK -> slack(to.slackUrl(), run, log);
            default -> throw new PermanentJobException("'to' must be \"email\" or \"slack\"");
        }
        return null;
    }

    private void email(List<String> to, FailedRun run, JobLog log) {
        if (to.isEmpty()) {
            log.write("Email alerts were switched off since");
            return;
        }
        if (!mailer.isReady()) {
            throw new PermanentJobException("No email server is set up. Set TRACKYARD_EMAIL_HOST first");
        }
        String subject = run == null ? "Test from Trackyard" : "Failed: " + run.workflow().replaceAll("\\s+", " ");
        String text = run == null
                ? "This is a test. You get an email like this when a workflow fails."
                : "The workflow " + run.workflow() + " of " + run.team() + " failed.\n\n"
                        + steps(run, UnaryOperator.identity()) + "\n\n" + link(run);
        mailer.send(to, subject, text);
        log.write("Sent an email to " + String.join(", ", to));
    }

    private void slack(String url, FailedRun run, JobLog log) throws IOException, InterruptedException {
        if (url == null) {
            log.write("Slack alerts were switched off since");
            return;
        }
        if (!url.startsWith(settings.slackAddress())) {
            throw new PermanentJobException("This isn't a Slack address");
        }
        String text = run == null
                ? "This is a test from Trackyard. You get a message like this when a workflow fails."
                : ":red_circle: *" + escape(run.workflow()) + "* failed\n" + steps(run, AlertHandler::escape)
                        + "\n<" + link(run) + "|Open the run>";
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .POST(BodyPublishers.ofString(json.writeValueAsString(Map.of("text", text)))).build(),
                BodyHandlers.ofString());
        int status = response.statusCode();
        if (status != 200) {
            String message = "Slack answered " + status + ": " + shorten(response.body());
            if (status == 429 || status >= 500) {
                throw new IOException(message);
            }
            throw new PermanentJobException(message + ". Check the address on the Team page");
        }
        log.write("Sent a message to Slack");
    }

    private static String steps(FailedRun run, UnaryOperator<String> clean) {
        String steps = run.steps().stream().limit(MAX_STEPS)
                .map(step -> clean.apply(step.name()) + ": " + clean.apply(error(step)))
                .collect(Collectors.joining("\n"));
        int more = run.steps().size() - MAX_STEPS;
        return more > 0 ? steps + "\nand " + more + " more" : steps;
    }

    private static String error(FailedStep step) {
        return step.error() == null ? "no message" : shorten(step.error());
    }

    private static String shorten(String text) {
        String line = text.replaceAll("\\s+", " ").strip();
        return line.length() <= MAX_ERROR ? line : line.substring(0, MAX_ERROR) + "…";
    }

    private String link(FailedRun run) {
        return app.appUrl() + "/runs/" + run.id();
    }

    /** Without this, an error text could mention a whole Slack channel. */
    static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text);
        } catch (IllegalArgumentException e) {
            throw new PermanentJobException("'runId' isn't a run");
        }
    }
}
