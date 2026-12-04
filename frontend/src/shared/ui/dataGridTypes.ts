import type { ReactNode } from "react";

import type { SortState } from "./useSortedRows";

export interface ColumnDef {
  key: string;
  /** Column header text; defaults to `key` when omitted. */
  header?: string;
  /** Overrides the default cell formatter for this column. */
  render?: (row: Record<string, unknown>, value: unknown) => ReactNode;
  width?: string | number;
  /** HEL-469 design D3a — header+cell text alignment, applied to the `th`
   *  AND `td` TOGETHER (owner-ruled; never one without the other). Absent
   *  keeps today's behavior (`th` left-aligned by CSS, `td` inherits). */
  align?: "left" | "right";
  /** HEL-1027 design.md D3 (task 4.5) — when set, this column's sort control
   *  and per-column filter input are both disabled (never silently absent),
   *  showing this string as a `title` tooltip explaining why. Used by
   *  `TableRenderer` for a Content-category or undeclared-in-schema column,
   *  which the server rejects as `400` if requested anyway. */
  disabledReason?: string;
  /** HEL-1579 — a secondary mono label rendered after the header text (a column's data type on the
   *  pipeline step preview). Only the plain, non-sortable header shows it; absent keeps the header as is. */
  headerType?: string;
  /** HEL-1277 — a render-only column (e.g. a derived "Change" marker): no sort control, no
   *  per-column filter input and no resize handle, so it can never be mistaken for data. */
  inert?: boolean;
  /** HEL-1307 -- an optional class for this column's body `<td>` (per row), e.g. a conditional-format tone.
   *  Additive: absent keeps the `<td>` exactly as before. */
  cellClassName?: (row: Record<string, unknown>) => string | undefined;
}

export type DataGridVariant = "full" | "preview";
export type DataGridDensity = "condensed" | "normal" | "spacious";

export interface DataGridProps {
  rows: Record<string, unknown>[];
  /** Optional explicit columns; defaults to the union of keys across the first 50 rows. */
  columns?: ColumnDef[];
  variant: DataGridVariant;
  /**
   * Cell density — controls row padding and font size (line-height scales
   * proportionally with font size):
   * - `"condensed"` — `--space-1`/`--space-2` padding, `--text-xs` font.
   * - `"normal"` — `--space-2`/`--space-3` padding, `--text-sm` font.
   * - `"spacious"` — `--space-3`/`--space-4` padding, `--text-base` font.
   *
   * Defaults per `variant` when omitted: `preview` → `"condensed"`, `full` →
   * `"normal"`. Consumers should rely on this default rather than pass an
   * explicit `density` unless the surface has a documented reason to diverge
   * from its variant's default (e.g. a denser full-variant surface).
   */
  density?: DataGridDensity;
  /**
   * Applied column widths (px), keyed by column `key` — overrides a column's
   * `width`/derived width when present. Only consulted in the `"full"`
   * variant; ignored (along with `onColumnResize`) in `"preview"`.
   */
  columnWidths?: Record<string, number>;
  /**
   * Fired as the user drags a column's resize handle, reporting the live
   * width for that column. Only wired up in the `"full"` variant — `DataGrid`
   * itself does not persist anything; the caller owns storage. See HEL-253.
   */
  onColumnResize?: (key: string, width: number) => void;
  /**
   * Current sort state, or `null`/omitted for no active sort. Only rendered
   * in the `"full"` variant, and only when `onSort` is also supplied — see
   * HEL-448 design D4/D1. `DataGrid` never orders rows itself; the caller
   * (`TableRenderer`, via `useSortedRows`) owns ordering, exactly like
   * `columnWidths`/`onColumnResize` above.
   */
  sort?: SortState<string> | null;
  /** Fired when a sortable header is activated (click or Enter/Space). */
  onSort?: (key: string) => void;
  /** Empty-state message shown instead of a table when `rows` is empty. */
  emptyText?: string;
  /** Content rendered beneath the empty-state message (e.g. a "Clear
   *  filters" button) — HEL-451 design D5. A slot rather than typed props so
   *  `DataGrid` stays presentational and does not learn what a filter is.
   *  Ignored on the un-filtered empty path when `filters` has no active
   *  term (see `DataGridProps.filters`), matching today's behavior exactly. */
  emptyAction?: ReactNode;
  /**
   * Current filter term values, or omitted for no active filter. Only
   * rendered in the `"full"` variant, and only when `onFilterChange` is
   * also supplied — mirrors `sort`/`onSort` above (HEL-451 design D1/D5).
   * `DataGrid` never decides which rows match; it renders the controls and
   * reports changes, exactly like `columnWidths`/`onColumnResize`.
   */
  filters?: { quick?: string; columns?: Record<string, string> };
  /** Fired when the quick-filter or a per-column filter input changes,
   *  reporting the FULL next `filters` value (not a diff). */
  onFilterChange?: (next: { quick?: string; columns?: Record<string, string> }) => void;
  /**
   * HEL-465 — a leading prefix of the `columns` array `DataGrid` was given
   * (design.md Decision 1 ownership split: `DataGrid` has no `columnOrder`
   * prop, so it never derives this itself — the caller, `TableRenderer`,
   * owns re-deriving it on reorder). Only rendered in the `"full"` variant;
   * ignored on `"preview"`. Pinned entries not found as a leading, contiguous
   * run of `columns` (by key) are treated as unpinned — `DataGrid` never
   * renders a gap.
   */
  pinnedColumns?: string[];
  /**
   * Fired when a column header's pin/unpin control is activated (click or
   * keyboard). `DataGrid` reports only the target column's key; computing
   * the next leading-run pinned set (design.md Decision 1) is the caller's
   * responsibility (`TableRenderer`, task 3.3) — mirrors `onColumnResize`/
   * `onSort` in leaving all persistence/derivation to the caller. Only wired
   * up in the `"full"` variant.
   */
  onPinToggle?: (key: string) => void;
  className?: string;
  /** HEL-1277 — an extra class for one body row (e.g. a changed-row tint). Called per rendered
   *  row; `undefined` adds nothing. */
  rowClassName?: (row: Record<string, unknown>) => string | undefined;
  /**
   * HEL-1080 design.md Decision 0 (owner ruling, standing constraint C1) — default-off grid/a11y
   * mode. Absent/`false` renders today's plain `<table>` exactly as before; every existing
   * consumer omits this prop group and is unaffected. When `true`: `role="grid"` on the
   * `<table>`, `role="row"` on each body `<tr>`, `role="gridcell"` on each body `<td>`, and
   * roving `tabindex` management (`0` on the cell matching `activeCell`, `-1` elsewhere) — this
   * MUST live inside `DataGrid` since it alone renders those elements. `DataGrid` does not itself
   * implement edit-mode, add/delete, or the editor UI; the caller (`DatasetRowGrid`) owns all of
   * that via its own `render` hook.
   */
  gridMode?: boolean;
  /** Which `(rowId, columnKey)` cell currently holds the roving tabindex / visual focus.
   *  Only consulted when `gridMode` is true. */
  activeCell?: { rowId: string; columnKey: string } | null;
  /** Fired on arrow-key navigation while `gridMode` is true; `DataGrid` computes the next cell
   *  (clamped, no wrap — arrow keys never cross page boundaries), the caller owns the state. */
  onActiveCellChange?: (next: { rowId: string; columnKey: string } | null) => void;
  /** Row id accessor — required when `gridMode` is true (`DataGrid` has no built-in row-id
   *  concept otherwise; falls back to the row's array index when omitted). */
  rowId?: (row: Record<string, unknown>) => string;
}
