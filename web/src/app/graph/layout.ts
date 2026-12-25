import { Point } from '../api';

export interface Edge {
  from: string;
  to: string;
}

export const COLUMN = 260;
export const ROW = 110;

/**
 * Places steps in columns: a step goes one column after its furthest parent, so
 * lines always run to the right. Steps in a column share the space evenly.
 */
export function layout(ids: string[], edges: Edge[]): Map<string, Point> {
  const columnOf = new Map(ids.map((id) => [id, 0]));
  // The longest possible chain has one step per round, so this always settles
  for (let round = 0; round < ids.length; round++) {
    for (const { from, to } of edges) {
      const wanted = Math.min((columnOf.get(from) ?? 0) + 1, ids.length);
      if (wanted > (columnOf.get(to) ?? 0)) {
        columnOf.set(to, wanted);
      }
    }
  }
  const columns = new Map<number, string[]>();
  for (const id of ids) {
    const column = columnOf.get(id)!;
    columns.set(column, [...(columns.get(column) ?? []), id]);
  }
  const positions = new Map<string, Point>();
  columns.forEach((members, column) =>
    members.forEach((id, row) =>
      positions.set(id, { x: column * COLUMN, y: (row - (members.length - 1) / 2) * ROW }),
    ),
  );
  return positions;
}

/** True if following the lines from one step leads to the other. */
export function leadsTo(start: string, goal: string, edges: Edge[]): boolean {
  const seen = new Set<string>();
  const queue = [start];
  while (queue.length) {
    const id = queue.pop()!;
    if (id === goal) {
      return true;
    }
    if (!seen.has(id)) {
      seen.add(id);
      queue.push(...edges.filter((edge) => edge.from === id).map((edge) => edge.to));
    }
  }
  return false;
}
