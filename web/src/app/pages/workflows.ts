import { Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, Workflow, WorkflowRun } from '../api';
import { when } from '../format';
import { COLUMN, Edge, ROW, layout } from '../graph/layout';
import { errorMessage, liveData } from '../live';
import { describeSchedule } from '../schedule';
import { StatusBadge } from '../status-badge';

@Component({
  selector: 'app-workflows',
  imports: [RouterLink, StatusBadge],
  template: `
    <div class="flex flex-wrap items-center justify-between gap-3">
      <h1>Workflows</h1>
      <a routerLink="/workflows/new" class="button primary">New workflow</a>
    </div>
    @if (problem() ?? workflows.error(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }
    @if (rows().length) {
      <ul class="border-rule mt-6 rounded-lg border bg-surface">
        @for (row of rows(); track row.workflow.id) {
          <li
            class="border-rule grid items-center gap-x-6 gap-y-3 border-b p-4 last:border-0 sm:grid-cols-[14rem_1fr_auto]"
          >
            <svg aria-hidden="true" class="h-16 w-full" [attr.viewBox]="row.viewBox">
              @for (line of row.lines; track $index) {
                <path
                  [attr.d]="line"
                  fill="none"
                  stroke="var(--color-route)"
                  stroke-width="22"
                  stroke-linecap="round"
                />
              }
              @for (stop of row.stops; track $index) {
                <circle
                  [attr.cx]="stop.x"
                  [attr.cy]="stop.y"
                  r="26"
                  fill="var(--color-surface)"
                  stroke="var(--color-ink)"
                  stroke-width="15"
                />
              }
            </svg>
            <div class="min-w-0">
              <h2 class="break-words">
                <a class="hover:text-route" [routerLink]="['/workflows', row.workflow.id]">{{
                  row.workflow.name
                }}</a>
              </h2>
              <p class="text-soft">
                {{ row.stops.length === 1 ? '1 step' : row.stops.length + ' steps' }}
              </p>
              @if (row.workflow.schedule; as schedule) {
                <p>
                  {{ describe(schedule) }}.
                  <span class="text-soft">Next: {{ when(row.workflow.nextRunAt) }}</span>
                </p>
              }
              @if (latest().get(row.workflow.id); as run) {
                <a
                  class="hover:text-route mt-1 inline-flex flex-wrap items-center gap-x-3"
                  [routerLink]="['/runs', run.id]"
                >
                  <app-status [status]="run.status" />
                  <span class="text-soft pt-0.5">Last run {{ when(run.createdAt) }}</span>
                </a>
              }
            </div>
            <div class="flex gap-2">
              <a class="button" [routerLink]="['/workflows', row.workflow.id]">Edit</a>
              <button type="button" class="button primary" (click)="run(row.workflow)">Run</button>
            </div>
          </li>
        }
      </ul>
    } @else if (workflows.value()) {
      <div class="border-rule mt-6 rounded-lg border bg-surface px-4 py-10 text-center">
        <p>A workflow runs several jobs in the order you draw.</p>
        <a routerLink="/workflows/new" class="button mt-4">Draw your first workflow</a>
      </div>
    }
  `,
})
export class WorkflowsPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly workflows = liveData<Workflow[]>(() => '/api/workflows');
  private readonly runs = liveData<WorkflowRun[]>(() => '/api/runs/latest');
  protected readonly latest = computed(
    () => new Map(this.runs.value()?.map((run) => [run.workflowId, run])),
  );
  protected readonly describe = describeSchedule;
  protected readonly when = when;
  protected readonly rows = computed(() => (this.workflows.value() ?? []).map(thumbnail));

  protected async run(workflow: Workflow): Promise<void> {
    try {
      const run = await this.api.startRun(workflow.id);
      await this.router.navigate(['/runs', run.id]);
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}

/** A tiny version of the workflow's map. */
function thumbnail(workflow: Workflow) {
  const edges: Edge[] = workflow.steps.flatMap((step) =>
    step.dependsOn.map((from) => ({ from, to: step.name })),
  );
  const places = layout(
    workflow.steps.map((step) => step.name),
    edges,
  );
  const stops = [...places.values()].map(({ x, y }) => ({ x: x / 2, y }));
  const at = (name: string) => ({ x: places.get(name)!.x / 2, y: places.get(name)!.y });
  const lines = edges.map(({ from, to }) => {
    const [a, b] = [at(from), at(to)];
    const middle = (a.x + b.x) / 2;
    return `M${a.x} ${a.y}C${middle} ${a.y} ${middle} ${b.y} ${b.x} ${b.y}`;
  });
  // At least three columns wide, so short workflows aren't drawn huge
  const width = Math.max(COLUMN * 1.5, ...stops.map((stop) => stop.x)) + 80;
  const height = Math.max(ROW, ...stops.map((stop) => Math.abs(stop.y) * 2)) + 80;
  return { workflow, stops, lines, viewBox: `-40 ${-height / 2} ${width} ${height}` };
}
