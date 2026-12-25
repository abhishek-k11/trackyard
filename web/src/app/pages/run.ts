import { Component, computed, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, StepRun, Workflow, WorkflowRun } from '../api';
import { duration, when } from '../format';
import { Graph, GraphStep } from '../graph/graph';
import { Edge, layout } from '../graph/layout';
import { errorMessage, liveData } from '../live';
import { StatusBadge } from '../status-badge';

@Component({
  selector: 'app-run',
  imports: [Graph, StatusBadge, RouterLink],
  template: `
    @if (problem() ?? run.error(); as text) {
      <p role="alert" class="problem mb-4">{{ text }}</p>
    }
    @if (run.value(); as current) {
      <div class="flex flex-wrap items-center gap-x-6 gap-y-3">
        <h1 class="break-words">{{ workflow()?.name ?? 'Run' }}</h1>
        <app-status [status]="current.status" class="text-lg" />
        <div class="ml-auto flex gap-2">
          <a class="button" [routerLink]="['/workflows', current.workflowId]">Edit workflow</a>
          <button type="button" class="button primary" (click)="again(current)">Run again</button>
        </div>
      </div>
      <p class="text-soft mt-1">
        {{ timing(current) }}
      </p>

      <app-graph class="mt-5 h-96" [steps]="graph().steps" [edges]="graph().edges" />

      <h2 class="mt-6 mb-2">Steps</h2>
      <ul class="border-rule rounded-lg border bg-white">
        @for (step of current.steps; track step.jobId) {
          <li
            class="border-rule flex flex-wrap items-center gap-x-6 gap-y-1 border-b px-4 py-3 last:border-0"
          >
            <app-status [status]="step.status" class="w-28" />
            <strong class="pt-0.5">{{ step.name }}</strong>
            <span class="text-soft pt-0.5">{{ note(step) }}</span>
            @if (step.status === 'DEAD') {
              <button type="button" class="button ml-auto" (click)="retry(step)">Retry step</button>
            }
            @if (step.lastError) {
              <p class="w-full break-words">{{ step.lastError }}</p>
            }
          </li>
        }
      </ul>
    } @else if (!run.error()) {
      <p class="text-soft">Loading run…</p>
    }
  `,
})
export class RunPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  /** From the address. */
  readonly id = input.required<string>();

  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly run = liveData<WorkflowRun>(() => `/api/runs/${this.id()}`);
  private readonly allWorkflows = liveData<Workflow[]>(() => '/api/workflows');
  protected readonly workflow = computed(() =>
    this.allWorkflows.value()?.find((workflow) => workflow.id === this.run.value()?.workflowId),
  );

  /** Uses the places from the builder when the workflow still has the same steps. */
  protected readonly graph = computed((): { steps: GraphStep[]; edges: Edge[] } => {
    const steps = this.run.value()?.steps ?? [];
    const edges = steps.flatMap((step) => step.dependsOn.map((from) => ({ from, to: step.name })));
    const drawn = new Map(this.workflow()?.steps.map((step) => [step.name, step.position]));
    const sameSteps = steps.length === drawn.size && steps.every((step) => drawn.get(step.name));
    const automatic = layout(
      steps.map((step) => step.name),
      edges,
    );
    return {
      edges,
      steps: steps.map((step) => ({
        id: step.name,
        name: step.name,
        type: step.type,
        status: step.status,
        ...(sameSteps ? drawn.get(step.name)! : automatic.get(step.name)!),
      })),
    };
  });

  protected timing(run: WorkflowRun): string {
    const started = `Started ${when(run.createdAt)}`;
    return run.finishedAt ? `${started}, took ${duration(run.createdAt, run.finishedAt)}` : started;
  }

  protected note(step: StepRun): string {
    const done = step.status === 'COMPLETED' || step.status === 'DEAD';
    const time = done ? duration(step.startedAt, step.finishedAt) : '';
    const attempts = step.attempts > 1 ? `${step.attempts} attempts` : '';
    return [time, attempts].filter(Boolean).join(', ');
  }

  protected retry(step: StepRun): Promise<void> {
    return this.attempt(() => this.api.retryJob(step.jobId));
  }

  protected again(run: WorkflowRun): Promise<void> {
    return this.attempt(async () => {
      const next = await this.api.startRun(run.workflowId);
      await this.router.navigate(['/runs', next.id]);
    });
  }

  private async attempt(action: () => Promise<unknown>): Promise<void> {
    try {
      this.problem.set(undefined);
      await action();
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}
