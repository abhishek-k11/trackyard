import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Auth } from './auth';
import { Live } from './live';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <header class="border-rule border-b bg-surface">
      <div class="mx-auto flex max-w-7xl flex-wrap items-center gap-x-8 gap-y-1 px-4 py-3">
        <a
          [routerLink]="auth.user() ? '/jobs' : '/'"
          class="flex items-center gap-2 text-xl font-extrabold tracking-tight"
        >
          <svg aria-hidden="true" viewBox="0 0 32 32" width="28" height="28" stroke-width="3">
            <path
              d="M4 9h9c6 0 6 14 12 14h3"
              fill="none"
              stroke="var(--color-route)"
              stroke-width="5"
              stroke-linecap="round"
            />
            <g fill="var(--color-surface)" stroke="var(--color-ink)">
              <circle cx="8" cy="9" r="5" />
              <circle cx="25" cy="23" r="5" />
            </g>
          </svg>
          <span class="pt-1">Trackyard</span>
        </a>
        @if (auth.user(); as user) {
          <nav class="flex gap-6 pt-1 text-lg font-semibold">
            @for (page of ['Jobs', 'Workflows', 'Team']; track page) {
              <a
                [routerLink]="'/' + page.toLowerCase()"
                routerLinkActive="border-route"
                #active="routerLinkActive"
                [attr.aria-current]="active.isActive ? 'page' : null"
                [class.border-transparent]="!active.isActive"
                class="border-b-4 py-1"
                >{{ page }}</a
              >
            }
          </nav>
          <div class="ml-auto flex flex-wrap items-center gap-x-5 pt-1">
            @if (!live.connected()) {
              <p role="status" class="text-soft">Not connected. Trying again…</p>
            }
            <span class="text-soft hidden sm:inline">{{ user.demo ? 'Demo' : user.email }}</span>
            <button type="button" class="link" (click)="auth.logOut()">Log out</button>
          </div>
        }
      </div>
    </header>
    @if (auth.user()?.demo) {
      <p class="border-rule border-b bg-surface px-4 py-2 text-center">
        This demo is yours alone. Change anything you like, it is deleted after a day.
      </p>
    }
    <main class="mx-auto max-w-7xl px-4 py-6"><router-outlet /></main>
  `,
})
export class App {
  protected readonly auth = inject(Auth);
  protected readonly live = inject(Live);
}
