import { Routes } from '@angular/router';
import { loggedIn, loggedOut } from './auth';
import { AccountPage } from './pages/account';
import { JobsPage } from './pages/jobs';

export const routes: Routes = [
  {
    path: '',
    pathMatch: 'full',
    title: 'Trackyard: background jobs that survive a crash',
    loadComponent: () => import('./home/home').then((m) => m.HomePage),
    canActivate: [loggedOut],
  },
  {
    path: 'login',
    title: 'Log in | Trackyard',
    component: AccountPage,
    data: { mode: 'login' },
    canActivate: [loggedOut],
  },
  {
    path: 'signup',
    title: 'Create account | Trackyard',
    component: AccountPage,
    data: { mode: 'signup' },
    canActivate: [loggedOut],
  },
  {
    path: 'forgot',
    title: 'Forgot password | Trackyard',
    loadComponent: () => import('./pages/reset').then((m) => m.ResetPage),
  },
  {
    path: 'reset',
    title: 'New password | Trackyard',
    loadComponent: () => import('./pages/reset').then((m) => m.ResetPage),
  },
  {
    path: 'overview',
    title: 'Overview | Trackyard',
    loadComponent: () => import('./overview/overview').then((m) => m.OverviewPage),
    canActivate: [loggedIn],
  },
  {
    path: 'jobs',
    title: 'Jobs | Trackyard',
    component: JobsPage,
    canActivate: [loggedIn],
  },
  {
    path: 'team',
    title: 'Team | Trackyard',
    loadComponent: () => import('./pages/team').then((m) => m.TeamPage),
    canActivate: [loggedIn],
  },
  {
    path: 'workflows',
    title: 'Workflows | Trackyard',
    loadComponent: () => import('./pages/workflows').then((m) => m.WorkflowsPage),
    canActivate: [loggedIn],
  },
  {
    // "new" opens an empty builder
    path: 'workflows/:id',
    title: 'Workflow | Trackyard',
    loadComponent: () => import('./pages/builder').then((m) => m.BuilderPage),
    canActivate: [loggedIn],
    canDeactivate: [(page: { canLeave(): boolean | Promise<boolean> }) => page.canLeave()],
  },
  {
    path: 'runs/:id',
    title: 'Run | Trackyard',
    loadComponent: () => import('./pages/run').then((m) => m.RunPage),
    canActivate: [loggedIn],
  },
  { path: '**', redirectTo: '' },
];
