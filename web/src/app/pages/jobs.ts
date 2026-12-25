import { Component, computed, inject, signal } from '@angular/core';
import { RouterLink } from '@angular/router';
import { Api, Job, JobStatus, JobType } from '../api';
import { STATUS_TEXT, duration, parsePayload, statusColor, when } from '../format';
import { errorMessage, liveData } from '../live';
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
  imports: [StatusBadge, RouterLink],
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
        class="border-rule mt-4 grid gap-4 rounded-lg border bg-white p-4 md:grid-cols-2"
        (submit)="add($event)"
      >
        <label>
          Type
          <select class="field" #type (change)="chooseType(type.value)">
            @for (item of types.value(); track item.type) {
              <option [value]="item.type" [selected]="item.type === chosenType()">
                {{ item.type }}
              </option>
            }
          </select>
        </label>
        <label>
          Payload (JSON)
          <textarea
            class="field"
            rows="2"
            spellcheck="false"
            [value]="payload()"
            #text
            (input)="typed.set(text.value)"
          ></textarea>
        </label>
        <div class="md:col-span-2">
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
              class="mt-1.5 grid size-11 place-items-center rounded-full border-[9px] bg-white group-hover:scale-110"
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

    <div class="mt-4 mb-2 flex flex-wrap items-baseline gap-x-4">
      <h2>{{ filter() ? names[filter()!] + ' jobs' : 'All jobs' }}</h2>
      @if (jobs.value()?.length === 50) {
        <p class="text-soft">Showing the newest 50</p>
      }
      @if (filter()) {
        <button type="button" class="link" (click)="filter.set(undefined)">Show all</button>
      }
    </div>

    <div class="border-rule overflow-x-auto rounded-lg border bg-white">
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
                  {{ job.stepName ?? job.type }}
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
                    @if (job.status === 'DEAD') {
                      <button type="button" class="button mt-4" (click)="retry(job)">
                        Retry job
                      </button>
                    }
                  </td>
                </tr>
              }
            }
          </tbody>
        </table>
      } @else if (jobs.value()) {
        <p class="px-4 py-8 text-center">
          {{
            filter()
              ? 'No jobs with this status right now.'
              : 'No jobs yet. Add one to see it travel along the map.'
          }}
        </p>
      } @else {
        <p class="text-soft px-4 py-8 text-center">Loading jobs…</p>
      }
    </div>
  `,
})
export class JobsPage {
  private readonly api = inject(Api);

  protected readonly stops = STOPS;
  protected readonly names = STATUS_TEXT;
  protected readonly color = statusColor;
  protected readonly when = when;
  protected readonly json = JSON.stringify;

  protected readonly filter = signal<JobStatus | undefined>(undefined);
  protected readonly open = signal<string | undefined>(undefined);
  protected readonly adding = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  protected readonly stats = liveData<Record<JobStatus, number>>(() => '/api/stats');
  protected readonly types = liveData<JobType[]>(() => '/api/job-types');
  protected readonly jobs = liveData<Job[]>(() =>
    this.filter() ? `/api/jobs?status=${this.filter()}` : '/api/jobs',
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
    await this.attempt(() => this.api.addJob(this.chosenType()!, parsePayload(this.payload())));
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
