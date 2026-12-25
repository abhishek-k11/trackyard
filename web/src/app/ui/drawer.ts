import { Component, ElementRef, effect, input, output, viewChild } from '@angular/core';
import { Icon } from './icon';

/** A panel that slides in from the right. The browser keeps the focus inside and closes it with Escape. */
@Component({
  selector: 'app-drawer',
  imports: [Icon],
  template: `
    <dialog
      #dialog
      class="drawer"
      [attr.aria-label]="heading()"
      (close)="closed.emit()"
      (mousedown)="$event.target === dialog && dialog.close()"
    >
      <div class="flex h-full flex-col">
        <header class="border-rule flex items-center justify-between gap-4 border-b px-5 py-4">
          <h2 class="min-w-0 truncate text-xl">{{ heading() }}</h2>
          <button
            type="button"
            class="button ghost square"
            aria-label="Close"
            (click)="dialog.close()"
          >
            <app-icon name="close" />
          </button>
        </header>
        <div class="flex-1 overflow-y-auto p-5"><ng-content /></div>
      </div>
    </dialog>
  `,
})
export class Drawer {
  readonly open = input.required<boolean>();
  readonly heading = input.required<string>();
  readonly closed = output<void>();
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    effect(() => {
      const dialog = this.dialog().nativeElement;
      if (this.open() && !dialog.open) {
        dialog.showModal();
      } else if (!this.open() && dialog.open) {
        dialog.close();
      }
    });
  }
}
