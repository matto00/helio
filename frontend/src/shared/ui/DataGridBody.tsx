import type { RefObject } from "react";

import { formatCell } from "./dataGridHelpers";
import type { ColumnDef, DataGridProps } from "./dataGridTypes";

interface DataGridBodyProps {
  showTopSpacer: boolean;
  resolvedColumns: ColumnDef[];
  topSpacerPx: number;
  visibleRows: Record<string, unknown>[];
  startIndex: number;
  endIndex: number;
  gridMode: boolean;
  resolveRowId: (row: Record<string, unknown>, index: number) => string;
  firstBodyRowRef: RefObject<HTMLTableRowElement | null>;
  showBottomSpacer: boolean;
  rowClassName: DataGridProps["rowClassName"];
  activeCell: DataGridProps["activeCell"];
  numPinned: number;
  lastPinnedKey: string | undefined;
  pinnedOffsets: Record<string, number>;
  bottomSpacerPx: number;
}

/** K3 presentational extraction of `DataGrid`'s `<tbody>`: no hooks and no render-time mutation. The render-time
 *  calls it makes (`resolveRowId`, `rowClassName`, `col.cellClassName`, `col.render`) are the same calls in the
 *  same order as before; every in-repo implementation of them is a pure read of its arguments and closure. */
export function DataGridBody({
  showTopSpacer,
  resolvedColumns,
  topSpacerPx,
  visibleRows,
  startIndex,
  endIndex,
  gridMode,
  resolveRowId,
  firstBodyRowRef,
  showBottomSpacer,
  rowClassName,
  activeCell,
  numPinned,
  lastPinnedKey,
  pinnedOffsets,
  bottomSpacerPx,
}: DataGridBodyProps) {
  return (
    <tbody>
      {/* HEL-451 design D10-6/D10-8: a filtered-empty result renders
          NO `<tr>` at all here — the message is frame chrome above
          (`filteredEmpty`), and the shell (`<thead>`, header row, and
          per-column filter row) still renders so the term that
          produced zero rows stays visible and editable. The un-
          filtered empty case never reaches here (early return above).
          `.ui-data-grid__table tbody:empty` (DataGrid.css) gives this
          state a floor height so it cannot collapse to a 0px sliver. */}
      {showTopSpacer && (
        // HEL-458 design D2/D6: an ordinary flow-layout `<tr>` (not
        // `position: absolute`), so `table-layout: fixed` and HEL-465
        // sticky pinned-column offsets need no special-casing. Hidden
        // from the accessibility tree (D5) — it carries no data.
        <tr aria-hidden="true">
          <td
            className="ui-data-grid__row-spacer-cell"
            colSpan={resolvedColumns.length}
            style={{ height: topSpacerPx }}
          />
        </tr>
      )}
      {visibleRows.map((row, visibleIndex) => {
        const i = startIndex + visibleIndex;
        // HEL-458 design D6: the last mounted data row loses its
        // `:last-child` border-suppression once a nonzero trailing
        // spacer is present (the spacer becomes `:last-child`
        // instead) — apply the suppression explicitly here so
        // windowed and unwindowed renderings stay equivalent.
        const isLastMountedRow = i === endIndex - 1;
        const thisRowId = gridMode ? resolveRowId(row, i) : undefined;
        return (
          <tr
            key={i}
            ref={visibleIndex === 0 ? firstBodyRowRef : undefined}
            aria-rowindex={i + 2}
            role={gridMode ? "row" : undefined}
            className={
              [
                showBottomSpacer && isLastMountedRow ? "ui-data-grid__row--no-border" : null,
                rowClassName?.(row),
              ]
                .filter(Boolean)
                .join(" ") || undefined
            }
          >
            {resolvedColumns.map((col, index) => {
              const value = row[col.key];
              // HEL-465 design.md Decision 4/5/6: pinned body cells are
              // singly-sticky (left only, z-index 1) — below both sticky
              // tiers used by the header/filter-row corner cells above,
              // since a body cell can never spatially overlap them.
              const isPinned = index < numPinned;
              const isLastPinned = col.key === lastPinnedKey;
              // HEL-1080 design.md Decision 0: roving tabindex — exactly one cell (the one
              // matching `activeCell`) is `0`; every other cell is `-1`, so Tab/Shift+Tab
              // enters/exits the grid at a single stop rather than tabbing through every cell.
              const isActiveCell =
                gridMode && activeCell?.rowId === thisRowId && activeCell?.columnKey === col.key;
              return (
                <td
                  key={col.key}
                  className={
                    [
                      isPinned
                        ? `ui-data-grid__pinned-cell${isLastPinned ? " ui-data-grid__pinned-cell--last" : ""}`
                        : null,
                      col.cellClassName?.(row),
                    ]
                      .filter(Boolean)
                      .join(" ") || undefined
                  }
                  style={{
                    ...(col.align ? { textAlign: col.align } : undefined),
                    ...(isPinned ? { left: pinnedOffsets[col.key], zIndex: 1 } : undefined),
                  }}
                  role={gridMode ? "gridcell" : undefined}
                  tabIndex={gridMode ? (isActiveCell ? 0 : -1) : undefined}
                  data-grid-row-id={gridMode ? thisRowId : undefined}
                  data-grid-col-key={gridMode ? col.key : undefined}
                >
                  {col.render ? col.render(row, value) : formatCell(value)}
                </td>
              );
            })}
          </tr>
        );
      })}
      {showBottomSpacer && (
        <tr aria-hidden="true">
          <td
            className="ui-data-grid__row-spacer-cell"
            colSpan={resolvedColumns.length}
            style={{ height: bottomSpacerPx }}
          />
        </tr>
      )}
    </tbody>
  );
}
