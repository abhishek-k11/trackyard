import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { Api, JobType, Point, Step, Workflow, WorkflowRun } from '../api';
import { parsePayload, when } from '../format';
import { Graph, Selection } from '../graph/graph';
import { COLUMN, Edge, ROW, layout, leadsTo } from '../graph/layout';
import { errorMessage, liveData } from '../live';
import { StatusBadge } from '../status-badge';

/** A step while it's being edited. The id never changes, so renaming keeps its lines. */
interface Draft extends Point {
  id: string;
  name: string;
  type: string;
  payload: string;
  maxAttempts: number;
}

@Component({
  selector: 'app-builder',
  imports: [Graph, StatusBadge, RouterLink],
  template: `
    <div class="flex flex-wrap items-end gap-3">
      <label class="min-w-60 flex-1">
        Workflow name
        <input
          class="field text-xl font-bold"
          #title
          [value]="name()"
          (input)="rename(title.value)"
          maxlength="200"
          placeholder="Nightly report"
        />
      </label>
      <button type="button" class="button" [disabled]="busy() || !dirty()" (click)="save()">
        Save workflow
      </button>
      <button
        type="button"
        class="button primary"
        [disabled]="busy() || !drafts().length"
        (click)="run()"
      >
        {{ dirty() ? 'Save and run' : 'Run' }}
      </button>
    </div>
    @if (problem(); as text) {
      <p role="alert" class="problem mt-4">{{ text }}</p>
    }

    <div class="mt-5 grid gap-5 lg:grid-cols-[1fr_20rem]">
      <div class="relative">
        <app-graph
          #graph
          class="h-[34rem] max-h-[70vh]"
          [editable]="true"
          [steps]="drafts()"
          [edges]="edges()"
          [selected]="step()?.id"
          (moved)="move($event)"
          (connected)="connect($event)"
          (selection)="selection.set($event)"
        />
        @if (!drafts().length) {
          <p class="pointer-events-none absolute inset-x-0 top-1/3 text-center">
            Add a step to start the line.
          </p>
        }
        <div class="absolute top-3 left-3 flex gap-2">
          <button type="button" class="button" (click)="add()">Add step</button>
          @if (edges().length) {
            <button type="button" class="button" (click)="tidy(graph)">Tidy up</button>
          }
        </div>
      </div>

      <aside class="border-rule rounded-lg border bg-white p-4">
        @if (step(); as current) {
          <h2>Step</h2>
          <div class="mt-3 grid gap-4">
            <label>
              Name
              <input
                class="field"
                #stepName
                [value]="current.name"
                (input)="change({ name: stepName.value })"
              />
            </label>
            <label>
              Type
              <select class="field" #type (change)="chooseType(type.value)">
                @for (item of types.value(); track item.type) {
                  <option [value]="item.type" [selected]="item.type === current.type">
                    {{ item.type }}
                  </option>
                }
              </select>
            </label>
            <label>
              Payload (JSON)
              <textarea
                class="field"
                rows="3"
                spellcheck="false"
                #payload
                [value]="current.payload"
                (input)="change({ payload: payload.value })"
              ></textarea>
            </label>
            <label>
              Attempts before it fails
              <input
                class="field"
                type="number"
                min="1"
                max="20"
                #attempts
                [value]="current.maxAttempts"
                (input)="change({ maxAttempts: attempts.valueAsNumber })"
              />
            </label>
            @if (drafts().length > 1) {
              <fieldset>
                <legend class="font-semibold">Waits for</legend>
                @for (other of others(); track other.id) {
                  <label class="mt-1 flex items-center gap-2 font-normal">
                    <input
                      type="checkbox"
                      class="accent-route size-4"
                      #box
                      [checked]="other.linked"
                      [disabled]="other.loop"
                      (change)="
                        box.checked
                          ? connect({ from: other.id, to: current.id })
                          : disconnect({ from: other.id, to: current.id })
                      "
                    />
                    <span class="pt-0.5" [class.text-soft]="other.loop"
                      >{{ other.name || 'No name' }}{{ other.loop ? ' (comes later)' : '' }}</span
                    >
                  </label>
                }
              </fieldset>
            }
            <div class="flex flex-wrap gap-2">
              <button type="button" class="button" (click)="add(current)">Add next step</button>
              <button type="button" class="button" (click)="remove(current)">Remove step</button>
            </div>
          </div>
        } @else if (line(); as current) {
          <h2>Line</h2>
          <p class="mt-2">{{ nameOf(current.to) }} waits for {{ nameOf(current.from) }}.</p>
          <button type="button" class="button mt-4" (click)="disconnect(current)">
            Remove line
          </button>
        } @else {
          <h2>How to draw</h2>
          <p class="mt-2">
            Drag from the blue ring on a step to another step. The second one then waits for the
            first.
          </p>
          <p class="mt-2">Select a step or a line to change it.</p>
          @if (savedId()) {
            <h2 class="mt-6">Latest runs</h2>
            @for (item of runs.value(); track item.id) {
              <a
                class="border-rule flex justify-between gap-3 border-b py-2 last:border-0"
                [routerLink]="['/runs', item.id]"
              >
                <app-status [status]="item.status" />
                <span class="text-soft pt-0.5 text-right">{{ when(item.createdAt) }}</span>
              </a>
            } @empty {
              <p class="mt-2">This workflow hasn't run yet.</p>
            }
          }
        }
      </aside>
    </div>
  `,
})
export class BuilderPage {
  private readonly api = inject(Api);
  private readonly router = inject(Router);

  /** From the address: a workflow id, or "new". */
  readonly id = input.required<string>();

  protected readonly when = when;
  protected readonly name = signal('');
  protected readonly drafts = signal<Draft[]>([]);
  protected readonly edges = signal<Edge[]>([]);
  protected readonly selection = signal<Selection>(null);
  protected readonly dirty = signal(false);
  protected readonly busy = signal(false);
  protected readonly problem = signal<string | undefined>(undefined);
  protected readonly savedId = computed(() => (this.id() === 'new' ? undefined : this.id()));

  protected readonly types = liveData<JobType[]>(() => '/api/job-types');
  protected readonly runs = liveData<WorkflowRun[]>(() =>
    this.savedId() ? `/api/workflows/${this.savedId()}/runs` : undefined,
  );

  protected readonly step = computed(() => {
    const selection = this.selection();
    return selection && 'step' in selection
      ? this.drafts().find((draft) => draft.id === selection.step)
      : undefined;
  });
  protected readonly line = computed(() => {
    const selection = this.selection();
    return selection && 'edge' in selection ? selection.edge : undefined;
  });
  /** The other steps, and whether the selected one waits for them or could. */
  protected readonly others = computed(() => {
    const current = this.step();
    return this.drafts()
      .filter((draft) => current && draft.id !== current.id)
      .map(({ id, name }) => ({
        id,
        name,
        linked: this.edges().some((edge) => edge.from === id && edge.to === current!.id),
        loop: leadsTo(current!.id, id, this.edges()),
      }));
  });

  private nextId = 1;
  private loadedId?: string;

  constructor() {
    effect(() => {
      const id = this.id();
      untracked(() => this.load(id));
    });
  }

  /** The router asks this before leaving the page. */
  canLeave(): boolean {
    return !this.dirty() || confirm('Leave without saving your changes?');
  }

  private async load(id: string): Promise<void> {
    if (id === this.loadedId) {
      return; // just saved, so everything is already here
    }
    this.loadedId = id;
    this.show(undefined);
    if (id !== 'new') {
      await this.attempt(async () => this.show(await this.api.getWorkflow(id)));
    }
  }

  private show(workflow: Workflow | undefined): void {
    const steps = workflow?.steps ?? [];
    const ids = new Map(steps.map((step) => [step.name, `s${this.nextId++}`]));
    const edges = steps.flatMap((step) =>
      step.dependsOn.map((parent) => ({ from: ids.get(parent)!, to: ids.get(step.name)! })),
    );
    const automatic = layout([...ids.values()], edges);
    const drawn = steps.every((step) => step.position);
    this.name.set(workflow?.name ?? '');
    this.edges.set(edges);
    this.drafts.set(
      steps.map((step) => {
        const id = ids.get(step.name)!;
        const { x, y } = drawn ? step.position! : automatic.get(id)!;
        const { name, type, maxAttempts } = step;
        return { id, name, type, maxAttempts, payload: JSON.stringify(step.payload ?? {}), x, y };
      }),
    );
    this.selection.set(null);
    this.dirty.set(false);
  }

  protected rename(name: string): void {
    this.name.set(name);
    this.dirty.set(true);
  }

  /** Adds a step after the given one, or on its own below the others. */
  protected add(after?: Draft): void {
    const type = this.types.value()?.[0];
    if (!type) {
      this.problem.set("The job types haven't loaded yet. Try again in a moment.");
      return;
    }
    const used = new Set(this.drafts().map((draft) => draft.name));
    let number = this.drafts().length + 1;
    while (used.has(`Step ${number}`)) {
      number++;
    }
    const id = `s${this.nextId++}`;
    const place = after ? { x: after.x + COLUMN, y: after.y } : { x: 0, y: 0 };
    const taken = () =>
      this.drafts().some(
        (d) => Math.abs(d.x - place.x) < COLUMN / 2 && Math.abs(d.y - place.y) < ROW / 2,
      );
    while (taken()) {
      place.y += ROW;
    }
    const payload = JSON.stringify(type.examplePayload);
    this.drafts.update((drafts) => [
      ...drafts,
      { id, name: `Step ${number}`, type: type.type, payload, maxAttempts: 4, ...place },
    ]);
    if (after) {
      this.edges.update((edges) => [...edges, { from: after.id, to: id }]);
    }
    this.selection.set({ step: id });
    this.dirty.set(true);
  }

  protected change(change: Partial<Draft>): void {
    const id = this.step()?.id;
    this.drafts.update((drafts) =>
      drafts.map((draft) => (draft.id === id ? { ...draft, ...change } : draft)),
    );
    this.dirty.set(true);
  }

  protected chooseType(type: string): void {
    const example = this.types.value()?.find((item) => item.type === type)?.examplePayload;
    this.change({ type, payload: JSON.stringify(example ?? {}) });
  }

  protected move(places: Map<string, Point>): void {
    this.drafts.update((drafts) => drafts.map((draft) => ({ ...draft, ...places.get(draft.id) })));
    this.dirty.set(true);
  }

  /** Puts the steps in columns, so every line runs from left to right. */
  protected tidy(graph: Graph): void {
    this.move(
      layout(
        this.drafts().map((draft) => draft.id),
        this.edges(),
      ),
    );
    setTimeout(() => graph.fit()); // after the steps have moved on screen
  }

  protected connect({ from, to }: Edge): void {
    this.problem.set(undefined);
    if (this.edges().some((edge) => edge.from === from && edge.to === to)) {
      return;
    }
    if (leadsTo(to, from, this.edges())) {
      this.problem.set(
        `That line would make a loop: ${this.nameOf(from)} already comes after ${this.nameOf(to)}.`,
      );
      return;
    }
    this.edges.update((edges) => [...edges, { from, to }]);
    this.dirty.set(true);
  }

  protected disconnect({ from, to }: Edge): void {
    this.edges.update((edges) => edges.filter((edge) => edge.from !== from || edge.to !== to));
    if (this.line()) {
      this.selection.set(null);
    }
    this.dirty.set(true);
  }

  protected remove({ id }: Draft): void {
    this.drafts.update((drafts) => drafts.filter((draft) => draft.id !== id));
    this.edges.update((edges) => edges.filter((edge) => edge.from !== id && edge.to !== id));
    this.selection.set(null);
    this.dirty.set(true);
  }

  protected nameOf(id: string): string {
    return this.drafts().find((draft) => draft.id === id)?.name || 'No name';
  }

  protected save(): Promise<void> {
    return this.attempt(async () => void (await this.saveNow()));
  }

  protected run(): Promise<void> {
    return this.attempt(async () => {
      const id = this.dirty() ? await this.saveNow() : this.savedId()!;
      const run = await this.api.startRun(id);
      await this.router.navigate(['/runs', run.id]);
    });
  }

  private async saveNow(): Promise<string> {
    if (!this.name().trim()) {
      throw new Error('Give the workflow a name first.');
    }
    const steps = this.drafts().map((draft) => this.toStep(draft));
    const saved = await this.api.saveWorkflow(this.savedId(), this.name().trim(), steps);
    this.dirty.set(false);
    if (!this.savedId()) {
      this.loadedId = saved.id;
      await this.router.navigate(['/workflows', saved.id], { replaceUrl: true });
    }
    return saved.id;
  }

  private toStep(draft: Draft): Step {
    let payload: unknown;
    try {
      payload = parsePayload(draft.payload);
    } catch (error) {
      this.selection.set({ step: draft.id });
      throw new Error(`${draft.name}: ${errorMessage(error)}`);
    }
    return {
      name: draft.name.trim(),
      type: draft.type,
      payload,
      maxAttempts: draft.maxAttempts || 1,
      dependsOn: this.edges()
        .filter((edge) => edge.to === draft.id)
        .map((edge) => this.nameOf(edge.from).trim()),
      position: { x: Math.round(draft.x), y: Math.round(draft.y) },
    };
  }

  private async attempt(action: () => Promise<void>): Promise<void> {
    this.problem.set(undefined);
    this.busy.set(true);
    try {
      await action();
    } catch (error) {
      this.problem.set(errorMessage(error));
    } finally {
      this.busy.set(false);
    }
  }
}
