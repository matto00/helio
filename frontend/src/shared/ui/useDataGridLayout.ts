import {
  useCallback,
  useEffect,
  useRef,
  type Dispatch,
  type KeyboardEvent as ReactKeyboardEvent,
  type MouseEvent as ReactMouseEvent,
  type MutableRefObject,
  type PointerEvent as ReactPointerEvent,
  type SetStateAction,
} from "react";

import { KEYBOARD_RESIZE_STEP, MIN_COLUMN_WIDTH } from "./dataGridConstants";
import type { ColumnDef, DataGridProps } from "./dataGridTypes";

type LayoutParams = Pick<
  DataGridProps,
  "rowId" | "gridMode" | "activeCell" | "onActiveCellChange"
> & {
  resolvedColumns: ColumnDef[];
  visibleRows: Record<string, unknown>[];
  virtualized: boolean;
  topSpacerPx: number;
  bottomSpacerPx: number;
  rows: Record<string, unknown>[];
  setLiveWidths: Dispatch<SetStateAction<Record<string, number>>>;
  dragStateRef: MutableRefObject<{ key: string; startX: number; startWidth: number } | null>;
  onColumnResizeRef: MutableRefObject<DataGridProps["onColumnResize"]>;
};

/** K2 extraction of `DataGrid`'s second contiguous run of hooks: the grid-mode keyboard navigation and the resize
 *  gesture handlers. Called at the point the range ran, after `useDataGridFiltering`, so React's hook order is
 *  unchanged. `setLiveWidths`, `dragStateRef` and `onColumnResizeRef` are a `useState` setter and two `useRef`
 *  objects created by `useDataGridFiltering`, so they are stable and are appended to the two resize callbacks'
 *  dependency arrays that were `[]` (the only dependency-array change). */
export function useDataGridLayout({
  rowId,
  gridMode,
  activeCell,
  onActiveCellChange,
  resolvedColumns,
  visibleRows,
  virtualized,
  topSpacerPx,
  bottomSpacerPx,
  rows,
  setLiveWidths,
  dragStateRef,
  onColumnResizeRef,
}: LayoutParams) {
  // HEL-1080 design.md Decision 0: row-id resolution for `gridMode` — falls back to the row's
  // array index (stringified) so an omitted `rowId` prop degrades gracefully rather than crashing,
  // even though every real `gridMode` consumer is expected to supply one.
  const resolveRowId = useCallback(
    (row: Record<string, unknown>, index: number) => rowId?.(row) ?? String(index),
    [rowId],
  );

  // HEL-1080 design.md Decision 0: arrow-key `keydown` handling, active only when `gridMode` is
  // set — computes the next `{rowId, columnKey}` and reports it via `onActiveCellChange`.
  // `DataGrid` decides only WHICH cell is next; entering/exiting edit mode, Enter/F2/Escape, and
  // Delete/Backspace-triggered row delete all stay in the caller (`DatasetRowGrid`) per Decision 0.
  const handleGridKeyDown = useCallback(
    (e: ReactKeyboardEvent<HTMLTableElement>) => {
      if (!gridMode || !activeCell) return;
      const isArrow =
        e.key === "ArrowUp" ||
        e.key === "ArrowDown" ||
        e.key === "ArrowLeft" ||
        e.key === "ArrowRight";
      if (!isArrow) return;
      const rowIds = visibleRows.map((row, index) => resolveRowId(row, index));
      const rowIndex = rowIds.indexOf(activeCell.rowId);
      const colIndex = resolvedColumns.findIndex((c) => c.key === activeCell.columnKey);
      if (rowIndex === -1 || colIndex === -1) return;
      e.preventDefault();
      let nextRowIndex = rowIndex;
      let nextColIndex = colIndex;
      if (e.key === "ArrowUp") nextRowIndex = Math.max(0, rowIndex - 1);
      else if (e.key === "ArrowDown") nextRowIndex = Math.min(rowIds.length - 1, rowIndex + 1);
      else if (e.key === "ArrowLeft") nextColIndex = Math.max(0, colIndex - 1);
      else if (e.key === "ArrowRight")
        nextColIndex = Math.min(resolvedColumns.length - 1, colIndex + 1);
      onActiveCellChange?.({
        rowId: rowIds[nextRowIndex],
        columnKey: resolvedColumns[nextColIndex].key,
      });
    },
    [gridMode, activeCell, visibleRows, resolvedColumns, resolveRowId, onActiveCellChange],
  );

  // HEL-1080 skeptic-final-1.md CR2: the roving `tabindex` swap above changes WHICH cell is a
  // tab stop, but real DOM focus never followed it -- the visible focus ring and the screen-
  // reader's position stayed on the stale cell after every arrow-key press. This effect is what
  // actually moves focus: whenever `activeCell` changes AND focus is currently somewhere INSIDE
  // this table (the containment check), move it to the `<td>` now matching `activeCell`.
  //
  // The containment check is deliberate, not incidental: it is what keeps this effect from
  // stealing page focus the first time a caller (`DatasetRowGrid`) defaults `activeCell` to the
  // grid's first cell on initial load -- at that moment focus is NOT yet inside the table (it's
  // on `<body>` or whatever the page last focused), so this effect correctly does nothing and the
  // cell is merely made TAB-REACHABLE (`tabIndex=0`), never auto-focused. Once the user has
  // actually tabbed or clicked into the grid (real DOM focus now inside the table) and then
  // presses an arrow key, this same check passes and focus follows the roving tabindex exactly
  // as the WAI-ARIA grid pattern requires.
  const tableRef = useRef<HTMLTableElement>(null);
  useEffect(() => {
    if (!gridMode || !activeCell) return;
    const table = tableRef.current;
    if (!table || !table.contains(document.activeElement)) return;
    const cells = table.querySelectorAll<HTMLElement>('td[role="gridcell"]');
    for (const cell of Array.from(cells)) {
      if (
        cell.dataset.gridRowId === activeCell.rowId &&
        cell.dataset.gridColKey === activeCell.columnKey
      ) {
        if (cell !== document.activeElement) cell.focus();
        break;
      }
    }
  }, [gridMode, activeCell]);
  const showTopSpacer = virtualized && topSpacerPx > 0;
  // HEL-458 design D6: omit the trailing spacer entirely at height 0 (the
  // common case at the bottom of the scroll range) — a zero-height spacer
  // `<tr>` would still retarget `tbody tr:last-child`'s border-suppression
  // rule away from the true last data row.
  const showBottomSpacer = virtualized && bottomSpacerPx > 0;
  // HEL-458 design D5: `aria-rowcount` is header-inclusive and applies
  // identically below the threshold (no spacers, same formula).
  const ariaRowCount = rows.length + 1;

  // Drag gesture: mousedown on the handle starts tracking, mousemove reports
  // the live width, mouseup tears the listeners back down. `onMove`/`onEnd`
  // are created fresh per drag (a low-frequency event) rather than memoized
  // hooks, so neither needs to forward-reference the other.
  const handleResizeStart = useCallback(
    (key: string) => (e: ReactMouseEvent<HTMLSpanElement>) => {
      // Defense-in-depth (HEL-253 design.md): stop propagation before an
      // ancestor drag/resize listener (e.g. PanelGrid's card-level drag
      // handle) can ever see this mousedown.
      e.preventDefault();
      e.stopPropagation();
      const th = (e.currentTarget as HTMLElement).closest("th");
      const startWidth = th ? th.getBoundingClientRect().width : MIN_COLUMN_WIDTH;
      dragStateRef.current = { key, startX: e.clientX, startWidth };

      function onMove(moveEvent: MouseEvent) {
        const drag = dragStateRef.current;
        if (!drag) return;
        const delta = moveEvent.clientX - drag.startX;
        const nextWidth = Math.max(MIN_COLUMN_WIDTH, drag.startWidth + delta);
        setLiveWidths((prev) => ({ ...prev, [drag.key]: nextWidth }));
        onColumnResizeRef.current?.(drag.key, nextWidth);
      }

      function onEnd() {
        dragStateRef.current = null;
        window.removeEventListener("mousemove", onMove);
        window.removeEventListener("mouseup", onEnd);
      }

      window.addEventListener("mousemove", onMove);
      window.addEventListener("mouseup", onEnd);
    },
    [dragStateRef, onColumnResizeRef, setLiveWidths],
  );

  const stopPointerPropagation = useCallback((e: ReactPointerEvent<HTMLSpanElement>) => {
    e.stopPropagation();
  }, []);

  // Keyboard-operable equivalent of the drag gesture above (DESIGN.md §8):
  // ArrowLeft/ArrowRight nudge the focused column's width by
  // `KEYBOARD_RESIZE_STEP`, clamped to the same `MIN_COLUMN_WIDTH` floor.
  const handleResizeKeyDown = useCallback(
    (key: string) => (e: ReactKeyboardEvent<HTMLSpanElement>) => {
      let delta = 0;
      if (e.key === "ArrowLeft") delta = -KEYBOARD_RESIZE_STEP;
      else if (e.key === "ArrowRight") delta = KEYBOARD_RESIZE_STEP;
      else return;
      e.preventDefault();
      e.stopPropagation();
      const th = (e.currentTarget as HTMLElement).closest("th");
      const currentWidth = th ? th.getBoundingClientRect().width : MIN_COLUMN_WIDTH;
      const nextWidth = Math.max(MIN_COLUMN_WIDTH, currentWidth + delta);
      setLiveWidths((prev) => ({ ...prev, [key]: nextWidth }));
      onColumnResizeRef.current?.(key, nextWidth);
    },
    [onColumnResizeRef, setLiveWidths],
  );

  return {
    resolveRowId,
    handleGridKeyDown,
    tableRef,
    showTopSpacer,
    showBottomSpacer,
    ariaRowCount,
    handleResizeStart,
    stopPointerPropagation,
    handleResizeKeyDown,
  };
}
