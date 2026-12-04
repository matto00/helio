import { useCallback, useMemo, type KeyboardEvent as ReactKeyboardEvent } from "react";

import {
  markRowDeleted,
  patchDatasetRow,
  refetchConflict,
  type RowMutationRejection,
} from "../state/datasetRowsSlice";
import {
  canEmptyField,
  getEditorKind,
  isEmptyEditorValue,
  serializeEditorValue,
  toEditorRawValue,
} from "../hooks/useDatasetFieldEditor";
import { parseDatasetRowValidationError } from "../utils/parseDatasetRowValidationError";
import type { DatasetFieldResponse, RowResponseRow } from "../types/dataSource";
import type { AppDispatch } from "../../../store/store";
import type { DatasetRowsSourceState } from "../state/datasetRowsShared";
import type { ColumnDef } from "../../../shared/ui/DataGrid";
import { ROW_ID_KEY, cellKey, focusOutsideGrid, type ActiveCell } from "./datasetRowGridHelpers";
import type { useDatasetRowGridState } from "./useDatasetRowGridState";
import type { useDatasetRowGridDerived } from "./useDatasetRowGridDerived";

type GridState = ReturnType<typeof useDatasetRowGridState> &
  ReturnType<typeof useDatasetRowGridDerived>;

// The cell-editing handlers and column definitions of `DatasetRowGrid`, extracted verbatim from its body.
export function useDatasetRowGridEditing({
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
}: {
  dispatch: AppDispatch;
  sourceId: string;
  state: DatasetRowsSourceState | undefined;
  rows: RowResponseRow[];
  fields: DatasetFieldResponse[];
  fieldsByName: Map<string, DatasetFieldResponse>;
} & Pick<
  GridState,
  | "activeCell"
  | "setActiveCell"
  | "editingCell"
  | "editValue"
  | "setEditValue"
  | "cellErrors"
  | "setCellErrors"
  | "setBannerError"
  | "setConfirmDeleteRowId"
  | "editEndedRef"
  | "gridContainerRef"
  | "pendingFocusReturnRef"
  | "endEdit"
  | "cancelEdit"
  | "startEdit"
>) {
  const submitPatch = useCallback(
    (row: RowResponseRow, fieldIndex: number, value: unknown) => {
      const nextData = row.data.slice();
      nextData[fieldIndex] = value;
      dispatch(
        patchDatasetRow({ sourceId, rowId: row.id, updatedAt: row.updatedAt, data: nextData }),
      )
        .unwrap()
        .catch((rejected: RowMutationRejection | undefined) => {
          if (!rejected) return;
          if (rejected.notFound) {
            // skeptic-final-2.md CR-A: HEL-1078 D5 -- `RowMutationFailure.RowNotFound` -> 404,
            // a DIFFERENT case from a 409 stale-value conflict. The row is genuinely gone, so
            // there is nothing to re-fetch or retry against; record it synchronously.
            dispatch(markRowDeleted({ sourceId, rowId: row.id, action: "edit" }));
            return;
          }
          if (rejected.conflict) {
            // skeptic-final-1.md CR4: carry the user's ORIGINAL edit (which field, what value)
            // through to the conflict record so Retry can reapply exactly this edit on top of
            // the freshly re-fetched row, per design.md Decision 3.
            void dispatch(
              refetchConflict({
                sourceId,
                rowId: row.id,
                action: "edit",
                editedFieldIndex: fieldIndex,
                editedValue: value,
              }),
            );
            return;
          }
          // design.md Decision 3a: parse the 400 message into per-field errors where possible;
          // fall back to a grid-level banner for a row-length mismatch or an unparseable message
          // (tasks.md 5.9 — tracked, not silent, degradation).
          const parsed = parseDatasetRowValidationError(rejected.message);
          const attached = parsed.filter((p) => p.fieldName !== null);
          const unattached = parsed.filter((p) => p.fieldName === null);
          if (attached.length > 0) {
            setCellErrors((prev) => {
              const next = { ...prev };
              attached.forEach((p) => {
                next[cellKey(row.id, p.fieldName as string)] = p.message;
              });
              return next;
            });
          }
          if (unattached.length > 0 || attached.length === 0) {
            setBannerError(rejected.message);
          }
        });
    },
    [dispatch, sourceId, setBannerError, setCellErrors],
  );

  const commitEdit = useCallback(
    (rowId: string, columnKey: string, rawValue: string) => {
      if (editEndedRef.current) return; // 4.3a: already committed/cancelled once.
      endEdit();

      const field = fieldsByName.get(columnKey);
      const row = rows.find((r) => r.id === rowId);
      if (!field || !row) return;

      const fieldIndex = fields.findIndex((f) => f.name === columnKey);
      if (fieldIndex === -1) return;
      const kind = getEditorKind(field.type);
      const key = cellKey(rowId, columnKey);

      const previousRaw = toEditorRawValue(row.data[fieldIndex]);
      // 4.3b: unchanged value is a no-op — never raises "cannot be emptied" for a field whose
      // stored value already needs no submission.
      if (rawValue === previousRaw) return;

      if (isEmptyEditorValue(kind, rawValue)) {
        if (!canEmptyField(field)) {
          setCellErrors((prev) => ({
            ...prev,
            [key]: `${field.name} is required and has no default — it cannot be emptied.`,
          }));
          return;
        }
        setCellErrors((prev) => {
          const next = { ...prev };
          delete next[key];
          return next;
        });
        submitPatch(row, fieldIndex, null);
        return;
      }

      const serialized = serializeEditorValue(kind, rawValue);
      if (serialized === undefined) {
        setCellErrors((prev) => ({
          ...prev,
          [key]: `${field.name} must be a valid ${field.type}.`,
        }));
        return;
      }
      setCellErrors((prev) => {
        const next = { ...prev };
        delete next[key];
        return next;
      });
      submitPatch(row, fieldIndex, serialized);
    },
    [endEdit, fieldsByName, fields, rows, submitPatch, editEndedRef, setCellErrors],
  );

  // design.md Decision 0 ("Enter (while editing) commits and moves the active cell down one
  // row") — clamped at the last row of the current page, no wrap, no cross-page navigation
  // (matching the arrow-key boundary behavior).
  const moveActiveCellDown = useCallback(
    (rowId: string, columnKey: string) => {
      const idx = rows.findIndex((r) => r.id === rowId);
      if (idx === -1) return;
      const nextIdx = Math.min(rows.length - 1, idx + 1);
      setActiveCell({ rowId: rows[nextIdx].id, columnKey });
    },
    [rows, setActiveCell],
  );

  const currentPage = state?.cursorStack.length ?? 1;

  const columns: ColumnDef[] = useMemo(() => {
    return fields.map((field) => ({
      key: field.name,
      header: field.name,
      render: (row: Record<string, unknown>) => {
        const rowId = row[ROW_ID_KEY] as string;
        const isEditing = editingCell?.rowId === rowId && editingCell.columnKey === field.name;
        const error = cellErrors[cellKey(rowId, field.name)];
        const kind = getEditorKind(field.type);

        if (isEditing) {
          const commonProps = {
            autoFocus: true,
            onKeyDown: (e: ReactKeyboardEvent) => {
              if (e.key === "Escape") {
                e.preventDefault();
                pendingFocusReturnRef.current = true;
                cancelEdit();
              } else if (e.key === "Enter" && kind !== "textarea") {
                e.preventDefault();
                pendingFocusReturnRef.current = true;
                commitEdit(rowId, field.name, editValue);
                moveActiveCellDown(rowId, field.name);
              } else if (e.key === "Tab") {
                // tasks.md 4.2a / design.md Decision 0: the active cell's enclosing `<td>`
                // unconditionally keeps `tabIndex={0}` during edit mode (`DataGrid` has no
                // edit-mode concept), so the browser's OWN Tab traversal from inside this editor
                // would land back on that same `<td>`, not outside the grid. Commit first, then
                // resolve and focus the real next/previous focusable element ourselves —
                // `preventDefault()` only once a target is actually found, so a genuinely absent
                // target (4.3b: Tab from the grid's last focusable page element) falls back to
                // the browser's own default traversal instead of doing nothing.
                commitEdit(rowId, field.name, editValue);
                const container = gridContainerRef.current;
                if (container && focusOutsideGrid(container, e.shiftKey ? "backward" : "forward")) {
                  e.preventDefault();
                }
              }
            },
            onBlur: () => commitEdit(rowId, field.name, editValue),
          };

          if (kind === "checkbox") {
            return (
              <input
                type="checkbox"
                checked={editValue === "true"}
                onChange={(e) => setEditValue(String(e.target.checked))}
                {...commonProps}
              />
            );
          }
          if (kind === "textarea") {
            return (
              <textarea
                className="dataset-row-grid__editor"
                value={editValue}
                onChange={(e) => setEditValue(e.target.value)}
                {...commonProps}
              />
            );
          }
          return (
            <input
              type={kind === "number" ? "number" : kind === "datetime" ? "datetime-local" : "text"}
              className="dataset-row-grid__editor"
              value={editValue}
              onChange={(e) => setEditValue(e.target.value)}
              {...commonProps}
            />
          );
        }

        const value = row[field.name];
        // design.md Decision 4 (amended, skeptic-final-1.md CR6): edits, delete, and add-row are
        // ALL pessimistic -- this is the visible, testable evidence of that: the cell whose row
        // has an in-flight patch renders a "Saving…" indicator rather than silently changing
        // once the server responds.
        const isPending = Boolean(state?.pending[rowId]);
        return (
          <div
            className="dataset-row-grid__cell"
            onClick={() => setActiveCell({ rowId, columnKey: field.name })}
          >
            <span>{value == null ? "—" : String(value)}</span>
            {isPending && <span className="dataset-row-grid__cell-pending">Saving…</span>}
            {error && (
              <span className="dataset-row-grid__cell-error" role="alert" aria-live="assertive">
                {error}
              </span>
            )}
          </div>
        );
      },
    }));
  }, [
    fields,
    editingCell,
    editValue,
    cellErrors,
    cancelEdit,
    commitEdit,
    moveActiveCellDown,
    state?.pending,
    gridContainerRef,
    pendingFocusReturnRef,
    setActiveCell,
    setEditValue,
  ]);

  const handleActiveCellChange = useCallback(
    (next: ActiveCell | null) => {
      setActiveCell(next);
    },
    [setActiveCell],
  );

  const handleGridKeyDown = useCallback(
    (e: ReactKeyboardEvent) => {
      if (!activeCell || editingCell) return;
      const field = fieldsByName.get(activeCell.columnKey);
      const row = rows.find((r) => r.id === activeCell.rowId);
      if (!field || !row) return;

      if (e.key === "Enter" || e.key === "F2") {
        if (getEditorKind(field.type) === "readonly") return;
        e.preventDefault();
        const fieldIndex = fields.findIndex((f) => f.name === field.name);
        const initial =
          getEditorKind(field.type) === "checkbox"
            ? String(Boolean(row.data[fieldIndex]))
            : toEditorRawValue(row.data[fieldIndex]);
        startEdit(activeCell.rowId, activeCell.columnKey, initial);
      } else if (e.key === "Delete" || e.key === "Backspace") {
        e.preventDefault();
        setConfirmDeleteRowId(activeCell.rowId);
      }
    },
    [activeCell, editingCell, fieldsByName, fields, rows, startEdit, setConfirmDeleteRowId],
  );

  return { currentPage, columns, handleActiveCellChange, handleGridKeyDown };
}
