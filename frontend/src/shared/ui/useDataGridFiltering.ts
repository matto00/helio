import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";

import {
  DEFAULT_DENSITY,
  FRAME_FILTER_COLLAPSE_THRESHOLD_PX,
  ROW_HEIGHT_ESTIMATE_PX,
  VIRTUALIZATION_ROW_THRESHOLD,
} from "./dataGridConstants";
import { computePinnedOffsets, deriveColumns, pinnedCount } from "./dataGridHelpers";
import type { DataGridProps } from "./dataGridTypes";
import { useScrollEdges } from "./useScrollEdges";
import { useVirtualRows } from "./useVirtualRows";

type FilteringParams = Pick<
  DataGridProps,
  | "rows"
  | "columns"
  | "variant"
  | "density"
  | "onSort"
  | "onFilterChange"
  | "filters"
  | "pinnedColumns"
  | "columnWidths"
  | "onColumnResize"
>;

/** K2 extraction of `DataGrid`'s first contiguous run of hooks: column/density resolution, the filter terms and
 *  their expansion state, the scroll-edge shadow, the header/frame measurements, the live column widths, the
 *  pinned offsets and the windowing. Called at the point the range ran, so React's hook order is unchanged. */
export function useDataGridFiltering({
  rows,
  columns,
  variant,
  density,
  onSort,
  onFilterChange,
  filters,
  pinnedColumns,
  columnWidths,
  onColumnResize,
}: FilteringParams) {
  const resolvedColumns = useMemo(() => columns ?? deriveColumns(rows), [rows, columns]);
  const resolvedDensity = density ?? DEFAULT_DENSITY[variant];
  const resizable = variant === "full";
  const sortable = variant === "full" && onSort != null;
  const filterable = variant === "full" && onFilterChange != null;
  // HEL-465: `preview` never renders sticky-left columns (ticket Out of
  // Scope), regardless of what `pinnedColumns` is passed.
  const pinnable = variant === "full";
  // HEL-451 design D5: whether ANY filter term is active — drives both the
  // filtered-empty markup shape and (via `emptyAction`, supplied by the
  // caller) whether the empty state offers a way out.
  const quickTerm = filters?.quick ?? "";
  // Stable across renders where `filters.columns` itself hasn't changed
  // identity — the fallback `{}` literal below would otherwise be a fresh
  // object every render, which is exactly what defeats the two `useCallback`
  // deps below (react-hooks/exhaustive-deps).
  const rawColumnTerms = filters?.columns;
  const columnTerms = useMemo(() => rawColumnTerms ?? {}, [rawColumnTerms]);
  const filtering =
    quickTerm.trim() !== "" || Object.values(columnTerms).some((t) => t.trim() !== "");
  // HEL-451 design D4d: the quick filter counts as one, matching "the quick
  // filter counts as one" in the ruling verbatim.
  const activeFilterCount =
    (quickTerm.trim() !== "" ? 1 : 0) +
    Object.values(columnTerms).filter((t) => t.trim() !== "").length;

  // HEL-451 design D4d — ruled after live measurement: two full-width filter
  // rows on top of the header row cost 124.5px of a 143px scroll area,
  // leaving ~18px for a 35px data row. Both rows sit behind ONE toggle. The
  // toggle row itself (task 3c.2) is ALWAYS rendered when `filterable`, so
  // an active filter is never invisible even collapsed — it shows the count
  // and offers "Clear all" without expanding. Seeded ONCE from whether a
  // filter is ALREADY active on first mount (e.g. a persisted `columnFilters`
  // the caller seeded `filters` from) — opening a panel that already has a
  // filter applied should show it, not hide the term behind an extra click;
  // toggling afterwards is independent local UI state and does not re-derive
  // from `filtering` on every filter change (that would fight the user's own
  // collapse). Mirrors HEL-448 D6a's "seeded once" precedent for `columnSort`.
  //
  // HEL-451 design D10-11 (owner-ruled): the seed above is overridden below
  // a measured height threshold, so a persisted filter does not force-expand
  // chrome the enforced minimum panel size cannot hold (evaluation-2's
  // blocking finding). `userToggledFilterExpansionRef` makes the override
  // apply ONLY to the automatic/default decision — "collapse is a default,
  // not a lock": once the user has EXPLICITLY clicked the toggle (either
  // direction), their choice governs from then on regardless of height.
  const [filterExpanded, setFilterExpanded] = useState(() => filtering);
  const userToggledFilterExpansionRef = useRef(false);
  const frameRef = useRef<HTMLDivElement>(null);

  const emitFilterChange = useCallback(
    (next: { quick?: string; columns?: Record<string, string> }) => {
      onFilterChange?.(next);
    },
    [onFilterChange],
  );

  const handleQuickFilterChange = useCallback(
    (e: { target: { value: string } }) => {
      emitFilterChange({ quick: e.target.value, columns: columnTerms });
    },
    [emitFilterChange, columnTerms],
  );

  const handleColumnFilterChange = useCallback(
    (key: string) => (e: { target: { value: string } }) => {
      emitFilterChange({ quick: quickTerm, columns: { ...columnTerms, [key]: e.target.value } });
    },
    [emitFilterChange, quickTerm, columnTerms],
  );

  const handleClearAllFilters = useCallback(() => {
    emitFilterChange({});
  }, [emitFilterChange]);

  // Scroll-shadow affordance (HEL a11y/ux sweep F-164) — a wide table gives a
  // phone user zero indication that more columns exist off-screen otherwise.
  // Declared here (moved up from its previous position below) because the
  // sticky-geometry effect right below also needs `scrollRef` to measure the
  // real scroll VIEWPORT width, not only row heights.
  const { ref: scrollRef, edges: scrollEdges } = useScrollEdges<HTMLDivElement>();

  // HEL-451 design D10 reframe: the filter toolbar and quick-filter row now
  // live OUTSIDE the table entirely (frame chrome, see the render below), so
  // the only sticky row still inside `<thead>` besides the column header is
  // the per-column filter row (`.ui-data-grid__filter-row--columns`, kept in
  // the table per D10-2 — its inputs align to individual columns). It needs
  // exactly ONE measured offset: the column-header row's own height. Offsets
  // are MEASURED, not guessed — jsdom has no real layout engine, so tests
  // stub `getBoundingClientRect` per row (see DataGrid.test.tsx's
  // sticky-offset describe block) exactly like the column-resize gesture
  // above already does for `th` widths.
  //
  // D10-5 deletes the sibling measurement this effect used to also do:
  // `stickyCellMaxWidth`, the scroll-viewport WIDTH bound the three colSpan
  // chrome cells needed while they lived inside `table-layout: fixed`. With
  // no colSpan chrome cell left (the toolbar, quick-filter row, and
  // filtered-empty message are now ordinary viewport-width `<div>`s outside
  // the table), nothing measures a viewport width anymore.
  const headerRowRef = useRef<HTMLTableRowElement>(null);
  const [columnsRowTop, setColumnsRowTop] = useState(0);

  useLayoutEffect(() => {
    if (!filterable) return;
    const headerHeight = headerRowRef.current?.getBoundingClientRect().height ?? 0;
    // This effect exists specifically to synchronize a React-owned `top`
    // style with an EXTERNAL system — the browser's own layout engine,
    // which is the only thing that knows the header row's real rendered
    // height (density/column-count/content changes are read as
    // dependencies below, not computed here) — the exact "subscribe for
    // updates from some external system" case `react-hooks/set-state-in-effect`
    // exists to allow, not internal derived state that could be computed
    // during render instead. HEL-458 evaluation-1.md non-blocking #2: this
    // site (and the one below) previously carried an explicit
    // `eslint-disable-next-line react-hooks/set-state-in-effect` — removed
    // once HEL-458 added a THIRD `useState` set from a `useLayoutEffect`
    // elsewhere in this component (`measuredRowHeight`), which is when the
    // rule stopped reporting these two pre-existing sites at all (probed:
    // re-adding either directive now fails lint as "unused"). The
    // reasoning above still holds; only the rule's own detection of it
    // changed. Do not re-add the directive.
    setColumnsRowTop(headerHeight);
    // `resolvedColumns.length`/`resolvedDensity` change row heights (more
    // columns can wrap a header, density changes padding/font-size) without
    // changing `filterExpanded` itself, so both are dependencies even
    // though neither is read directly here.
  }, [filterable, filterExpanded, resolvedColumns.length, resolvedDensity]);

  // HEL-451 design D10-11: measure the frame's OWN available height and
  // override the seeded/current `filterExpanded` toward collapsed when it
  // is below the derived threshold — but ONLY while the user has not yet
  // touched the toggle themselves (`userToggledFilterExpansionRef`).
  // `clientHeight === 0` is treated as "unmeasured" rather than "collapse":
  // jsdom never lays out real geometry (it is always 0 unless a test
  // stubs it), and treating it as a genuine zero would force every test —
  // and every render before the browser has painted once — into collapse,
  // silently changing behavior no test asserts against. A real browser
  // reports a nonzero height as soon as it has painted, correctly then
  // MEASURED here in `useLayoutEffect` before the visible paint.
  const applyHeightBasedDefault = useCallback(() => {
    if (userToggledFilterExpansionRef.current) return;
    const frameHeight = frameRef.current?.clientHeight;
    if (frameHeight == null || frameHeight === 0) return;
    const shouldExpand = filtering && frameHeight >= FRAME_FILTER_COLLAPSE_THRESHOLD_PX;
    setFilterExpanded(shouldExpand);
  }, [filtering]);

  useLayoutEffect(() => {
    if (!filterable) return;
    // Same "subscribe for updates from an external system" case as the
    // sticky-offset effect above: this synchronizes React state with the
    // browser's own layout engine (the frame's rendered height), not with
    // internal derived state. See that effect's comment for why no
    // `eslint-disable-next-line react-hooks/set-state-in-effect` sits here
    // even though this pattern would normally want one (HEL-458
    // evaluation-1.md non-blocking #2).
    applyHeightBasedDefault();
  }, [filterable, applyHeightBasedDefault]);

  // Re-checks on every ancestor-driven resize (e.g. dragging a dashboard
  // panel's resize handle, or the panel detail modal changing size) — the
  // mount-time effect above alone would miss a panel resized AFTER mount.
  // Guarded for environments without `ResizeObserver` (jsdom has none).
  useEffect(() => {
    if (!filterable || typeof ResizeObserver === "undefined") return;
    const el = frameRef.current;
    if (!el) return;
    const observer = new ResizeObserver(() => applyHeightBasedDefault());
    observer.observe(el);
    return () => observer.disconnect();
  }, [filterable, applyHeightBasedDefault]);

  // Transient widths applied while a drag is in progress — `DataGrid` itself
  // does not persist anything (the caller owns storage, see HEL-253
  // design.md), but this keeps the drag visually responsive without waiting
  // on the caller to feed an updated `columnWidths` prop back on every tick.
  const [liveWidths, setLiveWidths] = useState<Record<string, number>>({});
  const dragStateRef = useRef<{ key: string; startX: number; startWidth: number } | null>(null);
  const onColumnResizeRef = useRef(onColumnResize);
  useEffect(() => {
    onColumnResizeRef.current = onColumnResize;
  }, [onColumnResize]);

  // HEL-465: recomputed on every render (cheap at panel column counts, see
  // `computePinnedOffsets`'s own doc comment) — always in sync with resize
  // (`liveWidths`/`columnWidths`), pin-set (`pinnedColumns`), or reorder
  // (`resolvedColumns`) changes without needing its own dependency array.
  const numPinned = pinnable ? pinnedCount(resolvedColumns, pinnedColumns) : 0;
  const pinnedOffsets = useMemo(
    () => computePinnedOffsets(resolvedColumns, numPinned, liveWidths, columnWidths),
    [resolvedColumns, numPinned, liveWidths, columnWidths],
  );
  const lastPinnedKey = numPinned > 0 ? resolvedColumns[numPinned - 1]?.key : undefined;

  // HEL-458 design D1-D4: windowing only engages for the `full` variant
  // above the threshold — `preview` (never grows beyond a handful of rows,
  // design.md Non-Goals) and small `full` tables render every row with zero
  // windowing code path engaged (AC3).
  const virtualized = variant === "full" && rows.length > VIRTUALIZATION_ROW_THRESHOLD;
  const [measuredRowHeight, setMeasuredRowHeight] = useState<number | null>(null);
  const firstBodyRowRef = useRef<HTMLTableRowElement>(null);
  const rowHeight = measuredRowHeight ?? ROW_HEIGHT_ESTIMATE_PX[resolvedDensity];

  useLayoutEffect(() => {
    if (!virtualized) return;
    const measured = firstBodyRowRef.current?.getBoundingClientRect().height;
    if (measured && measured > 0 && measured !== measuredRowHeight) {
      // Same "subscribe for updates from an external system" case as the
      // sticky-offset/filter-height effects above — the browser's own
      // layout engine is the only thing that knows the real rendered row
      // height for the active density.
      setMeasuredRowHeight(measured);
    }
    // `resolvedDensity` invalidates a stale measurement from a prior
    // density (row height is uniform within a density, design.md D1, but
    // not across densities).
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [virtualized, resolvedDensity, rows.length]);

  const { startIndex, endIndex, topSpacerPx, bottomSpacerPx } = useVirtualRows({
    scrollRef,
    rowCount: rows.length,
    rowHeight,
    enabled: virtualized,
  });
  const visibleRows = virtualized ? rows.slice(startIndex, endIndex) : rows;

  return {
    liveWidths,
    setLiveWidths,
    dragStateRef,
    onColumnResizeRef,
    numPinned,
    pinnedOffsets,
    lastPinnedKey,
    virtualized,
    startIndex,
    endIndex,
    topSpacerPx,
    bottomSpacerPx,
    visibleRows,
    firstBodyRowRef,
    resolvedColumns,
    resolvedDensity,
    resizable,
    sortable,
    filterable,
    pinnable,
    quickTerm,
    columnTerms,
    filtering,
    activeFilterCount,
    filterExpanded,
    setFilterExpanded,
    userToggledFilterExpansionRef,
    frameRef,
    handleQuickFilterChange,
    handleColumnFilterChange,
    handleClearAllFilters,
    scrollRef,
    scrollEdges,
    headerRowRef,
    columnsRowTop,
  };
}
