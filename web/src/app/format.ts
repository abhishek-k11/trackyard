import { JobStatus, RunStatus } from './api';

export const STATUS_TEXT: Record<JobStatus | RunStatus, string> = {
  BLOCKED: 'Blocked',
  PENDING: 'Waiting',
  RUNNING: 'Running',
  COMPLETED: 'Completed',
  CANCELLED: 'Cancelled',
  DEAD: 'Failed',
  FAILED: 'Failed',
};

/** The CSS colour that stands for a status everywhere in the app. */
export function statusColor(status: JobStatus | RunStatus): string {
  return `var(--color-${status === 'FAILED' ? 'dead' : status.toLowerCase()})`;
}

/** The time alone for today, and the date as well for other days. */
export function when(time: string | null): string {
  if (!time) {
    return '';
  }
  const date = new Date(time);
  return date.toDateString() === new Date().toDateString()
    ? date.toLocaleTimeString()
    : date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
}

export function duration(start: string | null, end: string | null): string {
  if (!start || !end) {
    return '';
  }
  const seconds = Math.max(0, (Date.parse(end) - Date.parse(start)) / 1000);
  if (seconds < 1) {
    return 'under 1 s';
  }
  return seconds < 60
    ? `${seconds.toFixed(1)} s`
    : `${Math.floor(seconds / 60)} min ${Math.floor(seconds % 60)} s`;
}

/** Reads the text of a payload box. Throws an Error with a message for the user. */
export function parsePayload(text: string): unknown {
  if (!text.trim()) {
    return {};
  }
  try {
    return JSON.parse(text);
  } catch {
    throw new Error('The payload is not valid JSON. Example: {"seconds": 5}');
  }
}

/** Shows text as it is, and other results as readable JSON. */
export function jsonText(value: unknown): string {
  return typeof value === 'string' ? value : JSON.stringify(value, null, 2);
}
