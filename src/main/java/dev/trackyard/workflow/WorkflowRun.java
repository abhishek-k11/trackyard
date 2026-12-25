package dev.trackyard.workflow;

import com.fasterxml.jackson.annotation.JsonRawValue;
import dev.trackyard.job.JobStatus;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** One run of a workflow. {@code steps} is empty when runs are listed. */
public record WorkflowRun(
        UUID id,
        UUID workflowId,
        Status status,
        boolean scheduled,
        Instant createdAt,
        Instant finishedAt,
        List<StepRun> steps) {

    public enum Status { RUNNING, COMPLETED, FAILED, CANCELLED }

    /** {@code now} is the last line of a running step's log. */
    public record StepRun(
            UUID jobId,
            String name,
            String type,
            JobStatus status,
            int attempts,
            @JsonRawValue String result,
            String lastError,
            String now,
            List<String> dependsOn,
            Instant startedAt,
            Instant finishedAt) {
    }
}
