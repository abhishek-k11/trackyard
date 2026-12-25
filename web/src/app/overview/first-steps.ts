import { Component, inject, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api } from '../api';
import { errorMessage } from '../live';
import { Toast } from '../ui/toast';
import { Icon } from '../ui/icon';

/** Helps a new team to see something happen within a minute. */
@Component({
  selector: 'app-first-steps',
  imports: [Icon, RouterLink],
  host: { class: 'block' },
  template: `
    <section class="note p-5! sm:p-6!">
      <h2 class="text-xl">See it work</h2>
      <p class="mt-1 max-w-prose">
        Add two example workflows and run one. They add up a small table of orders, write a report,
        and show what happens when a step fails.
      </p>
      <div class="mt-4 flex flex-wrap gap-3">
        <button type="button" class="button primary" [disabled]="busy()" (click)="addExamples()">
          <app-icon [name]="busy() ? 'spinner' : 'sparkle'" />Add the examples
        </button>
        <a class="button" routerLink="/workflows/new"><app-icon name="edit" />Draw my own</a>
      </div>
      @if (problem(); as text) {
        <p role="alert" class="problem mt-4">{{ text }}</p>
      }
    </section>
  `,
})
export class FirstSteps {
  private readonly api = inject(Api);
  private readonly router = inject(Router);
  private readonly toast = inject(Toast);

  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  protected async addExamples(): Promise<void> {
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      await this.api.addExamples();
      this.toast.show('Two examples added. Press Run to try one.');
      await this.router.navigate(['/workflows']);
    } catch (error) {
      this.problem.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
