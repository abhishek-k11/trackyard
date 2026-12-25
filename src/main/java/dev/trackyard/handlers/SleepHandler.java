package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.worker.JobHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Demo job that takes a while, for trying out crashes. Payload: {"seconds": 30} */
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
    public void run(Job job) throws Exception {
        Thread.sleep(json.readTree(job.payload()).path("seconds").asInt(5) * 1000L);
    }
}
