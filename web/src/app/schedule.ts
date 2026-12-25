import { Component, computed, input, output, signal } from '@angular/core';
import { Schedule } from './api';

export const LOCAL_ZONE = Intl.DateTimeFormat().resolvedOptions().timeZone;

type Kind = 'off' | 'quarter' | 'hour' | 'day' | 'weekday' | 'custom';

const CHOICES: { kind: Kind; text: string }[] = [
  { kind: 'off', text: 'Only by hand' },
  { kind: 'quarter', text: 'Every 15 minutes' },
  { kind: 'hour', text: 'Every hour' },
  { kind: 'day', text: 'Every day' },
  { kind: 'weekday', text: 'Every weekday' },
  { kind: 'custom', text: 'Custom (cron)' },
];

/** Recognises the schedules this page can make itself. Everything else is "custom". */
function read(schedule: Schedule | null): { kind: Kind; time: string } {
  const none = { time: '09:00' };
  if (!schedule) {
    return { kind: 'off', ...none };
  }
  if (schedule.cron === '*/15 * * * *') {
    return { kind: 'quarter', ...none };
  }
  if (schedule.cron === '0 * * * *') {
    return { kind: 'hour', ...none };
  }
  const daily = /^(\d{1,2}) (\d{1,2}) \* \* (\*|1-5)$/.exec(schedule.cron);
  if (daily) {
    const [, minute, hour, days] = daily;
    const time = `${hour.padStart(2, '0')}:${minute.padStart(2, '0')}`;
    return { kind: days === '*' ? 'day' : 'weekday', time };
  }
  return { kind: 'custom', ...none };
}

/** A sentence such as "Every weekday at 09:00". */
export function describeSchedule(schedule: Schedule): string {
  const { kind, time } = read(schedule);
  const zone = schedule.zone === LOCAL_ZONE ? '' : ` (${schedule.zone})`;
  if (kind === 'custom') {
    return `Schedule ${schedule.cron}${zone}`;
  }
  const text = CHOICES.find((choice) => choice.kind === kind)!.text;
  return kind === 'day' || kind === 'weekday' ? `${text} at ${time}${zone}` : text;
}

/** Lets people pick when a workflow starts, without knowing cron. */
@Component({
  selector: 'app-schedule',
  host: { class: 'grid gap-3' },
  template: `
    <label>
      Starts
      <select class="field" #kind (change)="choose(kind.value)">
        @for (choice of choices; track choice.kind) {
          <option [value]="choice.kind" [selected]="choice.kind === current().kind">
            {{ choice.text }}
          </option>
        }
      </select>
    </label>
    @if (current().kind === 'day' || current().kind === 'weekday') {
      <label>
        Time
        <input
          class="field"
          type="time"
          #time
          [value]="current().time"
          (change)="setTime(time.value)"
        />
      </label>
    }
    @if (current().kind === 'custom') {
      <label>
        Minute, hour, day, month, weekday
        <input
          class="field font-mono"
          spellcheck="false"
          #cron
          [value]="value()?.cron ?? ''"
          (input)="emit(cron.value)"
          placeholder="30 8 1 * *"
        />
      </label>
    }
    @if (value(); as schedule) {
      <p class="text-soft text-sm">Times are in {{ schedule.zone }}.</p>
    }
  `,
})
export class ScheduleEditor {
  readonly value = input.required<Schedule | null>();
  readonly changed = output<Schedule | null>();

  protected readonly choices = CHOICES;
  /** Stays on "custom" while typing, also when the text matches one of the other choices. */
  private readonly custom = signal(false);
  protected readonly current = computed(() => {
    const found = read(this.value());
    return this.custom() && this.value() ? { ...found, kind: 'custom' as const } : found;
  });

  protected choose(kind: string): void {
    this.custom.set(kind === 'custom');
    switch (kind as Kind) {
      case 'off':
        return this.changed.emit(null);
      case 'quarter':
        return this.emit('*/15 * * * *');
      case 'hour':
        return this.emit('0 * * * *');
      case 'day':
        return this.emit('0 9 * * *');
      case 'weekday':
        return this.emit('0 9 * * 1-5');
      case 'custom':
        return this.emit(this.value()?.cron ?? '30 8 1 * *');
    }
  }

  protected setTime(time: string): void {
    const [hour, minute] = time.split(':').map(Number);
    if (Number.isInteger(hour) && Number.isInteger(minute)) {
      this.emit(`${minute} ${hour} * * ${this.current().kind === 'day' ? '*' : '1-5'}`);
    }
  }

  /** Keeps the time zone of an existing schedule, so opening it elsewhere changes nothing. */
  protected emit(cron: string): void {
    this.changed.emit({ cron: cron.trim(), zone: this.value()?.zone ?? LOCAL_ZONE });
  }
}
