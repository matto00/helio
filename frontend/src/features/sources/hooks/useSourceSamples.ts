import { useEffect, useRef } from "react";

import { useAppDispatch, useAppSelector } from "../../../hooks/reduxHooks";
import { fetchSourceSample } from "../state/sourceSamplesSlice";

/** The pipeline page a sample is requested on. `canSampleShared` is true once analyze has answered with an
 *  `owner` or `editor` `callerRole` (HEL-1648): then sources the caller does not own are requested through the
 *  pipeline, which the server admits only if the caller holds that role and the pipeline uses the source. */
export interface SourceSampleScope {
  pipelineId: string;
  canSampleShared: boolean;
}

/**
 * HEL-1628: captures the sample of each given source once, when the pipeline page opens with nothing cached for
 * it (owner ruling C). Called from the pipeline page, never from a step editor, so edits cannot trigger it; the
 * thunk's `condition` makes a remount, a StrictMode double effect and a second consumer no-ops while an entry
 * exists, so a page visit costs one request per uncached source and later refreshes go through the label's button.
 *
 * Without `canSampleShared` it waits for the caller's own sources list and requests only ids that appear in it
 * (anything else would 404 and spend source-fetch budget for nothing). With it (HEL-1648) every id is requested,
 * with the page's `pipelineId`, as soon as analyze has answered -- the role wins over a pending or failed list.
 * A request never carries a pipeline id other than the current page's.
 *
 * HEL-2288: the caller leaves out sources that bill for every read. `recaptureIds` names sources whose entry from an
 * earlier page visit is read again; the rows held stay until the answer arrives.
 */
export function useSourceSamples(
  sourceIds: readonly string[],
  scope?: SourceSampleScope,
  recaptureIds: readonly string[] = [],
): void {
  const dispatch = useAppDispatch();
  const sourcesStatus = useAppSelector((state) => state.sources.status);
  const ownedIds = useAppSelector((state) => state.sources.items);
  const key = sourceIds.join(",");
  const againKey = recaptureIds.join(",");
  const pipelineId = scope?.pipelineId;
  const shared = scope?.canSampleShared === true;
  // The start of this pipeline's page visit: an entry requested before it belongs to an earlier one. A ref, so a
  // StrictMode double effect stays one visit.
  const visit = useRef<{ pipelineId: string | undefined; since: number } | null>(null);

  useEffect(() => {
    if (visit.current === null || visit.current.pipelineId !== pipelineId) {
      visit.current = { pipelineId, since: Date.now() };
    }
    const since = visit.current.since;
    if (!shared && sourcesStatus !== "succeeded") return;
    const again = new Set(againKey === "" ? [] : againKey.split(","));
    const ids = new Set([...(key === "" ? [] : key.split(",")), ...again]);
    const owned = new Set(shared ? [] : ownedIds.map((s) => s.id));
    for (const id of ids) {
      if (!shared && !owned.has(id)) continue;
      void dispatch(
        fetchSourceSample({
          sourceId: id,
          pipelineId,
          ...(again.has(id) ? { staleBefore: since } : {}),
        }),
      );
    }
  }, [dispatch, key, againKey, sourcesStatus, ownedIds, pipelineId, shared]);
}
