import { createAsyncThunk } from "@reduxjs/toolkit";
import { isAxiosError } from "axios";

import { classifyRequestError } from "../../../services/classifyRequestError";
import {
  deleteSourceRow,
  fetchDatasetSchema,
  fetchSourceRows,
  patchSourceRow,
} from "../services/dataSourceService";
import type { DatasetSchemaResponse, RowListResponse, RowResponseRow } from "../types/dataSource";
import {
  DATASET_GRID_PAGE_SIZE,
  extractErrorMessage,
  type DatasetLoadError,
  type DatasetRowsState,
} from "./datasetRowsShared";

/** HEL-2286: classified here, while the HTTP status is still known. A 5xx message adds nothing, so it is dropped. */
function toLoadError(
  err: unknown,
  during: DatasetLoadError["during"],
  rowId?: string,
): DatasetLoadError {
  const { message, kind } = classifyRequestError(err, "");
  const status = isAxiosError(err) ? (err.response?.status ?? 0) : 0;
  const reason = status >= 400 && status < 500 && message ? message : null;
  return { kind, reason, during, ...(rowId !== undefined ? { rowId } : {}) };
}

export const fetchDatasetSchemaThunk = createAsyncThunk<
  { sourceId: string; schema: DatasetSchemaResponse },
  { sourceId: string },
  { rejectValue: DatasetLoadError }
>("datasetRows/fetchSchema", async ({ sourceId }, { rejectWithValue }) => {
  try {
    const schema = await fetchDatasetSchema(sourceId);
    return { sourceId, schema };
  } catch (err) {
    return rejectWithValue(toLoadError(err, "load"));
  }
});

export const fetchDatasetRowsPage = createAsyncThunk<
  { sourceId: string; page: RowListResponse; cursor: number | undefined },
  { sourceId: string; cursor?: number; during?: DatasetLoadError["during"] },
  { rejectValue: DatasetLoadError }
>("datasetRows/fetchRowsPage", async ({ sourceId, cursor, during }, { rejectWithValue }) => {
  try {
    const page = await fetchSourceRows(sourceId, { cursor, limit: DATASET_GRID_PAGE_SIZE });
    return { sourceId, page, cursor };
  } catch (err) {
    return rejectWithValue(toLoadError(err, during ?? "load"));
  }
});

/** skeptic-final-2.md CR-A: `patchRow`/`deleteRow` (`DataSourceService.scala`) map
 *  `RowMutationFailure.RowNotFound` to `ServiceError.NotFound` -> HTTP `404` -- a DIFFERENT case
 *  from `RowMutationFailure.StalePrecondition` -> `ServiceError.Conflict` -> `409`. A row deleted
 *  by someone else after the grid loaded it is genuinely GONE (404), not merely changed (409) --
 *  these must never be conflated, since 404 has no "current value" to show and no retry target. */
export interface RowMutationRejection {
  sourceId: string;
  rowId: string;
  conflict?: true;
  notFound?: true;
  /** skeptic-final-3.md now-required: a 404 on the ROW is "row already deleted" (discard-only,
   *  the existing recovery UI); a 404 on the SOURCE itself (`RowMutationFailure.SourceNotFound`
   *  -> `ServiceError.NotFound("Data source not found")`, same HTTP status, a DIFFERENT message)
   *  means the whole source is gone -- a different, more severe condition that "this row was
   *  deleted" would misrepresent. Both are 404 at the HTTP layer; only the response MESSAGE
   *  distinguishes them, since `DataSourceService.scala`'s `patchRow`/`deleteRow` map
   *  `SourceNotFound`/`RowNotFound` to the same status with different text. */
  sourceNotFound?: true;
  message: string;
}

function classifyRowMutationError(err: unknown): {
  conflict?: true;
  notFound?: true;
  sourceNotFound?: true;
} {
  if (!isAxiosError(err)) return {};
  if (err.response?.status === 409) return { conflict: true };
  if (err.response?.status === 404) {
    const message = (err.response?.data as { message?: string } | undefined)?.message;
    if (message === "Data source not found") return { sourceNotFound: true };
    return { notFound: true };
  }
  return {};
}

export const patchDatasetRow = createAsyncThunk<
  { sourceId: string; row: RowResponseRow },
  { sourceId: string; rowId: string; updatedAt: string; data: unknown[] },
  { rejectValue: RowMutationRejection }
>("datasetRows/patchRow", async ({ sourceId, rowId, updatedAt, data }, { rejectWithValue }) => {
  try {
    const resp = await patchSourceRow(sourceId, rowId, updatedAt, data);
    return { sourceId, row: resp.row };
  } catch (err) {
    return rejectWithValue({
      sourceId,
      rowId,
      ...classifyRowMutationError(err),
      message: extractErrorMessage(err, "Failed to save the edit."),
    });
  }
});

export const deleteDatasetRow = createAsyncThunk<
  { sourceId: string; rowId: string },
  { sourceId: string; rowId: string; updatedAt: string },
  { rejectValue: RowMutationRejection }
>("datasetRows/deleteRow", async ({ sourceId, rowId, updatedAt }, { rejectWithValue }) => {
  try {
    await deleteSourceRow(sourceId, rowId, updatedAt);
    return { sourceId, rowId };
  } catch (err) {
    return rejectWithValue({
      sourceId,
      rowId,
      ...classifyRowMutationError(err),
      message: extractErrorMessage(err, "Failed to delete the row."),
    });
  }
});

/** Re-fetches the row's current page (design.md Decision 3) after a 409, locates the row by id,
 *  and records the conflict -- present with its current data (retry target), or absent (deleted
 *  concurrently, discard-only). Always re-fetches using the CURRENT top of `cursorStack`, not
 *  page 1, so the user lands back where they were. */
export const refetchConflict = createAsyncThunk<
  {
    sourceId: string;
    rowId: string;
    action: "edit" | "delete";
    current: RowResponseRow | null;
    editedFieldIndex?: number;
    editedValue?: unknown;
  },
  {
    sourceId: string;
    rowId: string;
    action: "edit" | "delete";
    editedFieldIndex?: number;
    editedValue?: unknown;
  },
  { state: { datasetRows: DatasetRowsState }; rejectValue: DatasetLoadError }
>(
  "datasetRows/refetchConflict",
  async (
    { sourceId, rowId, action, editedFieldIndex, editedValue },
    { getState, rejectWithValue },
  ) => {
    const state = getState().datasetRows.bySource[sourceId];
    const cursor = state?.cursorStack[state.cursorStack.length - 1];
    try {
      const page = await fetchSourceRows(sourceId, { cursor, limit: DATASET_GRID_PAGE_SIZE });
      const current = page.rows.find((r) => r.id === rowId) ?? null;
      return { sourceId, rowId, action, current, editedFieldIndex, editedValue };
    } catch (err) {
      return rejectWithValue(toLoadError(err, "after-conflict", rowId));
    }
  },
);
