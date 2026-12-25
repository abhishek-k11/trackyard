package dev.trackyard.job;

import java.time.Instant;

/** A job to add. {@code runAt} and {@code idempotencyKey} may be null. */
public record NewJob(
        String type,
        String payload,
        int priority,
        int maxAttempts,
        Instant runAt,
        String idempotencyKey) {
}
