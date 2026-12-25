import { Component, ElementRef, computed, inject, signal, viewChild } from '@angular/core';
import { Router } from '@angular/router';
import { Api, Workflow } from '../api';
import { Auth } from '../auth';
import { errorMessage, liveData } from '../live';
import { Icon, IconName } from './icon';
import { Theme } from './theme';

interface Choice {
  text: string;
  /** Shown on the right: what kind of thing this is. */
  kind: string;
  icon: IconName;
  run: () => unknown;
  /** Stays open until it's done, to show what went wrong. */
  waits?: true;
}

/** Search for pages, workflows and actions. Opens with Ctrl+K, or Cmd+K on a Mac. */
@Component({
  selector: 'app-palette',
  imports: [Icon],
  host: { class: 'inline-flex', '(document:keydown)': 'shortcut($event)' },
  template: `
    <button
      type="button"
      class="button text-soft! w-10 px-0! lg:w-auto lg:px-3!"
      aria-label="Search"
      aria-keyshortcuts="Control+K Meta+K"
      (click)="show()"
    >
      <app-icon name="search" />
      <span class="hidden lg:inline">Search</span>
      <kbd class="ml-4 hidden lg:inline">{{ keys }}</kbd>
    </button>

    <dialog
      #dialog
      class="modal palette"
      aria-label="Search"
      (close)="open.set(false)"
      (mousedown)="$event.target === dialog && dialog.close()"
    >
      <div class="border-rule flex items-center gap-3 border-b px-5">
        <app-icon name="search" class="text-soft" />
        <input
          #box
          class="h-14 min-w-0 flex-1 bg-transparent text-lg outline-none"
          role="combobox"
          aria-expanded="true"
          aria-controls="palette-list"
          aria-label="Search pages, workflows and actions"
          [attr.aria-activedescendant]="found().length ? 'palette-' + active() : null"
          placeholder="Search pages, workflows and actions"
          autocomplete="off"
          spellcheck="false"
          [value]="query()"
          (input)="search(box.value)"
          (keydown)="move($event)"
        />
        <kbd class="max-sm:hidden">Esc</kbd>
      </div>
      <div
        id="palette-list"
        role="listbox"
        aria-label="Results"
        class="max-h-80 overflow-y-auto p-2"
      >
        @for (choice of found(); track choice.kind + choice.text; let i = $index) {
          <div
            role="option"
            [id]="'palette-' + i"
            [attr.aria-selected]="i === active()"
            (mousemove)="active.set(i)"
            (click)="pick(choice)"
          >
            <app-icon [name]="choice.icon" class="text-route" />
            <span class="min-w-0 flex-1 truncate font-semibold">{{ choice.text }}</span>
            <span class="text-soft text-sm">{{ choice.kind }}</span>
          </div>
        } @empty {
          <p class="text-soft px-3 py-8 text-center">Nothing matches "{{ query() }}".</p>
        }
      </div>
      @if (problem(); as text) {
        <p role="alert" class="problem m-3">{{ text }}</p>
      }
    </dialog>
  `,
})
export class Palette {
  private readonly api = inject(Api);
  private readonly auth = inject(Auth);
  private readonly router = inject(Router);
  private readonly theme = inject(Theme);
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');
  private readonly box = viewChild.required<ElementRef<HTMLInputElement>>('box');

  protected readonly keys = /Mac|iPhone|iPad/.test(navigator.userAgent) ? '⌘ K' : 'Ctrl K';
  protected readonly open = signal(false);
  protected readonly query = signal('');
  protected readonly active = signal(0);
  protected readonly problem = signal<string | undefined>(undefined);
  private readonly workflows = liveData<Workflow[]>(() =>
    this.open() ? '/api/workflows' : undefined,
  );

  private readonly choices = computed((): Choice[] => {
    const go = (path: string) => () => this.router.navigateByUrl(path);
    const workflows = this.workflows.value() ?? [];
    const other = this.theme.current() === 'dark' ? 'light' : 'dark';
    return [
      { text: 'Overview', kind: 'Page', icon: 'overview', run: go('/overview') },
      { text: 'Jobs', kind: 'Page', icon: 'jobs', run: go('/jobs') },
      { text: 'Failed jobs', kind: 'Page', icon: 'stop', run: go('/jobs?status=DEAD') },
      { text: 'Workflows', kind: 'Page', icon: 'workflows', run: go('/workflows') },
      { text: 'Team', kind: 'Page', icon: 'team', run: go('/team') },
      { text: 'New workflow', kind: 'Action', icon: 'plus', run: go('/workflows/new') },
      { text: 'Add job', kind: 'Action', icon: 'plus', run: go('/jobs?add=job') },
      ...workflows.flatMap((workflow): Choice[] => [
        {
          text: `Run ${workflow.name}`,
          kind: 'Action',
          icon: 'play',
          waits: true,
          run: async () => {
            const { id } = await this.api.startRun(workflow.id);
            await this.router.navigate(['/runs', id]);
          },
        },
        {
          text: workflow.name,
          kind: 'Workflow',
          icon: 'edit',
          run: go(`/workflows/${workflow.id}`),
        },
      ]),
      {
        text: other === 'light' ? 'Light mode' : 'Dark mode',
        kind: 'Action',
        icon: other === 'light' ? 'sun' : 'moon',
        run: () => this.theme.choose(other),
      },
      { text: 'Log out', kind: 'Action', icon: 'logout', run: () => this.auth.logOut() },
    ];
  });
  /** Every typed word has to appear somewhere. */
  protected readonly found = computed(() => {
    const words = this.query().toLowerCase().split(/\s+/).filter(Boolean);
    return this.choices().filter(({ text, kind }) =>
      words.every((word) => `${text} ${kind}`.toLowerCase().includes(word)),
    );
  });

  protected shortcut(event: KeyboardEvent): void {
    if ((event.ctrlKey || event.metaKey) && !event.shiftKey && event.key.toLowerCase() === 'k') {
      event.preventDefault();
      if (this.open()) {
        this.dialog().nativeElement.close();
      } else if (!document.querySelector('dialog[open]')) {
        this.show();
      }
    }
  }

  protected show(): void {
    // Right away, so fast typing never ends up behind the last search
    this.box().nativeElement.value = '';
    this.search('');
    this.problem.set(undefined);
    this.open.set(true);
    this.dialog().nativeElement.showModal();
  }

  protected search(text: string): void {
    this.query.set(text);
    this.active.set(0);
  }

  protected move(event: KeyboardEvent): void {
    const count = this.found().length;
    if (event.key === 'Enter') {
      event.preventDefault();
      const choice = this.found()[this.active()];
      if (choice) {
        void this.pick(choice);
      }
    } else if (count && (event.key === 'ArrowDown' || event.key === 'ArrowUp')) {
      event.preventDefault();
      this.active.update((at) => (at + (event.key === 'ArrowDown' ? 1 : count - 1)) % count);
      document.getElementById(`palette-${this.active()}`)?.scrollIntoView({ block: 'nearest' });
    }
  }

  protected async pick(choice: Choice): Promise<void> {
    try {
      this.problem.set(undefined);
      // Closed first, because a page may ask whether to leave without saving
      if (!choice.waits) {
        this.dialog().nativeElement.close();
      }
      await choice.run();
      this.dialog().nativeElement.close();
    } catch (error) {
      this.problem.set(errorMessage(error));
    }
  }
}
