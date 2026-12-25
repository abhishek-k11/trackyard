import { Component, computed, input } from '@angular/core';
import { JobStatus, RunStatus } from '../api';
import { STATUS_TEXT, statusColor } from '../format';

@Component({
  selector: 'app-status',
  host: { class: 'chip', '[style.--tone]': 'color()', '[class.live]': "status() === 'RUNNING'" },
  template: `<span class="dot"></span><span>{{ text() }}</span>`,
})
export class StatusBadge {
  readonly status = input.required<JobStatus | RunStatus>();
  protected readonly color = computed(() => statusColor(this.status()));
  protected readonly text = computed(() => STATUS_TEXT[this.status()]);
}
