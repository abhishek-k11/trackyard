import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Activity, Api, Job, Workflow, WorkflowRun } from '../api';
import { Auth } from '../auth';
import { when } from '../format';
import { errorMessage, liveData } from '../live';
import { typeText } from '../payload';
import { describeSchedule } from '../schedule';
import { StatusBadge } from '../ui/status-badge';
import { Toast } from '../ui/toast';
import { ActivityChart } from './activity-chart';
import { FirstSteps } from './first-steps';
import { Count } from '../ui/count';
import { Icon } from '../ui/icon';
import { Slider } from '../ui/slider';

/** The first page after logging in: is everything fine, and what happens next? */
@Component({
  selector: 'app-overview',
  imports: [ActivityChart, Count, FirstSteps, Icon, RouterLink, Slider, StatusBadge],
  template: `
    <div class="page-head">
      <h1 class="break-words">{{ auth.user()?.teamName }}</h1>
      <a routerLink="/workflows/new" class="button primary"><app-icon name="plus" />New workflow</a>
    </div>
    @if (problem() ?? activity.error() ?? workflows.error(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }
    @if (isNew()) {
      <app-first-steps class="mt-6" />
    }

    @if (activity.value(); as current) {
      <section class="panel mt-6 p-4 sm:p-6" aria-label="Activity">
        <div class="flex flex-wrap items-start justify-between gap-x-10 gap-y-5">
          <dl class="flex flex-wrap gap-x-10 gap-y-4">
            @for (figure of figures(); track figure.name) {
              <div class="flex flex-col-reverse">
                <dt class="text-soft">{{ figure.name }}</dt>
                <dd class="text-5xl leading-none font-extrabold tabular-nums">
                  @if (figure.count !== undefined) {
                    <app-count [value]="figure.count" />
                  } @else {
                    {{ figure.text }}
                  }
                </dd>
              </div>
            }
          </dl>
          <div appSlider class="segments" role="group" aria-label="Period">
            @for (option of periods; track option.name) {
              <button
                type="button"
                [attr.aria-pressed]="period() === option.name"
                (click)="period.set(option.name)"
              >
                <span>{{ option.text }}</span>
              </button>
            }
          </div>
        </div>
        <app-activity-chart class="mt-7" [activity]="current" />
      </section>
    } @else if (!activity.error()) {
      <div class="skeleton mt-6 h-80" role="status" aria-label="Loading overview"></div>
    }

    <div class="mt-8 grid gap-8 lg:grid-cols-2 [&>*]:min-w-0">
      <section class="flex flex-col">
        <div class="flex h-8 items-center justify-between gap-3">
          <h2>Failed jobs</h2>
          @if (failed.value()?.length) {
            <a
              class="button ghost small -mr-3"
              routerLink="/jobs"
              [queryParams]="{ status: 'DEAD' }"
              >See all<app-icon name="right"
            /></a>
          }
        </div>
        <ul class="panel list mt-3 flex flex-1 flex-col">
          @for (job of failed.value(); track job.id) {
            <li class="border-rule flex items-center gap-4 border-b px-4 py-3 last:border-0">
              <div class="min-w-0 flex-1">
                <p class="flex flex-wrap items-baseline gap-x-3">
                  <strong class="break-words">{{ job.stepName ?? typeText(job.type) }}</strong>
                  <span class="text-soft text-sm">{{ when(job.finishedAt) }}</span>
                </p>
                <p class="text-soft truncate" [title]="job.lastError">{{ job.lastError }}</p>
              </div>
              @if (job.workflowRunId) {
                <a class="button small" [routerLink]="['/runs', job.workflowRunId]">Open run</a>
              } @else {
                <button type="button" class="button small" (click)="retry(job)">
                  <app-icon name="retry" />Retry
                </button>
              }
            </li>
          } @empty {
            <li class="text-soft grid min-h-20 flex-1 place-items-center px-4 py-3 text-center">
              {{ failed.value() ? 'Nothing has failed. All clear.' : 'Loading…' }}
            </li>
          }
        </ul>
      </section>

      <section class="flex flex-col">
        <h2 class="flex h-8 items-center">Coming up</h2>
        <ul class="panel list mt-3 flex flex-1 flex-col">
          @for (workflow of upcoming(); track workflow.id) {
            <li class="border-rule flex items-center gap-4 border-b px-4 py-3 last:border-0">
              <div class="min-w-0 flex-1">
                <a
                  class="hover:text-route font-bold break-words"
                  [routerLink]="['/workflows', workflow.id]"
                  >{{ workflow.name }}</a
                >
                <p class="text-soft">{{ describe(workflow.schedule!) }}</p>
              </div>
              <span class="text-right">{{ when(workflow.nextRunAt) }}</span>
            </li>
          } @empty {
            <li class="text-soft grid min-h-20 flex-1 place-items-center px-4 py-3 text-center">
              No workflow has a schedule. You can set one while editing a workflow.
            </li>
          }
        </ul>
      </section>
    </div>

    @if (latest().length) {
      <section class="mt-8">
        <h2>Latest runs</h2>
        <ul class="panel list mt-3 flex flex-1 flex-col">
          @for (item of latest(); track item.run.id) {
            <li class="border-rule border-b last:border-0">
              <a
                class="row grid grid-cols-[8rem_1fr_auto] items-center gap-4 px-4 py-3"
                [routerLink]="['/runs', item.run.id]"
              >
                <app-status [status]="item.run.status" />
                <strong class="min-w-0 break-words">{{ item.name }}</strong>
                <span class="text-soft text-right">{{ when(item.run.createdAt) }}</span>
              </a>
            </li>
          }
        </ul>
      </section>
    }
  `,
})
export class OverviewPage {
  protected readonly auth = inject(Auth);
  private readonly api = inject(Api);
  private readonly toast = inject(Toast);

  protected readonly when = when;
  protected readonly typeText = typeText;
  protected readonly describe = describeSchedule;
  protected readonly periods = [
    { name: 'hour', text: 'Last hour' },
    { name: 'day', text: 'Last day' },
  ] as const;

  protected readonly period = signal<'hour' | 'day'>('hour');
  protected readonly problem = signal<string | undefined>(undefined);
  /** Counts up every minute, because the chart also has to move on when nothing happens. */
  private readonly minute = signal(0);

  protected readonly activity = liveData<Activity>(
    () => `/api/activity?period=${this.period()}&minute=${this.minute()}`,
  );
  protected readonly failed = liveData<Job[]>(() => '/api/jobs?status=DEAD&limit=5');
  protected readonly workflows = liveData<Workflow[]>(() => '/api/workflows');
  private readonly runs = liveData<WorkflowRun[]>(() => '/api/runs/latest');
  private readonly anyJob = liveData<Job[]>(() => '/api/jobs?limit=1');

  protected readonly isNew = computed(
    () => this.workflows.value()?.length === 0 && this.anyJob.value()?.length === 0,
  );
  protected readonly figures = computed(() => {
    const { completed, failed, typicalMillis } = this.activity.value()!;
    const time =
      typicalMillis === null
        ? '–'
        : typicalMillis < 1000
          ? `${typicalMillis} ms`
          : `${(typicalMillis / 1000).toFixed(1)} s`;
    return [
      { name: 'Jobs finished', count: completed },
      { name: 'Failed', count: failed },
      { name: 'Typical time per job', text: time },
    ];
  });
  protected readonly upcoming = computed(() =>
    (this.workflows.value() ?? [])
      .filter((workflow) => workflow.nextRunAt)
      .sort((a, b) => a.nextRunAt!.localeCompare(b.nextRunAt!))
      .slice(0, 5),
  );
  protected readonly latest = computed(() => {
    const names = new Map(this.workflows.value()?.map(({ id, name }) => [id, name]));
    return [...(this.runs.value() ?? [])]
      .sort((a, b) => b.createdAt.localeCompare(a.createdAt))
      .slice(0, 5)
      .map((run) => ({ run, name: names.get(run.workflowId) ?? '' }));
  });

  constructor() {
    const timer = setInterval(() => this.minute.update((minute) => minute + 1), 60_000);
    inject(DestroyRef).onDestroy(() => clearInterval(timer));
  }

  protected async retry(job: Job): Promise<void> {
    try {
      this.problem.set(undefined);
      await this.api.retryJob(job.id);
      this.toast.show('The job runs again');
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}
