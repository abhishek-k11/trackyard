package dev.trackyard.api;

import dev.trackyard.account.Caller;
import dev.trackyard.job.Job;
import dev.trackyard.job.JobLogs;
import dev.trackyard.job.JobRepository;
import dev.trackyard.job.JobStatus;
import dev.trackyard.job.NewJob;
import dev.trackyard.worker.JobHandlers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api")
public class JobController {

    private static final int DEFAULT_MAX_ATTEMPTS = 4;

    private final JobRepository jobs;
    private final JobHandlers handlers;
    private final DemoLimits demoLimits;
    private final JobLogs logs;

    public JobController(JobRepository jobs, JobHandlers handlers, DemoLimits demoLimits, JobLogs logs) {
        this.jobs = jobs;
        this.handlers = handlers;
        this.demoLimits = demoLimits;
        this.logs = logs;
    }

    /** Only {@code type} is required. */
    public record JobRequest(
            @NotBlank String type,
            JsonNode payload,
            Integer priority,
            @Min(1) @Max(20) Integer maxAttempts,
            Instant runAt,
            @Size(min = 1, max = 200) String idempotencyKey) {
    }

    /** 201 for a new job, or 200 with the original job if the idempotency key was already used. */
    @PostMapping("/jobs")
    public ResponseEntity<Job> add(
            @AuthenticationPrincipal Caller caller, @Valid @RequestBody JobRequest request) {
        if (!handlers.types().contains(request.type())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unknown job type. Available types: " + handlers.types());
        }
        demoLimits.checkType(caller, request.type());
        demoLimits.checkJobs(caller, 1);
        boolean noPayload = request.payload() == null || request.payload().isNull();
        JobRepository.AddResult result = jobs.add(caller.teamId(), new NewJob(
                request.type(),
                noPayload ? "{}" : request.payload().toString(),
                request.priority() == null ? 0 : request.priority(),
                request.maxAttempts() == null ? DEFAULT_MAX_ATTEMPTS : request.maxAttempts(),
                request.runAt(),
                request.idempotencyKey()));
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK).body(result.job());
    }

    @GetMapping("/jobs")
    public List<Job> list(
            @AuthenticationPrincipal Caller caller,
            @RequestParam(required = false) JobStatus status,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "50") int limit) {
        return jobs.list(caller.teamId(), status, type, Math.clamp(limit, 1, 200));
    }

    @GetMapping("/jobs/{id}")
    public Job get(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return jobs.find(caller.teamId(), id).orElseThrow(() -> notFound(id));
    }

    /** What the job wrote while it worked, oldest first. */
    @GetMapping("/jobs/{id}/log")
    public List<JobLogs.Line> log(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        get(caller, id); // 404 if it isn't theirs
        return logs.list(caller.teamId(), id);
    }

    /** Runs a dead job again with a fresh set of attempts. */
    @PostMapping("/jobs/{id}/retry")
    public Job retry(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return jobs.revive(caller.teamId(), id).orElseThrow(() -> jobs.find(caller.teamId(), id).isEmpty()
                ? notFound(id)
                : new ResponseStatusException(HttpStatus.CONFLICT, "Only DEAD jobs can be retried"));
    }

    /** Stops a job that isn't finished. Workflow steps are cancelled with their run. */
    @PostMapping("/jobs/{id}/cancel")
    public Job cancel(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return jobs.cancel(caller.teamId(), id).orElseThrow(() -> new ResponseStatusException(
                HttpStatus.CONFLICT, get(caller, id).workflowRunId() == null
                        ? "This job is already finished"
                        : "This job is a workflow step. Cancel its run instead"));
    }

    @GetMapping("/stats")
    public Map<JobStatus, Long> stats(@AuthenticationPrincipal Caller caller) {
        return jobs.countByStatus(caller.teamId());
    }

    private static ResponseStatusException notFound(UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No job with id " + id);
    }
}
