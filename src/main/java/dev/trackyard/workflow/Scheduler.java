package dev.trackyard.workflow;

import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Starts workflows when their time comes. Every worker does this, so schedules
 * keep going when one crashes. A row lock makes sure each time counts only once.
 */
@Component
@ConditionalOnProperty(name = "trackyard.worker.enabled", havingValue = "true", matchIfMissing = true)
public class Scheduler {

    private static final Logger log = LoggerFactory.getLogger(Scheduler.class);

    private final WorkflowRepository workflows;

    public Scheduler(WorkflowRepository workflows) {
        this.workflows = workflows;
    }

    @Scheduled(fixedDelay = 1, timeUnit = TimeUnit.SECONDS)
    public void startDue() {
        while (workflows.startNextDue()) {
            log.debug("Handled a scheduled workflow, looking for more");
        }
    }
}
