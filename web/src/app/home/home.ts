import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Auth, AuthOptions } from '../auth';
import { errorMessage } from '../live';
import { CrashDemo } from './crash-demo';

/** The first thing visitors see. */
@Component({
  selector: 'app-home',
  imports: [CrashDemo, RouterLink],
  template: `
    <div class="grid items-center gap-x-12 gap-y-8 pt-4 lg:grid-cols-[5fr_6fr] lg:pt-12">
      <div>
        <h1 class="text-4xl leading-tight text-balance sm:text-5xl">
          Background jobs that survive a crash
        </h1>
        <p class="mt-5 max-w-prose text-lg">
          Trackyard does the slow work of your apps, such as reports, emails and imports. When a
          worker dies halfway through a job, another one takes over.
        </p>
        <div class="mt-7 flex flex-wrap gap-3">
          @if (options()?.demo) {
            <button type="button" class="button primary" [disabled]="busy()" (click)="tryDemo()">
              {{ busy() ? 'Preparing your demo…' : 'Try the demo' }}
            </button>
          } @else if (options()?.signup) {
            <a class="button primary" routerLink="/signup">Create an account</a>
          }
          <a class="button" routerLink="/login">Log in</a>
          <a class="button" href="https://github.com/abhishek-k11/trackyard">See the code</a>
        </div>
        @if (options()?.demo) {
          <p class="text-soft mt-3">
            No account needed. You get a workspace of your own for a day.
          </p>
        }
        @if (problem(); as text) {
          <p role="alert" class="problem mt-4">{{ text }}</p>
        }
      </div>
      <app-crash-demo />
    </div>

    <dl class="border-rule mt-14 grid gap-x-10 gap-y-8 border-t pt-8 sm:grid-cols-2 lg:grid-cols-4">
      <div>
        <dt class="text-lg font-bold">Draw your workflow</dt>
        <dd class="mt-1">
          Connect steps like stations on a map. They run in order or side by side, and pass on their
          results.
        </dd>
      </div>
      <div>
        <dt class="text-lg font-bold">Start on time</dt>
        <dd class="mt-1">
          Every hour, every weekday at nine, or any other schedule, in your own time zone.
        </dd>
      </div>
      <div>
        <dt class="text-lg font-bold">See what went wrong</dt>
        <dd class="mt-1">
          Follow each step live. Failed ones are tried again, and you can continue a run where it
          stopped.
        </dd>
      </div>
      <div>
        <dt class="text-lg font-bold">Handle the rush</dt>
        <dd class="mt-1">
          About 7,500 jobs per second with four workers on one laptop, and every job ran exactly
          once.
        </dd>
      </div>
    </dl>
  `,
})
export class HomePage {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);

  protected readonly options = signal<AuthOptions | undefined>(undefined);
  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  constructor() {
    // Without an answer the page still works, it only offers less
    this.auth.options().then(
      (options) => this.options.set(options),
      () => {},
    );
  }

  protected async tryDemo(): Promise<void> {
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      await this.router.navigate(['/runs', await this.auth.startDemo()]);
    } catch (error) {
      this.problem.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
