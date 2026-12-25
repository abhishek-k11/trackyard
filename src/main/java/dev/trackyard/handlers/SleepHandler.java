package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.worker.JobHandler;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Demo job that takes a while and returns what you tell it to. Payload: {"seconds": 30, "result": {"rows": 5}} */
@Component
public class SleepHandler implements JobHandler {

    private final JsonMapper json;

    public SleepHandler(JsonMapper json) {
        this.json = json;
    }

    @Override
    public String type() {
        return "demo.sleep";
    }

    @Override
    public String examplePayload() {
        return "{\"seconds\": 5}";
    }

    @Override
    public Object run(Job job) throws Exception {
        Thread.sleep(json.readTree(job.payload()).path("seconds").asInt(5) * 1000L);
        return json.readValue(job.payload(), Object.class) instanceof Map<?, ?> fields ? fields.get("result") : null;
    }
}
