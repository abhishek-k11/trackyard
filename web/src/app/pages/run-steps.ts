import { Component, computed, effect, input, output, signal } from '@angular/core';
import { StepRun, WorkflowRun } from '../api';
import { FailureHelp } from '../failure-help';
import { duration, jsonText, statusColor } from '../format';
import { StatusBadge } from '../status-badge';

/** The steps of a run, with bars that show when each one ran. */
@Component({
  selector: 'app-run-steps',
  imports: [FailureHelp, StatusBadge],
  template: `
    <ul class="border-rule bg-surface rounded-lg border">
      @for (row of rows(); track row.step.jobId) {
        <li class="border-rule border-b px-4 py-3 last:border-0">
          <div
            class="grid items-center gap-x-5 gap-y-2 sm:grid-cols-[7rem_11rem_1fr_11rem] [&>*]:min-w-0"
          >
            <app-status [status]="row.step.status" />
            <strong class="pt-0.5 break-words">{{ row.step.name }}</strong>
            <div class="bg-ground h-4 rounded-full" aria-hidden="true">
              @if (row.width) {
                <div
                  class="h-4 min-w-2 rounded-full"
                  [style.margin-left.%]="row.left"
                  [style.width.%]="row.width"
                  [style.background]="row.color"
                ></div>
              }
            </div>
            <span class="text-soft pt-0.5 tabular-nums sm:text-right">{{ row.note }}</span>
          </div>
          @if (row.step.lastError) {
            <p class="mt-2 break-words">{{ row.step.lastError }}</p>
            <app-failure-help [jobId]="row.step.jobId" [error]="row.step.lastError" />
          }
          @if (row.step.result !== null) {
            <details class="mt-2">
              <summary class="link w-fit">Result</summary>
              <pre class="code mt-2">{{ json(row.step.result) }}</pre>
            </details>
          }
          @if (row.step.status === 'DEAD') {
            <button type="button" class="button mt-3" (click)="retry.emit(row.step)">
              Retry step
            </button>
          }
        </li>
      }
    </ul>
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
