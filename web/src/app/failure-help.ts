import { HttpClient } from '@angular/common/http';
import { Component, Injectable, effect, inject, input, signal } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { catchError, of } from 'rxjs';
import { Api, Explanation, Help } from './api';
import { errorMessage } from './live';
import { Icon } from './ui/icon';

/** Asks once whether the server can explain failures. That only changes with a restart. */
@Injectable({ providedIn: 'root' })
class HelpState {
  readonly value = toSignal(
    inject(HttpClient)
      .get<Help>('/api/help')
      .pipe(catchError(() => of<Help>({ state: 'OFF' }))),
  );
}

/** A button that explains why a job failed. Without an API key, it says how to add one. */
@Component({
  selector: 'app-failure-help',
  imports: [Icon],
  host: { class: 'block' },
  template: `
    @if (help.value()?.state; as state) {
      @if (state !== 'OFF') {
        @if (answer(); as text) {
          <section class="note mt-3 max-w-3xl">
            <h3 class="font-bold">{{ text.summary }}</h3>
            <p class="mt-2">{{ text.cause }}</p>
            <h4 class="mt-3 font-semibold">What to do</h4>
            <ol class="mt-1 list-decimal pl-5">
              @for (step of text.steps; track $index) {
                <li class="mt-1">{{ step }}</li>
              }
            </ol>
            <p class="mt-3">
              {{
                text.retryHelps
                  ? 'Trying again without changes may work.'
                  : "Trying again without changes won't help."
              }}
            </p>
            <p class="text-soft mt-2 text-sm">Written by AI, so check it before you rely on it.</p>
          </section>
        } @else {
          <button type="button" class="button mt-3" [disabled]="busy()" (click)="ask(state)">
            <app-icon [name]="busy() ? 'spinner' : 'sparkle'" class="text-route" />
            {{ busy() ? 'Reading the error…' : 'Explain with AI' }}
          </button>
          @if (state === 'READY') {
            <p class="text-soft mt-2 text-sm">
              Sends the error and payload to Anthropic. Values that look like secrets are hidden.
            </p>
          }
        }
        @if (needsKey()) {
          <section class="note mt-3 max-w-3xl">
            <h3 class="font-bold">This needs an API key</h3>
            <ol class="mt-2 list-decimal pl-5">
              <li>
                Create a key in the
                <a class="link" href="https://platform.claude.com" target="_blank" rel="noopener"
                  >Claude Console</a
                >.
              </li>
              <li class="mt-1">
                Add this line to the file <code>.env</code> in the project folder:
                <code class="bg-ground rounded px-1.5 py-0.5">TRACKYARD_AI_KEY=your-key</code>
              </li>
              <li class="mt-1">Start Trackyard again and reload this page.</li>
            </ol>
          </section>
        }
        @if (problem(); as text) {
          <p role="alert" class="problem mt-3">{{ text }}</p>
        }
      }
    }
  `,
})
export class FailureHelp {
  private readonly api = inject(Api);
  protected readonly help = inject(HelpState);

  readonly jobId = input.required<string>();
  /** A new error needs a new explanation. */
  readonly error = input.required<string>();

  protected readonly answer = signal<Explanation | undefined>(undefined);
  protected readonly needsKey = signal(false);
  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  constructor() {
    effect(() => {
      this.jobId();
      this.error();
      this.answer.set(undefined);
      this.problem.set(undefined);
    });
  }

  protected async ask(state: Help['state']): Promise<void> {
    if (state === 'NO_KEY') {
      this.needsKey.set(!this.needsKey());
      return;
    }
    const error = this.error();
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      const answer = await this.api.explainJob(this.jobId());
      if (error === this.error()) {
        this.answer.set(answer);
      }
    } catch (failure) {
      this.problem.set(errorMessage(failure));
    } finally {
      this.busy.set(false);
    }
  }
}
