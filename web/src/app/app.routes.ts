import { Routes } from '@angular/router';
import { JobsPage } from './pages/jobs';

export const routes: Routes = [
  { path: '', pathMatch: 'full', redirectTo: 'jobs' },
  { path: 'jobs', title: 'Jobs | Trackyard', component: JobsPage },
  {
    path: 'workflows',
    title: 'Workflows | Trackyard',
    loadComponent: () => import('./pages/workflows').then((m) => m.WorkflowsPage),
  },
  {
    // "new" opens an empty builder
    path: 'workflows/:id',
    title: 'Workflow | Trackyard',
    loadComponent: () => import('./pages/builder').then((m) => m.BuilderPage),
    canDeactivate: [(page: { canLeave(): boolean }) => page.canLeave()],
  },
  {
    path: 'runs/:id',
    title: 'Run | Trackyard',
    loadComponent: () => import('./pages/run').then((m) => m.RunPage),
  },
  { path: '**', redirectTo: 'jobs' },
];
