package dev.trackyard.workflow;

import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * One step of a workflow. It starts once every step in {@code dependsOn} has completed.
 *
 * @param position where the step sits in the visual builder, or null
 */
public record Step(
        String name,
        String type,
        JsonNode payload,
        List<String> dependsOn,
        Integer maxAttempts,
        Position position) {

    private static final int DEFAULT_MAX_ATTEMPTS = 4;

    public record Position(double x, double y) {
    }

    public Step {
        dependsOn = dependsOn == null ? List.of() : dependsOn.stream().distinct().toList();
        maxAttempts = maxAttempts == null ? DEFAULT_MAX_ATTEMPTS : maxAttempts;
    }

    String payloadJson() {
        return payload == null || payload.isNull() ? "{}" : payload.toString();
    }
}
