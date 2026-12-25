import {
  Component,
  ElementRef,
  Injectable,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';

interface Question {
  title: string;
  text: string;
  /** What the button does, such as "Delete workflow". */
  action: string;
  /** What the other button says. */
  cancel?: string;
}

/** Asks before something that can't be undone. */
@Injectable({ providedIn: 'root' })
export class Confirm {
  readonly question = signal<Question | undefined>(undefined);
  private answer?: (yes: boolean) => void;

  ask(question: Question): Promise<boolean> {
    this.close(false);
    this.question.set(question);
    return new Promise((resolve) => (this.answer = resolve));
  }

  close(yes: boolean): void {
    this.answer?.(yes);
    this.answer = undefined;
    this.question.set(undefined);
  }
}

@Component({
  selector: 'app-confirm-dialog',
  template: `
    <dialog #dialog class="modal" aria-labelledby="confirm-title" (close)="confirm.close(false)">
      <h2 id="confirm-title" class="text-xl">{{ shown().title }}</h2>
      <p class="text-soft mt-2">{{ shown().text }}</p>
      <div class="mt-6 flex flex-wrap justify-end gap-2">
        <button type="button" class="button" autofocus (click)="confirm.close(false)">
          {{ shown().cancel ?? 'Cancel' }}
        </button>
        <button type="button" class="button danger" (click)="confirm.close(true)">
          {{ shown().action }}
        </button>
      </div>
    </dialog>
  `,
})
export class ConfirmDialog {
  protected readonly confirm = inject(Confirm);
  /** Keeps the last question, so the text doesn't vanish while the dialog fades out. */
  protected readonly shown = signal<Question>({ title: '', text: '', action: '' });
  private readonly dialog = viewChild.required<ElementRef<HTMLDialogElement>>('dialog');

  constructor() {
    effect(() => {
      const question = this.confirm.question();
      const dialog = this.dialog().nativeElement;
      if (question) {
        this.shown.set(question);
        dialog.showModal();
      } else if (dialog.open) {
        dialog.close();
      }
    });
  }
}
