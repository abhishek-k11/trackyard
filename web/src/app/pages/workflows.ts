import { Component, computed, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, Workflow, WorkflowRun } from '../api';
import { STATUS_TEXT, duration, statusColor, when } from '../format';
import { COLUMN, Edge, ROW, layout } from '../graph/layout';
import { errorMessage, liveData } from '../live';
import { FirstSteps } from '../overview/first-steps';
import { describeSchedule } from '../schedule';
import { StatusBadge } from '../ui/status-badge';
import { Icon } from '../ui/icon';

const PAST_RUNS = 20;

@Component({
  selector: 'app-workflows',
  imports: [FirstSteps, Icon, RouterLink, StatusBadge],
  template: `
    <div class="page-head">
      <h1>Workflows</h1>
      <a routerLink="/workflows/new" class="button primary"><app-icon name="plus" />New workflow</a>
    </div>
    @if (problem() ?? workflows.error(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }
    @if (rows().length) {
      <ul class="list mt-6 grid gap-4">
        @for (row of rows(); track row.workflow.id) {
          <li
            class="panel lift grid items-center gap-x-7 gap-y-4 p-4 sm:grid-cols-[14rem_1fr_auto]"
          >
            <svg
              aria-hidden="true"
              class="paper bg-ground h-28 w-full rounded-xl p-3"
              [attr.viewBox]="row.viewBox"
            >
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
              <h2 class="text-xl break-words">
                <a
                  class="hover:text-route transition-colors"
                  [routerLink]="['/workflows', row.workflow.id]"
                  >{{ row.workflow.name }}</a
                >
              </h2>
              <p class="text-soft">
                {{ row.stops.length === 1 ? '1 step' : row.stops.length + ' steps' }}
              </p>
              @if (row.workflow.schedule; as schedule) {
                <p class="mt-1.5 flex flex-wrap items-center gap-x-2">
                  <app-icon name="clock" class="text-route" />
                  <span>{{ describe(schedule) }}.</span>
                  <span class="text-soft">Next: {{ when(row.workflow.nextRunAt) }}</span>
                </p>
              }
              @if (history().get(row.workflow.id); as past) {
                <a
                  class="hover:text-route mt-2 inline-flex flex-wrap items-center gap-x-3 transition-colors"
                  [routerLink]="['/runs', past.last.id]"
                >
                  <app-status [status]="past.last.status" />
                  <span class="text-soft">Last run {{ when(past.last.createdAt) }}</span>
                </a>
                <div class="mt-3 flex flex-wrap items-center gap-x-4 gap-y-1">
                  <div class="flex" role="img" [attr.aria-label]="'Latest runs: ' + past.summary">
                    @for (bar of past.bars; track $index) {
                      @if (bar) {
                        <a
                          class="past"
                          tabindex="-1"
                          [class.live]="bar.run.status === 'RUNNING'"
                          [style.--tone]="bar.color"
                          [title]="bar.title"
                          [routerLink]="['/runs', bar.run.id]"
                        ></a>
                      } @else {
                        <span class="past"></span>
                      }
                    }
                  </div>
                  <span class="text-soft text-sm">{{ past.summary }}</span>
                </div>
              }
            </div>
            <div class="flex gap-2">
              <a class="button" [routerLink]="['/workflows', row.workflow.id]"
                ><app-icon name="edit" />Edit</a
              >
              <button type="button" class="button primary" (click)="run(row.workflow)">
                <app-icon name="play" />Run
              </button>
            </div>
          </li>
        }
      </ul>
    } @else if (workflows.value()) {
      <app-first-steps class="mt-6" />
    } @else if (!workflows.error()) {
      <div class="skeleton mt-6 h-36" role="status" aria-label="Loading workflows"></div>
    }
  `,
  styles: `
    /* The gap belongs to the bar, so there is no dead space between two of them */
    .past {
      display: block;
      width: 11px;
      height: 26px;
      padding: 0 1.5px;
    }
    .past::before {
      content: '';
      display: block;
      height: 100%;
      border-radius: 3px;
      background: var(--tone, var(--color-rule));
      transition: transform 0.15s;
    }
    a.past:hover::before {
      transform: scaleY(1.2);
    }
    .past.live::before {
      animation: wait 0.8s ease-in-out infinite alternate;
    }
    @keyframes wait {
      to {
        opacity: 0.35;
      }
    }
  `,
})
export class WorkflowsPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly workflows = liveData<Workflow[]>(() => '/api/workflows');
  private readonly runs = liveData<WorkflowRun[]>(() => `/api/runs/latest?each=${PAST_RUNS}`);
  /** The latest runs of each workflow. */
  protected readonly history = computed(() => {
    const groups = new Map<string, WorkflowRun[]>();
    for (const run of this.runs.value() ?? []) {
      groups.set(run.workflowId, [...(groups.get(run.workflowId) ?? []), run]);
    }
    return new Map([...groups].map(([id, runs]) => [id, summarize(runs)]));
  });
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

/** @param runs newest first. The bars go from old to new, with empty ones for runs that never were. */
function summarize(runs: WorkflowRun[]) {
  const bars = [...runs].reverse().map((run) => ({
    run,
    color: statusColor(run.status),
    title: [STATUS_TEXT[run.status], when(run.createdAt), duration(run.createdAt, run.finishedAt)]
      .filter(Boolean)
      .join(', '),
  }));
  const good = runs.filter((run) => run.status === 'COMPLETED').length;
  const over = good + runs.filter((run) => run.status === 'FAILED').length;
  return {
    last: runs[0],
    bars: [...Array<undefined>(PAST_RUNS - bars.length).fill(undefined), ...bars],
    summary: over ? `${good} of ${over} worked` : 'None finished yet',
  };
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
  const last = Math.max(0, ...stops.map((stop) => stop.x));
  const width = Math.max(COLUMN * 1.5, last) + 80;
  const height = Math.max(ROW, ...stops.map((stop) => Math.abs(stop.y) * 2)) + 80;
  return {
    workflow,
    stops,
    lines,
    viewBox: `${(last - width) / 2} ${-height / 2} ${width} ${height}`,
  };
}
