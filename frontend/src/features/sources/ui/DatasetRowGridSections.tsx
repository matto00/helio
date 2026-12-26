import type { Dispatch, RefObject, SetStateAction } from "react";

import { canEmptyField, getEditorKind } from "../hooks/useDatasetFieldEditor";
import type { DatasetRowConflict } from "../state/datasetRowsSlice";
import type { DatasetFieldResponse, DatasetSchemaResponse } from "../types/dataSource";
import type { DatasetRowsSourceState } from "../state/datasetRowsShared";

// The static sections of `DatasetRowGrid`, extracted verbatim as presentational components: none owns state or
// calls a hook; every value is the grid's own, passed under the same name.

export function DatasetRowGridToolbar({
  addRowButtonRef,
  handleAddRowClick,
  isAddingRow,
  isAddRowSubmitting,
  rowsUnavailable,
  handleRefresh,
  prevButtonRef,
  handlePrev,
  currentPage,
  nextButtonRef,
  handleNext,
  state,
}: {
  addRowButtonRef: RefObject<HTMLButtonElement | null>;
  handleAddRowClick: () => void;
  isAddingRow: boolean;
  isAddRowSubmitting: boolean;
  rowsUnavailable: boolean;
  handleRefresh: () => void;
  prevButtonRef: RefObject<HTMLButtonElement | null>;
  handlePrev: () => void;
  currentPage: number;
  nextButtonRef: RefObject<HTMLButtonElement | null>;
  handleNext: () => void;
  state: DatasetRowsSourceState | undefined;
}) {
  return (
    <div className="dataset-row-grid__toolbar">
      {/* skeptic-final-4.md CR-J: `aria-disabled`, NOT the native `disabled` attribute --
        code elsewhere (`handleAddRowSave`'s success path) `.focus()`s THIS button once the
        form has closed. A native `disabled` button silently REFUSES focus for as long as the
        attribute is set, and `isAddRowSubmitting` only clears in a `.finally` that runs after
        the `.then()`'s `requestAnimationFrame`-deferred focus call -- under any real network
        latency (reproduced 6/6 at 300-800ms) the button was still natively disabled at the
        moment `.focus()` ran, so it silently no-op'd. `handleAddRowClick`'s own guard (not
        this attribute) is what actually prevents re-opening/resetting an in-flight draft. */}
      <button
        ref={addRowButtonRef}
        type="button"
        onClick={handleAddRowClick}
        aria-disabled={isAddingRow || isAddRowSubmitting || rowsUnavailable}
      >
        Add row
      </button>
      <button type="button" onClick={handleRefresh}>
        Refresh
      </button>
      <div className="dataset-row-grid__pager">
        <button ref={prevButtonRef} type="button" onClick={handlePrev} disabled={currentPage <= 1}>
          Prev
        </button>
        <span>Page {currentPage}</span>
        <button
          ref={nextButtonRef}
          type="button"
          onClick={handleNext}
          disabled={state?.nextCursor === undefined}
        >
          Next
        </button>
      </div>
    </div>
  );
}

export function DatasetRowGridDraftForm({
  draftContainerRef,
  schema,
  draftErrors,
  draftValues,
  setDraftValues,
  handleAddRowSave,
  isAddRowSubmitting,
  handleAddRowCancel,
}: {
  draftContainerRef: RefObject<HTMLDivElement | null>;
  schema: DatasetSchemaResponse;
  draftErrors: Record<string, string>;
  draftValues: Record<string, string>;
  setDraftValues: Dispatch<SetStateAction<Record<string, string>>>;
  handleAddRowSave: () => void;
  isAddRowSubmitting: boolean;
  handleAddRowCancel: () => void;
}) {
  return (
    <div
      ref={draftContainerRef}
      className="dataset-row-grid__draft"
      role="group"
      aria-label="New row"
    >
      {schema.fields.map((field) => {
        const kind = getEditorKind(field.type);
        if (kind === "readonly") return null; // BinaryRefType: never editable (design.md D6).
        const inputId = `dataset-row-grid__draft-${field.name}`;
        const error = draftErrors[field.name];
        const value = draftValues[field.name] ?? "";
        return (
          <div key={field.name} className="dataset-row-grid__draft-field">
            <label htmlFor={inputId}>
              {field.name}
              {field.required && !canEmptyField(field) ? " *" : ""}
            </label>
            {kind === "checkbox" ? (
              <input
                id={inputId}
                type="checkbox"
                className="dataset-row-grid__draft-checkbox"
                checked={value === "true"}
                onChange={(e) =>
                  setDraftValues((prev) => ({
                    ...prev,
                    [field.name]: String(e.target.checked),
                  }))
                }
              />
            ) : kind === "textarea" ? (
              <textarea
                id={inputId}
                className="dataset-row-grid__editor"
                value={value}
                onChange={(e) =>
                  setDraftValues((prev) => ({ ...prev, [field.name]: e.target.value }))
                }
              />
            ) : (
              <input
                id={inputId}
                type={
                  kind === "number" ? "number" : kind === "datetime" ? "datetime-local" : "text"
                }
                className="dataset-row-grid__editor"
                value={value}
                onChange={(e) =>
                  setDraftValues((prev) => ({ ...prev, [field.name]: e.target.value }))
                }
              />
            )}
            {error && (
              <span role="alert" aria-live="assertive" className="dataset-row-grid__cell-error">
                {error}
              </span>
            )}
          </div>
        );
      })}
      <div className="dataset-row-grid__draft-actions">
        {/* skeptic-final-3.md CR-H: `aria-disabled`, NOT the native `disabled` attribute --
            a native `disabled` button loses real DOM focus the instant it's set (the browser
            blurs it unconditionally), which is exactly how "Enter on Save row" used to drop
            focus to `<body>` mid-submission. `handleAddRowSave`'s own `isAddRowSubmitting`
            guard is what actually prevents a double-submit; this only communicates the state
            to assistive tech without ever forcing a blur. */}
        <button
          type="button"
          className="dataset-row-grid__btn--secondary"
          onClick={handleAddRowSave}
          aria-disabled={isAddRowSubmitting}
        >
          {isAddRowSubmitting ? "Saving…" : "Save row"}
        </button>
        <button
          type="button"
          className="dataset-row-grid__btn--secondary"
          onClick={handleAddRowCancel}
          disabled={isAddRowSubmitting}
        >
          Cancel
        </button>
      </div>
    </div>
  );
}

export function DatasetRowGridConflict({
  conflict,
  handleDiscardConflict,
  fields,
  handleRetryConflict,
  handleDeleteAnyway,
}: {
  conflict: DatasetRowConflict;
  handleDiscardConflict: (rowId: string) => void;
  fields: DatasetFieldResponse[];
  handleRetryConflict: (conflict: DatasetRowConflict) => void;
  handleDeleteAnyway: (rowId: string, updatedAt: string) => void;
}) {
  return (
    <div className="dataset-row-grid__conflict" role="alert">
      {conflict.deleted ? (
        <>
          <p>This row was already deleted by someone else.</p>
          {/* skeptic-final-1.md CR5: this used to dispatch `popCursorStack`, which corrupts
                the pager's page stack instead of dismissing the conflict banner. */}
          <button
            type="button"
            className="dataset-row-grid__btn--secondary"
            onClick={() => handleDiscardConflict(conflict.rowId)}
          >
            Discard
          </button>
        </>
      ) : (
        <>
          <p>This row was changed concurrently. Current values:</p>
          <ul className="dataset-row-grid__conflict-values">
            {fields.map((field, i) => (
              <li key={field.name}>
                <strong>{field.name}:</strong>{" "}
                {conflict.current?.data[i] == null ? "—" : String(conflict.current.data[i])}
              </li>
            ))}
          </ul>
          {conflict.action === "edit" && conflict.current && (
            <>
              <button
                type="button"
                className="dataset-row-grid__btn--secondary"
                onClick={() => handleRetryConflict(conflict)}
              >
                Retry (reapply my edit)
              </button>
              <button
                type="button"
                className="dataset-row-grid__btn--secondary"
                onClick={() => handleDiscardConflict(conflict.rowId)}
              >
                Discard
              </button>
            </>
          )}
          {conflict.action === "delete" && conflict.current && (
            <>
              <button
                type="button"
                className="dataset-row-grid__btn--danger"
                onClick={() => handleDeleteAnyway(conflict.rowId, conflict.current!.updatedAt)}
              >
                Delete anyway
              </button>
              <button
                type="button"
                className="dataset-row-grid__btn--secondary"
                onClick={() => handleDiscardConflict(conflict.rowId)}
              >
                Discard
              </button>
            </>
          )}
        </>
      )}
    </div>
  );
}
