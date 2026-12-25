package dev.trackyard.api;

import dev.trackyard.account.Caller;
import dev.trackyard.demo.Examples;
import dev.trackyard.worker.JobHandlers;
import dev.trackyard.workflow.Schedule;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.StepRules;
import dev.trackyard.workflow.Workflow;
import dev.trackyard.workflow.WorkflowRepository;
import dev.trackyard.workflow.WorkflowRun;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class WorkflowController {

    private final WorkflowRepository workflows;
    private final JobHandlers handlers;
    private final DemoLimits demoLimits;
    private final Examples examples;

    public WorkflowController(WorkflowRepository workflows, JobHandlers handlers, DemoLimits demoLimits,
            Examples examples) {
        this.workflows = workflows;
        this.handlers = handlers;
        this.demoLimits = demoLimits;
        this.examples = examples;
    }

    /** Without a {@code schedule}, the workflow only starts by hand. */
    public record WorkflowRequest(@NotBlank @Size(max = 200) String name, @NotNull List<Step> steps, Schedule schedule) {
    }

    @PostMapping("/workflows")
    @ResponseStatus(HttpStatus.CREATED)
    public Workflow create(@AuthenticationPrincipal Caller caller, @Valid @RequestBody WorkflowRequest request) {
        check(caller, request);
        demoLimits.checkWorkflows(caller);
        return workflows.create(caller.teamId(), request.name(), request.steps(), request.schedule())
                .orElseThrow(WorkflowController::nameTaken);
    }

    /** Adds two workflows to learn from. Ones that are already there stay as they are. */
    @PostMapping("/workflows/examples")
    @ResponseStatus(HttpStatus.CREATED)
    public List<Workflow> addExamples(@AuthenticationPrincipal Caller caller, @RequestParam(defaultValue = "UTC") String zone) {
        demoLimits.checkWorkflows(caller);
        try {
            ZoneId.of(zone);
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown time zone '" + zone + "'");
        }
        examples.addReport(caller.teamId(), zone);
        examples.addBrokenImport(caller.teamId());
        return list(caller);
    }

    /** Changes a workflow. Runs that already started are not affected. */
    @PutMapping("/workflows/{id}")
    public Workflow update(
            @AuthenticationPrincipal Caller caller, @PathVariable UUID id,
            @Valid @RequestBody WorkflowRequest request) {
        check(caller, request);
        try {
            return workflows.update(caller.teamId(), id, request.name(), request.steps(), request.schedule())
                    .orElseThrow(() -> notFound("workflow", id));
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
    }

    @GetMapping("/workflows")
    public List<Workflow> list(@AuthenticationPrincipal Caller caller) {
        return workflows.list(caller.teamId());
    }

    @GetMapping("/workflows/{id}")
    public Workflow get(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return workflows.find(caller.teamId(), id).orElseThrow(() -> notFound("workflow", id));
    }

    /** Deletes a workflow and everything about its runs. */
    @DeleteMapping("/workflows/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        if (!workflows.delete(caller.teamId(), id)) {
            throw notFound("workflow", id);
        }
    }

    /** Starts the workflow and returns the new run straight away. */
    @PostMapping("/workflows/{id}/runs")
    @ResponseStatus(HttpStatus.CREATED)
    public WorkflowRun start(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        Workflow workflow = get(caller, id);
        demoLimits.checkJobs(caller, workflow.steps().size());
        return getRun(caller, workflows.start(caller.teamId(), workflow));
    }

    @GetMapping("/workflows/{id}/runs")
    public List<WorkflowRun> listRuns(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return workflows.listRuns(caller.teamId(), get(caller, id).id());
    }

    /** The newest runs of each workflow, for an overview. {@code each} says how many, up to 20. */
    @GetMapping("/runs/latest")
    public List<WorkflowRun> listLatestRuns(
            @AuthenticationPrincipal Caller caller, @RequestParam(defaultValue = "1") int each) {
        return workflows.listLatestRuns(caller.teamId(), Math.clamp(each, 1, 20));
    }

    /** Stops a run. What has finished stays finished. */
    @PostMapping("/runs/{id}/cancel")
    public WorkflowRun cancelRun(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        if (!workflows.cancelRun(caller.teamId(), id)) {
            getRun(caller, id); // 404 if it doesn't exist
            throw new ResponseStatusException(HttpStatus.CONFLICT, "This run is already over");
        }
        return getRun(caller, id);
    }

    /** Shows a run with the state of every step. */
    @GetMapping("/runs/{id}")
    public WorkflowRun getRun(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return workflows.findRun(caller.teamId(), id).orElseThrow(() -> notFound("run", id));
    }

    private void check(Caller caller, WorkflowRequest request) {
        try {
            StepRules.check(request.steps(), handlers.types());
            if (request.schedule() != null) {
                Schedule.check(request.schedule());
            }
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
        request.steps().forEach(step -> demoLimits.checkType(caller, step.type()));
    }

    private static ResponseStatusException nameTaken() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "A workflow with this name already exists");
    }

    private static ResponseStatusException notFound(String what, UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No " + what + " with id " + id);
    }
}
