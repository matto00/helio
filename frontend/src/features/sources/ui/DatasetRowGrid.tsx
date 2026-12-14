import { useCallback, useEffect, useMemo } from "react";

import "./DatasetRowGrid.css";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { ConfirmInline } from "../../../shared/ui/ConfirmInline";
import { DataGrid } from "../../../shared/ui/DataGrid";
import { InlineError } from "../../../shared/chrome/InlineError";
import {
  fetchDatasetRowsPage,
  fetchDatasetSchemaThunk,
  popCursorStack,
  pushCursorStack,
} from "../state/datasetRowsSlice";
import { getSessionEpoch } from "../../../shared/session/sessionEpoch";
import type { DatasetFieldResponse } from "../types/dataSource";
import { ROW_ID_KEY, resolveActiveCell } from "./datasetRowGridHelpers";
import { useDatasetRowGridState } from "./useDatasetRowGridState";
import { useDatasetRowGridDerived } from "./useDatasetRowGridDerived";
import { useDatasetRowGridEditing } from "./useDatasetRowGridEditing";
import { useDatasetRowGridActions } from "./useDatasetRowGridActions";
import {
  DatasetRowGridConflict,
  DatasetRowGridDraftForm,
  DatasetRowGridToolbar,
} from "./DatasetRowGridSections";

interface DatasetRowGridProps {
  sourceId: string;
}

/**
 * HEL-1080 design.md Decisions 0/0a/3/3a/4/6/7/8 — the editable, paged, keyboard-navigable grid
 * over a dataset source's rows. Always renders `DataGrid` with `variant="preview"` (never
 * `"full"` — task 5.8's regression guard) and `gridMode` enabled.
 */
export function DatasetRowGrid({ sourceId }: DatasetRowGridProps) {
  const dispatch = useAppDispatch();
  const state = useAppSelector((s) => s.datasetRows.bySource[sourceId]);

  const {
    activeCell: storedActiveCell,
    setActiveCell,
    editingCell,
    setEditingCell,
    editValue,
    setEditValue,
    cellErrors,
    setCellErrors,
    bannerError,
    setBannerError,
    confirmDeleteRowId,
    setConfirmDeleteRowId,
    isAddingRow,
    setIsAddingRow,
    draftValues,
    setDraftValues,
    draftErrors,
    setDraftErrors,
    isAddRowSubmitting,
    setIsAddRowSubmitting,
    editEndedRef,
    gridContainerRef,
    pendingFocusReturnRef,
    prevEditingCellRef,
    prevButtonRef,
    nextButtonRef,
    confirmContainerRef,
    draftContainerRef,
    addRowButtonRef,
  } = useDatasetRowGridState();

  useEffect(() => {
    void dispatch(fetchDatasetSchemaThunk({ sourceId }));
    void dispatch(fetchDatasetRowsPage({ sourceId }));
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [sourceId]);

  const schema = state?.schema ?? null;
  const rows = useMemo(() => state?.rows ?? [], [state?.rows]);
  const fields: DatasetFieldResponse[] = useMemo(() => schema?.fields ?? [], [schema]);
  const fieldsByName = useMemo(() => {
    const map = new Map<string, DatasetFieldResponse>();
    fields.forEach((f) => map.set(f.name, f));
    return map;
  }, [fields]);

  const activeCell = useMemo(
    () => resolveActiveCell(storedActiveCell, rows, fields),
    [storedActiveCell, rows, fields],
  );

  const { gridRows, endEdit, cancelEdit, startEdit, focusActiveCell } = useDatasetRowGridDerived({
    rows,
    fields,
    setActiveCell,
    editingCell,
    setEditingCell,
    setEditValue,
    confirmDeleteRowId,
    isAddingRow,
    editEndedRef,
    gridContainerRef,
    pendingFocusReturnRef,
    prevEditingCellRef,
    confirmContainerRef,
    draftContainerRef,
  });

  const { currentPage, columns, handleActiveCellChange, handleGridKeyDown } =
    useDatasetRowGridEditing({
      dispatch,
      sourceId,
      state,
      activeCell,
      setActiveCell,
      editingCell,
      editValue,
      setEditValue,
      cellErrors,
      setCellErrors,
      setBannerError,
      setConfirmDeleteRowId,
      editEndedRef,
      gridContainerRef,
      pendingFocusReturnRef,
      rows,
      fields,
      fieldsByName,
      endEdit,
      cancelEdit,
      startEdit,
    });

  const handleRefresh = useCallback(() => {
    const cursor = state?.cursorStack[state.cursorStack.length - 1];
    void dispatch(fetchDatasetRowsPage({ sourceId, cursor }));
    void dispatch(fetchDatasetSchemaThunk({ sourceId }));
    setBannerError(null);
  }, [dispatch, sourceId, state?.cursorStack, setBannerError]);

  const handlePrev = useCallback(() => {
    const stack = state?.cursorStack ?? [undefined];
    if (stack.length <= 1) return;
    const targetCursor = stack[stack.length - 2];
    // skeptic-final-2.md CR-D: "when Prev becomes disabled as a result of its own press, move
    // focus to the other pager button [Next] or to the grid's active cell".
    const willDisablePrev = stack.length - 1 <= 1;
    // skeptic-final-3.md now-required: `popCursorStack` used to fire BEFORE the fetch (the same
    // class of bug as `handleNext`'s push) -- the page label could decrement even though the
    // fetch that was supposed to back it up failed. Now popped only once the fetch succeeds.
    void dispatch(fetchDatasetRowsPage({ sourceId, cursor: targetCursor }))
      .unwrap()
      .then(() => {
        dispatch(popCursorStack({ sourceId }));
        // skeptic-final-4.md non-blocking note: a stale error banner from an EARLIER failed
        // page fetch must not linger once a later one succeeds.
        setBannerError(null);
        if (willDisablePrev) {
          if (state?.nextCursor !== undefined) nextButtonRef.current?.focus();
          else focusActiveCell();
        }
      })
      .catch((rejected: { message?: string } | undefined) => {
        setBannerError(rejected?.message ?? "Failed to load the previous page.");
      });
  }, [
    dispatch,
    sourceId,
    state?.cursorStack,
    state?.nextCursor,
    focusActiveCell,
    nextButtonRef,
    setBannerError,
  ]);

  // Uses the CURRENT page's already-known `nextCursor` (set by the last `fetchDatasetRowsPage`)
  // directly, rather than re-fetching the page already on screen just to learn it again.
  const handleNext = useCallback(() => {
    const nextCursor = state?.nextCursor;
    if (nextCursor === undefined) return;
    // skeptic-final-3.md now-required: `pushCursorStack` used to fire BEFORE the fetch, so a
    // failed fetch (a 429 from the rate limiter, a dropped connection) left the "Page N" label
    // advanced while the OLD page's rows stayed on screen -- the counter and the actual rendered
    // page disagreed. Now pushed only once the fetch has actually succeeded.
    const startEpoch = getSessionEpoch();
    void dispatch(fetchDatasetRowsPage({ sourceId, cursor: nextCursor }))
      .unwrap()
      .then((result) => {
        // HEL-1634: a page that arrives after a sign-out must not touch the next user's cursor stack.
        if (startEpoch !== getSessionEpoch()) return;
        dispatch(pushCursorStack({ sourceId, cursor: nextCursor }));
        // skeptic-final-4.md non-blocking note: a stale error banner from an EARLIER failed
        // page fetch must not linger once a later one succeeds.
        setBannerError(null);
        // skeptic-final-2.md CR-D: Next itself only becomes disabled once the NEW page's own
        // `nextCursor` is known -- unlike Prev's page-1 boundary, this isn't knowable until the
        // fetch resolves, so the focus decision is made here rather than synchronously above.
        // Deferred: the `pushCursorStack` dispatch just above still needs a React re-render
        // (batched, asynchronous) before Prev's `disabled` attribute actually clears in the DOM
        // -- calling `.focus()` on a still-disabled button synchronously here would silently
        // no-op. `requestAnimationFrame` runs after that commit.
        if (result.page.nextCursor === undefined) {
          requestAnimationFrame(() => prevButtonRef.current?.focus());
        }
      })
      .catch((rejected: { message?: string } | undefined) => {
        // skeptic-final-3.md now-required: this `.catch` was missing entirely, producing an
        // uncaught promise rejection on any fetch failure (observed live under real rate-limit
        // pressure) -- the page label correctly stays put now that the push above never ran.
        setBannerError(rejected?.message ?? "Failed to load the next page.");
      });
  }, [dispatch, sourceId, state?.nextCursor, prevButtonRef, setBannerError]);

  const {
    handleDeleteConfirmed,
    handleDeleteCancelled,
    handleRetryConflict,
    handleDiscardConflict,
    handleDeleteAnyway,
    handleAddRowClick,
    handleAddRowCancel,
    handleAddRowSave,
  } = useDatasetRowGridActions({
    dispatch,
    sourceId,
    schema,
    rows,
    focusActiveCell,
    setBannerError,
    setConfirmDeleteRowId,
    addRowButtonRef,
    isAddingRow,
    setIsAddingRow,
    isAddRowSubmitting,
    setIsAddRowSubmitting,
    draftValues,
    setDraftValues,
    setDraftErrors,
  });

  // HEL-1080 skeptic-final-1.md CR3: the FULL-unmount early return here used to fire on EVERY
  // `rowsStatus === "loading"` — including a Refresh/Prev/Next-triggered refetch of a page that
  // already has rows on screen — which destroyed the toolbar and grid DOM (the very button just
  // pressed included) and dropped focus to `<body>`. Now only gates the true initial load (no
  // rows yet); a refetch of an already-populated page keeps the whole tree mounted (old rows stay
  // visible, and — since `DataGrid`'s body rows are keyed by array INDEX, not row id — the same
  // `<td>` DOM nodes are reused across the refetch, which is what lets focus survive a Refresh or
  // a Prev/Next page change without any extra code here).
  if (!schema || (rows.length === 0 && state?.rowsStatus === "loading")) {
    return <p className="dataset-row-grid__loading">Loading…</p>;
  }

  return (
    <div className="dataset-row-grid">
      {/* skeptic-final-2.md CR-E: ONE banner per error -- `bannerError` (component state) is now
          the sole render path. Every mutation-failure catch handler sets it locally; the slice's
          own `state.error` still exists (other callers/future consumers may read it) but is
          deliberately not ALSO rendered here, which is what produced the duplicate. */}
      <InlineError error={bannerError} variant="banner" kind="error" onRetry={handleRefresh} />
      <DatasetRowGridToolbar
        addRowButtonRef={addRowButtonRef}
        handleAddRowClick={handleAddRowClick}
        isAddingRow={isAddingRow}
        isAddRowSubmitting={isAddRowSubmitting}
        handleRefresh={handleRefresh}
        prevButtonRef={prevButtonRef}
        handlePrev={handlePrev}
        currentPage={currentPage}
        nextButtonRef={nextButtonRef}
        handleNext={handleNext}
        state={state}
      />
      {isAddingRow && schema && (
        // skeptic-final-2.md CR-B: an inline draft-row form, NOT part of the ARIA grid (a plain
        // form, ordinary Tab order) -- filled in and validated BEFORE `appendDatasetRow` ever
        // fires, so a required-no-default field never gets an all-`null` POST the server 400s.
        <DatasetRowGridDraftForm
          draftContainerRef={draftContainerRef}
          schema={schema}
          draftErrors={draftErrors}
          draftValues={draftValues}
          setDraftValues={setDraftValues}
          handleAddRowSave={handleAddRowSave}
          isAddRowSubmitting={isAddRowSubmitting}
          handleAddRowCancel={handleAddRowCancel}
        />
      )}
      {confirmDeleteRowId && (
        <div ref={confirmContainerRef}>
          <ConfirmInline
            label="Delete this row?"
            onConfirm={() => handleDeleteConfirmed(confirmDeleteRowId)}
            onCancel={handleDeleteCancelled}
          />
        </div>
      )}
      {Object.values(state?.conflicts ?? {}).map((conflict) => (
        <DatasetRowGridConflict
          key={conflict.rowId}
          conflict={conflict}
          handleDiscardConflict={handleDiscardConflict}
          fields={fields}
          handleRetryConflict={handleRetryConflict}
          handleDeleteAnyway={handleDeleteAnyway}
        />
      ))}
      <div ref={gridContainerRef} onKeyDownCapture={handleGridKeyDown}>
        <DataGrid
          variant="preview"
          rows={gridRows}
          columns={columns}
          gridMode
          rowId={(row) => row[ROW_ID_KEY] as string}
          activeCell={activeCell}
          onActiveCellChange={handleActiveCellChange}
          emptyText="This dataset has no rows yet."
        />
      </div>
    </div>
  );
}
