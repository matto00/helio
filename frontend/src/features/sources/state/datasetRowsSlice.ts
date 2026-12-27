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
    schemaError: null,
    rows: [],
    rowsLoaded: false,
    rowsError: null,
    total: 0,
    totalStale: false,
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

/** A request is the latest one unless a newer request's `pending` has replaced its id. */
function isLatest(latestId: string | undefined, requestId: string): boolean {
  return latestId === undefined || latestId === requestId;
}

/** HEL-2286: a row that has now been read or changed ends the "current value couldn't be loaded" error about it. */
function clearConflictLoadError(src: DatasetRowsSourceState, rowId: string): void {
  if (src.rowsError?.during === "after-conflict" && src.rowsError.rowId === rowId) {
    src.rowsError = null;
  }
}

export const appendDatasetRow = createAsyncThunk<
  { sourceId: string },
  { sourceId: string; data: unknown[] },
  { rejectValue: { sourceId: string; message: string } }
>("datasetRows/appendRow", async ({ sourceId, data }, { rejectWithValue, dispatch }) => {
  const startEpoch = getSessionEpoch();
  try {
    await appendSourceRows(sourceId, [data]);
  } catch (err) {
    return rejectWithValue({
      sourceId,
      message: extractErrorMessage(err, "Failed to add the row."),
    });
  }
  dispatchIfSameSession(dispatch, startEpoch, rowAppended({ sourceId }));
  // design.md Decision 0a / tasks.md 3.6: page forward to the last page so the user sees the row they just added,
  // following `nextCursor` until it's absent. Page one's arrival resets the stack and each later cursor is pushed only
  // once its page arrived, so the page label and Prev/Next match the rows on screen. HEL-2286: the row is saved by now,
  // so a failed reload does not reject this thunk; the reload's own rejection records it (`after-add`).
  try {
    const during = "after-add" as const;
    let result = await dispatch(fetchDatasetRowsPage({ sourceId, during })).unwrap();
    while (result.page.nextCursor !== undefined) {
      const cursor = result.page.nextCursor;
      result = await dispatch(fetchDatasetRowsPage({ sourceId, cursor, during })).unwrap();
      dispatchIfSameSession(dispatch, startEpoch, pushCursorStack({ sourceId, cursor }));
    }
  } catch {
    // Recorded by `fetchDatasetRowsPage.rejected`.
  }
  return { sourceId };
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
      clearConflictLoadError(src, action.payload.rowId);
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
    /** HEL-2286: the server saved a row; only the latest page request's answer makes `total` current again. */
    rowAppended(state, action: PayloadAction<{ sourceId: string }>) {
      ensureSource(state, action.payload.sourceId).totalStale = true;
    },
  },
  extraReducers: (builder) => {
    builder
      .addCase(fetchDatasetSchemaThunk.pending, (state, action) => {
        const src = ensureSource(state, action.meta.arg.sourceId);
        src.schemaStatus = "loading";
        src.schemaRequestId = action.meta.requestId;
      })
      .addCase(fetchDatasetSchemaThunk.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        src.schema = action.payload.schema;
        if (!isLatest(src.schemaRequestId, action.meta.requestId)) return;
        src.schemaStatus = "succeeded";
        src.schemaError = null;
      })
      .addCase(fetchDatasetSchemaThunk.rejected, (state, action) => {
        const src = ensureSource(state, action.meta.arg.sourceId);
        if (!isLatest(src.schemaRequestId, action.meta.requestId)) return;
        src.schemaStatus = "failed";
        src.schemaError = action.payload ?? { kind: "error", reason: null, during: "load" };
      })
      .addCase(fetchDatasetRowsPage.pending, (state, action) => {
        const src = ensureSource(state, action.meta.arg.sourceId);
        src.rowsStatus = "loading";
        src.rowsRequestId = action.meta.requestId;
      })
      .addCase(fetchDatasetRowsPage.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        src.rows = action.payload.page.rows;
        src.total = action.payload.page.total;
        src.nextCursor = action.payload.page.nextCursor;
        src.rowsLoaded = true;
        // Page one resets the pager in the same step as its rows, so the label never outlives the page it names.
        if (action.payload.cursor === undefined) src.cursorStack = [undefined];
        if (!isLatest(src.rowsRequestId, action.meta.requestId)) return;
        src.rowsStatus = "succeeded";
        src.totalStale = false;
        src.rowsError = null;
        src.error = null;
      })
      .addCase(fetchDatasetRowsPage.rejected, (state, action) => {
        const src = ensureSource(state, action.meta.arg.sourceId);
        if (!isLatest(src.rowsRequestId, action.meta.requestId)) return;
        src.rowsStatus = "failed";
        src.rowsError = action.payload ?? { kind: "error", reason: null, during: "load" };
      })
      .addCase(patchDatasetRow.pending, (state, action) => {
        ensureSource(state, action.meta.arg.sourceId).pending[action.meta.arg.rowId] = true;
      })
      .addCase(patchDatasetRow.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        delete src.pending[action.payload.row.id];
        delete src.conflicts[action.payload.row.id];
        clearConflictLoadError(src, action.payload.row.id);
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
        clearConflictLoadError(src, action.payload.rowId);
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
      .addCase(refetchConflict.rejected, (state, action) => {
        // Not a page request: it sets no status and supersedes none, so its failure is always recorded.
        if (action.payload) {
          ensureSource(state, action.meta.arg.sourceId).rowsError = action.payload;
        }
      })
      .addCase(refetchConflict.fulfilled, (state, action) => {
        const src = ensureSource(state, action.payload.sourceId);
        clearConflictLoadError(src, action.payload.rowId);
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
  rowAppended,
} = datasetRowsSlice.actions;
export const datasetRowsReducer = datasetRowsSlice.reducer;
export type { DatasetRowsSourceState };
