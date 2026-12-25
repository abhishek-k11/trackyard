package dev.trackyard.api;

import dev.trackyard.account.Caller;
import dev.trackyard.alert.AlertProperties;
import dev.trackyard.alert.Alerts;
import dev.trackyard.alert.Alerts.Settings;
import dev.trackyard.email.Mailer;
import dev.trackyard.handlers.EmailHandler;
import dev.trackyard.job.Job;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Who hears about failed workflows. SecurityConfig lets only the owner of the team in. */
@RestController
@RequestMapping("/api/team/alerts")
public class AlertController {

    private static final int MAX_PEOPLE = 10;

    private final Alerts alerts;
    private final AlertProperties settings;
    private final Mailer mailer;
    private final DemoLimits demoLimits;

    public AlertController(Alerts alerts, AlertProperties settings, Mailer mailer, DemoLimits demoLimits) {
        this.alerts = alerts;
        this.settings = settings;
        this.mailer = mailer;
        this.demoLimits = demoLimits;
    }

    /**
     * @param slack      whether a Slack address is saved. The address itself stays on the server
     * @param emailReady whether this server can send emails at all
     */
    public record AlertSettings(String emails, boolean slack, boolean emailReady) {
    }

    /** Leave {@code slackUrl} out to keep the saved one, or send "" to remove it. */
    public record AlertRequest(@Size(max = 1000) String emails, @Size(max = 500) String slackUrl) {
    }

    @GetMapping
    public AlertSettings get(@AuthenticationPrincipal Caller caller) {
        Settings saved = alerts.settings(caller.teamId());
        return new AlertSettings(saved.emails() == null ? "" : saved.emails(), saved.slackUrl() != null, mailer.isReady());
    }

    @PutMapping
    public AlertSettings save(@AuthenticationPrincipal Caller caller, @Valid @RequestBody AlertRequest request) {
        demoLimits.refuseInDemo(caller); // visitors could send messages to others
        List<String> emails = Alerts.addresses(request.emails());
        if (emails.size() > MAX_PEOPLE) {
            throw wrong("Use at most " + MAX_PEOPLE + " email addresses");
        }
        if (!emails.isEmpty() && !mailer.isReady()) {
            throw wrong("This server can't send emails yet. Set TRACKYARD_EMAIL_HOST first");
        }
        for (String email : emails) {
            if (!EmailHandler.isAddress(email)) {
                throw wrong("'" + email + "' isn't an email address");
            }
        }
        String slackUrl = request.slackUrl() == null
                ? alerts.settings(caller.teamId()).slackUrl() : checkSlack(request.slackUrl().strip());
        alerts.save(caller.teamId(), new Settings(emails.isEmpty() ? null : String.join(", ", emails), slackUrl));
        return get(caller);
    }

    /** Sends a test to every place that is set. The answer is the jobs that do it. */
    @PostMapping("/test")
    @ResponseStatus(HttpStatus.CREATED)
    public List<Job> test(@AuthenticationPrincipal Caller caller) {
        demoLimits.refuseInDemo(caller);
        return alerts.sendTest(caller.teamId());
    }

    private String checkSlack(String url) {
        if (url.isEmpty()) {
            return null;
        }
        try {
            if (url.startsWith(settings.slackAddress()) && URI.create(url).getHost() != null) {
                return url;
            }
        } catch (IllegalArgumentException e) {
            // Not an address at all, so the same answer as below
        }
        throw wrong("A Slack address starts with " + settings.slackAddress());
    }

    private static ResponseStatusException wrong(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
