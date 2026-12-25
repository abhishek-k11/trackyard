import { Component, inject, input, signal } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Auth } from '../auth';
import { errorMessage } from '../live';
import { Toast } from '../ui/toast';

/** Asks for a link by email, and with the secret from that link, for a new password. */
@Component({
  selector: 'app-reset',
  imports: [RouterLink],
  template: `
    <div class="mx-auto max-w-md pt-4 sm:pt-10">
      <h1>{{ token() ? 'Choose a new password' : 'Forgot your password?' }}</h1>
      @if (sent()) {
        <p class="mt-4" role="status">
          If {{ sent() }} has an account, a link is on its way. It works for one hour. Check your
          spam folder if you don't see it.
        </p>
      } @else {
        <p class="mt-2">
          {{
            token()
              ? 'This also logs you out in every browser.'
              : "Enter your email and we'll send you a link to choose a new one."
          }}
        </p>
        @if (problem(); as text) {
          <p role="alert" class="problem mt-4">{{ text }}</p>
        }
        <form class="panel mt-5 grid gap-4 p-5" (submit)="send($event, box.value)">
          <label>
            {{ token() ? 'New password' : 'Email' }}
            <input
              class="field"
              #box
              required
              [type]="token() ? 'password' : 'email'"
              [autocomplete]="token() ? 'new-password' : 'username'"
              [attr.minlength]="token() ? 10 : null"
            />
            @if (token()) {
              <span class="text-soft mt-1 block text-sm font-normal">At least 10 characters</span>
            }
          </label>
          <div class="flex flex-wrap items-center gap-2">
            <button class="button primary" [disabled]="busy()">
              {{ token() ? 'Save password' : 'Send link' }}
            </button>
          </div>
        </form>
      }
      <p class="mt-4"><a class="link" routerLink="/login">Back to log in</a></p>
    </div>
  `,
})
export class ResetPage {
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly toast = inject(Toast);

  /** From the link in the email. */
  readonly token = input<string>();

  protected readonly sent = signal<string | undefined>(undefined);
  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);

  protected async send(event: Event, value: string): Promise<void> {
    event.preventDefault();
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      const token = this.token();
      if (token) {
        await this.auth.finishReset(token, value);
        this.toast.show('Password saved. You can log in now.');
        await this.router.navigate(['/login']);
      } else {
        await this.auth.startReset(value);
        this.sent.set(value);
      }
    } catch (error) {
      this.problem.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
