import { createAsyncThunk, createSlice, type PayloadAction } from "@reduxjs/toolkit";

import { appendSourceRows } from "../services/dataSourceService";
import { dispatchIfSameSession, getSessionEpoch } from "../../../shared/session/sessionEpoch";
import {
  DATASET_GRID_PAGE_SIZE,
  extractErrorMessage,
  type DatasetRowConflict,
  type DatasetRowsSourceState,
  type DatasetRowsState,
} from "./datasetRowsShared";
import {
  deleteDatasetRow,
  fetchDatasetRowsPage,
  fetchDatasetSchemaThunk,
  patchDatasetRow,
  refetchConflict,
  type RowMutationRejection,
} from "./datasetRowsThunks";

export { DATASET_GRID_PAGE_SIZE, type DatasetRowConflict };
export {
  deleteDatasetRow,
  fetchDatasetRowsPage,
  fetchDatasetSchemaThunk,
  patchDatasetRow,
  refetchConflict,
  type RowMutationRejection,
};

const initialState: DatasetRowsState = { bySource: {} };

function emptySourceState(): DatasetRowsSourceState {
  return {
    schema: null,
    schemaStatus: "idle",
    rows: [],
    total: 0,
    nextCursor: undefined,
    cursorStack: [undefined],
    rowsStatus: "idle",
    error: null,
    pending: {},
    conflicts: {},
  };
}

/** Lazily creates a source's state slice on first access -- every reducer branch below (not just
 *  `.pending`) uses this, since a `.fulfilled`/`.rejected` can legitimately be the first action
 *  a given `sourceId` sees under a test dispatching actions directly (real usage always sees
 *  `.pending` first, but this keeps the reducer robust either way). */
function ensureSource(state: DatasetRowsState, sourceId: string): DatasetRowsSourceState {
  return state.bySource[sourceId] ?? (state.bySource[sourceId] = emptySourceState());
}

export const appendDatasetRow = createAsyncThunk<
  { sourceId: string },
  { sourceId: string; data: unknown[] },
  { rejectValue: { sourceId: string; message: string } }
>("datasetRows/appendRow", async ({ sourceId, data }, { rejectWithValue, dispatch }) => {
  try {
    const startEpoch = getSessionEpoch();
    await appendSourceRows(sourceId, [data]);
    // design.md Decision 0a / tasks.md 3.6: page forward to the last page so the user sees the
    // row they just added, following `nextCursor` until it's absent -- skeptic-final-2.md CR-C:
    // the stack is reset first (an append can shift page boundaries for every page after the
    // first) and each followed cursor is pushed, so `cursorStack.length` (the page label) and
    // Prev/Next's enabled state stay consistent with the page actually being shown.
    dispatch(resetCursorStack({ sourceId }));
    let cursor: number | undefined;
    for (;;) {
      const result = await dispatch(fetchDatasetRowsPage({ sourceId, cursor })).unwrap();
      if (result.page.nextCursor === undefined) break;
      cursor = result.page.nextCursor;
      dispatchIfSameSession(dispatch, startEpoch, pushCursorStack({ sourceId, cursor }));
    }
    return { sourceId };
  } catch (err) {
    return rejectWithValue({
      sourceId,
      message: extractErrorMessage(err, "Failed to add the row."),
    });
  }
});

const datasetRowsSlice = createSlice({
  name: "datasetRows",
  initialState,
  reducers: {
    /** Refresh (design.md Decision 8) resets to the pager's own current page -- callers dispatch
     *  `fetchDatasetRowsPage`/`fetchDatasetSchemaThunk` themselves using the current cursor; this
     *  action only clears a stale error/conflict banner. */
    clearConflict(state, action: PayloadAction<{ sourceId: string; rowId: string }>) {
      const src = state.bySource[action.payload.sourceId];
      if (src) delete src.conflicts[action.payload.rowId];
    },
    clearRowsError(state, action: PayloadAction<{ sourceId: string }>) {
      const src = state.bySource[action.payload.sourceId];
      if (src) src.error = null;
    },
    /** skeptic-final-2.md CR-A: a `404` on edit/delete means the row is genuinely GONE (HEL-1078
     *  D5: `RowMutationFailure.RowNotFound` -> `ServiceError.NotFound`) -- there is no "current
     *  value" to re-fetch and nothing to retry against, unlike a `409` stale-value conflict. This
     *  records the SAME `deleted: true` conflict shape `refetchConflict.fulfilled`'s absent-row
     *  branch already uses (so the existing "already deleted / Discard" UI renders unchanged),
     *  but synchronously -- no re-fetch is needed since the 404 itself is already conclusive. */
    markRowDeleted(
      state,
      action: PayloadAction<{ sourceId: string; rowId: string; action: "edit" | "delete" }>,
    ) {
      const src = ensureSource(state, action.payload.sourceId);
      src.conflicts[action.payload.rowId] = {
        rowId: action.payload.rowId,
        current: null,
        deleted: true,
        action: action.payload.action,
      };
      src.rows = src.rows.filter((r) => r.id !== action.payload.rowId);
      src.total = Math.max(0, src.total - 1);
    },
    /** Prev/Next pager navigation. `direction: "prev"` pops the stack; `"next"` pushes
     *  `nextCursor` (design.md Decision 0a) -- the caller dispatches `fetchDatasetRowsPage` with
     *  the resulting cursor separately; this only maintains the stack itself. */
    popCursorStack(state, action: PayloadAction<{ sourceId: string }>) {
      const src = state.bySource[action.payload.sourceId];
      if (src && src.cursorStack.length > 1) src.cursorStack.pop();
    },
    pushCursorStack(state, action: PayloadAction<{ sourceId: string; cursor: number }>) {
      ensureSource(state, action.payload.sourceId).cursorStack.push(action.payload.cursor);
    },
    /** skeptic-final-2.md CR-C: `appendDatasetRow` calls this before re-paging to the last page --
     *  an append can shift what "page N" even means for every page after the first, so the OLD
     *  stack must be discarded (back to just the first page's absent cursor) before rebuilding it
     *  from the fresh set of `nextCursor`s actually followed. */
    resetCursorStack(state, action: PayloadAction<{ sourceId: string }>) {
      ensureSource(state, action.payload.sourceId).cursorStack = [undefined];
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchDatasetSchemaThunk.pending, (state, action) => {
        ensureSource(state, action.meta.arg.sourceId).schemaStatus = "loading";
      })
      .addCase(fetchDatasetSchemaThunk.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        src.schema = action.payload.schema;
        src.schemaStatus = "succeeded";
      })
      .addCase(fetchDatasetSchemaThunk.rejected, (state, action) => {
        ensureSource(state, action.meta.arg.sourceId).schemaStatus = "failed";
      })
      .addCase(fetchDatasetRowsPage.pending, (state, action) => {
        ensureSource(state, action.meta.arg.sourceId).rowsStatus = "loading";
      })
      .addCase(fetchDatasetRowsPage.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        src.rows = action.payload.page.rows;
        src.total = action.payload.page.total;
        src.nextCursor = action.payload.page.nextCursor;
        src.rowsStatus = "succeeded";
        src.error = null;
      })
      .addCase(fetchDatasetRowsPage.rejected, (state, action) => {
        const src = ensureSource(state, action.meta.arg.sourceId);
        src.rowsStatus = "failed";
        src.error = extractErrorMessage(action.error, "Failed to load rows.");
      })
      .addCase(patchDatasetRow.pending, (state, action) => {
        ensureSource(state, action.meta.arg.sourceId).pending[action.meta.arg.rowId] = true;
      })
      .addCase(patchDatasetRow.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        delete src.pending[action.payload.row.id];
        delete src.conflicts[action.payload.row.id];
        const idx = src.rows.findIndex((r) => r.id === action.payload.row.id);
        if (idx !== -1) src.rows[idx] = action.payload.row;
      })
      .addCase(patchDatasetRow.rejected, (state, action) => {
        const payload = action.payload;
        if (!payload) return;
        const src = ensureSource(state, payload.sourceId);
        delete src.pending[payload.rowId];
        if (!payload.conflict && !payload.notFound) src.error = payload.message;
      })
      .addCase(deleteDatasetRow.pending, (state, action) => {
        ensureSource(state, action.meta.arg.sourceId).pending[action.meta.arg.rowId] = true;
      })
      .addCase(deleteDatasetRow.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        delete src.pending[action.payload.rowId];
        delete src.conflicts[action.payload.rowId];
        src.rows = src.rows.filter((r) => r.id !== action.payload.rowId);
        src.total = Math.max(0, src.total - 1);
      })
      .addCase(deleteDatasetRow.rejected, (state, action) => {
        const payload = action.payload;
        if (!payload) return;
        const src = ensureSource(state, payload.sourceId);
        delete src.pending[payload.rowId];
        if (!payload.conflict && !payload.notFound) src.error = payload.message;
      })
      .addCase(appendDatasetRow.rejected, (state, action) => {
        const payload = action.payload;
        if (!payload) return;
        ensureSource(state, payload.sourceId).error = payload.message;
      })
      .addCase(refetchConflict.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        src.conflicts[action.payload.rowId] = {
          rowId: action.payload.rowId,
          current: action.payload.current,
          deleted: action.payload.current === null,
          action: action.payload.action,
          editedFieldIndex: action.payload.editedFieldIndex,
          editedValue: action.payload.editedValue,
        };
        // skeptic-final-1.md CR4: write the freshly re-fetched row straight into `rows` so the
        // grid displays the CURRENT server value (not the stale one that produced the 409), and
        // so a Retry's precondition (`current.updatedAt`) matches what's actually rendered --
        // without this, a retry would keep re-conflicting against the same stale `updatedAt`.
        if (action.payload.current) {
          const idx = src.rows.findIndex((r) => r.id === action.payload.rowId);
          if (idx !== -1) src.rows[idx] = action.payload.current;
        } else {
          // Concurrently deleted -- nothing left to show or retry against; remove it outright
          // rather than leaving a phantom row the user could still try to act on.
          src.rows = src.rows.filter((r) => r.id !== action.payload.rowId);
          src.total = Math.max(0, src.total - 1);
        }
      });
  },
});

export const {
  clearConflict,
  clearRowsError,
  markRowDeleted,
  popCursorStack,
  pushCursorStack,
  resetCursorStack,
} = datasetRowsSlice.actions;
export const datasetRowsReducer = datasetRowsSlice.reducer;
export type { DatasetRowsSourceState };
