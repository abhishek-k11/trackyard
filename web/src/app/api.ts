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
export type RunStatus = 'RUNNING' | 'COMPLETED' | 'FAILED' | 'CANCELLED';

export interface Job {
  id: string;
  type: string;
  payload: unknown;
  status: JobStatus;
  attempts: number;
  maxAttempts: number;
  runAt: string;
  /** Always null in lists, because it can be large. */
  result: unknown;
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

export interface Schedule {
  cron: string;
  zone: string;
}

export interface Workflow {
  id: string;
  name: string;
  steps: Step[];
  /** Null when it only starts by hand. */
  schedule: Schedule | null;
  nextRunAt: string | null;
  createdAt: string;
}

export interface StepRun {
  jobId: string;
  name: string;
  type: string;
  status: JobStatus;
  attempts: number;
  result: unknown;
  lastError: string | null;
  dependsOn: string[];
  startedAt: string | null;
  finishedAt: string | null;
}

export interface WorkflowRun {
  id: string;
  workflowId: string;
  status: RunStatus;
  scheduled: boolean;
  createdAt: string;
  finishedAt: string | null;
  steps: StepRun[];
}

export interface Explanation {
  summary: string;
  cause: string;
  steps: string[];
  retryHelps: boolean;
}

/** Whether failed jobs can be explained: with a key, not without one, and never in a demo. */
export interface Help {
  state: 'READY' | 'NO_KEY' | 'OFF';
}

/** Everything that changes something on the server. Reading is done with liveData. */
@Injectable({ providedIn: 'root' })
export class Api {
  private readonly http = inject(HttpClient);

  addJob(job: { type: string; payload: unknown; runAt?: string }): Promise<Job> {
    return this.send(this.http.post<Job>('/api/jobs', job));
  }

  retryJob(id: string): Promise<Job> {
    return this.send(this.http.post<Job>(`/api/jobs/${id}/retry`, null));
  }

  explainJob(id: string): Promise<Explanation> {
    return this.send(this.http.post<Explanation>(`/api/jobs/${id}/explain`, null));
  }

  cancelJob(id: string): Promise<Job> {
    return this.send(this.http.post<Job>(`/api/jobs/${id}/cancel`, null));
  }

  getWorkflow(id: string): Promise<Workflow> {
    return this.send(this.http.get<Workflow>(`/api/workflows/${id}`));
  }

  /** Creates the workflow when there is no id yet. */
  saveWorkflow(
    id: string | undefined,
    workflow: { name: string; steps: Step[]; schedule: Schedule | null },
  ): Promise<Workflow> {
    return this.send(
      id
        ? this.http.put<Workflow>(`/api/workflows/${id}`, workflow)
        : this.http.post<Workflow>('/api/workflows', workflow),
    );
  }

  /** Deletes its runs as well. */
  deleteWorkflow(id: string): Promise<void> {
    return this.send(this.http.delete<void>(`/api/workflows/${id}`));
  }

  cancelRun(id: string): Promise<WorkflowRun> {
    return this.send(this.http.post<WorkflowRun>(`/api/runs/${id}/cancel`, null));
  }

  startRun(workflowId: string): Promise<WorkflowRun> {
    return this.send(this.http.post<WorkflowRun>(`/api/workflows/${workflowId}/runs`, null));
  }

  private send<T>(request: Observable<T>): Promise<T> {
    return firstValueFrom(request);
  }
}
