import { useCallback, useEffect, useMemo } from "react";

import type { DatasetFieldResponse, RowResponseRow } from "../types/dataSource";
import { ROW_ID_KEY } from "./datasetRowGridHelpers";
import type { useDatasetRowGridState } from "./useDatasetRowGridState";

type GridState = ReturnType<typeof useDatasetRowGridState>;

// The focus effects, grid rows and edit lifecycle callbacks of `DatasetRowGrid`, extracted verbatim from its body.
export function useDatasetRowGridDerived({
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
}: { rows: RowResponseRow[]; fields: DatasetFieldResponse[] } & Pick<
  GridState,
  | "setActiveCell"
  | "editingCell"
  | "setEditingCell"
  | "setEditValue"
  | "confirmDeleteRowId"
  | "isAddingRow"
  | "editEndedRef"
  | "gridContainerRef"
  | "pendingFocusReturnRef"
  | "prevEditingCellRef"
  | "confirmContainerRef"
  | "draftContainerRef"
>) {
  // HEL-1080 skeptic-final-1.md CR1: `activeCell` starting `null` (and staying `null` forever,
  // since nothing ever defaulted it) meant NO cell ever carried `tabIndex=0` — Tab from the
  // toolbar skipped the grid entirely. Defaults to the first row's first column once rows/fields
  // load, and RE-defaults whenever the currently active row or column disappears (e.g. Prev/Next
  // loaded a different page, or the active row was deleted) — never leaves `activeCell` pointing
  // at something no longer rendered.
  useEffect(() => {
    if (rows.length === 0 || fields.length === 0) {
      setActiveCell(null);
      return;
    }
    setActiveCell((prev) => {
      if (prev) {
        const rowStillExists = rows.some((r) => r.id === prev.rowId);
        const colStillExists = fields.some((f) => f.name === prev.columnKey);
        if (rowStillExists && colStillExists) return prev;
      }
      return { rowId: rows[0].id, columnKey: fields[0].name };
    });
  }, [rows, fields, setActiveCell]);

  const gridRows = useMemo(
    () =>
      rows.map((row) => {
        const record: Record<string, unknown> = { [ROW_ID_KEY]: row.id };
        fields.forEach((field, i) => {
          record[field.name] = row.data[i];
        });
        return record;
      }),
    [rows, fields],
  );

  const endEdit = useCallback(() => {
    editEndedRef.current = true;
    setEditingCell(null);
  }, [editEndedRef, setEditingCell]);

  const cancelEdit = useCallback(() => {
    if (editEndedRef.current) return; // Escape never commits, and never double-fires either.
    endEdit();
  }, [endEdit, editEndedRef]);

  const startEdit = useCallback(
    (rowId: string, columnKey: string, initial: string) => {
      editEndedRef.current = false;
      setEditingCell({ rowId, columnKey });
      setEditValue(initial);
    },
    [editEndedRef, setEditValue, setEditingCell],
  );

  // HEL-1080 skeptic-final-1.md CR3: returns real DOM focus to the active cell once the editor
  // unmounts (see `pendingFocusReturnRef`'s own doc comment for exactly which paths set the flag).
  useEffect(() => {
    if (prevEditingCellRef.current !== null && editingCell === null) {
      if (pendingFocusReturnRef.current) {
        pendingFocusReturnRef.current = false;
        const td = gridContainerRef.current?.querySelector<HTMLElement>('td[tabindex="0"]');
        td?.focus();
      }
    }
    prevEditingCellRef.current = editingCell;
  }, [editingCell, gridContainerRef, pendingFocusReturnRef, prevEditingCellRef]);

  // skeptic-final-2.md CR-D: the shared "return focus to the grid" primitive for every OTHER
  // focus-loss path this cycle names (delete-confirm/-cancel, conflict retry/discard/delete-
  // anyway) -- deferred one frame so it runs AFTER the triggering element (a `ConfirmInline`
  // button, a conflict banner button) has already unmounted and the grid has re-rendered with
  // its current `activeCell`.
  const focusActiveCell = useCallback(() => {
    requestAnimationFrame(() => {
      const td = gridContainerRef.current?.querySelector<HTMLElement>('td[tabindex="0"]');
      td?.focus();
    });
  }, [gridContainerRef]);

  // skeptic-final-2.md CR-D: autofocus the delete-confirm's Cancel button the moment it appears
  // -- `ConfirmInline` itself takes no `autoFocus` prop (a shared primitive with other
  // consumers), so this is scoped locally via the wrapping container's ref.
  useEffect(() => {
    if (!confirmDeleteRowId) return;
    confirmContainerRef.current
      ?.querySelector<HTMLElement>(".ui-confirm-inline__cancel-btn")
      ?.focus();
  }, [confirmDeleteRowId, confirmContainerRef]);

  // skeptic-final-3.md CR-H: autofocus the draft form's first editable field the moment it opens
  // -- previously nothing moved focus into the form at all (Enter on "Add row" left focus on
  // `<body>` once the button itself became disabled), so a keyboard/screen-reader user had no
  // indication the "New row" group had opened, and the next Tab landed on Refresh instead.
  useEffect(() => {
    if (!isAddingRow) return;
    draftContainerRef.current?.querySelector<HTMLElement>("input, textarea")?.focus();
  }, [isAddingRow, draftContainerRef]);

  return { gridRows, endEdit, cancelEdit, startEdit, focusActiveCell };
}
