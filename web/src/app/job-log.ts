import { Component, ElementRef, afterRenderEffect, computed, inject, input } from '@angular/core';
import { LogLine } from './api';
import { liveData } from './live';

const time = (at: string) =>
  new Date(at).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', second: '2-digit' });

/** What a job wrote while it worked. New lines appear by themselves. */
@Component({
  selector: 'app-job-log',
  host: { class: 'code block', role: 'log', 'aria-label': 'Log', tabindex: '0' },
  template: `
    @for (line of lines(); track line.id) {
      @if (line.heading) {
        <p class="text-route mt-2 font-semibold first:mt-0">Attempt {{ line.attempt }}</p>
      }
      <p class="flex gap-3">
        <time class="text-soft shrink-0" [attr.datetime]="line.at">{{ line.time }}</time>
        <span class="min-w-0 break-words">{{ line.text }}</span>
      </p>
    } @empty {
      <p class="text-soft">
        {{ log.error() ?? (log.value() ? 'Nothing was written.' : 'Loading…') }}
      </p>
    }
  `,
})
export class JobLog {
  readonly jobId = input.required<string>();

  protected readonly log = liveData<LogLine[]>(() => `/api/jobs/${this.jobId()}/log`);
  protected readonly lines = computed(() => {
    const lines = this.log.value() ?? [];
    const many = lines.some((line) => line.attempt !== lines[0].attempt);
    return lines.map((line, index) => ({
      ...line,
      time: time(line.at),
      heading: many && line.attempt !== lines[index - 1]?.attempt,
    }));
  });

  constructor() {
    const box = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    let follow = true;
    box.addEventListener('scroll', () => {
      follow = box.scrollTop + box.clientHeight > box.scrollHeight - 30;
    });
    // Follows new lines, unless the reader scrolled up
    afterRenderEffect(() => {
      this.lines();
      if (follow) {
        box.scrollTop = box.scrollHeight;
      }
    });
  }
}
