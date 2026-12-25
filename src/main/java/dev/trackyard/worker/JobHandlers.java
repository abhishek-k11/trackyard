package dev.trackyard.worker;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Finds the handler for a job type. Spring passes in every JobHandler component. */
@Component
public class JobHandlers {

    private final Map<String, JobHandler> byType;

    public JobHandlers(List<JobHandler> handlers) {
        // Fails at startup if two handlers claim the same type
        this.byType = handlers.stream()
                .collect(Collectors.toUnmodifiableMap(JobHandler::type, Function.identity()));
    }

    public JobHandler get(String type) {
        JobHandler handler = byType.get(type);
        if (handler == null) {
            throw new PermanentJobException("No handler for job type '" + type + "'");
        }
        return handler;
    }

    public Set<String> types() {
        return byType.keySet();
    }
}
