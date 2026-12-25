import { Component, DestroyRef, inject, signal } from '@angular/core';
import { Point } from '../api';
import { Icon } from '../ui/icon';

/** Seconds that each part of a job's trip takes. */
const TRAVEL = 0.9;
const WORK = 3;
/** How long the other worker waits before it calls a silent one crashed. */
const SILENCE = 2.5;

const QUEUE: Point = { x: 70, y: 150 };
const DONE: Point = { x: 470, y: 150 };
const STOPS: Point[] = [
  { x: 270, y: 70 },
  { x: 270, y: 230 },
];

interface SimJob {
  id: number;
  /** Seconds since it left the queue. */
  time: number;
}

interface SimWorker {
  alive: boolean;
  job?: SimJob;
  /** Seconds since it crashed. */
  silent: number;
}

/** The same bend for the rails and for everything that moves along them. */
function bend(from: Point, to: Point) {
  const middle = (from.x + to.x) / 2;
  return {
    path: `M${from.x} ${from.y}C${middle} ${from.y} ${middle} ${to.y} ${to.x} ${to.y}`,
    at: (t: number): Point => {
      const s = 1 - t;
      return {
        x: s ** 3 * from.x + 3 * s * t * middle + t ** 3 * to.x,
        y: (s ** 3 + 3 * s * s * t) * from.y + (3 * s * t * t + t ** 3) * to.y,
      };
    },
  };
}

const TRACKS = STOPS.map((stop) => ({ stop, into: bend(QUEUE, stop), out: bend(stop, DONE) }));

/** A small simulation in the browser. Visitors can crash a worker and watch its job survive. */
@Component({
  selector: 'app-crash-demo',
  imports: [Icon],
  host: { class: 'panel paper block p-4 sm:p-6' },
  template: `
    <svg viewBox="0 0 540 300" class="block w-full" aria-hidden="true">
      @for (track of tracks; track $index) {
        <g
          fill="none"
          stroke-width="9"
          stroke-linecap="round"
          [attr.stroke]="workers()[$index].alive ? 'var(--color-route)' : 'var(--color-cancelled)'"
        >
          <path [attr.d]="track.into.path" />
          <path [attr.d]="track.out.path" />
        </g>
      }
      <g fill="var(--color-surface)" stroke-width="7">
        <circle [attr.cx]="queue.x" [attr.cy]="queue.y" r="22" stroke="var(--color-pending)" />
        <circle [attr.cx]="done.x" [attr.cy]="done.y" r="22" stroke="var(--color-completed)" />
        @for (track of tracks; track $index) {
          <circle
            [attr.cx]="track.stop.x"
            [attr.cy]="track.stop.y"
            r="26"
            [attr.stroke]="workers()[$index].alive ? 'var(--color-ink)' : 'var(--color-dead)'"
          />
        }
      </g>
      <g fill="var(--color-ink)" text-anchor="middle" font-weight="700" font-size="16">
        <text [attr.x]="queue.x" [attr.y]="queue.y + 48">Waiting</text>
        <text [attr.x]="done.x" [attr.y]="done.y + 48">Finished</text>
        <text [attr.x]="queue.x" [attr.y]="queue.y + 6">{{ waiting().length }}</text>
        <text [attr.x]="done.x" [attr.y]="done.y + 6">{{ finished() }}</text>
        <text [attr.x]="tracks[0].stop.x" y="28">Worker 1</text>
        <text [attr.x]="tracks[1].stop.x" y="284">Worker 2</text>
      </g>
      @for (dot of dots(); track dot.id) {
        <g [attr.transform]="'translate(' + dot.x + ' ' + dot.y + ')'">
          <circle
            r="16"
            [attr.fill]="dot.id === rescued() ? 'var(--color-dead)' : 'var(--color-ink)'"
          />
          <text
            y="5"
            text-anchor="middle"
            font-size="14"
            font-weight="800"
            fill="var(--color-surface)"
          >
            {{ dot.id }}
          </text>
        </g>
      }
    </svg>
    <p role="status" class="mt-2 min-h-12 text-center">{{ news() }}</p>
    <div class="mt-2 flex flex-wrap justify-center gap-3">
      @for (worker of workers(); track $index) {
        <button type="button" class="button" [class.danger]="worker.alive" (click)="toggle($index)">
          <app-icon [name]="worker.alive ? 'bolt' : 'retry'" />{{
            worker.alive ? 'Crash' : 'Restart'
          }}
          worker {{ $index + 1 }}
        </button>
      }
    </div>
  `,
})
export class CrashDemo {
  protected readonly tracks = TRACKS;
  protected readonly queue = QUEUE;
  protected readonly done = DONE;

  protected readonly waiting = signal<number[]>([3, 4, 5]);
  protected readonly finished = signal(0);
  protected readonly workers = signal<SimWorker[]>([
    { alive: true, silent: 0, job: { id: 1, time: 1.6 } },
    { alive: true, silent: 0, job: { id: 2, time: 0 } },
  ]);
  protected readonly dots = signal<(Point & { id: number })[]>([]);
  /** The job that lost its worker, until it is finished. */
  protected readonly rescued = signal<number | undefined>(undefined);
  protected readonly news = signal('A simulation: two workers share one queue. Crash one of them.');

  private nextId = 6;
  private readonly calm = matchMedia('(prefers-reduced-motion: reduce)').matches;

  constructor() {
    let last = performance.now();
    let frame = 0;
    const step = (now: number) => {
      // A tab in the background gets no frames, so don't jump ahead afterwards
      this.move(Math.min(0.1, (now - last) / 1000));
      last = now;
      frame = requestAnimationFrame(step);
    };
    frame = requestAnimationFrame(step);
    inject(DestroyRef).onDestroy(() => cancelAnimationFrame(frame));
  }

  protected toggle(index: number): void {
    const worker = this.workers()[index];
    const name = `Worker ${index + 1}`;
    if (!worker.alive) {
      const lost = worker.job;
      if (lost) {
        this.waiting.update((ids) => [lost.id, ...ids]);
      }
      this.change(index, { alive: true, silent: 0, job: undefined });
      this.news.set(`${name} is back and takes new jobs.`);
      return;
    }
    this.change(index, { ...worker, alive: false, silent: 0 });
    if (worker.job) {
      this.rescued.set(worker.job.id);
      this.news.set(`${name} crashed in the middle of job ${worker.job.id}. Its heartbeat stops.`);
    } else {
      this.news.set(`${name} crashed.`);
    }
  }

  private move(seconds: number): void {
    this.workers().forEach((worker, index) => {
      if (!worker.alive) {
        this.wait(worker, index, seconds);
      } else if (worker.job) {
        this.work(worker, index, seconds);
      } else if (this.waiting().length) {
        const [id, ...rest] = this.waiting();
        this.waiting.set(rest.length < 3 ? [...rest, this.nextId++] : rest);
        this.change(index, { ...worker, job: { id, time: 0 } });
      }
    });
    this.dots.set(
      this.workers().flatMap(({ job }, index) =>
        job ? [{ id: job.id, ...this.place(job.time, index) }] : [],
      ),
    );
  }

  private wait(worker: SimWorker, index: number, seconds: number): void {
    const silent = worker.silent + seconds;
    if (!worker.job || silent < SILENCE) {
      this.change(index, { ...worker, silent });
      return;
    }
    const { id } = worker.job;
    this.waiting.update((ids) => [id, ...ids]);
    this.change(index, { ...worker, silent, job: undefined });
    this.news.set(
      this.workers().some((other) => other.alive)
        ? `No heartbeat from worker ${index + 1}. Job ${id} goes back to the front of the queue.`
        : `Job ${id} waits in the queue. It starts when a worker comes back.`,
    );
  }

  private work(worker: SimWorker, index: number, seconds: number): void {
    const job = { ...worker.job!, time: worker.job!.time + seconds };
    if (job.time < 2 * TRAVEL + WORK) {
      this.change(index, { ...worker, job });
      return;
    }
    this.change(index, { ...worker, job: undefined });
    this.finished.update((count) => count + 1);
    if (job.id === this.rescued()) {
      this.rescued.set(undefined);
      this.news.set(`Worker ${index + 1} finished job ${job.id}. Nothing was lost.`);
    }
  }

  private place(time: number, index: number): Point {
    const { stop, into, out } = TRACKS[index];
    if (this.calm || (time >= TRAVEL && time <= TRAVEL + WORK)) {
      return stop;
    }
    return time < TRAVEL ? into.at(time / TRAVEL) : out.at((time - TRAVEL - WORK) / TRAVEL);
  }

  private change(index: number, worker: SimWorker): void {
    this.workers.update((workers) => workers.map((old, i) => (i === index ? worker : old)));
  }
}
