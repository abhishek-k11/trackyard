package dev.trackyard.api;

import dev.trackyard.account.Caller;
import dev.trackyard.worker.JobHandlers;
import dev.trackyard.workflow.Step;
import dev.trackyard.workflow.StepRules;
import dev.trackyard.workflow.Workflow;
import dev.trackyard.workflow.WorkflowRepository;
import dev.trackyard.workflow.WorkflowRun;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api")
public class WorkflowController {

    private final WorkflowRepository workflows;
    private final JobHandlers handlers;
    private final DemoLimits demoLimits;

    public WorkflowController(WorkflowRepository workflows, JobHandlers handlers, DemoLimits demoLimits) {
        this.workflows = workflows;
        this.handlers = handlers;
        this.demoLimits = demoLimits;
    }

    public record WorkflowRequest(@NotBlank @Size(max = 200) String name, @NotNull List<Step> steps) {
    }

    @PostMapping("/workflows")
    @ResponseStatus(HttpStatus.CREATED)
    public Workflow create(@AuthenticationPrincipal Caller caller, @Valid @RequestBody WorkflowRequest request) {
        checkSteps(request);
        demoLimits.checkWorkflows(caller);
        return workflows.create(caller.teamId(), request.name(), request.steps()).orElseThrow(WorkflowController::nameTaken);
    }

    /** Changes a workflow. Runs that already started are not affected. */
    @PutMapping("/workflows/{id}")
    public Workflow update(
            @AuthenticationPrincipal Caller caller, @PathVariable UUID id,
            @Valid @RequestBody WorkflowRequest request) {
        checkSteps(request);
        try {
            return workflows.update(caller.teamId(), id, request.name(), request.steps())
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

    /** Shows a run with the state of every step. */
    @GetMapping("/runs/{id}")
    public WorkflowRun getRun(@AuthenticationPrincipal Caller caller, @PathVariable UUID id) {
        return workflows.findRun(caller.teamId(), id).orElseThrow(() -> notFound("run", id));
    }

    private void checkSteps(WorkflowRequest request) {
        try {
            StepRules.check(request.steps(), handlers.types());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage());
        }
    }

    private static ResponseStatusException nameTaken() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "A workflow with this name already exists");
    }

    private static ResponseStatusException notFound(String what, UUID id) {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "No " + what + " with id " + id);
    }
}
