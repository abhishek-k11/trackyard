import { Component, computed, input, output, viewChild } from '@angular/core';
import {
  FCanvasComponent,
  FCreateConnectionEvent,
  FFlowComponent,
  FFlowModule,
  FMoveNodesEvent,
  FSelectionChangeEvent,
} from '@foblex/flow';
import { JobStatus, Point } from '../api';
import { STATUS_TEXT, statusColor } from '../format';
import { typeIcon, typeText } from '../payload';
import { Icon, IconName } from '../ui/icon';
import { Edge } from './layout';

export interface GraphStep extends Point {
  id: string;
  name: string;
  type: string;
  status?: JobStatus;
}

export type Selection = { step: string } | { edge: Edge } | null;

/** Draws a workflow as a transit map. The builder edits it, the run page only shows it. */
@Component({
  selector: 'app-graph',
  imports: [FFlowModule, Icon],
  host: { class: 'panel paper relative block overflow-hidden' },
  template: `
    <f-flow
      fDraggable
      (fNodesRendered)="fit()"
      (fCreateConnection)="connect($event)"
      (fMoveNodes)="move($event)"
      (fSelectionChange)="select($event)"
    >
      <f-canvas fZoom>
        @if (editable()) {
          <f-connection-for-create fType="bezier" fBehavior="fixed" />
        }
        @for (line of lines(); track line.id) {
          <f-connection
            [fConnectionId]="line.id"
            [fSourceId]="'out-' + line.edge.from"
            [fTargetId]="'in-' + line.edge.to"
            [fReassignDisabled]="true"
            [fSelectionDisabled]="!editable()"
            [class.busy]="line.busy"
            [style.--line]="line.color"
            fType="bezier"
            fBehavior="fixed"
          />
        }
        @for (step of steps(); track step.id) {
          <div
            fNode
            fDragHandle
            [fNodeId]="step.id"
            [fNodePosition]="{ x: step.x, y: step.y }"
            [fNodeDraggingDisabled]="!editable()"
            class="station"
            [class.live]="step.status === 'RUNNING'"
            [style.--tone]="color(step.status)"
            [class.selected]="step.id === selected()"
          >
            <span
              fConnector
              fConnectorType="target"
              [fConnectorId]="'in-' + step.id"
              [fConnectorMultiple]="true"
              fConnectorConnectableSide="left"
              class="stop in"
            ></span>
            @for (icon of [icon(step)]; track icon) {
              <span class="face" [style.--tone]="color(step.status)">
                <app-icon [name]="icon" />
              </span>
            }
            <span class="min-w-0">
              <strong class="block truncate">{{ step.name || 'No name' }}</strong>
              <span class="text-soft block truncate text-sm">{{ note(step) }}</span>
            </span>
            <span
              fConnector
              fConnectorType="source"
              [fConnectorId]="'out-' + step.id"
              [fConnectorMultiple]="true"
              [fConnectorDisabled]="!editable()"
              fConnectorConnectableSide="right"
              class="stop out"
              [class.open]="editable()"
            ></span>
          </div>
        }
      </f-canvas>
    </f-flow>
    <button type="button" class="button small absolute right-3 bottom-3" (click)="fit()">
      <app-icon name="fit" />Show all
    </button>
  `,
  styles: `
    .station {
      position: absolute;
      display: flex;
      align-items: center;
      gap: 0.625rem;
      width: 200px;
      height: 60px;
      padding: 0 1rem 0 0.75rem;
      border: 1.5px solid color-mix(in srgb, var(--tone) 55%, var(--color-rule));
      border-radius: 18px;
      background: var(--color-raised);
      box-shadow: 0 8px 20px -10px rgb(0 0 0 / 0.45);
      transition:
        border-color 0.3s,
        box-shadow 0.3s;
    }
    .station.selected {
      box-shadow: 0 0 0 4px color-mix(in srgb, var(--color-route) 40%, transparent);
    }
    .station.live {
      border-color: var(--tone);
      animation: glow 1.5s ease-in-out infinite alternate;
    }
    @keyframes glow {
      to {
        box-shadow: 0 0 0 5px color-mix(in srgb, var(--tone) 22%, transparent);
      }
    }
    .face {
      display: grid;
      flex: none;
      place-items: center;
      width: 36px;
      height: 36px;
      border-radius: 11px;
      color: var(--tone);
      background: color-mix(in srgb, var(--tone) 17%, transparent);
      animation: pop 0.35s ease-out;
    }
    @keyframes pop {
      from {
        transform: scale(0.5);
      }
      60% {
        transform: scale(1.15);
      }
    }
    .stop {
      position: absolute;
      top: 50%;
      width: 2px;
      height: 2px;
      translate: 0 -50%;
    }
    .in {
      left: -2px;
    }
    .out {
      right: -2px;
    }
    .out.open {
      right: -12px;
      width: 22px;
      height: 22px;
      border: 4px solid var(--color-route);
      border-radius: 50%;
      background: var(--color-surface);
      cursor: crosshair;
    }
    .out.open:hover {
      background: var(--color-route);
    }
  `,
})
export class Graph {
  readonly steps = input.required<GraphStep[]>();
  readonly edges = input.required<Edge[]>();
  readonly editable = input(false);
  readonly selected = input<string>();

  readonly moved = output<Map<string, Point>>();
  readonly connected = output<Edge>();
  readonly selection = output<Selection>();

  private readonly canvas = viewChild.required(FCanvasComponent);
  private readonly flow = viewChild.required(FFlowComponent);

  /** A line takes the colour of the step it leaves, so progress reads from left to right. */
  protected readonly lines = computed(() => {
    const statuses = new Map(this.steps().map((step) => [step.id, step.status]));
    return this.edges().map((edge) => ({
      edge,
      id: `${edge.from}>${edge.to}`,
      color: this.color(statuses.get(edge.from)),
      busy: statuses.get(edge.to) === 'RUNNING',
    }));
  });

  fit(): void {
    this.canvas().fitToScreen({ x: 60, y: 60 }, false, true, 1);
  }

  /** Also tells the drawing library, or the step would stay marked there. */
  deselect(): void {
    this.flow().clearSelection();
    this.selection.emit(null);
  }

  protected color(status?: JobStatus): string {
    return status ? statusColor(status) : 'var(--color-route)';
  }

  /** What a step does while drawing, and how it is doing during a run. */
  protected icon(step: GraphStep): IconName {
    switch (step.status) {
      case 'RUNNING':
        return 'spinner';
      case 'COMPLETED':
        return 'check';
      case 'DEAD':
        return 'close';
      case 'CANCELLED':
        return 'stop';
      case 'PENDING':
        return 'clock';
      default:
        return typeIcon(step.type);
    }
  }

  protected note(step: GraphStep): string {
    return step.status ? STATUS_TEXT[step.status] : typeText(step.type);
  }

  protected connect(event: FCreateConnectionEvent): void {
    // Dropping anywhere on a step's left end counts; dropping on empty space does nothing
    if (this.editable() && event.targetId) {
      this.connected.emit({
        from: event.sourceId.slice('out-'.length),
        to: event.targetId.slice('in-'.length),
      });
    }
  }

  protected move(event: FMoveNodesEvent): void {
    this.moved.emit(new Map(event.nodes.map((node) => [node.id, node.position])));
  }

  protected select(event: FSelectionChangeEvent): void {
    const [step] = event.nodeIds;
    const line = this.lines().find(({ id }) => id === event.connectionIds[0]);
    this.selection.emit(step ? { step } : line ? { edge: line.edge } : null);
  }
}
