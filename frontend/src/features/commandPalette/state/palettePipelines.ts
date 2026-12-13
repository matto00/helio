import { createSelector } from "@reduxjs/toolkit";

import type { RootState } from "../../../store/store";
import { isSharedPipeline } from "../../pipelines/state/pipelineListAccess";
import type { PipelineSummary } from "../../pipelines/types/pipelineStep";

// HEL-2094 D1 -- the one place the palette decides which pipelines it may show. `owned` is the caller's own list items;
// `shared` (viewer or editor, by the one fail-closed role rule) is EMPTY unless the current palette open's list read has
// landed, so a stored entry or an earlier read can never keep a revoked pipeline on screen.

const selectItems = (state: RootState) => state.pipelines.items;
const selectFresh = (state: RootState) => state.pipelines.paletteReadFresh;
const selectUserId = (state: RootState) => state.auth?.currentUser?.id ?? null;

export interface PalettePipelines {
  owned: PipelineSummary[];
  shared: PipelineSummary[];
}

export const selectPalettePipelines = createSelector(
  [selectItems, selectFresh, selectUserId],
  (items, fresh, userId): PalettePipelines => {
    const owned: PipelineSummary[] = [];
    const shared: PipelineSummary[] = [];
    for (const item of items) {
      if (!isSharedPipeline(item, userId)) owned.push(item);
      else if (fresh) shared.push(item);
    }
    return { owned, shared };
  },
);

/** D6: true while the current open's read is in flight, so a search for a shared name shows "still indexing". */
export const selectPalettePipelinesIndexing = (state: RootState): boolean =>
  state.pipelines.paletteReadPending && !state.pipelines.paletteReadFresh;
