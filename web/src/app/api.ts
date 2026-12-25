import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable, firstValueFrom } from 'rxjs';

export const STATUSES = [
  'BLOCKED',
  'PENDING',
  'RUNNING',
  'COMPLETED',
  'CANCELLED',
  'DEAD',
] as const;
export type JobStatus = (typeof STATUSES)[number];
export type RunStatus = 'RUNNING' | 'COMPLETED' | 'FAILED';

export interface Job {
  id: string;
  type: string;
  payload: unknown;
  status: JobStatus;
  attempts: number;
  maxAttempts: number;
  runAt: string;
  lastError: string | null;
  createdAt: string;
  startedAt: string | null;
  finishedAt: string | null;
  workflowRunId: string | null;
  stepName: string | null;
}

export interface JobType {
  type: string;
  examplePayload: unknown;
}

export interface Point {
  x: number;
  y: number;
}

export interface Step {
  name: string;
  type: string;
  payload: unknown;
  dependsOn: string[];
  maxAttempts: number;
  position: Point | null;
}

export interface Workflow {
  id: string;
  name: string;
  steps: Step[];
  createdAt: string;
}

export interface StepRun {
  jobId: string;
  name: string;
  type: string;
  status: JobStatus;
  attempts: number;
  lastError: string | null;
  dependsOn: string[];
  startedAt: string | null;
  finishedAt: string | null;
}

export interface WorkflowRun {
  id: string;
  workflowId: string;
  status: RunStatus;
  createdAt: string;
  finishedAt: string | null;
  steps: StepRun[];
}

/** Everything that changes something on the server. Reading is done with liveData. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  addJob(type: string, payload: unknown): Promise<Job> {
    return this.send(this.http.post<Job>('/api/jobs', { type, payload }));
  }

  retryJob(id: string): Promise<Job> {
    return this.send(this.http.post<Job>(`/api/jobs/${id}/retry`, null));
  }

  getWorkflow(id: string): Promise<Workflow> {
    return this.send(this.http.get<Workflow>(`/api/workflows/${id}`));
  }

  /** Creates the workflow when there is no id yet. */
  saveWorkflow(id: string | undefined, name: string, steps: Step[]): Promise<Workflow> {
    return this.send(
      id
        ? this.http.put<Workflow>(`/api/workflows/${id}`, { name, steps })
        : this.http.post<Workflow>('/api/workflows', { name, steps }),
    );
  }

  startRun(workflowId: string): Promise<WorkflowRun> {
    return this.send(this.http.post<WorkflowRun>(`/api/workflows/${workflowId}/runs`, null));
  }

  private send<T>(request: Observable<T>): Promise<T> {
    return firstValueFrom(request);
  }
}
