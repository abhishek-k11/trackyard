package dev.trackyard.api;

import dev.trackyard.account.AttemptLimiter;
import dev.trackyard.account.Caller;
import dev.trackyard.ai.FailureHelper;
import dev.trackyard.ai.FailureHelper.Explanation;
import dev.trackyard.ai.FailureHelper.HelpFailedException;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobRepository;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Explains failed jobs with AI, if the server has a key for it. */
@RestController
@RequestMapping("/api")
public class HelpController {

    public enum State { READY, NO_KEY, OFF }

    public record Help(State state) {
    }

    private final FailureHelper helper;
    private final JobRepository jobs;
    private final DemoLimits demoLimits;
    /** Each question costs the owner of the server a little money. */
    private final AttemptLimiter questions = new AttemptLimiter(60, Duration.ofHours(1));

    public HelpController(FailureHelper helper, JobRepository jobs, DemoLimits demoLimits) {
        this.helper = helper;
        this.jobs = jobs;
        this.demoLimits = demoLimits;
    }

    @GetMapping("/help")
    public Help help(@AuthenticationPrincipal Caller caller) {
        return new Help(caller.demo() ? State.OFF : helper.isReady() ? State.READY : State.NO_KEY);
    }

    @PostMapping("/jobs/{id}/explain")
    public Explanation explain(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        demoLimits.refuseInDemo(caller);
        Job job = jobs.find(caller.teamId(), id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No job with id " + id));
        if (job.lastError() == null) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This job has no error to explain");
        }
        Optional<Explanation> earlier = helper.find(job);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        if (!helper.isReady()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Add an API key first: set TRACKYARD_AI_KEY");
        }
        String team = caller.teamId().toString();
        if (questions.isBlocked(team)) {
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,
                    "Your team asked for a lot of explanations. Try again in an hour");
        }
        questions.count(team);
        try {
            return helper.explain(job);
        } catch (HelpFailedException e) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }
}
