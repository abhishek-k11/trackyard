package dev.trackyard.workflow;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record Workflow(UUID id, String name, List<Step> steps, Instant createdAt) {
}
