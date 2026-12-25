import { Component, computed, input } from '@angular/core';
import { JobStatus, RunStatus } from './api';
import { STATUS_TEXT, statusColor } from './format';

/** A small station ring with the status next to it. */
@Component({
  selector: 'app-status',
  host: { class: 'inline-flex items-center gap-2 font-semibold whitespace-nowrap' },
  template: `
    <span
      class="size-4 shrink-0 rounded-full border-4 bg-surface"
      [style.border-color]="color()"
    ></span>
    <span class="pt-0.5">{{ text() }}</span>
  `,
})
export class StatusBadge {
  readonly status = input.required<JobStatus | RunStatus>();
  protected readonly color = computed(() => statusColor(this.status()));
  protected readonly text = computed(() => STATUS_TEXT[this.status()]);
}
