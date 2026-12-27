import { useCallback } from "react";

import {
  appendDatasetRow,
  clearConflict,
  deleteDatasetRow,
  markRowDeleted,
  patchDatasetRow,
  refetchConflict,
  type DatasetRowConflict,
  type RowMutationRejection,
} from "../state/datasetRowsSlice";
import {
  canEmptyField,
  getEditorKind,
  isEmptyEditorValue,
  serializeEditorValue,
} from "../hooks/useDatasetFieldEditor";
import { parseDatasetRowValidationError } from "../utils/parseDatasetRowValidationError";
import type { AppDispatch } from "../../../store/store";
import type { DatasetSchemaResponse, RowResponseRow } from "../types/dataSource";
import type { useDatasetRowGridState } from "./useDatasetRowGridState";
import type { useDatasetRowGridDerived } from "./useDatasetRowGridDerived";

type GridState = ReturnType<typeof useDatasetRowGridState> &
  ReturnType<typeof useDatasetRowGridDerived>;

// The refresh/pager/delete/conflict/add-row handlers of `DatasetRowGrid`, extracted verbatim from its body.
export function useDatasetRowGridActions({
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
}: {
  dispatch: AppDispatch;
  sourceId: string;
  schema: DatasetSchemaResponse | null;
  rows: RowResponseRow[];
  /** HEL-2286: the rows could not be loaded and none is on screen. */
  rowsUnavailable: boolean;
} & Pick<
  GridState,
  | "focusActiveCell"
  | "setBannerError"
  | "setConfirmDeleteRowId"
  | "addRowButtonRef"
  | "isAddingRow"
  | "setIsAddingRow"
  | "isAddRowSubmitting"
  | "setIsAddRowSubmitting"
  | "draftValues"
  | "setDraftValues"
  | "setDraftErrors"
>) {
  const handleDeleteConfirmed = useCallback(
    (rowId: string) => {
      const row = rows.find((r) => r.id === rowId);
      setConfirmDeleteRowId(null);
      if (!row) {
        focusActiveCell();
        return;
      }
      dispatch(deleteDatasetRow({ sourceId, rowId, updatedAt: row.updatedAt }))
        .unwrap()
        .catch((rejected: RowMutationRejection | undefined) => {
          if (rejected?.notFound) {
            dispatch(markRowDeleted({ sourceId, rowId, action: "delete" }));
          } else if (rejected?.conflict) {
            void dispatch(refetchConflict({ sourceId, rowId, action: "delete" }));
          } else if (rejected) {
            setBannerError(rejected.message);
          }
        })
        // skeptic-final-2.md CR-D: "after a delete is confirmed" -- regardless of outcome
        // (success, conflict, 404, or a genuine error), focus never stays on the now-unmounted
        // ConfirmInline.
        .finally(focusActiveCell);
    },
    [dispatch, sourceId, rows, focusActiveCell, setBannerError, setConfirmDeleteRowId],
  );

  const handleDeleteCancelled = useCallback(() => {
    setConfirmDeleteRowId(null);
    focusActiveCell();
  }, [focusActiveCell, setConfirmDeleteRowId]);

  // skeptic-final-1.md CR4: Retry re-applies ONLY the user's originally-edited cell on top of
  // the freshly re-fetched `conflict.current` row (design.md Decision 3) -- never the user's full
  // stale row, so a retry can never silently clobber a different cell someone else changed in the
  // same row. A second 409 (someone edited again in the meantime) re-enters this same flow.
  const handleRetryConflict = useCallback(
    (conflict: DatasetRowConflict) => {
      if (!conflict.current || conflict.editedFieldIndex === undefined) return;
      const nextData = conflict.current.data.slice();
      nextData[conflict.editedFieldIndex] = conflict.editedValue;
      dispatch(
        patchDatasetRow({
          sourceId,
          rowId: conflict.rowId,
          updatedAt: conflict.current.updatedAt,
          data: nextData,
        }),
      )
        .unwrap()
        .catch((rejected: RowMutationRejection | undefined) => {
          if (!rejected) return;
          if (rejected.notFound) {
            dispatch(markRowDeleted({ sourceId, rowId: conflict.rowId, action: "edit" }));
          } else if (rejected.conflict) {
            void dispatch(
              refetchConflict({
                sourceId,
                rowId: conflict.rowId,
                action: "edit",
                editedFieldIndex: conflict.editedFieldIndex,
                editedValue: conflict.editedValue,
              }),
            );
          } else {
            setBannerError(rejected.message);
          }
        })
        // skeptic-final-2.md CR-D: "after conflict retry" -- the banner unmounts once the
        // conflict clears (success) or stays/changes shape (a new conflict) either way focus
        // must not be left on the now-gone Retry button.
        .finally(focusActiveCell);
    },
    [dispatch, sourceId, focusActiveCell, setBannerError],
  );

  const handleDiscardConflict = useCallback(
    (rowId: string) => {
      dispatch(clearConflict({ sourceId, rowId }));
      // skeptic-final-2.md CR-D: "after conflict discard" -- the banner unmounts synchronously.
      focusActiveCell();
    },
    [dispatch, sourceId, focusActiveCell],
  );

  // "Delete anyway" for a delete-path conflict where the row still exists (re-fetched into
  // `conflict.current`) -- retries the delete with the FRESH `updatedAt` as the new precondition.
  const handleDeleteAnyway = useCallback(
    (rowId: string, updatedAt: string) => {
      dispatch(deleteDatasetRow({ sourceId, rowId, updatedAt }))
        .unwrap()
        .catch((rejected: RowMutationRejection | undefined) => {
          if (rejected?.notFound) {
            dispatch(markRowDeleted({ sourceId, rowId, action: "delete" }));
          } else if (rejected?.conflict) {
            void dispatch(refetchConflict({ sourceId, rowId, action: "delete" }));
          } else if (rejected) {
            setBannerError(rejected.message);
          }
        })
        .finally(focusActiveCell);
    },
    [dispatch, sourceId, focusActiveCell, setBannerError],
  );

  // skeptic-final-2.md CR-B: opens the draft form, seeded from each field's declared default (or
  // "" for a field with none) -- the SAME raw-editor-string convention `editValue` uses for
  // in-grid cell editing.
  const handleAddRowClick = useCallback(() => {
    // skeptic-final-4.md CR-J: the "Add row" button below now uses `aria-disabled`, not the
    // native `disabled` attribute (see that button's own comment for why) -- this guard is what
    // actually prevents re-opening/resetting an already-open or in-flight draft, since
    // `aria-disabled` alone does not stop a click.
    // HEL-2286: a user who can't see the rows must not be led to enter them again.
    if (!schema || rowsUnavailable || isAddingRow || isAddRowSubmitting) return;
    const initial: Record<string, string> = {};
    schema.fields.forEach((f) => {
      initial[f.name] = f.default !== undefined && f.default !== null ? String(f.default) : "";
    });
    setDraftValues(initial);
    setDraftErrors({});
    setIsAddingRow(true);
  }, [
    schema,
    rowsUnavailable,
    isAddingRow,
    isAddRowSubmitting,
    setDraftErrors,
    setDraftValues,
    setIsAddingRow,
  ]);

  const handleAddRowCancel = useCallback(() => {
    setIsAddingRow(false);
    setDraftValues({});
    setDraftErrors({});
    focusActiveCell();
  }, [focusActiveCell, setDraftErrors, setDraftValues, setIsAddingRow]);

  // skeptic-final-2.md CR-B: validates every field client-side BEFORE submission -- a required
  // field with no usable default (design.md Decision 3a/4.3b: a literal `default: null` counts
  // as "no usable default") blocks submission with a per-field error instead of posting `null`
  // and letting the server 400. Fields with a real default, or non-required fields, submit
  // `null` when left blank -- same "empty means JSON null, never `\"\"`" rule cell editing uses.
  const handleAddRowSave = useCallback(() => {
    if (!schema || isAddRowSubmitting) return; // guards the double-submit `aria-disabled` alone can't prevent.
    const errors: Record<string, string> = {};
    const data: unknown[] = schema.fields.map((field) => {
      const kind = getEditorKind(field.type);
      const raw = draftValues[field.name] ?? "";
      if (kind === "readonly") return null; // BinaryRefType is never editable (design.md D6).
      if (isEmptyEditorValue(kind, raw)) {
        if (!canEmptyField(field)) {
          errors[field.name] = `${field.name} is required and has no default.`;
          return null;
        }
        return null;
      }
      const serialized = serializeEditorValue(kind, raw);
      if (serialized === undefined) {
        errors[field.name] = `${field.name} must be a valid ${field.type}.`;
        return null;
      }
      return serialized;
    });

    if (Object.keys(errors).length > 0) {
      setDraftErrors(errors);
      return;
    }
    setDraftErrors({});
    setIsAddRowSubmitting(true);
    dispatch(appendDatasetRow({ sourceId, data }))
      .unwrap()
      .then(() => {
        setIsAddingRow(false);
        setDraftValues({});
        // skeptic-final-3.md CR-H: the form unmounts on success -- return focus to a deliberate
        // target (the "Add row" button that reopens it) rather than leaving it nowhere.
        requestAnimationFrame(() => addRowButtonRef.current?.focus());
      })
      .catch((rejected: { message: string } | undefined) => {
        if (!rejected) return;
        // Mirrors `submitPatch`'s Decision 3a parsing -- a per-field 400 attaches to that
        // field's draft input; an unparseable/row-length message falls back to the banner.
        const parsed = parseDatasetRowValidationError(rejected.message);
        const attached = parsed.filter((p) => p.fieldName !== null);
        if (attached.length > 0) {
          const next: Record<string, string> = {};
          attached.forEach((p) => {
            next[p.fieldName as string] = p.message;
          });
          setDraftErrors(next);
          // skeptic-final-3.md CR-H: on a server-side 400, keep focus IN the form, on the first
          // field with an error -- the form stays open (nothing unmounts here), so this is a
          // deliberate re-focus rather than a fight against a real navigation.
          const firstField = attached[0].fieldName;
          requestAnimationFrame(() =>
            document.getElementById(`dataset-row-grid__draft-${firstField}`)?.focus(),
          );
        } else {
          setBannerError(rejected.message);
        }
      })
      .finally(() => setIsAddRowSubmitting(false));
  }, [
    dispatch,
    sourceId,
    schema,
    draftValues,
    isAddRowSubmitting,
    addRowButtonRef,
    setBannerError,
    setDraftErrors,
    setDraftValues,
    setIsAddRowSubmitting,
    setIsAddingRow,
  ]);

  return {
    handleDeleteConfirmed,
    handleDeleteCancelled,
    handleRetryConflict,
    handleDiscardConflict,
    handleDeleteAnyway,
    handleAddRowClick,
    handleAddRowCancel,
    handleAddRowSave,
  };
}
