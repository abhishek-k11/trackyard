import {
  Component,
  ElementRef,
  Injectable,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { Icon } from './icon';

/** Short messages that confirm what just happened. */
@Injectable({ providedIn: 'root' })
export class Toast {
  readonly text = signal<string | undefined>(undefined);
  private timer?: ReturnType<typeof setTimeout>;

  show(text: string): void {
    clearTimeout(this.timer);
    this.text.set(text);
    this.timer = setTimeout(() => this.text.set(undefined), 4000);
  }
}

@Component({
  selector: 'app-toast',
  imports: [Icon],
  template: `
    <div #layer popover="manual" role="status" class="layer">
      @for (message of toast.text() ? [toast.text()] : []; track message) {
        <p
          animate.leave="toast-leave"
          class="toast border-rule bg-raised flex items-center gap-3 rounded-2xl border py-3 pr-5 pl-3 font-semibold"
        >
          <span class="bg-completed grid size-6 place-items-center rounded-full text-white">
            <app-icon name="check" class="text-sm" />
          </span>
          <span>{{ message }}</span>
        </p>
      }
    </div>
  `,
  styles: `
    .layer {
      position: fixed;
      inset: auto 0 1.5rem;
      margin: 0 auto;
      width: fit-content;
      max-width: calc(100vw - 2rem);
      padding: 0;
      overflow: visible;
      border: 0;
      color: inherit;
      background: none;
      pointer-events: none;
    }

    @media (width < 48rem) {
      .layer {
        bottom: 6rem;
      }
    }

    .toast {
      box-shadow: 0 16px 48px rgb(0 0 0 / 0.4);
      animation: rise 0.35s cubic-bezier(0.3, 1.4, 0.5, 1);
    }
    .toast-leave {
      animation: sink 0.2s ease-in forwards;
    }
    @keyframes rise {
      from {
        opacity: 0;
        transform: translateY(1.5rem) scale(0.94);
      }
    }
    @keyframes sink {
      to {
        opacity: 0;
        transform: translateY(0.75rem);
      }
    }
  `,
})
export class ToastArea {
  protected readonly toast = inject(Toast);
  private readonly layer = viewChild.required<ElementRef<HTMLElement>>('layer');

  constructor() {
    // What opened last is on top, so open it again to be above a side panel
    effect(() => {
      if (this.toast.text()) {
        this.layer().nativeElement.hidePopover();
        this.layer().nativeElement.showPopover();
      }
    });
  }
}
