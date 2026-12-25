import { Component, computed, effect, inject, input, signal } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Router, RouterLink } from '@angular/router';
import { firstValueFrom } from 'rxjs';
import { Auth } from '../auth';
import { errorMessage } from '../live';

/** Logging in and signing up. */
@Component({
  selector: 'app-account',
  imports: [RouterLink],
  template: `
    <div class="mx-auto max-w-md pt-4 sm:pt-12">
      <h1>{{ heading() }}</h1>
      @if (!isSignUp()) {
        <p class="mt-2">New here? <a class="link" routerLink="/signup">Create an account</a></p>
      } @else {
        <p class="mt-2">Already have an account? <a class="link" routerLink="/login">Log in</a></p>
      }
      @if (problem(); as text) {
        <p role="alert" class="problem mt-4">{{ text }}</p>
      }
      <form
        class="border-rule mt-5 grid gap-4 rounded-lg border bg-white p-5"
        (submit)="send($event, email.value, password.value)"
      >
        <label>
          Email
          <input
            class="field"
            #email
            type="email"
            name="email"
            autocomplete="username"
            required
            maxlength="254"
          />
        </label>
        <label>
          Password
          <input
            class="field"
            #password
            type="password"
            name="password"
            [autocomplete]="isSignUp() ? 'new-password' : 'current-password'"
            required
            [attr.minlength]="isSignUp() ? 10 : null"
          />
          @if (isSignUp()) {
            <span class="text-soft mt-1 block text-sm font-normal">At least 10 characters</span>
          }
        </label>
        @if (isSignUp() && !invite()) {
          <label>
            Team name
            <input class="field" name="team" autocomplete="organization" required maxlength="100" />
          </label>
        }
        <div>
          <button class="button primary" [disabled]="busy()">
            {{ isSignUp() ? 'Create account' : 'Log in' }}
          </button>
        </div>
      </form>
    </div>
  `,
})
export class AccountPage {
  private readonly auth = inject(Auth);
  private readonly http = inject(HttpClient);
  private readonly router = inject(Router);

  /** From the route. */
  readonly mode = input.required<'login' | 'signup'>();
  /** From the address: where to go after logging in, and the secret of an invite link. */
  readonly next = input<string>();
  readonly invite = input<string>();

  protected readonly isSignUp = computed(() => this.mode() === 'signup');
  protected readonly invitedTo = signal<string | undefined>(undefined);
  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly busy = signal(false);
  protected readonly heading = computed(() => {
    if (!this.isSignUp()) {
      return 'Log in to Trackyard';
    }
    return this.invitedTo() ? `Join ${this.invitedTo()}` : 'Create your account';
  });

  constructor() {
    effect(() => {
      const invite = this.invite();
      if (invite) {
        void this.showTeam(invite);
      }
    });
  }

  private async showTeam(invite: string): Promise<void> {
    try {
      const url = `/api/auth/invites/${encodeURIComponent(invite)}`;
      const { teamName } = await firstValueFrom(this.http.get<{ teamName: string }>(url));
      this.invitedTo.set(teamName);
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }

  protected async send(event: Event, email: string, password: string): Promise<void> {
    event.preventDefault();
    const teamName = new FormData(event.target as HTMLFormElement).get('team')?.toString();
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      await (this.isSignUp()
        ? this.auth.signUp(email, password, { teamName, invite: this.invite() })
        : this.auth.logIn(email, password));
      // Only addresses inside this app, never another website
      const next = this.next();
      await this.router.navigateByUrl(
        next?.startsWith('/') && !next.startsWith('//') ? next : '/jobs',
      );
    } catch (error) {
      this.problem.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
