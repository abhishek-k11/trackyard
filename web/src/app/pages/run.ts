import { Component, computed, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, StepRun, Workflow, WorkflowRun } from '../api';
import { duration, when } from '../format';
import { Graph, GraphStep } from '../graph/graph';
import { Edge, layout } from '../graph/layout';
import { errorMessage, liveData } from '../live';
import { StatusBadge } from '../ui/status-badge';
import { Toast } from '../ui/toast';
import { RunSteps } from './run-steps';
import { Icon } from '../ui/icon';

@Component({
  selector: 'app-run',
  imports: [Graph, Icon, RouterLink, RunSteps, StatusBadge],
  template: `
    @if (problem() ?? run.error(); as text) {
      <p role="alert" class="problem mb-4">{{ text }}</p>
    }
    @if (run.value(); as current) {
      <div class="page-head">
        <div class="flex min-w-0 flex-wrap items-center gap-x-4 gap-y-1">
          <h1 class="min-w-0 break-words">{{ workflow()?.name ?? 'Run' }}</h1>
          <app-status [status]="current.status" />
        </div>
        <div class="flex flex-wrap gap-2">
          <a class="button" [routerLink]="['/workflows', current.workflowId]"
            ><app-icon name="edit" />Edit workflow</a
          >
          @if (current.status === 'RUNNING') {
            <button type="button" class="button danger" (click)="cancel(current)">
              <app-icon name="stop" />Cancel run
            </button>
          }
          <button type="button" class="button primary" (click)="again(current)">
            <app-icon name="play" />Run again
          </button>
        </div>
      </div>
      <p class="text-soft mt-1.5">
        {{ timing(current) }}
      </p>

      <app-graph class="mt-5 h-96" [steps]="graph().steps" [edges]="graph().edges" />

      <h2 class="mt-7 mb-3">Steps</h2>
      <app-run-steps [run]="current" (retry)="retry($event)" />
    } @else if (!run.error()) {
      <div class="skeleton h-96" role="status" aria-label="Loading run"></div>
    }
  `,
})
export class RunPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toast);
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
    const started = `Started ${run.scheduled ? 'on schedule' : 'by hand'}, ${when(run.createdAt)}`;
    return run.finishedAt ? `${started}, took ${duration(run.createdAt, run.finishedAt)}` : started;
  }

  protected retry(step: StepRun): Promise<void> {
    return this.attempt(async () => {
      await this.api.retryJob(step.jobId);
      this.toast.show('The step runs again');
    });
  }

  protected cancel(run: WorkflowRun): Promise<void> {
    return this.attempt(async () => {
      await this.api.cancelRun(run.id);
      this.toast.show('Run cancelled');
    });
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
