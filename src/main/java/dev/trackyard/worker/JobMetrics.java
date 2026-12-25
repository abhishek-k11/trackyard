package dev.trackyard.worker;

import dev.trackyard.job.Job;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.stereotype.Component;

/** What a worker measures about its jobs. Prometheus collects it, and Grafana draws it. */
@Component
public class JobMetrics {

    /** How one run of a job ended. */
    public enum Outcome { COMPLETED, RETRIED, DEAD, HANDED_BACK, LOST }

    /** Runs are counted between these steps. They are fixed, so the numbers of several workers can be added up. */
    private static final Duration[] WAIT_STEPS = steps(
            5, 10, 25, 50, 100, 250, 500, 1_000, 2_500, 5_000, 10_000, 30_000, 60_000, 300_000);
    private static final Duration[] RUN_STEPS = steps(
            5, 25, 100, 250, 500, 750, 1_250, 2_500, 5_000, 10_000, 30_000, 60_000, 300_000, 600_000);

    private final MeterRegistry registry;
    private final Counter recovered;

    public JobMetrics(MeterRegistry registry) {
        this.registry = registry;
        this.recovered = Counter.builder("trackyard.jobs.recovered")
                .description("Jobs taken back from workers that stopped responding")
                .register(registry);
    }

    /** Shows how many jobs a worker can run at once, and how many it is running. */
    void watch(int slots, Supplier<Number> running, Set<String> types) {
        Gauge.builder("trackyard.worker.slots", () -> slots)
                .description("Jobs this worker can run at the same time")
                .register(registry);
        Gauge.builder("trackyard.worker.running", running)
                .description("Jobs this worker is running now")
                .register(registry);
        // Prometheus only sees a counter grow if it saw it before. Without these zeros, it would miss the first failure
        for (String type : types) {
            for (Outcome outcome : Outcome.values()) {
                runs(type, outcome);
            }
        }
    }

    /** Records how long the job waited since it was allowed to start. */
    void started(Job job) {
        Duration waited = Duration.between(job.runAt(), job.startedAt());
        Timer.builder("trackyard.job.wait")
                .description("Time between when a job may start and when it starts")
                .serviceLevelObjectives(WAIT_STEPS)
                .register(registry)
                .record(waited.isNegative() ? Duration.ZERO : waited);
    }

    void finished(Job job, Outcome outcome, Duration time) {
        runs(job.type(), outcome).record(time);
    }

    private Timer runs(String type, Outcome outcome) {
        return Timer.builder("trackyard.job.run")
                .description("Time a job ran")
                .tag("type", type)
                .tag("outcome", outcome.name().toLowerCase())
                .serviceLevelObjectives(RUN_STEPS)
                .register(registry);
    }

    void recovered(int jobs) {
        recovered.increment(jobs);
    }

    private static Duration[] steps(long... millis) {
        Duration[] steps = new Duration[millis.length];
        for (int i = 0; i < millis.length; i++) {
            steps[i] = Duration.ofMillis(millis[i]);
        }
        return steps;
    }
}
