package dev.trackyard.job;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Measures the queue itself. The numbers are read from the database each time
 * Prometheus asks. Every process reports the same ones, so charts use max().
 */
@Component
public class QueueMetrics {

    private static final String READY = " FROM jobs WHERE status = 'PENDING' AND run_at <= now()";

    public QueueMetrics(MeterRegistry registry, JdbcTemplate jdbc) {
        Gauge.builder("trackyard.queue.ready",
                        () -> jdbc.queryForObject("SELECT count(*)" + READY, Long.class))
                .description("Jobs that could start now but have no free worker")
                .register(registry);
        Gauge.builder("trackyard.queue.oldest",
                        () -> jdbc.queryForObject(
                                "SELECT coalesce(extract(epoch FROM now() - min(run_at)), 0)" + READY, Double.class))
                .description("How long the oldest of them has been waiting")
                .baseUnit("seconds")
                .register(registry);
    }
}
