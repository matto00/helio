import { useMemo } from "react";

import { useAppSelector } from "../../../hooks/reduxHooks";
import { sampleAccessOf } from "../../sources/hooks/useSourceSampleAccess";
import type { DataSource } from "../../sources/types/dataSource";
import { AI_KINDS } from "../evaluator/steps/registry";
import { billedNodeReads, closureOf } from "../state/billedNodes";
import { useBilledSourceIds } from "../state/billedSources";
import { nodeSampleOf, type NodeSample, type SourceSampleInfo } from "../state/nodeSample";
import type { PipelineRoot } from "../types/pipelineStep";
import type { Step } from "../types/step";

export const NO_NODE_SAMPLES: ReadonlyMap<string, NodeSample> = new Map();

/**
 * HEL-2288: the sample state of every billed node (step ids and root ids) of the steps the page shows. Empty, and stable,
 * on a pipeline that uses no billed source.
 */
export function useBilledNodeSamples(
  pipelineId: string,
  roots: readonly PipelineRoot[],
  steps: readonly Step[],
): ReadonlyMap<string, NodeSample> {
  const billed = useBilledSourceIds(pipelineId);
  const entries = useAppSelector((state) => state.sourceSamples.entries);
  // A store without these slices (a hook-level test store) has no billed source either.
  const sourcesStatus = useAppSelector((state) => state.sources?.status);
  const items = useAppSelector((state) => state.sources?.items);
  const callerRole = useAppSelector(
    (state) => state.pipelines?.analyzeResult?.[pipelineId]?.callerRole,
  );
  const analyzeStatus = useAppSelector(
    (state) => state.pipelines?.analyzeStatus?.[pipelineId] ?? null,
  );

  const reads = useMemo(() => billedNodeReads(roots, steps, billed), [roots, steps, billed]);

  return useMemo(() => {
    if (reads.size === 0) return NO_NODE_SAMPLES;
    const owned = new Map<string, DataSource>((items ?? []).map((s) => [s.id, s]));
    const info = (sourceId: string): SourceSampleInfo => ({
      billed: billed.has(sourceId),
      entry: entries[sourceId],
      access: sampleAccessOf({
        owned: owned.has(sourceId),
        sourcesStatus: sourcesStatus ?? "idle",
        callerRole,
        analyzeStatus,
      }),
      image: owned.get(sourceId)?.type === "image",
    });
    const aiStep = (id: string) =>
      closureOf(id, steps).some((s) => s.enabled && AI_KINDS.includes(s.opType.id));
    return new Map([...reads].map(([id, r]) => [id, nodeSampleOf(r, info, aiStep(id))]));
  }, [reads, steps, billed, entries, items, sourcesStatus, callerRole, analyzeStatus]);
}
