package dev.trackyard.handlers;

import dev.trackyard.email.Mailer;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.worker.JobHandler;
import dev.trackyard.worker.PermanentJobException;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Sends an email. Payload: {"to": "ann@example.com, bob@example.com", "subject": "...", "text": "..."} */
@Component
public class EmailHandler implements JobHandler {

    public static final String TYPE = "email.send";
    private static final int MAX_PEOPLE = 20;

    private final JsonMapper json;
    private final Mailer mailer;

    public EmailHandler(JsonMapper json, Mailer mailer) {
        this.json = json;
        this.mailer = mailer;
    }

    @Override
    public String type() {
        return TYPE;
    }

    @Override
    public boolean isReady() {
        return mailer.isReady();
    }

    @Override
    public String examplePayload() {
        return "{\"to\": \"you@example.com\", \"subject\": \"Your report\", \"text\": \"It is ready.\"}";
    }

    @Override
    public Object run(Job job, JobLog log) {
        if (!mailer.isReady()) {
            throw new PermanentJobException("No email server is set up. Set TRACKYARD_EMAIL_HOST first");
        }
        Map<?, ?> payload = json.readValue(job.payload(), Object.class) instanceof Map<?, ?> fields ? fields : Map.of();
        List<String> to = Stream.of(text(payload, "to").split(",")).map(String::strip)
                .filter(address -> !address.isEmpty()).toList();
        if (to.isEmpty() || to.size() > MAX_PEOPLE) {
            throw new PermanentJobException("An email needs 1 to " + MAX_PEOPLE + " addresses in 'to'");
        }
        for (String address : to) {
            if (!isAddress(address)) {
                throw new PermanentJobException("'" + address + "' isn't an email address");
            }
        }
        // A line break here could add hidden fields to the email
        String subject = text(payload, "subject").replaceAll("\\s+", " ").strip();
        mailer.send(to, subject.isEmpty() ? "(no subject)" : subject, text(payload, "text"));
        log.write("Sent to " + String.join(", ", to));
        return Map.of("sentTo", to);
    }

    public static boolean isAddress(String text) {
        return text.matches("[^@\\s<>]+@[^@\\s<>]+\\.[^@\\s<>]+");
    }

    /** Results of other steps can be anything, so what isn't text is written as JSON. */
    private String text(Map<?, ?> payload, String field) {
        Object value = payload.get(field);
        return value == null ? "" : value instanceof String text ? text : json.writeValueAsString(value);
    }
}
