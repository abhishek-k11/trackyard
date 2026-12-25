package dev.trackyard.api;

import com.fasterxml.jackson.annotation.JsonRawValue;
import dev.trackyard.account.Caller;
import dev.trackyard.job.ActivityRepository;
import dev.trackyard.job.ActivityRepository.Activity;
import dev.trackyard.live.ChangeFeed;
import dev.trackyard.worker.JobHandlers;
import java.time.Duration;
import java.util.List;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/** What only the web dashboard needs. */
@Controller
public class DashboardController {

    private final ChangeFeed changes;
    private final JobHandlers handlers;
    private final DemoLimits demoLimits;
    private final ActivityRepository activity;

    public DashboardController(ChangeFeed changes, JobHandlers handlers, DemoLimits demoLimits,
            ActivityRepository activity) {
        this.changes = changes;
        this.handlers = handlers;
        this.demoLimits = demoLimits;
        this.activity = activity;
    }

    public record JobType(String type, @JsonRawValue String examplePayload) {
    }

    @GetMapping("/api/job-types")
    @ResponseBody
    public List<JobType> jobTypes(@AuthenticationPrincipal Caller caller) {
        return handlers.types().stream()
                .filter(type -> handlers.get(type).isReady() && demoLimits.allows(caller, type)).sorted()
                .map(type -> new JobType(type, handlers.get(type).examplePayload()))
                .toList();
    }

    /** What finished in the last hour, or in the last day. */
    @GetMapping("/api/activity")
    @ResponseBody
    public Activity activity(@AuthenticationPrincipal Caller caller, @RequestParam(defaultValue = "hour") String period) {
        return period.equals("day")
                ? activity.latest(caller.teamId(), Duration.ofHours(1), 24)
                : activity.latest(caller.teamId(), Duration.ofMinutes(2), 30);
    }

    @GetMapping("/api/events")
    public SseEmitter events(@AuthenticationPrincipal Caller caller) {
        return changes.subscribe(caller.teamId());
    }

    /** The dashboard is one page, so its addresses all open index.html. */
    @GetMapping({"/login", "/signup", "/forgot", "/reset", "/overview", "/team", "/jobs", "/workflows", "/workflows/{id}", "/runs/{id}"})
    public String page() {
        return "forward:/index.html";
    }
}
