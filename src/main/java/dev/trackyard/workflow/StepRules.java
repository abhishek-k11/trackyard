package dev.trackyard.workflow;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Checks that a list of steps can actually run from start to finish. */
public final class StepRules {

    private static final int MAX_STEPS = 100;

    private StepRules() {
    }

    /** @throws IllegalArgumentException with a message for the user if something is wrong */
    public static void check(List<Step> steps, Set<String> knownTypes) {
        require(!steps.isEmpty() && steps.size() <= MAX_STEPS, "A workflow needs 1 to " + MAX_STEPS + " steps");

        Set<String> names = new HashSet<>();
        for (Step step : steps) {
            require(step != null && step.name() != null && !step.name().isBlank(), "Every step needs a name");
            require(names.add(step.name()), "Two steps are named '" + step.name() + "'");
            require(step.type() != null && knownTypes.contains(step.type()),
                    "Step '" + step.name() + "' has an unknown type. Available types: " + knownTypes);
            require(step.maxAttempts() >= 1 && step.maxAttempts() <= 20,
                    "Step '" + step.name() + "': maxAttempts must be 1 to 20");
        }
        for (Step step : steps) {
            for (String parent : step.dependsOn()) {
                require(names.contains(parent),
                        "Step '" + step.name() + "' depends on '" + parent + "', which doesn't exist");
            }
        }
        checkNoLoops(steps);
    }

    /**
     * Pretends to run the workflow: keep finishing every step whose parents are
     * finished. If steps are left but none can start, they wait for each other.
     */
    private static void checkNoLoops(List<Step> steps) {
        Set<String> finished = new HashSet<>();
        List<Step> left = steps;
        while (!left.isEmpty()) {
            List<Step> ready = left.stream().filter(step -> finished.containsAll(step.dependsOn())).toList();
            require(!ready.isEmpty(), "These steps wait for each other in a loop, or for a step in one: "
                    + left.stream().map(Step::name).toList());
            ready.forEach(step -> finished.add(step.name()));
            left = left.stream().filter(step -> !finished.contains(step.name())).toList();
        }
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }
}
