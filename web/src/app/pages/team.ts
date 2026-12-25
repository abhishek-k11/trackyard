import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { Observable, firstValueFrom } from 'rxjs';
import { Auth } from '../auth';
import { when } from '../format';
import { errorMessage } from '../live';

interface Member {
  id: string;
  email: string;
  owner: boolean;
  joinedAt: string;
}

interface ApiKey {
  id: string;
  name: string;
  hint: string;
  createdAt: string;
  lastUsedAt: string | null;
}

interface Team {
  members: Member[];
  apiKeys: ApiKey[];
}

@Component({
  selector: 'app-team',
  template: `
    <h1 class="break-words">{{ auth.user()?.teamName }}</h1>
    @if (!owner()) {
      <p class="text-soft mt-1">Only the owner can invite people and manage API keys.</p>
    }
    @if (problem(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }

    @if (team(); as current) {
      <section class="mt-6">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <h2>Members</h2>
          @if (owner() && !auth.user()?.demo) {
            <button type="button" class="button" (click)="invite()">Create invite link</button>
          }
        </div>
        @if (inviteLink(); as link) {
          <div class="border-route mt-3 border-l-4 bg-surface p-4">
            <label>
              Send this link to one person
              <input class="field" readonly [value]="link" #linkBox (focus)="linkBox.select()" />
            </label>
            <p class="text-soft mt-2">It works once, for 7 days.</p>
            <button type="button" class="button mt-3" (click)="copy(link)">
              {{ copied() === link ? 'Copied' : 'Copy link' }}
            </button>
          </div>
        }
        <ul class="border-rule mt-3 rounded-lg border bg-surface">
          @for (member of current.members; track member.id) {
            <li
              class="border-rule flex min-h-14 flex-wrap items-center gap-x-6 gap-y-1 border-b px-4 py-2 last:border-0"
            >
              <strong class="pt-0.5 break-all">{{
                auth.user()?.demo ? 'You' : member.email
              }}</strong>
              <span class="text-soft pt-0.5">{{ member.owner ? 'Owner' : 'Member' }}</span>
              @if (owner() && !member.owner) {
                @if (confirming() === member.id) {
                  <span class="ml-auto flex flex-wrap items-center gap-2">
                    <span class="pt-0.5">Their account will be deleted.</span>
                    <button type="button" class="button" (click)="confirming.set(undefined)">
                      Keep
                    </button>
                    <button type="button" class="button primary" (click)="removeMember(member)">
                      Remove member
                    </button>
                  </span>
                } @else {
                  <button
                    type="button"
                    class="link ml-auto"
                    [attr.aria-label]="'Remove ' + member.email"
                    (click)="confirming.set(member.id)"
                  >
                    Remove
                  </button>
                }
              }
            </li>
          }
        </ul>
      </section>

      <section class="mt-8">
        <h2>API keys</h2>
        <p class="text-soft mt-1 max-w-prose">
          Other apps use a key to add jobs for this team. They send it in the header
          <code class="text-sm">Authorization: Bearer your-key</code>.
        </p>
        @if (newKey(); as secret) {
          <div class="border-route mt-3 border-l-4 bg-surface p-4">
            <label>
              Copy your new key now. It won't be shown again.
              <input class="field" readonly [value]="secret" #keyBox (focus)="keyBox.select()" />
            </label>
            <button type="button" class="button mt-3" (click)="copy(secret)">
              {{ copied() === secret ? 'Copied' : 'Copy key' }}
            </button>
          </div>
        }
        @if (owner()) {
          <form class="mt-3 flex flex-wrap items-end gap-3" (submit)="createKey($event, keyName)">
            <label class="min-w-60 flex-1 sm:max-w-sm">
              Key name
              <input
                class="field"
                #keyName
                required
                maxlength="100"
                placeholder="Website backend"
              />
            </label>
            <button class="button">Create key</button>
          </form>
        }
        <ul class="border-rule mt-3 rounded-lg border bg-surface">
          @for (key of current.apiKeys; track key.id) {
            <li
              class="border-rule flex min-h-14 flex-wrap items-center gap-x-6 gap-y-1 border-b px-4 py-2 last:border-0"
            >
              <strong class="pt-0.5 break-words">{{ key.name }}</strong>
              <code class="text-sm">{{ key.hint }}…</code>
              <span class="text-soft pt-0.5">{{
                key.lastUsedAt ? 'Last used ' + when(key.lastUsedAt) : 'Not used yet'
              }}</span>
              @if (owner()) {
                @if (confirming() === key.id) {
                  <span class="ml-auto flex flex-wrap items-center gap-2">
                    <span class="pt-0.5">Apps using it will stop working.</span>
                    <button type="button" class="button" (click)="confirming.set(undefined)">
                      Keep
                    </button>
                    <button type="button" class="button primary" (click)="deleteKey(key)">
                      Delete key
                    </button>
                  </span>
                } @else {
                  <button
                    type="button"
                    class="link ml-auto"
                    [attr.aria-label]="'Delete ' + key.name"
                    (click)="confirming.set(key.id)"
                  >
                    Delete
                  </button>
                }
              }
            </li>
          } @empty {
            <li class="px-4 py-6 text-center">No API keys yet.</li>
          }
        </ul>
      </section>

      @if (!auth.user()?.demo) {
        <section class="mt-8">
          <h2>Your password</h2>
          <form
            class="mt-3 flex flex-wrap items-end gap-3"
            (submit)="changePassword($event, currentPassword, newPassword)"
          >
            <!-- Tells password managers which login this is -->
            <input
              type="text"
              name="username"
              autocomplete="username"
              hidden
              [value]="auth.user()?.email"
            />
            <label class="min-w-60 flex-1 sm:max-w-xs">
              Current password
              <input
                class="field"
                type="password"
                autocomplete="current-password"
                required
                #currentPassword
              />
            </label>
            <label class="min-w-60 flex-1 sm:max-w-xs">
              New password (at least 10 characters)
              <input
                class="field"
                type="password"
                autocomplete="new-password"
                required
                minlength="10"
                #newPassword
              />
            </label>
            <button class="button">Change password</button>
          </form>
          @if (passwordProblem(); as text) {
            <p role="alert" class="problem mt-3">{{ text }}</p>
          }
          @if (passwordChanged()) {
            <p role="status" class="mt-3">
              Your password is changed. Other browsers you used are logged out.
            </p>
          }
        </section>
      }
    } @else if (!problem()) {
      <p class="text-soft mt-6">Loading team…</p>
    }
  `,
})
export class TeamPage {
  protected readonly auth = inject(Auth);
  private readonly http = inject(HttpClient);

  protected readonly when = when;
  protected readonly owner = () => this.auth.user()?.owner ?? false;
  protected readonly team = signal<Team | undefined>(undefined);
  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly inviteLink = signal<string | undefined>(undefined);
  protected readonly newKey = signal<string | undefined>(undefined);
  protected readonly copied = signal<string | undefined>(undefined);
  /** The member or key that is about to be removed. */
  protected readonly confirming = signal<string | undefined>(undefined);

  protected readonly passwordProblem = signal<string | undefined>(undefined);
  protected readonly passwordChanged = signal(false);

  constructor() {
    void this.attempt(async () => {});
  }

  protected invite(): Promise<void> {
    return this.attempt(async () => {
      const { token } = await this.send(
        this.http.post<{ token: string }>('/api/team/invites', null),
      );
      this.inviteLink.set(`${location.origin}/signup?invite=${token}`);
    });
  }

  protected createKey(event: Event, name: HTMLInputElement): Promise<void> {
    event.preventDefault();
    return this.attempt(async () => {
      const body = { name: name.value };
      const { secret } = await this.send(
        this.http.post<{ secret: string }>('/api/team/keys', body),
      );
      this.newKey.set(secret);
      name.value = '';
    });
  }

  protected removeMember(member: Member): Promise<void> {
    return this.attempt(() => this.send(this.http.delete(`/api/team/members/${member.id}`)));
  }

  protected deleteKey(key: ApiKey): Promise<void> {
    return this.attempt(async () => {
      await this.send(this.http.delete(`/api/team/keys/${key.id}`));
      this.newKey.set(undefined);
    });
  }

  protected async changePassword(
    event: Event,
    current: HTMLInputElement,
    next: HTMLInputElement,
  ): Promise<void> {
    event.preventDefault();
    this.passwordProblem.set(undefined);
    this.passwordChanged.set(false);
    try {
      await this.auth.changePassword(current.value, next.value);
      current.value = next.value = '';
      this.passwordChanged.set(true);
    } catch (error) {
      this.passwordProblem.set(errorMessage(error));
    }
  }

  protected async copy(text: string): Promise<void> {
    try {
      await navigator.clipboard.writeText(text);
      this.copied.set(text);
    } catch {
      this.problem.set("Your browser didn't allow copying. Select the text and copy it yourself.");
    }
  }

  private send<T>(request: Observable<T>): Promise<T> {
    return firstValueFrom(request);
  }

  /** Does something, then shows how the team looks now. */
  private async attempt(action: () => Promise<unknown>): Promise<void> {
    this.problem.set(undefined);
    try {
      await action();
      this.confirming.set(undefined);
      this.team.set(await this.send(this.http.get<Team>('/api/team')));
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}
