package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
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
    public Object run(Job job, JobLog log) throws Exception {
        int seconds = json.readTree(job.payload()).path("seconds").asInt(5);
        int step = Math.max(1, seconds / 10);
        for (int waited = 0; waited < seconds; waited += step) {
            log.write("Waited " + waited + " of " + seconds + " seconds");
            Thread.sleep(Math.min(step, seconds - waited) * 1000L);
        }
        return json.readValue(job.payload(), Object.class) instanceof Map<?, ?> fields ? fields.get("result") : null;
    }
}
