import { createAsyncThunk, type ActionReducerMapBuilder } from "@reduxjs/toolkit";
import type { Output } from "../types/output";

import { listAllOutputs } from "../services/outputService";
import { extractErrorMessage, type OutputsState } from "./outputsState";

/** HEL-503 design.md D3, task 2.1 — REUSES `listAllOutputs()` (`outputService.ts`), which already loops until `total` is
 *  exhausted. Do NOT replace this with a single-page `httpClient.get("/api/outputs")` call: the endpoint is paginated
 *  (`Page.Default.limit = 200`, `Page.MaxLimit = 500`), and a single-page read would silently truncate the index. No
 *  `condition` guard here (design.md D2/task 2.2): the palette-open effect reads `allStatus` itself before dispatching. */
export const fetchAllOutputs = createAsyncThunk<Output[], void, { rejectValue: string }>(
  "outputs/fetchAllOutputs",
  async (_, { rejectWithValue }) => {
    try {
      return await listAllOutputs();
    } catch (err) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load outputs."));
    }
  },
);

/** HEL-2043 (skeptic-final-3 CR1): the all-Outputs list read AGAIN after an apply or an Undo, when it has been loaded or is
 *  loading. Unlike `fetchAllOutputs` it never flips `allStatus` to "loading" while a list is shown (a card or the palette
 *  would flash "Loading…"), and a failed re-read keeps the list it has. */
export const refreshAllOutputs = createAsyncThunk<Output[], void, { rejectValue: string }>(
  "outputs/refreshAllOutputs",
  async (_, { rejectWithValue }) => {
    try {
      return await listAllOutputs();
    } catch (err) {
      return rejectWithValue(extractErrorMessage(err, "Failed to load outputs."));
    }
  },
);

/** True when a newer read has started since this one (no read registered at all: a preloaded or reset state, nothing to compare). */
const isSuperseded = (state: OutputsState, requestId: string) =>
  state.allRequestId !== null && state.allRequestId !== requestId;

type Builder = ActionReducerMapBuilder<OutputsState>;

/** Only the NEWEST read (of either thunk) may write: an older answer landing late never wins (`allRequestId`). */
export function addAllOutputsCases(builder: Builder): void {
  builder
    .addCase(fetchAllOutputs.pending, (state, action) => {
      state.allStatus = "loading";
      state.allError = null;
      state.allRequestId = action.meta.requestId;
    })
    .addCase(fetchAllOutputs.fulfilled, (state, action) => {
      if (isSuperseded(state, action.meta.requestId)) return;
      state.allItems = action.payload;
      state.allStatus = "succeeded";
    })
    .addCase(fetchAllOutputs.rejected, (state, action) => {
      if (isSuperseded(state, action.meta.requestId)) return;
      state.allStatus = "failed";
      state.allError = action.payload ?? "Failed to load outputs.";
    })
    .addCase(refreshAllOutputs.pending, (state, action) => {
      state.allRequestId = action.meta.requestId;
    })
    .addCase(refreshAllOutputs.fulfilled, (state, action) => {
      if (isSuperseded(state, action.meta.requestId)) return;
      state.allItems = action.payload;
      state.allStatus = "succeeded";
      state.allError = null;
    })
    .addCase(refreshAllOutputs.rejected, (state, action) => {
      if (isSuperseded(state, action.meta.requestId)) return;
      // A list that was never shown (the load it replaced was still running) is failed; one on screen is kept.
      if (state.allStatus === "loading") {
        state.allStatus = "failed";
        state.allError = action.payload ?? "Failed to load outputs.";
      }
    });
}
