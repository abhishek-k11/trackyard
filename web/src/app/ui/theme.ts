import { Component, Injectable, inject, signal } from '@angular/core';
import { Icon, IconName } from './icon';
import { Slider } from './slider';

export type ThemeName = 'dark' | 'light';

/** Remembers dark or light for this browser. index.html sets it before the first paint. */
@Injectable({ providedIn: 'root' })
export class Theme {
  readonly current = signal<ThemeName>(
    document.documentElement.dataset['theme'] === 'light' ? 'light' : 'dark',
  );

  choose(theme: ThemeName): void {
    this.current.set(theme);
    document.documentElement.dataset['theme'] = theme;
    try {
      localStorage.setItem('theme', theme);
    } catch {
      // Private windows may refuse this. The choice then lasts until the page is closed.
    }
  }
}

@Component({
  selector: 'app-theme-switch',
  imports: [Icon, Slider],
  host: { class: 'inline-flex' },
  template: `
    <div appSlider class="segments" role="group" aria-label="Colours">
      @for (option of options; track option.name) {
        <button
          type="button"
          class="!h-8 !px-2.5 max-sm:aria-pressed:hidden"
          [attr.aria-pressed]="theme.current() === option.name"
          [attr.aria-label]="option.label"
          [title]="option.label"
          (click)="theme.choose(option.name)"
        >
          <app-icon [name]="option.icon" />
        </button>
      }
    </div>
  `,
})
export class ThemeSwitch {
  protected readonly theme = inject(Theme);
  protected readonly options: { name: ThemeName; label: string; icon: IconName }[] = [
    { name: 'dark', label: 'Dark mode', icon: 'moon' },
    { name: 'light', label: 'Light mode', icon: 'sun' },
  ];
}
