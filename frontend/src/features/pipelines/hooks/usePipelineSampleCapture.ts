import { useMemo } from "react";

import { useSourceSamples, type SourceSampleScope } from "../../sources/hooks/useSourceSamples";
import { billedNodeReads, sourcesOfReads } from "../state/billedNodes";
import { useBilledSourceIds } from "../state/billedSources";
import type { PipelineRoot } from "../types/pipelineStep";
import type { Step } from "../types/step";

/**
 * Which samples the pipeline page captures by itself. Without a billed source that is each root's source, once (HEL-1628).
 * HEL-2288 (design.md D5/D6): a billed source is never captured here; the other sources a billed node reads (secondaries
 * included) are captured, and captured again on each page visit.
 */
export function usePipelineSampleCapture(
  pipelineId: string,
  roots: readonly PipelineRoot[],
  steps: readonly Step[],
  scope: SourceSampleScope | undefined,
): void {
  const billed = useBilledSourceIds(pipelineId);
  const once = useMemo(
    () => roots.map((r) => r.dataSourceId).filter((id) => !billed.has(id)),
    [roots, billed],
  );
  const again = useMemo(() => {
    const reads = [...billedNodeReads(roots, steps, billed).values()];
    return [...new Set(reads.flatMap(sourcesOfReads))].filter((id) => !billed.has(id));
  }, [roots, steps, billed]);

  useSourceSamples(once, scope, again);
}
