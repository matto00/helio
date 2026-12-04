import { DEFAULT_COLUMN_WIDTH } from "./dataGridConstants";
import type { ColumnDef } from "./dataGridTypes";

/**
 * HEL-465 design.md Decision 1/4 — number of leading `columns` entries that
 * are pinned. `pinnedColumns` is a set of keys, but pin state is only ever a
 * CONTIGUOUS leading run (Decision 1); this walks `columns` from the front
 * and stops at the first key not present in `pinnedColumns`, so a caller
 * that (incorrectly) passes a non-contiguous or non-leading set never
 * produces a visual gap — it degrades to "however much of the front matches".
 */
export function pinnedCount(columns: ColumnDef[], pinnedColumns: string[] | undefined): number {
  if (!pinnedColumns || pinnedColumns.length === 0) return 0;
  const pinnedSet = new Set(pinnedColumns);
  let count = 0;
  for (const col of columns) {
    if (!pinnedSet.has(col.key)) break;
    count += 1;
  }
  return count;
}

/**
 * HEL-465 design.md Decision 4 — sticky-left offset for each pinned column,
 * reusing the EXACT fallback chain `appliedWidth` (below) already uses for
 * rendering width (`liveWidths ?? columnWidths ?? col.width ??
 * DEFAULT_COLUMN_WIDTH`), so a pinned column's offset never drifts from what
 * it is actually rendered at. Density-agnostic by construction (design.md
 * Decision 7) — it only sums widths, never padding. Pure and exported for
 * Jest coverage (task 5.1); not a React hook, so it takes no dependency
 * array of its own — callers recompute it inline on every render, which is
 * cheap at panel column counts.
 */
export function computePinnedOffsets(
  columns: ColumnDef[],
  count: number,
  liveWidths: Record<string, number>,
  columnWidths: Record<string, number> | undefined,
): Record<string, number> {
  const offsets: Record<string, number> = {};
  let running = 0;
  for (let i = 0; i < count; i++) {
    const col = columns[i];
    offsets[col.key] = running;
    const width =
      liveWidths[col.key] ?? columnWidths?.[col.key] ?? col.width ?? DEFAULT_COLUMN_WIDTH;
    const numericWidth = typeof width === "number" ? width : Number(width);
    running += Number.isFinite(numericWidth) ? numericWidth : DEFAULT_COLUMN_WIDTH;
  }
  return offsets;
}

/** Natural/numeric comparator for column keys — plain string sort would
 *  order "col_10" before "col_2", which is confusing for any real dataset
 *  with numeric-suffixed or numeric field names (see HEL a11y/ux sweep
 *  F-127). Module-level singleton: `Intl.Collator` construction is not free
 *  and this comparator is stateless. `TableRenderer.tsx`'s `deriveKeys`
 *  mirrors this exact fix — the two must stay in sync (see its docstring). */
const naturalKeyCollator = new Intl.Collator(undefined, { numeric: true, sensitivity: "base" });

/** Union of keys across the first 50 rows, in natural/numeric order — matches
 * `PreviewTable`'s former column-derivation behavior, plus the F-127 fix. */
export function deriveColumns(rows: Record<string, unknown>[]): ColumnDef[] {
  const seen = new Set<string>();
  for (const row of rows.slice(0, 50)) {
    for (const key of Object.keys(row)) seen.add(key);
  }
  return Array.from(seen)
    .sort((a, b) => naturalKeyCollator.compare(a, b))
    .map((key) => ({ key }));
}

export function formatCell(value: unknown): string {
  if (value === null || value === undefined) return "—";
  if (typeof value === "object") return JSON.stringify(value);
  return String(value);
}
