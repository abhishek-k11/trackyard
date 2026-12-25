package dev.trackyard.workflow;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** {@code schedule} and {@code nextRunAt} are null when it only starts by hand. */
public record Workflow(
        UUID id, String name, List<Step> steps, Schedule schedule, Instant nextRunAt, Instant createdAt) {
}
