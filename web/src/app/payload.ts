import { Component, computed, effect, input, output, signal, untracked } from '@angular/core';

const TYPE_TEXT: Record<string, string> = {
  'http.request': 'Web request',
  'demo.sleep': 'Wait (demo)',
  'demo.flaky': 'Fail first, then work (demo)',
};

/** A readable name for a job type. Types from your own code keep the name they have there. */
export function typeText(type: string): string {
  return TYPE_TEXT[type] ?? type;
}

type Fields = Record<string, unknown>;

/** What the form can show for each type. Anything else is edited as JSON. */
const KNOWN: Record<string, string[]> = {
  'http.request': ['method', 'url', 'headers', 'body'],
  'demo.sleep': ['seconds', 'result'],
  'demo.flaky': ['failures'],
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
    [value['method'], value['url']].every(isText) &&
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
        class="link w-fit text-sm disabled:no-underline"
        [disabled]="!asForm() && !fits()"
        (click)="wantsJson.set(asForm())"
      >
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
    });
  }

  protected set(name: string, typed: string): void {
    this.text.update((text) => ({ ...text, [name]: typed }));
    const { method, url, headers, body, seconds, result, failures } = this.text();
    const number = (text: string) => (text === '' ? undefined : Number(text));
    // JSON.stringify leaves out everything that is undefined
    const payload: Fields =
      this.type() === 'http.request'
        ? {
            method,
            url: url.trim(),
            headers: parseHeaders(headers),
            body: method === 'GET' ? undefined : textOrJson(body),
          }
        : this.type() === 'demo.sleep'
          ? { seconds: number(seconds), result: textOrJson(result) }
          : { failures: number(failures) };
    this.send(JSON.stringify(payload));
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
