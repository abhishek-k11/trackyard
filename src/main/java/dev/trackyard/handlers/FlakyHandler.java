package dev.trackyard.handlers;

import dev.trackyard.job.Job;
import dev.trackyard.job.JobLog;
import dev.trackyard.worker.JobHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Demo job that fails a set number of times first, for trying out retries. Payload: {"failures": 2} */
@Component
public class FlakyHandler implements JobHandler {

    private final JsonMapper json;

    public FlakyHandler(JsonMapper json) {
        this.json = json;
    }

    @Override
    public String type() {
        return "demo.flaky";
    }

    @Override
    public String examplePayload() {
        return "{\"failures\": 2}";
    }

    @Override
    public Object run(Job job, JobLog log) throws Exception {
        int failures = json.readTree(job.payload()).path("failures").asInt(2);
        if (job.attempts() <= failures) {
            throw new IllegalStateException("Planned failure " + job.attempts() + " of " + failures);
        }
        log.write("This attempt works");
        return null;
    }
}
