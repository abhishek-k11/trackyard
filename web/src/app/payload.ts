import { Component, computed, effect, input, output, signal, untracked } from '@angular/core';
import { JobType } from './api';
import { liveData } from './live';
import { Icon, IconName } from './ui/icon';

/** The types that come with Trackyard, the most useful first. */
const TYPES: Record<string, { icon: IconName; text: string; help: string }> = {
  'http.request': {
    icon: 'globe',
    text: 'Web request',
    help: 'Calls a web address and returns the answer.',
  },
  'table.summary': {
    icon: 'sum',
    text: 'Add up a table',
    help: 'Counts, totals and averages, for the whole table and per group.',
  },
  'text.write': {
    icon: 'text',
    text: 'Write text',
    help: 'Makes a message or report from earlier results.',
  },
  'email.send': { icon: 'mail', text: 'Send email', help: 'Sends a plain text email.' },
  'alert.send': {
    icon: 'bell',
    text: 'Send alert',
    help: 'Tells the team that a workflow failed. Trackyard adds these itself.',
  },
  'demo.sleep': {
    icon: 'clock',
    text: 'Wait',
    help: 'Waits, then passes on a result if you set one.',
  },
  'demo.flaky': {
    icon: 'bolt',
    text: 'Fail on purpose',
    help: 'For practice: fails a number of times first, so you can see retries.',
  },
};

/** A readable name for a job type. Types from your own code keep the name they have there. */
export function typeText(type: string): string {
  return TYPES[type]?.text ?? type;
}

export function typeIcon(type: string): IconName {
  return TYPES[type]?.icon ?? 'box';
}

export function typeHelp(type: string): string {
  return TYPES[type]?.help ?? '';
}

/** Loads the job types this server offers, in a sensible order. Your own types come first. */
export function jobTypes() {
  const loaded = liveData<JobType[]>(() => '/api/job-types');
  const order = Object.keys(TYPES);
  return {
    value: computed(() => {
      const types = loaded.value();
      return types && [...types].sort((a, b) => order.indexOf(a.type) - order.indexOf(b.type));
    }),
  };
}

type Fields = Record<string, unknown>;

/** What the form can show for each type. Anything else is edited as JSON. */
const KNOWN: Record<string, string[]> = {
  'http.request': ['method', 'url', 'headers', 'body'],
  'demo.sleep': ['seconds', 'result'],
  'demo.flaky': ['failures'],
  'table.summary': ['table', 'groupBy', 'sum'],
  'text.write': ['text'],
  'email.send': ['to', 'subject', 'text'],
};

const isNumber = (value: unknown) => value === undefined || typeof value === 'number';
const isText = (value: unknown) => value === undefined || typeof value === 'string';
const isObject = (value: unknown): value is Fields =>
  typeof value === 'object' && value !== null && !Array.isArray(value);

/** The fields of a payload, or undefined if the form can't show all of it. */
function readFields(type: string, payload: string): Fields | undefined {
  let value: unknown;
  try {
    value = JSON.parse(payload || '{}');
  } catch {
    return undefined;
  }
  const fits =
    isObject(value) &&
    Object.keys(value).every((name) => KNOWN[type]?.includes(name)) &&
    [value['seconds'], value['failures']].every(isNumber) &&
    ['method', 'url', 'table', 'groupBy', 'sum', 'text', 'to', 'subject']
      .map((name) => (value as Fields)[name])
      .every(isText) &&
    (value['headers'] === undefined ||
      (isObject(value['headers']) && Object.values(value['headers']).every(isText)));
  return fits && KNOWN[type] ? (value as Fields) : undefined;
}

/** JSON stays JSON, and anything else is plain text. */
function textOrJson(text: string): unknown {
  if (!text.trim()) {
    return undefined;
  }
  try {
    return JSON.parse(text);
  } catch {
    return text;
  }
}

function show(value: unknown): string {
  return value === undefined || value === null || typeof value === 'string'
    ? ((value as string) ?? '')
    : JSON.stringify(value, null, 2);
}

/** One "Name: value" per line. */
function parseHeaders(text: string): Fields | undefined {
  const headers = Object.fromEntries(
    text
      .split('\n')
      .map((line) => /^\s*([^:\s]+)\s*:\s*(.*?)\s*$/.exec(line))
      .filter((match) => match !== null)
      .map(([, name, value]) => [name, value]),
  );
  return Object.keys(headers).length ? headers : undefined;
}

/** Edits what a job gets as input: simple fields for known types, and JSON for the rest. */
@Component({
  selector: 'app-payload',
  imports: [Icon],
  host: { class: 'grid gap-4' },
  template: `
    @if (asForm()) {
      @switch (type()) {
        @case ('http.request') {
          <label>
            Web address
            <input
              class="field"
              type="url"
              spellcheck="false"
              placeholder="https://example.com/api"
              #url
              [value]="text()['url']"
              (input)="set('url', url.value)"
            />
          </label>
          <label>
            Method
            <select class="field" #method (change)="set('method', method.value)">
              @for (name of methods; track name) {
                <option [value]="name" [selected]="name === text()['method']">{{ name }}</option>
              }
            </select>
          </label>
          @if (text()['method'] !== 'GET') {
            <label>
              Send (JSON or text)
              <textarea
                class="field"
                rows="3"
                spellcheck="false"
                #body
                [value]="text()['body']"
                (input)="set('body', body.value)"
              ></textarea>
            </label>
          }
          <label>
            Headers (optional)
            <textarea
              class="field"
              rows="2"
              spellcheck="false"
              placeholder="X-Shop: 7"
              #headers
              [value]="text()['headers']"
              (input)="set('headers', headers.value)"
            ></textarea>
          </label>
        }
        @case ('table.summary') {
          <label>
            Table (CSV, first line has the column names)
            <textarea
              class="field"
              spellcheck="false"
              #table
              rows="5"
              [value]="text()['table']"
              (input)="set('table', table.value)"
            ></textarea>
          </label>
          <label>
            Column to add up
            <input class="field" #sum [value]="text()['sum']" (input)="set('sum', sum.value)" />
          </label>
          <label>
            Column to group by (optional)
            <input
              class="field"
              #groupBy
              [value]="text()['groupBy']"
              (input)="set('groupBy', groupBy.value)"
            />
          </label>
        }
        @case ('text.write') {
          <label>
            Text
            <textarea
              class="field"
              spellcheck="false"
              #words
              rows="5"
              [value]="text()['text']"
              (input)="set('text', words.value)"
            ></textarea>
          </label>
        }
        @case ('email.send') {
          <label>
            To (one or more addresses, with commas)
            <input class="field" #to [value]="text()['to']" (input)="set('to', to.value)" />
          </label>
          <label>
            Subject
            <input
              class="field"
              #subject
              [value]="text()['subject']"
              (input)="set('subject', subject.value)"
            />
          </label>
          <label>
            Message
            <textarea
              class="field"
              spellcheck="false"
              #words
              rows="5"
              [value]="text()['text']"
              (input)="set('text', words.value)"
            ></textarea>
          </label>
        }
        @case ('demo.sleep') {
          <label>
            Seconds to wait
            <input
              class="field"
              type="number"
              min="0"
              #seconds
              [value]="text()['seconds']"
              (input)="set('seconds', seconds.value)"
            />
          </label>
          <label>
            Result (optional, JSON or text)
            <textarea
              class="field"
              rows="2"
              spellcheck="false"
              #result
              [value]="text()['result']"
              (input)="set('result', result.value)"
            ></textarea>
          </label>
        }
        @case ('demo.flaky') {
          <label>
            Times it fails first
            <input
              class="field"
              type="number"
              min="0"
              #failures
              [value]="text()['failures']"
              (input)="set('failures', failures.value)"
            />
          </label>
        }
      }
    } @else {
      <label>
        Payload (JSON)
        <textarea
          class="field"
          rows="4"
          spellcheck="false"
          #json
          [value]="value()"
          (input)="send(json.value)"
        ></textarea>
      </label>
    }
    @if (hasForm()) {
      <button
        type="button"
        class="button ghost small -mt-1 w-fit -ml-3"
        [disabled]="!asForm() && !fits()"
        (click)="wantsJson.set(asForm())"
      >
        <app-icon [name]="asForm() ? 'code' : 'form'" />
        {{ asForm() ? 'Edit as JSON' : fits() ? 'Use the form' : "The form can't show this JSON" }}
      </button>
    }
  `,
})
export class PayloadEditor {
  readonly type = input.required<string>();
  /** Always the JSON text, whichever way it is edited. */
  readonly value = input.required<string>();
  readonly changed = output<string>();

  protected readonly methods = ['GET', 'POST', 'PUT', 'PATCH', 'DELETE'];
  protected readonly wantsJson = signal(false);
  /** What is in the boxes, exactly as typed. */
  protected readonly text = signal<Record<string, string>>({});
  protected readonly hasForm = computed(() => this.type() in KNOWN);
  protected readonly fits = computed(() => readFields(this.type(), this.value()) !== undefined);
  protected readonly asForm = computed(() => this.fits() && !this.wantsJson());

  private lastSent?: string;

  constructor() {
    effect(() => {
      const [type, value] = [this.type(), this.value()];
      // Our own changes come back here. Filling the boxes again would move the cursor.
      if (value !== this.lastSent) {
        untracked(() => this.fill(readFields(type, value)));
      }
    });
  }

  private fill(fields: Fields = {}): void {
    const headers = Object.entries(fields['headers'] ?? {}).map((entry) => entry.join(': '));
    this.text.set({
      method: String(fields['method'] ?? 'GET').toUpperCase(),
      url: show(fields['url']),
      headers: headers.join('\n'),
      body: show(fields['body']),
      seconds: show(fields['seconds']),
      result: show(fields['result']),
      failures: show(fields['failures']),
      table: show(fields['table']),
      groupBy: show(fields['groupBy']),
      sum: show(fields['sum']),
      text: show(fields['text']),
      to: show(fields['to']),
      subject: show(fields['subject']),
    });
  }

  protected set(name: string, typed: string): void {
    this.text.update((text) => ({ ...text, [name]: typed }));
    // JSON.stringify leaves out everything that is undefined
    this.send(JSON.stringify(this.payload(this.text())));
  }

  private payload(typed: Record<string, string>): Fields {
    const number = (text: string) => (text === '' ? undefined : Number(text));
    switch (this.type()) {
      case 'http.request': {
        const { method, url, headers, body } = typed;
        return {
          method,
          url: url.trim(),
          headers: parseHeaders(headers),
          body: method === 'GET' ? undefined : textOrJson(body),
        };
      }
      case 'table.summary':
        return {
          table: typed['table'],
          groupBy: typed['groupBy'].trim() || undefined,
          sum: typed['sum'].trim(),
        };
      case 'text.write':
        return { text: typed['text'] };
      case 'email.send':
        return { to: typed['to'], subject: typed['subject'], text: typed['text'] };
      case 'demo.sleep':
        return { seconds: number(typed['seconds']), result: textOrJson(typed['result']) };
      default:
        return { failures: number(typed['failures']) };
    }
  }

  /** In JSON mode the boxes of the form are out of date, so they are filled again when needed. */
  protected send(value: string): void {
    this.lastSent = this.asForm() ? value : undefined;
    if (!this.asForm()) {
      this.wantsJson.set(true); // don't switch to the form while someone is typing
    }
    this.changed.emit(value);
  }
}
