import { Component, computed, input, signal } from '@angular/core';
import { Activity } from '../api';

const time = (date: Date) => date.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' });

/** The next round number, so the scale is easy to read. */
function roundUp(value: number): number {
  const size = 10 ** Math.floor(Math.log10(Math.max(1, value)));
  return Math.max(
    4,
    [1, 2, 4, 6, 8, 10].map((step) => step * size).find((step) => step >= value)!,
  );
}

/** Bars of finished and failed jobs over time. */
@Component({
  selector: 'app-activity-chart',
  host: { class: 'block' },
  template: `
    <div class="flex gap-5 text-sm" aria-hidden="true">
      <span class="flex items-center gap-2">
        <span class="bg-completed size-3 rounded-sm"></span><span>Finished</span>
      </span>
      <span class="flex items-center gap-2">
        <span class="bg-dead size-3 rounded-sm"></span><span>Failed</span>
      </span>
    </div>
    <div class="mt-3 grid grid-cols-[auto_1fr] gap-x-3">
      <div class="text-soft relative h-44 w-8 text-right text-sm tabular-nums" aria-hidden="true">
        <span class="absolute right-0 -top-2.5">{{ top().toLocaleString() }}</span>
        <span class="absolute right-0 top-1/2 -translate-y-1/2">{{
          (top() / 2).toLocaleString()
        }}</span>
        <span class="absolute right-0 -bottom-2.5">0</span>
      </div>
      <div
        class="relative h-44"
        role="img"
        [attr.aria-label]="summary()"
        (mouseleave)="over.set(undefined)"
      >
        <div class="border-rule absolute inset-x-0 top-0 border-t"></div>
        <div class="border-rule absolute inset-x-0 top-1/2 border-t"></div>
        <div class="border-rule absolute inset-x-0 bottom-0 border-t"></div>
        <div class="absolute inset-0 flex">
          @for (bar of bars(); track bar.start) {
            <div
              class="column flex h-full flex-1 flex-col justify-end gap-0.5 rounded-t-md px-px sm:px-[3px]"
              [style.--i]="$index"
              [class.bg-ground]="over() === $index"
              (mouseenter)="over.set($index)"
              (click)="over.set($index)"
            >
              @if (bar.failed) {
                <div
                  class="bar bg-dead min-h-1 rounded-t"
                  [style.height.%]="bar.failedHeight"
                ></div>
              }
              @if (bar.completed) {
                <div
                  class="bar bg-completed min-h-1"
                  [class.rounded-t]="!bar.failed"
                  [style.height.%]="bar.completedHeight"
                ></div>
              }
            </div>
          }
        </div>
      </div>
      <span></span>
      <div class="text-soft mt-3 flex min-h-6 justify-between gap-3 text-sm">
        @if (hovered(); as bar) {
          <span class="text-ink mx-auto font-semibold tabular-nums">
            {{ bar.from }} to {{ bar.to }}: {{ bar.completed.toLocaleString() }} finished,
            {{ bar.failed.toLocaleString() }} failed
          </span>
        } @else {
          <span>{{ bars()[0]?.from }}</span>
          <span>Now</span>
        }
      </div>
    </div>
  `,
  styles: `
    .bar {
      transform-origin: bottom;
      transition: height 0.4s cubic-bezier(0.2, 0.9, 0.3, 1);
      animation: grow 0.5s cubic-bezier(0.2, 0.9, 0.3, 1) backwards;
      animation-delay: calc(var(--i) * 12ms);
    }
    @keyframes grow {
      from {
        transform: scaleY(0);
      }
    }
  `,
})
export class ActivityChart {
  readonly activity = input.required<Activity>();
  protected readonly over = signal<number | undefined>(undefined);

  protected readonly top = computed(() =>
    roundUp(Math.max(0, ...this.activity().bars.map((bar) => bar.completed + bar.failed))),
  );
  protected readonly bars = computed(() => {
    const { bars } = this.activity();
    const size = Date.parse(bars[1].start) - Date.parse(bars[0].start);
    return bars.map((bar) => ({
      ...bar,
      from: time(new Date(bar.start)),
      to: time(new Date(Date.parse(bar.start) + size)),
      completedHeight: (bar.completed / this.top()) * 100,
      failedHeight: (bar.failed / this.top()) * 100,
    }));
  });
  protected readonly hovered = computed(() => this.bars()[this.over() ?? -1]);
  protected readonly summary = computed(() => {
    const { completed, failed } = this.activity();
    return `${completed} jobs finished and ${failed} failed since ${this.bars()[0].from}.`;
  });
}
