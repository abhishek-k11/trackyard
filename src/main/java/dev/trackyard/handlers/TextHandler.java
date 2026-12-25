package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.worker.JobHandler;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Writes a text from the results of earlier steps, such as a message or a
 * report. StepInputs fills in the {{...}} parts before this runs.
 */
@Component
public class TextHandler implements JobHandler {

    private final JsonMapper json;

    public TextHandler(JsonMapper json) {
        this.json = json;
    }

    @Override
    public String type() {
        return "text.write";
    }

    @Override
    public String examplePayload() {
        return "{\"text\": \"Hello\"}";
    }

    @Override
    public Object run(Job job, JobLog log) {
        Object text = json.readValue(job.payload(), Object.class) instanceof Map<?, ?> fields ? fields.get("text") : null;
        log.write("Wrote " + (text == null ? 0 : text.toString().length()) + " characters");
        return text;
    }
}
