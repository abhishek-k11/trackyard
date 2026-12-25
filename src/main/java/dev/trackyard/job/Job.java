package dev.trackyard.job;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonRawValue;
import java.time.Instant;
import java.util.UUID;

/** One row of the jobs table. The run and step are null unless the job is a workflow step. */
public record Job(
        UUID id,
        String type,
        @JsonRawValue String payload,
        JobStatus status,
        int priority,
        int attempts,
        int maxAttempts,
        Instant runAt,
        String idempotencyKey,
        String lockedBy,
        @JsonRawValue String result,
        String lastError,
        Instant createdAt,
        Instant startedAt,
        Instant finishedAt,
        UUID workflowRunId,
        String stepName,
        @JsonIgnore UUID teamId) {

    public Job withPayload(String filled) {
        return new Job(id, type, filled, status, priority, attempts, maxAttempts, runAt, idempotencyKey, lockedBy,
                result, lastError, createdAt, startedAt, finishedAt, workflowRunId, stepName, teamId);
    }
}
