import { HttpClient } from '@angular/common/http';
import { Component, inject, signal } from '@angular/core';
import { Observable, firstValueFrom } from 'rxjs';
import { Auth } from '../auth';
import { when } from '../format';
import { errorMessage } from '../live';
import { Toast } from '../ui/toast';
import { Confirm } from '../ui/confirm';
import { Icon } from '../ui/icon';
import { AlertSettingsForm } from './alerts';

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
  imports: [AlertSettingsForm, Icon],
  template: `
    <div class="page-head">
      <h1 class="break-words">{{ auth.user()?.teamName }}</h1>
    </div>
    @if (!owner()) {
      <p class="text-soft mt-1">Only the owner can invite people and manage API keys.</p>
    }
    @if (problem(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }

    @if (team(); as current) {
      <section class="mt-6">
        <div class="flex min-h-10 flex-wrap items-center justify-between gap-3">
          <h2>Members</h2>
          @if (owner() && !auth.user()?.demo) {
            <button type="button" class="button" (click)="invite()">
              <app-icon name="link" />Create invite link
            </button>
          }
        </div>
        @if (inviteLink(); as link) {
          <div class="note mt-3">
            <label>
              Send this link to one person
              <input class="field" readonly [value]="link" #linkBox (focus)="linkBox.select()" />
            </label>
            <p class="text-soft mt-2">It works once, for 7 days.</p>
            <button type="button" class="button mt-3" (click)="copy(link)">
              <app-icon [name]="copied() === link ? 'check' : 'copy'" />{{
                copied() === link ? 'Copied' : 'Copy link'
              }}
            </button>
          </div>
        }
        <ul class="panel mt-3">
          @for (member of current.members; track member.id) {
            <li
              class="border-rule flex min-h-14 flex-wrap items-center gap-x-6 gap-y-1 border-b px-4 py-2 last:border-0"
            >
              <strong class="break-all">{{ auth.user()?.demo ? 'You' : member.email }}</strong>
              <span class="text-soft">{{ member.owner ? 'Owner' : 'Member' }}</span>
              @if (owner() && !member.owner) {
                <button
                  type="button"
                  class="button danger small ml-auto"
                  [attr.aria-label]="'Remove ' + member.email"
                  (click)="removeMember(member)"
                >
                  <app-icon name="trash" />Remove
                </button>
              }
            </li>
          }
        </ul>
      </section>

      <section class="mt-8">
        <h2>API keys</h2>
        <p class="text-soft mt-1 max-w-prose">
          Other apps use a key to add jobs for this team. They send it in the header
          <code class="text-sm whitespace-nowrap">Authorization: Bearer your-key</code>.
        </p>
        @if (newKey(); as secret) {
          <div class="note mt-3">
            <label>
              Copy your new key now. It won't be shown again.
              <input class="field" readonly [value]="secret" #keyBox (focus)="keyBox.select()" />
            </label>
            <button type="button" class="button mt-3" (click)="copy(secret)">
              <app-icon [name]="copied() === secret ? 'check' : 'copy'" />{{
                copied() === secret ? 'Copied' : 'Copy key'
              }}
            </button>
          </div>
        }
        @if (owner()) {
          <form class="mt-4 flex flex-wrap items-end gap-3" (submit)="createKey($event, keyName)">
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
            <button class="button"><app-icon name="key" />Create key</button>
          </form>
        }
        <ul class="panel mt-4">
          @for (key of current.apiKeys; track key.id) {
            <li
              class="border-rule flex min-h-14 flex-wrap items-center gap-x-6 gap-y-1 border-b px-4 py-2 last:border-0"
            >
              <strong class="break-words">{{ key.name }}</strong>
              <code class="text-sm">{{ key.hint }}…</code>
              <span class="text-soft">{{
                key.lastUsedAt ? 'Last used ' + when(key.lastUsedAt) : 'Not used yet'
              }}</span>
              @if (owner()) {
                <button
                  type="button"
                  class="button danger small ml-auto"
                  [attr.aria-label]="'Delete ' + key.name"
                  (click)="deleteKey(key)"
                >
                  <app-icon name="trash" />Delete
                </button>
              }
            </li>
          } @empty {
            <li class="px-4 py-6 text-center">No API keys yet.</li>
          }
        </ul>
      </section>

      @if (owner() && !auth.user()?.demo) {
        <app-alert-settings class="mt-8" />
      }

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
      <div class="skeleton mt-6 h-64" role="status" aria-label="Loading team"></div>
    }
  `,
})
export class TeamPage {
  protected readonly auth = inject(Auth);
  private readonly http = inject(HttpClient);

  private readonly toast = inject(Toast);
  private readonly confirm = inject(Confirm);

  protected readonly when = when;
  protected readonly owner = () => this.auth.user()?.owner ?? false;
  protected readonly team = signal<Team | undefined>(undefined);
  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly inviteLink = signal<string | undefined>(undefined);
  protected readonly newKey = signal<string | undefined>(undefined);
  protected readonly copied = signal<string | undefined>(undefined);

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

  protected async removeMember(member: Member): Promise<void> {
    const sure = await this.confirm.ask({
      title: `Remove ${member.email}?`,
      text: 'Their account will be deleted. What they made stays with the team.',
      action: 'Remove member',
    });
    if (!sure) {
      return;
    }
    await this.attempt(() => this.send(this.http.delete(`/api/team/members/${member.id}`)));
  }

  protected async deleteKey(key: ApiKey): Promise<void> {
    const sure = await this.confirm.ask({
      title: `Delete the key ${key.name}?`,
      text: 'Apps that use it will stop working.',
      action: 'Delete key',
    });
    if (!sure) {
      return;
    }
    await this.attempt(async () => {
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
      this.team.set(await this.send(this.http.get<Team>('/api/team')));
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}
