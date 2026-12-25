import { HttpClient, HttpErrorResponse, HttpInterceptorFn } from '@angular/common/http';
import { Injectable, inject, signal } from '@angular/core';
import { CanActivateFn, Router } from '@angular/router';
import { catchError, firstValueFrom, throwError } from 'rxjs';

export interface Profile {
  email: string;
  teamName: string;
  owner: boolean;
  /** A visitor of the online demo. The team is deleted after a day. */
  demo: boolean;
}

/** What the server lets new people do. */
export interface AuthOptions {
  signup: boolean;
  demo: boolean;
  /** Whether it can send a link to people who forgot their password. */
  reset: boolean;
}

/** Knows who is logged in. The session itself is in a cookie that JavaScript can't read. */
@Injectable({ providedIn: 'root' })
export class Auth {
  private readonly http = inject(HttpClient);
  private asked?: Promise<Profile | null>;

  readonly user = signal<Profile | null>(null);

  /** Asks the server once, when the page opens. */
  async load(): Promise<Profile | null> {
    this.asked ??= firstValueFrom(this.http.get<Profile | null>('/api/auth/me'));
    try {
      this.user.set(await this.asked);
    } catch (error) {
      this.asked = undefined; // so the next try asks again
      throw error;
    }
    return this.user();
  }

  logIn(email: string, password: string): Promise<void> {
    return this.enter('/api/auth/login', { email, password });
  }

  signUp(
    email: string,
    password: string,
    team: { teamName?: string; invite?: string },
  ): Promise<void> {
    return this.enter('/api/auth/signup', { email, password, ...team });
  }

  options(): Promise<AuthOptions> {
    return firstValueFrom(this.http.get<AuthOptions>('/api/auth/options'));
  }

  /** Also logs out every other browser of this person. */
  async changePassword(current: string, next: string): Promise<void> {
    await firstValueFrom(this.http.post('/api/auth/password', { current, next }));
  }

  async startReset(email: string): Promise<void> {
    await firstValueFrom(this.http.post('/api/auth/forgot', { email }));
  }

  async finishReset(token: string, password: string): Promise<void> {
    await firstValueFrom(this.http.post('/api/auth/reset', { token, password }));
  }

  /** Enters the demo and returns the id of an example run that has just started. */
  async startDemo(): Promise<string> {
    const { profile, runId } = await firstValueFrom(
      this.http.post<{ profile: Profile; runId: string }>('/api/auth/demo', null),
    );
    this.enterAs(profile);
    return runId;
  }

  /** Opens the login page fresh, so nothing of this account stays in memory. */
  async logOut(): Promise<void> {
    await firstValueFrom(this.http.post('/api/auth/logout', null));
    location.assign('/');
  }

  private async enter(url: string, body: object): Promise<void> {
    this.enterAs(await firstValueFrom(this.http.post<Profile>(url, body)));
  }

  private enterAs(user: Profile): void {
    this.asked = Promise.resolve(user);
    this.user.set(user);
  }
}

/** Sends visitors to the login page, and back to where they wanted to go afterwards. */
export const loggedIn: CanActivateFn = async (_route, state) => {
  const router = inject(Router);
  const user = await inject(Auth).load();
  return user ? true : router.createUrlTree(['/login'], { queryParams: { next: state.url } });
};

export const loggedOut: CanActivateFn = async () => {
  const router = inject(Router);
  const user = await inject(Auth).load();
  return user ? router.createUrlTree(['/overview']) : true;
};

/** When a session has ended, every page would only show errors. Go to the login page instead. */
export const sessionEnded: HttpInterceptorFn = (request, next) =>
  next(request).pipe(
    catchError((error: unknown) => {
      const ended = error instanceof HttpErrorResponse && error.status === 401;
      if (ended && !request.url.startsWith('/api/auth/')) {
        location.assign(`/login?next=${encodeURIComponent(location.pathname)}`);
      }
      return throwError(() => error);
    }),
  );
