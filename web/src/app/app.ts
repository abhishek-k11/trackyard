import { Component, inject } from '@angular/core';
import { RouterLink, RouterLinkActive, RouterOutlet } from '@angular/router';
import { Live } from './live';

@Component({
  selector: 'app-root',
  imports: [RouterOutlet, RouterLink, RouterLinkActive],
  template: `
    <header class="border-rule border-b bg-white">
      <div class="mx-auto flex max-w-7xl flex-wrap items-center gap-x-8 gap-y-1 px-4 py-3">
        <a routerLink="/jobs" class="flex items-center gap-2 text-xl font-extrabold tracking-tight">
          <img src="favicon.svg" alt="" width="28" height="28" />
          <span class="pt-1">Trackyard</span>
        </a>
        <nav class="flex gap-6 pt-1 text-lg font-semibold">
          @for (page of ['Jobs', 'Workflows']; track page) {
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
        @if (!live.connected()) {
          <p role="status" class="text-soft ml-auto pt-1">Not connected. Trying again…</p>
        }
      </div>
    </header>
    <main class="mx-auto max-w-7xl px-4 py-6"><router-outlet /></main>
  `,
})
export class App {
  protected readonly live = inject(Live);
}
