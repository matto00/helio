import type { ActionReducerMapBuilder } from "@reduxjs/toolkit";

import {
  createPipeline,
  deletePipeline,
  fetchPipelines,
  refreshPipelineList,
} from "./pipelinesThunks";
import type { PipelinesState } from "./pipelinesState";

/**
 * HEL-2094 D2 -- the reducers of the command palette's per-open list read. None of them writes `status`, `error` or
 * `errorKind`. Only the CURRENT read (`paletteReadId`) lands; a create or delete that reducers applied while it was
 * pending is reconciled into the landing payload so the read never undoes it.
 */
export function addPaletteReadCases(builder: ActionReducerMapBuilder<PipelinesState>) {
  builder
    .addCase(refreshPipelineList.pending, (state, action) => {
      state.paletteReadId = action.meta.requestId;
      state.paletteReadFresh = false;
      state.paletteReadPending = true;
      state.createdDuringRead = [];
      state.deletedDuringRead = [];
      state.listReadSeq += 1;
      state.paletteReadSeq = state.listReadSeq;
    })
    .addCase(refreshPipelineList.fulfilled, (state, action) => {
      if (state.paletteReadId !== action.meta.requestId) return;
      const created = new Set(state.createdDuringRead);
      const deleted = new Set(state.deletedDuringRead);
      const payloadIds = new Set(action.payload.map((p) => p.id));
      const keptCreated = state.items.filter((p) => created.has(p.id) && !payloadIds.has(p.id));
      state.items = [...action.payload.filter((p) => !deleted.has(p.id)), ...keptCreated];
      state.paletteReadFresh = true;
      state.paletteReadPending = false;
      state.createdDuringRead = [];
      state.deletedDuringRead = [];
    })
    .addCase(refreshPipelineList.rejected, (state, action) => {
      if (state.paletteReadId !== action.meta.requestId) return;
      state.paletteReadFresh = false;
      state.paletteReadPending = false;
      state.createdDuringRead = [];
      state.deletedDuringRead = [];
    })
    // The four below react to actions the main slice already has a case for, so they are matchers (which run after the
    // cases): a builder refuses a second `addCase` for one action type.
    .addMatcher(fetchPipelines.pending.match, (state) => {
      state.listReadSeq += 1;
      state.fetchReadSeq = state.listReadSeq;
    })
    .addMatcher(fetchPipelines.fulfilled.match, (state) => {
      // A list read issued BEFORE the palette's read and landing after it is older than what the palette showed: it
      // must not revive a shared row. One issued after is newer, so freshness stands.
      if (state.fetchReadSeq < state.paletteReadSeq) state.paletteReadFresh = false;
    })
    .addMatcher(createPipeline.fulfilled.match, (state, action) => {
      if (state.paletteReadPending) state.createdDuringRead.push(action.payload.id);
    })
    .addMatcher(deletePipeline.fulfilled.match, (state, action) => {
      if (state.paletteReadPending) state.deletedDuringRead.push(action.payload);
    });
}
