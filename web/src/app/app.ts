import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { NavigationEnd, Router, RouterLink, RouterOutlet } from '@angular/router';
import { filter, map } from 'rxjs';
import { Auth } from './auth';
import { Live } from './live';
import { ConfirmDialog } from './ui/confirm';
import { Icon, IconName } from './ui/icon';
import { Palette } from './ui/palette';
import { Slider } from './ui/slider';
import { ThemeSwitch } from './ui/theme';
import { ToastArea } from './ui/toast';

const PAGES: { name: string; icon: IconName }[] = [
  { name: 'Overview', icon: 'overview' },
  { name: 'Jobs', icon: 'jobs' },
  { name: 'Workflows', icon: 'workflows' },
  { name: 'Team', icon: 'team' },
];

@Component({
  selector: 'app-root',
  imports: [ConfirmDialog, Icon, Palette, RouterLink, RouterOutlet, Slider, ThemeSwitch, ToastArea],
  template: `
    <header class="topbar">
      <div class="mx-auto flex h-16 max-w-7xl items-center gap-3 px-4 lg:gap-6">
        <a
          [routerLink]="auth.user() ? '/overview' : '/'"
          class="logo flex items-center gap-2 rounded-lg text-xl font-extrabold tracking-tight"
        >
          <svg aria-hidden="true" viewBox="0 0 32 32" width="30" height="30" stroke-width="3">
            <path
              d="M8 9h5c6 0 6 14 12 14"
              fill="none"
              stroke="var(--color-route)"
              stroke-width="5"
              stroke-linecap="round"
            />
            <g fill="var(--color-ground)" stroke="var(--color-ink)">
              <circle cx="8" cy="9" r="5" />
              <circle cx="25" cy="23" r="5" />
            </g>
          </svg>
          <span>Trackyard</span>
        </a>
        @if (auth.user(); as user) {
          <nav appSlider class="tabs" aria-label="Pages">
            @for (page of pages; track page.name) {
              <a
                [routerLink]="'/' + page.name.toLowerCase()"
                [attr.aria-current]="section() === page.name.toLowerCase() ? 'page' : null"
              >
                <app-icon [name]="page.icon" />
                <span>{{ page.name }}</span>
              </a>
            }
          </nav>
          <div class="ml-auto flex items-center gap-2 sm:gap-3">
            @if (!live.connected()) {
              <p role="status" class="chip live" style="--tone: var(--color-pending)">
                <span class="dot"></span><span>Reconnecting</span>
              </p>
            }
            <app-palette />
            <app-theme-switch />
            <button type="button" class="avatar" aria-label="Your account" popovertarget="account">
              {{ initial() }}
            </button>
            <div #menu popover id="account" class="menu">
              <p class="px-3 pt-2 pb-3">
                <strong class="block break-words">{{ user.teamName }}</strong>
                <span class="text-soft text-sm break-all">{{
                  user.demo ? 'Demo, deleted after a day' : user.email
                }}</span>
              </p>
              <a class="menu-item" routerLink="/team" (click)="menu.hidePopover()">
                <app-icon name="settings" />{{ user.demo ? 'Team' : 'Team and password' }}
              </a>
              <button type="button" class="menu-item" (click)="auth.logOut()">
                <app-icon name="logout" />Log out
              </button>
            </div>
          </div>
        } @else {
          <app-theme-switch class="ml-auto" />
        }
      </div>
    </header>
    @if (auth.user()?.demo) {
      <p class="demo-note px-4 py-2 text-center text-sm font-semibold">
        This demo is yours alone. Change anything you like, it is deleted after a day.
      </p>
    }
    <main class="mx-auto max-w-7xl px-4 pt-7 pb-28 md:pb-12"><router-outlet /></main>
    <app-toast />
    <app-confirm-dialog />
  `,
})
export class App {
  protected readonly auth = inject(Auth);
  protected readonly live = inject(Live);
  protected readonly pages = PAGES;
  /** Which page of the menu we are in. A run belongs to its workflow. */
  protected readonly section = toSignal(
    inject(Router).events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(({ urlAfterRedirects }) =>
        urlAfterRedirects.split(/[/?]/)[1].replace('runs', 'workflows'),
      ),
    ),
  );
  protected readonly initial = computed(() =>
    (this.auth.user()?.demo ? 'D' : (this.auth.user()?.email[0] ?? '')).toUpperCase(),
  );
}
