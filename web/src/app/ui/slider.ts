import { DestroyRef, Directive, ElementRef, afterNextRender, inject } from '@angular/core';

/**
 * Slides a highlight to the chosen link or button in a group. The chosen one is
 * marked with aria-current or aria-pressed, so screen readers know it as well.
 */
@Directive({ selector: '[appSlider]', host: { class: 'slider' } })
export class Slider {
  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
    const place = () => {
      const chosen = host.querySelector<HTMLElement>(
        '[aria-current="page"], [aria-pressed="true"]',
      );
      host.style.setProperty('--shown', chosen ? '1' : '0');
      if (chosen) {
        host.style.setProperty('--x', `${chosen.offsetLeft}px`);
        host.style.setProperty('--w', `${chosen.offsetWidth}px`);
      }
    };
    const changes = new MutationObserver(place);
    const sizes = new ResizeObserver(place);
    afterNextRender(() => {
      place();
      changes.observe(host, {
        subtree: true,
        childList: true,
        attributeFilter: ['aria-current', 'aria-pressed'],
      });
      sizes.observe(host);
      // The first time it appears in its place instead of sliding there
      requestAnimationFrame(() => requestAnimationFrame(() => host.classList.add('ready')));
    });
    inject(DestroyRef).onDestroy(() => {
      changes.disconnect();
      sizes.disconnect();
    });
  }
}
