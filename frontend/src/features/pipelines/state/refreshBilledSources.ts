// HEL-2288 (design.md D5): the server refused a read as billed that the page did not know about (someone else added the
// source meanwhile). The pipeline is read once more for its `billedSourceIds`; nothing else on the page is replaced, so it
// does not fall back to its loading state.

import { createAsyncThunk } from "@reduxjs/toolkit";

import { getPipelineById } from "../services/pipelineService";

interface RefreshState {
  pipelines: { billedRefreshing?: string | null };
}

export const refreshBilledSources = createAsyncThunk<
  { pipelineId: string; billedSourceIds: string[] | undefined },
  string,
  { state: RefreshState }
>(
  "pipelines/refreshBilledSources",
  async (pipelineId) => ({
    pipelineId,
    billedSourceIds: (await getPipelineById(pipelineId)).billedSourceIds,
  }),
  // Several refusals at once cost one read.
  { condition: (pipelineId, { getState }) => getState().pipelines.billedRefreshing !== pipelineId },
);
