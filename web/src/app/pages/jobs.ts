import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, Job, JobStatus, JobType } from '../api';
import { FailureHelp } from '../failure-help';
import { STATUS_TEXT, duration, jsonText, parsePayload, statusColor, when } from '../format';
import { errorMessage, liveData } from '../live';
import { PayloadEditor, typeText } from '../payload';
import { StatusBadge } from '../status-badge';

/** The route a job takes. Stops are placed on a grid of 4 columns and 2 rows. */
const STOPS: { status: JobStatus; column: number; row: number }[] = [
  { status: 'BLOCKED', column: 1, row: 1 },
  { status: 'PENDING', column: 2, row: 1 },
  { status: 'RUNNING', column: 3, row: 1 },
  { status: 'COMPLETED', column: 4, row: 1 },
  { status: 'CANCELLED', column: 2, row: 2 },
  { status: 'DEAD', column: 4, row: 2 },
];

@Component({
  selector: 'app-jobs',
  imports: [FailureHelp, PayloadEditor, StatusBadge, RouterLink],
  template: `
    <div class="flex flex-wrap items-center justify-between gap-3">
      <h1>Jobs</h1>
      <button
        type="button"
        class="button primary"
        (click)="adding.set(!adding())"
        [attr.aria-expanded]="adding()"
      >
        {{ adding() ? 'Close' : 'Add job' }}
      </button>
    </div>

    @if (adding()) {
      <form
        class="border-rule mt-4 grid gap-4 rounded-lg border bg-surface p-4 md:grid-cols-2"
        (submit)="add($event)"
      >
        <label>
          Type
          <select class="field" #type (change)="chooseType(type.value)">
            @for (item of types.value(); track item.type) {
              <option [value]="item.type" [selected]="item.type === chosenType()">
                {{ typeText(item.type) }}
              </option>
            }
          </select>
        </label>
        <label>
          Start (optional)
          <input class="field" type="datetime-local" #start (input)="startAt.set(start.value)" />
        </label>
        @for (type of [chosenType()]; track type) {
          @if (type) {
            <app-payload
              class="md:col-span-2 md:max-w-2xl"
              [type]="type"
              [value]="payload()"
              (changed)="typed.set($event)"
            />
          }
        }
        <div>
          <button class="button primary" [disabled]="!chosenType()">Add job</button>
        </div>
      </form>
    }
    @if (problem() ?? jobs.error() ?? stats.error(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }

    <!-- Every job travels along this map. Each stop shows how many are there and filters the list. -->
    <section aria-label="Filter by status" class="relative mt-6 h-56">
      <svg
        aria-hidden="true"
        class="absolute inset-0 size-full"
        viewBox="0 0 800 224"
        preserveAspectRatio="none"
      >
        <g fill="none" stroke-width="10" stroke-linecap="round" stroke-linejoin="round">
          <path
            d="M100 28 C200 28 200 140 300 140"
            stroke="var(--color-cancelled)"
            vector-effect="non-scaling-stroke"
          />
          <path
            d="M500 28 C600 28 600 140 700 140"
            stroke="var(--color-dead)"
            vector-effect="non-scaling-stroke"
          />
          <path d="M100 28 H700" stroke="var(--color-route)" vector-effect="non-scaling-stroke" />
        </g>
      </svg>
      <div class="absolute inset-0 grid grid-cols-4 grid-rows-2">
        @for (stop of stops; track stop.status) {
          <button
            type="button"
            class="group flex flex-col items-center self-start justify-self-center"
            [style.grid-column]="stop.column"
            [style.grid-row]="stop.row"
            [attr.aria-pressed]="filter() === stop.status"
            (click)="filter.set(filter() === stop.status ? undefined : stop.status)"
          >
            <span
              class="mt-1.5 grid size-11 place-items-center rounded-full border-[9px] bg-surface group-hover:scale-110"
              [style.border-color]="color(stop.status)"
              [style.background]="filter() === stop.status ? color(stop.status) : null"
            ></span>
            <span class="mt-1 text-2xl leading-7 font-extrabold tabular-nums">{{
              stats.value()?.[stop.status] ?? '–'
            }}</span>
            <span
              class="border-b-3 text-sm font-semibold sm:text-base"
              [class.border-transparent]="filter() !== stop.status"
              >{{ names[stop.status] }}</span
            >
          </button>
        }
      </div>
    </section>

    <div class="mt-4 mb-2 flex flex-wrap items-center gap-x-4 gap-y-2">
      <h2>
        {{ filter() ? names[filter()!] + ' jobs' : onlyType() ? 'Jobs of this type' : 'All jobs' }}
      </h2>
      @if (jobs.value()?.length === limit()) {
        <p class="text-soft">Showing the newest {{ limit() }}</p>
      }
      @if (filter() || onlyType()) {
        <button type="button" class="link" (click)="showAll()">Show all</button>
      }
      <label class="ml-auto flex items-center gap-2 font-normal">
        <span class="pt-0.5">Type</span>
        <select class="field mt-0 w-auto" #only (change)="onlyType.set(only.value)">
          <option value="" [selected]="!onlyType()">All types</option>
          @for (item of types.value(); track item.type) {
            <option [value]="item.type" [selected]="item.type === onlyType()">
              {{ typeText(item.type) }}
            </option>
          }
        </select>
      </label>
    </div>

    <div class="border-rule overflow-x-auto rounded-lg border bg-surface">
      @if (jobs.value()?.length) {
        <table class="w-full min-w-2xl text-left">
          <thead class="border-rule border-b">
            <tr>
              @for (heading of ['Status', 'Job', 'Attempts', 'Added', 'Took', '']; track heading) {
                <th scope="col" class="px-4 pt-3 pb-2 font-semibold">{{ heading }}</th>
              }
            </tr>
          </thead>
          <tbody>
            @for (job of jobs.value(); track job.id) {
              <tr class="border-rule border-b last:border-0">
                <td class="px-4 py-2"><app-status [status]="job.status" /></td>
                <td class="px-4 pt-3 pb-2">
                  {{ job.stepName ?? typeText(job.type) }}
                  @if (job.workflowRunId) {
                    <a class="link ml-2" [routerLink]="['/runs', job.workflowRunId]">Open run</a>
                  }
                </td>
                <td class="px-4 pt-3 pb-2 tabular-nums">
                  {{ job.attempts }} of {{ job.maxAttempts }}
                </td>
                <td class="px-4 pt-3 pb-2 whitespace-nowrap tabular-nums">
                  {{ when(job.createdAt) }}
                </td>
                <td class="px-4 pt-3 pb-2 whitespace-nowrap tabular-nums">{{ took(job) }}</td>
                <td class="px-4 pt-3 pb-2 text-right">
                  <button
                    type="button"
                    class="link"
                    [attr.aria-expanded]="open() === job.id"
                    [attr.aria-label]="'Details of ' + (job.stepName ?? job.type)"
                    (click)="open.set(open() === job.id ? undefined : job.id)"
                  >
                    {{ open() === job.id ? 'Hide' : 'Details' }}
                  </button>
                </td>
              </tr>
              @if (open() === job.id) {
                <tr class="border-rule bg-ground border-b">
                  <td colspan="6" class="px-4 py-4">
                    <dl class="grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2">
                      <dt class="font-semibold">Type</dt>
                      <dd>{{ job.type }}</dd>
                      <dt class="font-semibold">Payload</dt>
                      <dd class="font-mono text-sm break-all">{{ json(job.payload) }}</dd>
                      @if (details.value()?.result; as result) {
                        <dt class="font-semibold">Result</dt>
                        <dd>
                          <pre class="code">{{ jsonText(result) }}</pre>
                        </dd>
                      }
                      @if (job.lastError) {
                        <dt class="font-semibold">Last error</dt>
                        <dd class="break-words">{{ job.lastError }}</dd>
                      }
                      @if (job.status === 'PENDING') {
                        <dt class="font-semibold">Runs after</dt>
                        <dd>{{ when(job.runAt) }}</dd>
                      }
                      <dt class="font-semibold">Id</dt>
                      <dd class="font-mono text-sm break-all">{{ job.id }}</dd>
                    </dl>
                    @if (job.lastError) {
                      <app-failure-help [jobId]="job.id" [error]="job.lastError" />
                    }
                    @if (job.status === 'DEAD') {
                      <button type="button" class="button mt-4" (click)="retry(job)">
                        Retry job
                      </button>
                    }
                    @if (canCancel(job)) {
                      <button type="button" class="button mt-4" (click)="cancel(job)">
                        Cancel job
                      </button>
                    }
                  </td>
                </tr>
              }
            }
          </tbody>
        </table>
      } @else if (jobs.value()) {
        <div class="px-4 py-10 text-center">
          @if (filter() || onlyType()) {
            <p>No jobs match this filter right now.</p>
          } @else {
            <p>No jobs yet. Add one to see it travel along the map, or draw a workflow.</p>
            <div class="mt-4 flex flex-wrap justify-center gap-3">
              <button type="button" class="button" (click)="adding.set(true)">Add a job</button>
              <a class="button" routerLink="/workflows/new">Draw a workflow</a>
            </div>
          }
        </div>
      } @else {
        <p class="text-soft px-4 py-8 text-center">Loading jobs…</p>
      }
    </div>
    @if (limit() < 200 && jobs.value()?.length === limit()) {
      <button type="button" class="button mt-4" (click)="limit.set(200)">Show up to 200</button>
    }
  `,
})
export class JobsPage {
  private readonly api = inject(Api);

  protected readonly stops = STOPS;
  protected readonly names = STATUS_TEXT;
  protected readonly color = statusColor;
  protected readonly when = when;
  protected readonly typeText = typeText;
  protected readonly json = JSON.stringify;
  protected readonly jsonText = jsonText;

  protected readonly filter = signal<JobStatus | undefined>(undefined);
  protected readonly onlyType = signal('');
  protected readonly limit = signal(50);
  protected readonly startAt = signal('');
  protected readonly open = signal<string | undefined>(undefined);
  protected readonly adding = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  protected readonly stats = liveData<Record<JobStatus, number>>(() => '/api/stats');
  protected readonly types = liveData<JobType[]>(() => '/api/job-types');
  protected readonly jobs = liveData<Job[]>(() =>
    [
      `/api/jobs?limit=${this.limit()}`,
      this.filter() ? `status=${this.filter()}` : '',
      this.onlyType() ? `type=${encodeURIComponent(this.onlyType())}` : '',
    ]
      .filter(Boolean)
      .join('&'),
  );
  /** Lists leave results out, so the open job is loaded on its own. */
  protected readonly details = liveData<Job>(() =>
    this.open() ? `/api/jobs/${this.open()}` : undefined,
  );

  private readonly picked = signal<string | undefined>(undefined);
  protected readonly chosenType = computed(() => this.picked() ?? this.types.value()?.[0]?.type);
  protected readonly typed = signal<string | undefined>(undefined);
  /** What the user typed, or else the example for the chosen type. */
  protected readonly payload = computed(() => {
    const example = this.types.value()?.find((item) => item.type === this.chosenType());
    return this.typed() ?? JSON.stringify(example?.examplePayload ?? {});
  });

  protected chooseType(type: string): void {
    this.picked.set(type);
    this.typed.set(undefined);
  }

  protected took(job: Job): string {
    return job.status === 'COMPLETED' || job.status === 'DEAD'
      ? duration(job.startedAt, job.finishedAt)
      : '';
  }

  protected async add(event: Event): Promise<void> {
    event.preventDefault();
    await this.attempt(() =>
      this.api.addJob({
        type: this.chosenType()!,
        payload: parsePayload(this.payload()),
        runAt: this.startAt() ? new Date(this.startAt()).toISOString() : undefined,
      }),
    );
  }

  protected showAll(): void {
    this.filter.set(undefined);
    this.onlyType.set('');
  }

  /** Workflow steps are cancelled together, on the page of their run. */
  protected canCancel(job: Job): boolean {
    return !job.workflowRunId && (job.status === 'PENDING' || job.status === 'RUNNING');
  }

  protected cancel(job: Job): Promise<void> {
    return this.attempt(() => this.api.cancelJob(job.id));
  }

  protected retry(job: Job): Promise<void> {
    return this.attempt(() => this.api.retryJob(job.id));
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
