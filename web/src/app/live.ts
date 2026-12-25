import { HttpClient, HttpErrorResponse } from '@angular/common/http';
import { Injectable, Signal, computed, effect, inject, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { catchError, map, of, scan, switchMap } from 'rxjs';
import { Auth } from './auth';

/** Listens to the server and counts up each time something changed there. */
@Injectable({ providedIn: 'root' })
export class Live {
  readonly version = signal(0);
  readonly connected = signal(true);
  private waiting?: ReturnType<typeof setTimeout>;

  constructor() {
    const auth = inject(Auth);
    const isLoggedIn = computed(() => auth.user() !== null);
    // Logging out reloads the page, which closes the connection
    effect(() => {
      if (isLoggedIn()) {
        this.connect();
      }
    });
  }

  private connect(): void {
    const events = new EventSource('/api/events');
    const changed = () => {
      this.connected.set(true);
      // A busy team changes many times a second. Loading again that often would help nobody.
      this.waiting ??= setTimeout(() => {
        this.waiting = undefined;
        this.version.update((version) => version + 1);
      }, 250);
    };
    events.addEventListener('open', changed); // something may have changed while offline
    events.addEventListener('change', changed);
    events.addEventListener('error', () => {
      this.connected.set(false);
      // The browser reconnects by itself, except after an error page
      if (events.readyState === EventSource.CLOSED) {
        setTimeout(() => this.connect(), 3000);
      }
    });
  }
}

export interface Loaded<T> {
  readonly value: Signal<T | undefined>;
  readonly error: Signal<string | undefined>;
}

/**
 * Loads from an address, and again whenever the address or the data on the
 * server changes. With no address there is nothing to load.
 */
export function liveData<T>(url: () => string | undefined): Loaded<T> {
  const http = inject(HttpClient);
  const live = inject(Live);
  type State = { url?: string; value?: T; error?: string };

  const request = computed(() => ({ url: url(), version: live.version() }));
  const state = toSignal(
    toObservable(request).pipe(
      switchMap(({ url }) =>
        url
          ? http.get<T>(url).pipe(
              map((value): State => ({ url, value })),
              catchError((error) => of<State>({ url, error: errorMessage(error) })),
            )
          : of<State>({}),
      ),
      // Keep showing the last data if only a refresh failed
      scan((last: State, next) =>
        next.error && last.url === next.url ? { ...last, error: next.error } : next,
      ),
    ),
  );
  return { value: computed(() => state()?.value), error: computed(() => state()?.error) };
}

/** Turns a failed request into a sentence for the user. */
export function errorMessage(error: unknown): string {
  if (error instanceof HttpErrorResponse) {
    if (error.error?.detail) {
      return error.error.detail;
    }
    return error.status === 0
      ? "Can't reach the server. Check that it's running, then try again."
      : `The server refused this (error ${error.status}). Reload the page, then try again.`;
  }
  return error instanceof Error ? error.message : String(error);
}
