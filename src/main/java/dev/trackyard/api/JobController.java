package dev.trackyard.api;

import dev.trackyard.job.Job;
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

    public JobController(JobRepository jobs, JobHandlers handlers) {
        this.jobs = jobs;
        this.handlers = handlers;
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
    public ResponseEntity<Job> add(@Valid @RequestBody JobRequest request) {
        if (!handlers.types().contains(request.type())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                    "Unknown job type. Available types: " + handlers.types());
        }
        boolean noPayload = request.payload() == null || request.payload().isNull();
        JobRepository.AddResult result = jobs.add(new NewJob(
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
            @RequestParam(required = false) JobStatus status,
            @RequestParam(required = false) String type,
            @RequestParam(defaultValue = "50") int limit) {
        return jobs.list(status, type, Math.clamp(limit, 1, 200));
    }

    @GetMapping("/jobs/{id}")
    public Job get(@PathVariable UUID id) {
        return jobs.find(id).orElseThrow(() -> notFound(id));
    }

    /** Runs a dead job again with a fresh set of attempts. */
    @PostMapping("/jobs/{id}/retry")
    public Job retry(@PathVariable UUID id) {
        return jobs.revive(id).orElseThrow(() -> jobs.find(id).isEmpty()
                ? notFound(id)
                : new ResponseStatusException(HttpStatus.CONFLICT, "Only DEAD jobs can be retried"));
    }

    @GetMapping("/stats")
    public Map<JobStatus, Long> stats() {
        return jobs.countByStatus();
    }

    private static ResponseStatusException notFound(UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No job with id " + id);
    }
}
