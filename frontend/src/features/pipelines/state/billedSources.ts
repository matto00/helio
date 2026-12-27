// HEL-2288 (design.md D2): the sources this page treats as billed per read. The server says so for the pipeline
// (`billedSourceIds`) and for each of the caller's own sources (`billedPerRead`); a refused automatic sample read adds one.
// The client holds no list of billed kinds.

import { createSelector } from "@reduxjs/toolkit";
import { useCallback } from "react";

import { useAppSelector } from "../../../hooks/reduxHooks";
import type { RootState } from "../../../store/store";

export const NO_BILLED_SOURCES: ReadonlySet<string> = new Set();

// Stores built by hook-level tests carry only some slices, so every read is guarded.
export const selectBilledSourceIds = createSelector(
  [
    (state: RootState, pipelineId: string) =>
      state.pipelines?.currentPipeline?.id === pipelineId
        ? state.pipelines.currentPipeline?.billedSourceIds
        : undefined,
    (state: RootState) => state.sources?.items,
    (state: RootState) => state.sourceSamples?.billed,
  ],
  (fromPipeline, ownSources, refused): ReadonlySet<string> => {
    const ids = [
      ...(fromPipeline ?? []),
      ...(ownSources ?? []).filter((s) => s.billedPerRead === true).map((s) => s.id),
      ...Object.keys(refused ?? {}),
    ];
    return ids.length === 0 ? NO_BILLED_SOURCES : new Set(ids);
  },
);

export function useBilledSourceIds(pipelineId: string): ReadonlySet<string> {
  return useAppSelector(
    useCallback((state: RootState) => selectBilledSourceIds(state, pipelineId), [pipelineId]),
  );
}
