import { Component, effect, input, signal, untracked } from '@angular/core';

/** A number that counts up or down to its new value. */
@Component({ selector: 'app-count', template: `{{ shown().toLocaleString() }}` })
export class Count {
  readonly value = input.required<number>();
  protected readonly shown = signal(0);

  constructor() {
    const calm = matchMedia('(prefers-reduced-motion: reduce)').matches;
    effect((onCleanup) => {
      const to = this.value();
      const from = untracked(this.shown);
      if (calm || from === to || document.hidden) {
        this.shown.set(to);
        return;
      }
      const start = performance.now();
      let frame = 0;
      const step = (now: number) => {
        const part = Math.min(1, (now - start) / 500);
        this.shown.set(Math.round(from + (to - from) * (1 - (1 - part) ** 3)));
        if (part < 1) {
          frame = requestAnimationFrame(step);
        }
      };
      frame = requestAnimationFrame(step);
      onCleanup(() => cancelAnimationFrame(frame));
    });
  }
}
