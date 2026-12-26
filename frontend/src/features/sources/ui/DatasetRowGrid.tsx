import { useEffect, useMemo } from "react";

import "./DatasetRowGrid.css";
import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { ConfirmInline } from "../../../shared/ui/ConfirmInline";
import { DataGrid } from "../../../shared/ui/DataGrid";
import { InlineError } from "../../../shared/chrome/InlineError";
import { fetchDatasetRowsPage, fetchDatasetSchemaThunk } from "../state/datasetRowsSlice";
import { datasetLoadErrorText } from "../state/datasetRowsShared";
import type { DatasetFieldResponse } from "../types/dataSource";
import { ROW_ID_KEY, resolveActiveCell } from "./datasetRowGridHelpers";
import { useDatasetRowGridState } from "./useDatasetRowGridState";
import { useDatasetRowGridDerived } from "./useDatasetRowGridDerived";
import { useDatasetRowGridEditing } from "./useDatasetRowGridEditing";
import { useDatasetRowGridActions } from "./useDatasetRowGridActions";
import { useDatasetRowGridPaging } from "./useDatasetRowGridPaging";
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

  const { handleRefresh, handlePrev, handleNext, handleRetryLoad, loadBannerRef } =
    useDatasetRowGridPaging({
      dispatch,
      sourceId,
      state,
      focusActiveCell,
      setBannerError,
      gridContainerRef,
      prevButtonRef,
      nextButtonRef,
      addRowButtonRef,
    });

  // HEL-2286: what could not be loaded. `rowsUnavailable`: no row is on screen because the request failed, so the
  // dataset must not be called empty and no new row may be started.
  const rowsError = state?.rowsError ?? null;
  const schemaError = state?.schemaError ?? null;
  const rowsUnavailable = rows.length === 0 && rowsError !== null;
  // Without a schema nothing can be shown, so only the schema's failure matters.
  const shownRowsError = schema ? rowsError : null;
  const loadError = shownRowsError ?? schemaError;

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
    rowsUnavailable,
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

  const loadBanner = loadError && (
    <div ref={loadBannerRef}>
      <InlineError
        error={datasetLoadErrorText(
          loadError,
          shownRowsError ? "rows" : schema ? "schema" : "schema-blocking-rows",
        )}
        variant="banner"
        kind={loadError.kind}
        onRetry={handleRetryLoad}
        retrying={(shownRowsError ? state?.rowsStatus : state?.schemaStatus) === "loading"}
      />
    </div>
  );

  // HEL-2286: "no rows" means empty only once the server has answered; until then it means "not known yet".
  // HEL-1080 skeptic-final-1.md CR3: only a grid with no rows is replaced by "Loading…" -- a refetch of a page that has
  // rows keeps the whole tree mounted, which is what lets focus survive a Refresh or a Prev/Next page change.
  const awaitingRows =
    rows.length === 0 &&
    rowsError === null &&
    (!state?.rowsLoaded || state.rowsStatus === "loading");
  if (!schema || awaitingRows) {
    if (!loadBanner) return <p className="dataset-row-grid__loading">Loading…</p>;
    return (
      <div className="dataset-row-grid">
        {loadBanner}
        {schema && <p className="dataset-row-grid__loading">Loading…</p>}
      </div>
    );
  }

  return (
    <div className="dataset-row-grid">
      {loadBanner}
      {/* skeptic-final-2.md CR-E: ONE banner per error -- `bannerError` (component state) is the sole render path for a
          failed change; the slice's `state.error` is deliberately not ALSO rendered. HEL-2286: a failed LOAD is the
          banner above, from the slice. */}
      <InlineError error={bannerError} variant="banner" kind="error" onRetry={handleRefresh} />
      <DatasetRowGridToolbar
        addRowButtonRef={addRowButtonRef}
        handleAddRowClick={handleAddRowClick}
        isAddingRow={isAddingRow}
        isAddRowSubmitting={isAddRowSubmitting}
        rowsUnavailable={rowsUnavailable}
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
      {!rowsUnavailable && (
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
      )}
    </div>
  );
}
