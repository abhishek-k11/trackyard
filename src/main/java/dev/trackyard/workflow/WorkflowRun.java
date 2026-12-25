package dev.trackyard.workflow;

import dev.trackyard.job.JobStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One run of a workflow. {@code steps} is empty when runs are listed. */
public record WorkflowRun(
        UUID id,
        UUID workflowId,
        Status status,
        Instant createdAt,
        Instant finishedAt,
        List<StepRun> steps) {

    public enum Status { RUNNING, COMPLETED, FAILED }

    public record StepRun(
            UUID jobId,
            String name,
            String type,
            JobStatus status,
            int attempts,
            String lastError,
            List<String> dependsOn,
            Instant startedAt,
            Instant finishedAt) {
    }
}
