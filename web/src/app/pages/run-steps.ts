import { Component, computed, effect, input, output, signal } from '@angular/core';
import { StepRun, WorkflowRun } from '../api';
import { FailureHelp } from '../failure-help';
import { JobLog } from '../job-log';
import { duration, jsonText, statusColor } from '../format';
import { StatusBadge } from '../ui/status-badge';
import { Icon } from '../ui/icon';

/** The steps of a run, with bars that show when each one ran. */
@Component({
  selector: 'app-run-steps',
  imports: [FailureHelp, Icon, JobLog, StatusBadge],
  template: `
    <ul class="panel list">
      @for (row of rows(); track row.step.jobId) {
        <li class="border-rule border-b px-4 py-3.5 last:border-0">
          <div
            class="grid items-center gap-x-5 gap-y-2 sm:grid-cols-[8rem_12rem_1fr_11rem] [&>*]:min-w-0"
          >
            <app-status [status]="row.step.status" />
            <strong class="break-words">{{ row.step.name }}</strong>
            <div class="bg-ground h-3 overflow-hidden rounded-full" aria-hidden="true">
              @if (row.width) {
                <div
                  class="time-bar h-3 min-w-2 rounded-full"
                  [class.live]="row.step.status === 'RUNNING'"
                  [style.margin-left.%]="row.left"
                  [style.width.%]="row.width"
                  [style.background-color]="row.color"
                ></div>
              }
            </div>
            <span class="text-soft tabular-nums sm:text-right">{{ row.note }}</span>
          </div>
          @if (row.step.now; as now) {
            <p class="text-soft mt-2 flex items-center gap-2 text-sm" aria-live="off">
              <app-icon name="right" class="text-route" />
              @for (line of [now]; track line) {
                <span class="new-line min-w-0 truncate">{{ line }}</span>
              }
            </p>
          }
          @if (row.step.lastError) {
            <p class="mt-2.5 break-words">{{ row.step.lastError }}</p>
            <app-failure-help [jobId]="row.step.jobId" [error]="row.step.lastError" />
          }
          <div class="mt-2.5 flex flex-wrap gap-2 empty:hidden">
            @if (row.step.status === 'DEAD') {
              <button type="button" class="button small" (click)="retry.emit(row.step)">
                <app-icon name="retry" />Retry step
              </button>
            }
            @for (part of parts(row.step); track part) {
              <button
                type="button"
                class="button small"
                [attr.aria-expanded]="isOpen(row.step, part)"
                [attr.aria-label]="part + ' of ' + row.step.name"
                (click)="toggle(row.step, part)"
              >
                <app-icon name="right" class="turn" />{{ part }}
              </button>
            }
          </div>
          @if (isOpen(row.step, 'Log')) {
            <app-job-log class="mt-2" [jobId]="row.step.jobId" />
          }
          @if (isOpen(row.step, 'Result')) {
            <pre class="code mt-2">{{ json(row.step.result) }}</pre>
          }
        </li>
      }
    </ul>
  `,
  styles: `
    .time-bar.live {
      background-image: linear-gradient(
        90deg,
        transparent,
        rgb(255 255 255 / 0.45),
        transparent
      ) !important;
      background-size: 5rem 100% !important;
      background-repeat: no-repeat !important;
      animation: sweep 1.3s linear infinite;
    }
    @keyframes sweep {
      from {
        background-position: -5rem 0;
      }
      to {
        background-position: calc(100% + 5rem) 0;
      }
    }
    .new-line {
      animation: arrive 0.25s ease-out;
    }
    @keyframes arrive {
      from {
        opacity: 0;
        transform: translateY(6px);
      }
    }
    .turn {
      transition: rotate 0.2s;
    }
    [aria-expanded='true'] .turn {
      rotate: 90deg;
    }
  `,
})
export class RunSteps {
  readonly run = input.required<WorkflowRun>();
  readonly retry = output<StepRun>();

  protected readonly json = jsonText;
  private readonly now = signal(Date.now());

  constructor() {
    const running = computed(() => this.run().status === 'RUNNING');
    effect((onCleanup) => {
      if (running()) {
        const timer = setInterval(() => this.now.set(Date.now()), 250);
        onCleanup(() => clearInterval(timer));
      }
    });
  }

  /** Which logs and results are shown, such as "Log 5e1f...". */
  private readonly open = signal<ReadonlySet<string>>(new Set());

  protected parts(step: StepRun): string[] {
    return [step.startedAt ? 'Log' : '', step.result === null ? '' : 'Result'].filter(Boolean);
  }

  protected isOpen(step: StepRun, part: string): boolean {
    return this.open().has(`${part} ${step.jobId}`);
  }

  protected toggle(step: StepRun, part: string): void {
    const next = new Set(this.open());
    const key = `${part} ${step.jobId}`;
    if (!next.delete(key)) {
      next.add(key);
    }
    this.open.set(next);
  }

  protected readonly rows = computed(() => {
    const { steps, createdAt, finishedAt } = this.run();
    const start = Date.parse(createdAt);
    const times = steps.flatMap((step) => [step.startedAt, step.finishedAt]);
    const latest = times.map((time) => (time ? Date.parse(time) : start));
    // The clock of this computer may be a little behind the server's
    const end = Math.max(finishedAt ? start : this.now(), start + 1000, ...latest);
    return steps.map((step) => {
      const isRunning = step.status === 'RUNNING';
      const from = step.startedAt ? Date.parse(step.startedAt) : undefined;
      const to = step.finishedAt ? Date.parse(step.finishedAt) : isRunning ? end : undefined;
      const drawn = from !== undefined && to !== undefined;
      return {
        step,
        color: statusColor(step.status),
        left: drawn ? ((from - start) / (end - start)) * 100 : 0,
        width: drawn ? Math.max(0.5, ((to - from) / (end - start)) * 100) : 0,
        note: this.note(step, isRunning ? new Date(end).toISOString() : step.finishedAt),
      };
    });
  });

  private note(step: StepRun, end: string | null): string {
    const attempts = step.attempts > 1 ? `${step.attempts} attempts` : '';
    return [duration(step.startedAt, end), attempts].filter(Boolean).join(', ');
  }
}
