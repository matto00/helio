import type {
  KeyboardEvent as ReactKeyboardEvent,
  MouseEvent as ReactMouseEvent,
  PointerEvent as ReactPointerEvent,
  RefObject,
} from "react";
import { ArrowUpDown, ChevronDown, ChevronUp, Pin, PinOff } from "lucide-react";

import { DEFAULT_COLUMN_WIDTH } from "./dataGridConstants";
import type { ColumnDef } from "./dataGridTypes";
import { IconButton } from "./IconButton";
import { ICON_SIZE } from "./iconSize";
import type { SortDirection, SortState } from "./useSortedRows";

interface DataGridHeadProps {
  headerRowRef: RefObject<HTMLTableRowElement | null>;
  resolvedColumns: ColumnDef[];
  resizable: boolean;
  liveWidths: Record<string, number>;
  columnWidths: Record<string, number> | undefined;
  sortable: boolean;
  sort: SortState<string> | null | undefined;
  onSort: ((key: string) => void) | undefined;
  numPinned: number;
  lastPinnedKey: string | undefined;
  pinnable: boolean;
  onPinToggle: ((key: string) => void) | undefined;
  pinnedOffsets: Record<string, number>;
  handleResizeStart: (key: string) => (e: ReactMouseEvent<HTMLSpanElement>) => void;
  stopPointerPropagation: (e: ReactPointerEvent<HTMLSpanElement>) => void;
  handleResizeKeyDown: (key: string) => (e: ReactKeyboardEvent<HTMLSpanElement>) => void;
  filterable: boolean;
  filterExpanded: boolean;
  columnsRowTop: number;
  columnTerms: Record<string, string>;
  handleColumnFilterChange: (key: string) => (e: { target: { value: string } }) => void;
}

/** K3 presentational extraction of `DataGrid`'s `<thead>`: no hooks, no render-time side effect; every prop is a
 *  value or a handler the original element read. */
export function DataGridHead({
  headerRowRef,
  resolvedColumns,
  resizable,
  liveWidths,
  columnWidths,
  sortable,
  sort,
  onSort,
  numPinned,
  lastPinnedKey,
  pinnable,
  onPinToggle,
  pinnedOffsets,
  handleResizeStart,
  stopPointerPropagation,
  handleResizeKeyDown,
  filterable,
  filterExpanded,
  columnsRowTop,
  columnTerms,
  handleColumnFilterChange,
}: DataGridHeadProps) {
  return (
    <thead>
      <tr ref={headerRowRef} className="ui-data-grid__header-row" aria-rowindex={1}>
        {resolvedColumns.map((col, index) => {
          const appliedWidth = resizable
            ? (liveWidths[col.key] ?? columnWidths?.[col.key] ?? col.width ?? DEFAULT_COLUMN_WIDTH)
            : col.width;
          // HEL-448 design D4: this direction lookup, the `aria-sort`
          // vocabulary, and the glyph choice below mirror `SortableTh`
          // exactly — reused as an inline `<button>` rather than the
          // component itself, because `SortableTh` renders `children`
          // INSIDE that `<button>` (the resize `<span>` below cannot
          // nest there) and exposes no `style` prop for `appliedWidth`.
          // HEL-1027 design.md D3 (task 4.5) — a per-column override of the grid-wide
          // `sortable` flag: a column with a `disabledReason` never renders a sort control
          // at all, regardless of `sort`/`onSort` being wired for the grid as a whole.
          const columnSortable = sortable && col.disabledReason == null && !col.inert;
          const direction: SortDirection | null =
            columnSortable && sort?.key === col.key ? sort.direction : null;
          const ariaSort = !columnSortable
            ? undefined
            : direction === "asc"
              ? "ascending"
              : direction === "desc"
                ? "descending"
                : "none";
          // HEL-465 design.md Decision 1/3/5: pinned header cells are
          // doubly-sticky (top from the pre-existing header-row
          // behavior, left from this ticket) — z-index 3, the highest
          // tier. Non-pinned header cells stay at z-index 2 (singly
          // top-sticky), unaffected by this ticket other than the
          // tier number now being explicit.
          const isPinned = index < numPinned;
          const isLastPinned = col.key === lastPinnedKey;
          // HEL-465 skeptic-final-4 CR1 (BLOCKING, last round) — the
          // header label needs its own right padding reserved
          // whenever the pin toggle renders in this `<th>` (exactly
          // `pinnable && onPinToggle`, the same condition gating the
          // toggle itself below), or the label's `text-overflow:
          // ellipsis` never engages before the icon and the label
          // paints UNDERNEATH it on a truncating column instead —
          // measured live at 8/73 bare, 28/75 once several columns
          // are pinned (the feature's own normal state). See
          // `.ui-data-grid__th--pin-reserve` (DataGrid.css) for the
          // reserved width's derivation.
          const headerClasses = [
            isPinned ? "ui-data-grid__pinned-cell" : null,
            isPinned && isLastPinned ? "ui-data-grid__pinned-cell--last" : null,
            pinnable && onPinToggle ? "ui-data-grid__th--pin-reserve" : null,
          ]
            .filter(Boolean)
            .join(" ");
          return (
            <th
              key={col.key}
              title={col.header ?? col.key}
              className={headerClasses || undefined}
              style={{
                ...(appliedWidth !== undefined ? { width: appliedWidth } : undefined),
                ...(col.align ? { textAlign: col.align } : undefined),
                ...(isPinned ? { left: pinnedOffsets[col.key], zIndex: 3 } : undefined),
              }}
              aria-sort={ariaSort}
            >
              {columnSortable ? (
                <button
                  type="button"
                  className="sortable-th__btn"
                  onClick={() => onSort?.(col.key)}
                >
                  <span className="sortable-th__label">{col.header ?? col.key}</span>
                  {direction === "asc" ? (
                    <ChevronUp
                      className="sortable-th__glyph"
                      aria-hidden="true"
                      size={ICON_SIZE.sm}
                    />
                  ) : direction === "desc" ? (
                    <ChevronDown
                      className="sortable-th__glyph"
                      aria-hidden="true"
                      size={ICON_SIZE.sm}
                    />
                  ) : (
                    <ArrowUpDown
                      className="sortable-th__glyph sortable-th__glyph--neutral"
                      aria-hidden="true"
                      size={ICON_SIZE.sm}
                    />
                  )}
                </button>
              ) : sortable && col.disabledReason != null ? (
                // HEL-1027 design.md D3 (task 4.5) — never silently absent: a `title`
                // tooltip states WHY this column, specifically, has no sort control while
                // its siblings do.
                <span className="sortable-th__disabled-label" title={col.disabledReason}>
                  {col.header ?? col.key}
                </span>
              ) : (
                <>
                  {col.header ?? col.key}
                  {col.headerType !== undefined && (
                    <span className="ui-data-grid__th-type">{col.headerType}</span>
                  )}
                </>
              )}
              {pinnable && onPinToggle && (
                // HEL-465 design.md Decision 1 consequence/3, CORRECTED
                // (evaluation-1.md CR1): routed through the shared
                // `IconButton` primitive (DESIGN.md §5) rather than a
                // hand-rolled `<button>` — a third, independently-
                // focusable control (mirrors the resize handle's own
                // tab stop), not a dropdown menu. `aria-label` states
                // "pin through" whenever activating it would newly pin
                // more than one column (every unpinned column ahead of
                // this one, per Decision 1's leading-run constraint) —
                // computed here from `numPinned`/`index` since both are
                // already known to `DataGrid` without needing
                // `columnOrder` itself. `title` is deliberately SHORTER
                // and distinct from `aria-label` — without it, the
                // enclosing `<th title={col.header}>`'s tooltip would
                // show through, naming the COLUMN rather than the
                // ACTION (evaluation-1.md CR1).
                <IconButton
                  icon={isPinned ? <PinOff size={ICON_SIZE.sm} /> : <Pin size={ICON_SIZE.sm} />}
                  variant="ghost"
                  size="xs"
                  className="ui-data-grid__pin-toggle-btn"
                  aria-pressed={isPinned}
                  aria-label={
                    isPinned
                      ? `Unpin column ${col.header ?? col.key}`
                      : index - numPinned > 0
                        ? `Pin through column ${col.header ?? col.key}`
                        : `Pin column ${col.header ?? col.key}`
                  }
                  title={isPinned ? "Unpin" : "Pin"}
                  onClick={() => onPinToggle(col.key)}
                />
              )}
              {resizable && !col.inert && (
                <span
                  className="ui-data-grid__resize-handle"
                  role="separator"
                  aria-orientation="vertical"
                  aria-label={`Resize column ${col.header ?? col.key}`}
                  tabIndex={0}
                  onMouseDown={handleResizeStart(col.key)}
                  onPointerDown={stopPointerPropagation}
                  onKeyDown={handleResizeKeyDown(col.key)}
                />
              )}
            </th>
          );
        })}
      </tr>
      {/* HEL-451 design D10-2: `.ui-data-grid__filter-row--columns`
          STAYS in the table — its inputs align to individual columns,
          so the table is the correct parent (moving it would mirror
          the mistake this reframe fixes). Its sticky `top` is the
          MEASURED column-header row height (design D4e/D10-7) — the
          only sticky row now ABOVE it inside `<thead>`, since the
          toggle row and quick-filter row moved to frame chrome. */}
      {filterable && filterExpanded && (
        <tr className="ui-data-grid__filter-row ui-data-grid__filter-row--columns">
          {resolvedColumns.map((col, index) => {
            // HEL-465 design.md Decision 5/6: the filter-row corner
            // cell (a pinned column's filter-input `<th>`, when the
            // filter row is expanded) is doubly-sticky exactly like
            // the header corner cell above — same z-index 3 tier.
            const isPinned = index < numPinned;
            const isLastPinned = col.key === lastPinnedKey;
            return (
              <th
                key={col.key}
                className={
                  isPinned
                    ? `ui-data-grid__pinned-cell${isLastPinned ? " ui-data-grid__pinned-cell--last" : ""}`
                    : undefined
                }
                style={{
                  top: columnsRowTop,
                  ...(isPinned ? { left: pinnedOffsets[col.key], zIndex: 3 } : undefined),
                }}
              >
                {!col.inert && (
                  <input
                    type="text"
                    className="ui-data-grid__filter-input"
                    aria-label={`Filter column ${col.header ?? col.key}`}
                    placeholder="Filter…"
                    value={columnTerms[col.key] ?? ""}
                    onChange={handleColumnFilterChange(col.key)}
                    disabled={col.disabledReason != null}
                    title={col.disabledReason}
                  />
                )}
              </th>
            );
          })}
        </tr>
      )}
    </thead>
  );
}
