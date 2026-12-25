package dev.trackyard.worker;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param enabled           whether this process runs jobs, or only serves the API
 * @param concurrency       how many jobs run at the same time
 * @param pollInterval      how long to wait before looking again when the queue is empty and no news arrives
 * @param heartbeatInterval how often a worker says it is still alive
 * @param abandonedAfter    silence after which a job is taken back; keep it at
 *                          several heartbeats so one slow moment doesn't count as a crash
 * @param jobTimeout        how long one run may take
 * @param shutdownTimeout   how long running jobs get to finish when the worker stops
 * @param retryBaseDelay    wait before the first retry; each later one is three times longer
 * @param retryMaxDelay     longest wait between retries
 */
@ConfigurationProperties("trackyard.worker")
public record WorkerProperties(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("10") int concurrency,
        @DefaultValue("500ms") Duration pollInterval,
        @DefaultValue("5s") Duration heartbeatInterval,
        @DefaultValue("20s") Duration abandonedAfter,
        @DefaultValue("10m") Duration jobTimeout,
        @DefaultValue("20s") Duration shutdownTimeout,
        @DefaultValue("10s") Duration retryBaseDelay,
        @DefaultValue("1h") Duration retryMaxDelay) {

    /** 10s, 30s, 90s and so on, for attempts 1, 2, 3. */
    public Duration retryDelay(int attempt) {
        double millis = retryBaseDelay.toMillis() * Math.pow(3, attempt - 1);
        return Duration.ofMillis((long) Math.min(millis, retryMaxDelay.toMillis()));
    }
}
