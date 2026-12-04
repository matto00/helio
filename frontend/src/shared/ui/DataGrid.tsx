import "./DataGrid.css";
// HEL-448 design D4: `SortableTh` cannot be rendered directly here (it puts
// the resize `<span>` inside an invalid nested-interactive `<button>`, and
// exposes no `style` prop for the column-width mechanism below), but its
// classes ARE reused verbatim so the panel table and the list tables cannot
// drift apart visually — importing its CSS here keeps that true regardless
// of whether a `SortableTh` happens to be mounted elsewhere on the page.
import "./SortableTh.css";
import { DataGridBody } from "./DataGridBody";
import { DataGridHead } from "./DataGridHead";
import type { DataGridProps } from "./dataGridTypes";
import { useDataGridFiltering } from "./useDataGridFiltering";
import { useDataGridLayout } from "./useDataGridLayout";

export type { ColumnDef } from "./dataGridTypes";
export {
  FRAME_FILTER_COLLAPSE_THRESHOLD_PX,
  GRID_MIN_USABLE_HEIGHT_PX,
  VIRTUALIZATION_ROW_THRESHOLD,
} from "./dataGridConstants";
export { computePinnedOffsets, formatCell } from "./dataGridHelpers";

/** Canonical table-shaped data primitive. Renders `rows`/`columns` as a table
 * with shared empty-state, cell-formatting, and density behavior — replaces
 * the app's previously-duplicated per-surface table markup (see HEL-251). */
export function DataGrid({
  rows,
  columns,
  variant,
  density,
  columnWidths,
  onColumnResize,
  sort,
  onSort,
  emptyText = "No data to preview.",
  emptyAction,
  filters,
  onFilterChange,
  pinnedColumns,
  onPinToggle,
  className,
  rowClassName,
  gridMode = false,
  activeCell = null,
  onActiveCellChange,
  rowId,
}: DataGridProps) {
  const {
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
    scrollEdges,
    scrollRef,
    headerRowRef,
    columnsRowTop,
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
  } = useDataGridFiltering({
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
  });
  const {
    resolveRowId,
    handleGridKeyDown,
    tableRef,
    showTopSpacer,
    showBottomSpacer,
    ariaRowCount,
    handleResizeStart,
    stopPointerPropagation,
    handleResizeKeyDown,
  } = useDataGridLayout({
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
  });

  // HEL-451 design D5: the un-filtered empty path is UNCHANGED — a bare
  // message, no table at all, so every pre-existing consumer (StepCard,
  // SqlTab, SourceDetailPanel, and TableRenderer itself when nothing is
  // filtering) renders exactly as before. Only a FILTERED empty result falls
  // through to the full grid shell below, so the filter row stays visible
  // and the term that produced zero rows can be seen and edited (task 3.4).
  if (rows.length === 0 && !filtering) {
    const emptyClasses = ["ui-data-grid__empty", className ?? null].filter(Boolean).join(" ");
    // No `emptyAction` → the exact pre-HEL-451 markup (a bare <p>, no
    // wrapper), so every existing non-panel consumer (StepCard, SqlTab,
    // SourceDetailPanel) is provably unaffected — task 3.3.
    if (!emptyAction) return <p className={emptyClasses}>{emptyText}</p>;
    return (
      <div className="ui-data-grid__empty-wrap">
        <p className={emptyClasses}>{emptyText}</p>
        {emptyAction}
      </div>
    );
  }

  const rootClasses = [
    "ui-data-grid",
    `ui-data-grid--${variant}`,
    `ui-data-grid--${resolvedDensity}`,
    scrollEdges.left ? "ui-data-grid--scroll-left" : null,
    scrollEdges.right ? "ui-data-grid--scroll-right" : null,
    className ?? null,
  ]
    .filter(Boolean)
    .join(" ");

  // HEL-451 design D10-2/D10-4: the frame carries the density modifier too
  // — `.ui-data-grid--condensed` etc. moved from an ANCESTOR of the chrome
  // (`.ui-data-grid .ui-data-grid__table th`) to a SIBLING once the frame
  // was introduced, so it can no longer reach the toolbar/quick-filter by
  // descendant selector. Mirroring the modifier onto the frame keeps the
  // chrome responding to density exactly as it did before the reframe.
  //
  // HEL-451 design D10-3a: the frame ALSO carries the variant modifier
  // (`ui-data-grid--full`), mirrored the same way — `.ui-data-grid--full`
  // (DataGrid.css) is `flex: 1; min-height: 0`, which must resolve against
  // the FRAME (the flex child of `.panel-content--table`), not the scroll
  // container nested inside it. Without this, the frame has no definite
  // height, `.ui-data-grid` never gets a vertical cap, it stops scrolling
  // vertically, and `position: sticky` on the header/filter rows silently
  // stops engaging (D10-7) — the exact highest-risk, no-red-test failure
  // mode D10-3a names. `--preview` gets no frame-level flex rule and stays
  // layout-neutral (its own `max-height: 320px` stays on the scroll
  // container, per D10-3a).
  const frameClasses = [
    "ui-data-grid__frame",
    `ui-data-grid__frame--${variant}`,
    `ui-data-grid--${resolvedDensity}`,
  ]
    .filter(Boolean)
    .join(" ");

  // HEL-451 design D10-11, CORRECTED (skeptic-evaluator cycle 3 CR1,
  // BLOCKING): an earlier revision of this line also gated the
  // filtered-empty message on `filterExpanded`, on the reasoning that its
  // variable height was what made the collapse threshold's arithmetic
  // close. That was wrong, and it recreated the exact defect this ticket
  // exists to fix: `TableRenderer.tsx`'s "DataGrid owns every EMPTY state
  // unconditionally" contract means a collapsed panel with a filter
  // matching nothing rendered NOTHING explaining why — a filter matching
  // nothing presenting as a confident, wrong (silent) answer, exactly in
  // the state D10-11's own ruling says must not happen.
  //
  // The message renders in BOTH expansion states, ungated — it is the one
  // thing that must survive collapse. What DOES vary by state is its
  // PRESENTATION (`filteredEmptyCompact` below), which is how the
  // threshold arithmetic stays honest without suppressing the explanation.
  const filteredEmpty = rows.length === 0 && filtering;
  // HEL-451 design D10-11/D10-12: when collapsed, the message renders in a
  // COMPACT form — the text clamped to one line (CSS `line-clamp`, full
  // text still in the `title` attribute) plus the action row, rather than
  // the full multi-line wrapped text. This bounds its height at **44px,
  // measured live** (evaluation-3.md — this comment previously said
  // "~36px", a stale estimate never reconciled against the constant's own
  // derivation; the two disagreeing in-tree is the same confidently-false-
  // comment problem this ticket has already hit once) regardless of
  // `emptyText`'s actual length. CORRECTED (skeptic-evaluator final gate,
  // after cycle 5): the collapsed floor is toolbar (37) + compact message
  // (44) + `.ui-data-grid--full`'s OWN `min-height` floor (79.5px,
  // `GRID_MIN_USABLE_HEIGHT_PX`, D10-12 — that floor is UNCONDITIONAL, not
  // scoped to the expanded state, so it applies here too even though the
  // per-column row itself never renders when collapsed) = **160.5px** —
  // NOT 115.5px, an earlier figure that only summed the header row's own
  // 34.5px and never accounted for the grid's unconditional CSS floor.
  // Measured live: this is ~1.5px over the app's enforced minimum
  // `.panel-content--table` height (159px, evaluation-2), which the
  // skeptic confirmed resolves as a small (~10px) scroll of
  // `.panel-content--table` at that exact minimum — nothing user-facing
  // hidden, the CSS floor doing exactly its job. Not a regression: it is
  // the CSS floor (D10-12's second remedy) correctly refusing to let the
  // grid shrink below one usable row, applied consistently whether the
  // toggle is collapsed or expanded. The EXPANDED state's message is the
  // full, unclamped text — up to 86px measured live (evaluation-3.md);
  // the collapse THRESHOLD above is derived to hold that full-message
  // height, and the same `min-height` floor keeps the grid usable even in
  // the one state the threshold cannot prevent — a user manually
  // overriding the collapsed default in a panel shorter than the
  // threshold, which D10-11 explicitly sanctions.
  const filteredEmptyCompact = filteredEmpty && !filterExpanded;

  return (
    <div className={frameClasses} ref={frameRef}>
      {/* HEL-451 design D10-2: ALL frame chrome precedes the scroll
          container — the toolbar, the quick-filter row, AND the
          filtered-empty message. The fold is set by the SCROLLER's height
          (D10-3a), not the table's, so placing any of this chrome after
          the scroll container risked it falling below the fold in exactly
          the state this ticket calls sharpest (a filter matching nothing).
          This ALSO replaces the previous `colSpan` chrome cells inside the
          table (D10-5): as ordinary block-level chrome, none of it is
          bound by `table-layout: fixed` column geometry, the `tbody td`
          truncation group, or a sticky containing-block confounded by
          ancestor `overflow: hidden` — the three coupled invariants that
          produced three consecutive final-gate findings on the same
          element. */}
      {filterable && (
        <div className="ui-data-grid__filter-toolbar">
          <button
            type="button"
            className={`ui-data-grid__filter-toggle-btn${
              filtering ? " ui-data-grid__filter-toggle-btn--active" : ""
            }`}
            aria-expanded={filterExpanded}
            onClick={() => {
              // HEL-451 design D10-11: an explicit click is the user
              // overriding the automatic height-based default from here on
              // — "collapse is a default, not a lock".
              userToggledFilterExpansionRef.current = true;
              setFilterExpanded((v) => !v);
            }}
          >
            Filters{filtering ? ` (${activeFilterCount})` : ""}
          </button>
          {filtering && (
            <button
              type="button"
              className="ui-data-grid__filter-clear-all-btn"
              onClick={handleClearAllFilters}
            >
              Clear all
            </button>
          )}
        </div>
      )}
      {filterable && filterExpanded && (
        <div className="ui-data-grid__quick-filter-row">
          <input
            type="text"
            className="ui-data-grid__filter-input ui-data-grid__filter-input--quick"
            aria-label="Quick filter across all columns"
            placeholder="Filter all columns…"
            value={quickTerm}
            onChange={handleQuickFilterChange}
          />
        </div>
      )}
      {filteredEmpty && (
        <div
          className={`ui-data-grid__filtered-empty${
            filteredEmptyCompact ? " ui-data-grid__filtered-empty--compact" : ""
          }`}
        >
          <p className="ui-data-grid__empty" title={filteredEmptyCompact ? emptyText : undefined}>
            {emptyText}
          </p>
          {emptyAction}
        </div>
      )}
      <div className={rootClasses} role="region" aria-label="Data grid" ref={scrollRef}>
        <table
          ref={tableRef}
          className="ui-data-grid__table"
          aria-rowcount={ariaRowCount}
          role={gridMode ? "grid" : undefined}
          onKeyDown={gridMode ? handleGridKeyDown : undefined}
        >
          <DataGridHead
            headerRowRef={headerRowRef}
            resolvedColumns={resolvedColumns}
            resizable={resizable}
            liveWidths={liveWidths}
            columnWidths={columnWidths}
            sortable={sortable}
            sort={sort}
            onSort={onSort}
            numPinned={numPinned}
            lastPinnedKey={lastPinnedKey}
            pinnable={pinnable}
            onPinToggle={onPinToggle}
            pinnedOffsets={pinnedOffsets}
            handleResizeStart={handleResizeStart}
            stopPointerPropagation={stopPointerPropagation}
            handleResizeKeyDown={handleResizeKeyDown}
            filterable={filterable}
            filterExpanded={filterExpanded}
            columnsRowTop={columnsRowTop}
            columnTerms={columnTerms}
            handleColumnFilterChange={handleColumnFilterChange}
          />
          <DataGridBody
            showTopSpacer={showTopSpacer}
            resolvedColumns={resolvedColumns}
            topSpacerPx={topSpacerPx}
            visibleRows={visibleRows}
            startIndex={startIndex}
            endIndex={endIndex}
            gridMode={gridMode}
            resolveRowId={resolveRowId}
            firstBodyRowRef={firstBodyRowRef}
            showBottomSpacer={showBottomSpacer}
            rowClassName={rowClassName}
            activeCell={activeCell}
            numPinned={numPinned}
            lastPinnedKey={lastPinnedKey}
            pinnedOffsets={pinnedOffsets}
            bottomSpacerPx={bottomSpacerPx}
          />
        </table>
      </div>
    </div>
  );
}
