import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Auth, AuthOptions } from '../auth';
import { errorMessage } from '../live';
import { CrashDemo } from './crash-demo';
import { Icon, IconName } from '../ui/icon';

/** The first thing visitors see. */
@Component({
  selector: 'app-home',
  imports: [CrashDemo, Icon, RouterLink],
  template: `
    <div class="grid items-center gap-x-12 gap-y-8 pt-4 lg:grid-cols-[5fr_6fr] lg:pt-12">
      <div>
        <h1 class="text-5xl leading-[1.08] text-balance sm:text-6xl">
          Background jobs that survive a crash
        </h1>
        <p class="mt-5 max-w-prose text-lg">
          Trackyard does the slow work of your apps, such as reports, emails and imports. When a
          worker dies halfway through a job, another one takes over.
        </p>
        <div class="mt-7 flex flex-wrap gap-3">
          @if (options()?.demo) {
            <button
              type="button"
              class="button primary h-12! px-6! text-lg!"
              [disabled]="busy()"
              (click)="tryDemo()"
            >
              <app-icon [name]="busy() ? 'spinner' : 'play'" />{{
                busy() ? 'Preparing your demo…' : 'Try the demo'
              }}
            </button>
          } @else if (options()?.signup) {
            <a class="button primary h-12! px-6! text-lg!" routerLink="/signup"
              >Create an account</a
            >
          }
          <a class="button h-12! px-5! text-lg!" routerLink="/login">Log in</a>
          <a class="button h-12! px-5! text-lg!" href="https://github.com/abhishek-k11/trackyard"
            ><app-icon name="code" />See the code</a
          >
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

    <ul class="list mt-16 grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
      @for (point of points; track point.title) {
        <li class="panel lift p-5">
          <span class="type-icon"><app-icon [name]="point.icon" class="text-xl" /></span>
          <h2 class="mt-4">{{ point.title }}</h2>
          <p class="text-soft mt-1.5">{{ point.text }}</p>
        </li>
      }
    </ul>
  `,
})
export class HomePage {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);

  protected readonly options = signal<AuthOptions | undefined>(undefined);
  protected readonly points: { icon: IconName; title: string; text: string }[] = [
    {
      icon: 'workflows',
      title: 'Draw your workflow',
      text: 'Connect steps like stations on a map. They run in order or side by side, and pass on their results.',
    },
    {
      icon: 'clock',
      title: 'Start on time',
      text: 'Every hour, every weekday at nine, or any other schedule, in your own time zone.',
    },
    {
      icon: 'retry',
      title: 'See what went wrong',
      text: 'Follow each step live. Failed ones are tried again, and you can continue a run where it stopped.',
    },
    {
      icon: 'bolt',
      title: 'Handle the rush',
      text: 'About 7,500 jobs per second with four workers on one laptop, and every job ran exactly once.',
    },
  ];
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
