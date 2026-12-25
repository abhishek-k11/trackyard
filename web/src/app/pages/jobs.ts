import { Component, computed, effect, inject, input, linkedSignal, signal } from '@angular/core';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { Api, Job, JobStatus, STATUSES } from '../api';
import { FailureHelp } from '../failure-help';
import { JobLog } from '../job-log';
import { STATUS_TEXT, duration, jsonText, parsePayload, statusColor, when } from '../format';
import { errorMessage, liveData } from '../live';
import { PayloadEditor, jobTypes, typeHelp, typeIcon, typeText } from '../payload';
import { StatusBadge } from '../ui/status-badge';
import { Toast } from '../ui/toast';
import { Drawer } from '../ui/drawer';
import { Icon } from '../ui/icon';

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
  imports: [Drawer, FailureHelp, Icon, JobLog, PayloadEditor, RouterLink, StatusBadge],
  template: `
    <div class="page-head">
      <h1>Jobs</h1>
      <button type="button" class="button primary" (click)="adding.set(true)">
        <app-icon name="plus" />Add job
      </button>
    </div>
    @if (jobs.error() ?? stats.error() ?? (adding() ? undefined : problem()); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }

    <!-- Every job travels along this map. Each stop shows how many are there and filters the list. -->
    <section
      aria-label="Filter by status"
      class="panel paper mt-6 overflow-hidden px-1 py-6 sm:px-4"
    >
      <div class="relative h-56">
        <svg
          aria-hidden="true"
          class="absolute inset-0 size-full"
          viewBox="0 0 800 224"
          preserveAspectRatio="none"
        >
          <g fill="none" stroke-width="8" stroke-linecap="round">
            <path
              d="M100 32 C200 32 200 144 300 144"
              stroke="var(--color-cancelled)"
              vector-effect="non-scaling-stroke"
            />
            <path
              d="M500 32 C600 32 600 144 700 144"
              stroke="var(--color-dead)"
              vector-effect="non-scaling-stroke"
            />
            <path d="M100 32 H700" stroke="var(--color-route)" vector-effect="non-scaling-stroke" />
            @if (busy()) {
              <path
                class="traffic"
                d="M300 32 H700"
                stroke="var(--color-surface)"
                stroke-width="4"
                vector-effect="non-scaling-stroke"
              />
            }
          </g>
        </svg>
        <div class="absolute inset-0 grid grid-cols-4 grid-rows-2">
          @for (stop of stops; track stop.status) {
            <button
              type="button"
              class="stop-button"
              [style.--tone]="color(stop.status)"
              [style.grid-column]="stop.column"
              [style.grid-row]="stop.row"
              [attr.aria-pressed]="filter() === stop.status"
              (click)="filter.set(filter() === stop.status ? undefined : stop.status)"
            >
              <span class="station-ring"></span>
              @for (count of [stats.value()?.[stop.status]]; track count) {
                <span class="pop text-2xl leading-8 font-extrabold tabular-nums">{{
                  count?.toLocaleString() ?? '–'
                }}</span>
              }
              <span class="bg-surface text-soft rounded px-1 text-sm font-semibold">{{
                names[stop.status]
              }}</span>
            </button>
          }
        </div>
      </div>
    </section>

    <div class="mt-8 mb-3 flex flex-wrap items-center gap-x-3 gap-y-2">
      <h2>
        {{ filter() ? names[filter()!] + ' jobs' : onlyType() ? 'Jobs of this type' : 'All jobs' }}
      </h2>
      @if (filter() || onlyType()) {
        <button type="button" class="button small" (click)="showAll()">
          <app-icon name="close" />Clear filter
        </button>
      }
      @if (jobs.value()?.length === limit()) {
        <p class="text-soft text-sm">Newest {{ limit() }}</p>
      }
      <select
        class="field mt-0 ml-auto w-auto"
        aria-label="Job type"
        #only
        (change)="onlyType.set(only.value)"
      >
        <option value="" [selected]="!onlyType()">All types</option>
        @for (item of types.value(); track item.type) {
          <option [value]="item.type" [selected]="item.type === onlyType()">
            {{ typeText(item.type) }}
          </option>
        }
      </select>
    </div>

    @if (jobs.value()?.length) {
      <div class="panel overflow-hidden">
        <table class="w-full table-fixed text-left">
          <colgroup>
            <col class="w-34 md:w-[17%]" />
            <col />
            <col class="hidden w-[12%] md:table-column" />
            <col class="hidden w-[20%] md:table-column" />
            <col class="hidden w-[14%] md:table-column" />
            <col class="w-14" />
          </colgroup>
          <thead class="border-rule text-soft border-b text-sm">
            <tr>
              @for (
                heading of ['Status', 'Job', 'Attempts', 'Added', 'Took', ''];
                track heading;
                let i = $index
              ) {
                <th
                  scope="col"
                  class="px-4 py-3 font-semibold"
                  [class]="i > 1 && i < 5 ? 'hidden md:table-cell' : ''"
                >
                  {{ heading }}
                </th>
              }
            </tr>
          </thead>
          <tbody class="list">
            @for (job of jobs.value(); track job.id) {
              <tr
                class="row border-rule cursor-pointer border-b last:border-0"
                (click)="open.set(job)"
              >
                <td class="px-4 py-2.5"><app-status [status]="job.status" /></td>
                <td class="px-4 py-2.5">
                  <span class="flex min-w-0 items-center gap-3">
                    <span class="type-icon max-sm:hidden"
                      ><app-icon [name]="typeIcon(job.type)"
                    /></span>
                    <span>
                      <strong class="block leading-tight break-words">{{
                        job.stepName ?? typeText(job.type)
                      }}</strong>
                      @if (job.stepName) {
                        <span class="text-soft text-sm">{{ typeText(job.type) }}</span>
                      }
                      <span class="text-soft block text-sm md:hidden">{{
                        when(job.createdAt)
                      }}</span>
                    </span>
                  </span>
                </td>
                <td class="hidden px-4 py-2.5 tabular-nums md:table-cell">
                  {{ job.attempts }} of {{ job.maxAttempts }}
                </td>
                <td class="hidden px-4 py-2.5 whitespace-nowrap tabular-nums md:table-cell">
                  {{ when(job.createdAt) }}
                </td>
                <td class="hidden px-4 py-2.5 whitespace-nowrap tabular-nums md:table-cell">
                  {{ took(job) }}
                </td>
                <td class="py-2.5 pr-3 text-right">
                  <button
                    type="button"
                    class="button ghost small square"
                    [attr.aria-label]="'Details of ' + (job.stepName ?? typeText(job.type))"
                    (click)="open.set(job)"
                  >
                    <app-icon name="right" />
                  </button>
                </td>
              </tr>
            }
          </tbody>
        </table>
      </div>
    } @else if (jobs.value()) {
      <div class="panel paper px-4 py-14 text-center">
        @if (filter() || onlyType()) {
          <p>No jobs match this filter right now.</p>
        } @else {
          <p>No jobs yet. Add one to see it travel along the map, or draw a workflow.</p>
          <div class="mt-5 flex flex-wrap justify-center gap-3">
            <button type="button" class="button" (click)="adding.set(true)">
              <app-icon name="plus" />Add a job
            </button>
            <a class="button" routerLink="/workflows/new">
              <app-icon name="workflows" />Draw a workflow
            </a>
          </div>
        }
      </div>
    } @else if (!jobs.error()) {
      <div class="skeleton h-96" role="status" aria-label="Loading jobs"></div>
    }
    @if (limit() < 200 && jobs.value()?.length === limit()) {
      <button type="button" class="button mt-4" (click)="limit.set(200)">Show up to 200</button>
    }

    <app-drawer heading="Add job" [open]="adding()" (closed)="closeForm()">
      <form class="grid gap-5" (submit)="send($event)">
        <label>
          Type
          <select class="field" autofocus #type (change)="chooseType(type.value)">
            @for (item of types.value(); track item.type) {
              <option [value]="item.type" [selected]="item.type === chosenType()">
                {{ typeText(item.type) }}
              </option>
            }
          </select>
          <span class="text-soft mt-1.5 block text-sm font-normal">{{
            typeHelp(chosenType() ?? '')
          }}</span>
        </label>
        @for (type of [chosenType()]; track type) {
          @if (type) {
            <app-payload [type]="type" [value]="payload()" (changed)="typed.set($event)" />
          }
        }
        <label>
          Start (optional)
          <input class="field" type="datetime-local" #start (input)="startAt.set(start.value)" />
        </label>
        @if (problem(); as text) {
          <p role="alert" class="problem">{{ text }}</p>
        }
        <button class="button primary" [disabled]="!chosenType()">
          <app-icon name="plus" />Add job
        </button>
      </form>
    </app-drawer>

    <app-drawer
      [heading]="shown() ? (shown()!.stepName ?? typeText(shown()!.type)) : ''"
      [open]="!!open()"
      (closed)="open.set(undefined)"
    >
      @if (shown(); as job) {
        <div class="flex flex-wrap items-center gap-2">
          <app-status [status]="job.status" />
          <span class="text-soft text-sm"
            >{{ job.attempts }} of {{ job.maxAttempts }} attempts</span
          >
        </div>
        <div class="mt-4 flex flex-wrap gap-2 empty:hidden">
          @if (job.status === 'DEAD') {
            <button type="button" class="button primary" (click)="retry(job)">
              <app-icon name="retry" />Retry job
            </button>
          }
          @if (canCancel(job)) {
            <button type="button" class="button danger" (click)="cancel(job)">
              <app-icon name="stop" />Cancel job
            </button>
          }
          @if (job.workflowRunId) {
            <a class="button" [routerLink]="['/runs', job.workflowRunId]">
              <app-icon name="workflows" />Open run
            </a>
          }
        </div>
        @if (problem(); as text) {
          <p role="alert" class="problem mt-4">{{ text }}</p>
        }
        @if (job.lastError; as error) {
          <h3 class="mt-6 mb-1.5 font-bold">Last error</h3>
          <p class="code border-dead! font-sans! text-base!">{{ error }}</p>
          <app-failure-help [jobId]="job.id" [error]="error" />
        }
        @if (job.startedAt) {
          <h3 class="mt-6 mb-1.5 font-bold">Log</h3>
          <app-job-log [jobId]="job.id" />
        }
        @if (job.result !== null && job.result !== undefined) {
          <h3 class="mt-6 mb-1.5 font-bold">Result</h3>
          <pre class="code">{{ jsonText(job.result) }}</pre>
        }
        <h3 class="mt-6 mb-1.5 font-bold">Input</h3>
        <pre class="code">{{ jsonText(job.payload) }}</pre>
        <dl class="mt-6 grid grid-cols-[max-content_1fr] gap-x-6 gap-y-2.5">
          <dt class="text-soft">Type</dt>
          <dd>{{ typeText(job.type) }}</dd>
          <dt class="text-soft">Added</dt>
          <dd>{{ when(job.createdAt) }}</dd>
          @if (job.status === 'PENDING') {
            <dt class="text-soft">Runs after</dt>
            <dd>{{ when(job.runAt) }}</dd>
          }
          @if (took(job); as time) {
            <dt class="text-soft">Took</dt>
            <dd>{{ time }}</dd>
          }
          <dt class="text-soft">Id</dt>
          <dd class="font-mono text-sm break-all">{{ job.id }}</dd>
        </dl>
      }
    </app-drawer>
  `,
  styles: `
    .stop-button {
      display: flex;
      flex-direction: column;
      align-items: center;
      align-self: start;
      justify-self: center;
      min-width: 6.25rem;
      padding: 0.25rem 0.5rem 0.375rem;
      border-radius: 1rem;
      transition: background-color 0.2s;
    }
    .stop-button[aria-pressed='true'] {
      background: color-mix(in srgb, var(--tone) 16%, var(--color-surface));
      outline: 1.5px solid color-mix(in srgb, var(--tone) 60%, transparent);
    }
    .station-ring {
      width: 3rem;
      height: 3rem;
      margin-top: 0.25rem;
      border: 9px solid var(--tone);
      border-radius: 50%;
      background: var(--color-surface);
      transition:
        transform 0.25s cubic-bezier(0.3, 1.6, 0.5, 1),
        border-width 0.25s;
    }
    .stop-button:hover .station-ring {
      transform: scale(1.12);
    }
    .stop-button[aria-pressed='true'] .station-ring {
      border-width: 15px;
    }
  `,
})
export class JobsPage {
  private readonly api = inject(Api);
  private readonly toast = inject(Toast);
  private readonly router = inject(Router);

  protected readonly stops = STOPS;
  protected readonly names = STATUS_TEXT;
  protected readonly color = statusColor;
  protected readonly when = when;
  protected readonly typeText = typeText;
  protected readonly typeHelp = typeHelp;
  protected readonly typeIcon = typeIcon;
  protected readonly jsonText = jsonText;

  /** Links can open this page with a filter: /jobs?status=DEAD */
  protected readonly filter = signal(
    STATUSES.find(
      (status) => status === inject(ActivatedRoute).snapshot.queryParamMap.get('status'),
    ),
  );
  protected readonly onlyType = signal('');
  protected readonly limit = signal(50);
  protected readonly startAt = signal('');
  /** The job whose details are open. */
  protected readonly open = signal<Job | undefined>(undefined);
  /** Links can open the form: /jobs?add=job */
  readonly add = input<string>();
  protected readonly adding = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  protected readonly stats = liveData<Record<JobStatus, number>>(() => '/api/stats');
  protected readonly types = jobTypes();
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
    this.open() ? `/api/jobs/${this.open()!.id}` : undefined,
  );
  /** Stays filled while the panel slides out. */
  protected readonly shown = linkedSignal<Job | undefined, Job | undefined>({
    source: () => {
      const loaded = this.details.value();
      return loaded && loaded.id === this.open()?.id ? loaded : this.open();
    },
    computation: (job, last) => job ?? last?.value,
  });
  /** Whether something is on its way, so the map shows traffic. */
  protected readonly busy = computed(() => {
    const stats = this.stats.value();
    return !!stats && stats.RUNNING > 0;
  });

  private readonly picked = signal<string | undefined>(undefined);
  protected readonly chosenType = computed(() => this.picked() ?? this.types.value()?.[0]?.type);
  protected readonly typed = signal<string | undefined>(undefined);
  /** What the user typed, or else the example for the chosen type. */
  protected readonly payload = computed(() => {
    const example = this.types.value()?.find((item) => item.type === this.chosenType());
    return this.typed() ?? JSON.stringify(example?.examplePayload ?? {});
  });

  constructor() {
    effect(() => {
      if (this.add()) {
        this.adding.set(true);
      }
    });
  }

  /** Also forgets the address, so the same link works again. */
  protected closeForm(): void {
    this.adding.set(false);
    if (this.add()) {
      void this.router.navigate([], { queryParams: { add: null }, replaceUrl: true });
    }
  }

  protected chooseType(type: string): void {
    this.picked.set(type);
    this.typed.set(undefined);
  }

  protected took(job: Job): string {
    return job.status === 'COMPLETED' || job.status === 'DEAD'
      ? duration(job.startedAt, job.finishedAt)
      : '';
  }

  protected async send(event: Event): Promise<void> {
    event.preventDefault();
    await this.attempt(async () => {
      await this.api.addJob({
        type: this.chosenType()!,
        payload: parsePayload(this.payload()),
        runAt: this.startAt() ? new Date(this.startAt()).toISOString() : undefined,
      });
      this.adding.set(false);
      this.toast.show('Job added');
    });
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
    return this.attempt(async () => {
      await this.api.cancelJob(job.id);
      this.toast.show('Job cancelled');
    });
  }

  protected retry(job: Job): Promise<void> {
    return this.attempt(async () => {
      await this.api.retryJob(job.id);
      this.toast.show('The job runs again');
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
