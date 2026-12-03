/**
 * HEL-1765 D7: pages the assembled workspace context under the response budget.
 *
 * The non-paged sections (agentContext, dashboards, pipelineShapes, connectors, counts) are always kept; data sources
 * from `dataSourceOffset`, then pipelines from `pipelineOffset`, are added in their existing order while the EMITTED text
 * (`JSON.stringify(context, null, 2)`, `truncation` included: exactly what the tool and the resource return) fits.
 */

import type { WorkspaceContext } from "./context.js";
import type { WorkspaceContextTruncation } from "./contextBudget.js";

export interface ContextPageOffsets {
  dataSourceOffset?: number;
  pipelineOffset?: number;
}

const emitted = (context: WorkspaceContext): string => JSON.stringify(context, null, 2);

/** Fills `estimatedSizeBytes` with the emitted length (a fixed point: the number's own digits are part of the text). */
function measure(context: WorkspaceContext): { context: WorkspaceContext; length: number } {
  let current = context;
  let length = emitted(current).length;
  for (let i = 0; i < 4; i++) {
    if (current.truncation.estimatedSizeBytes === length) break;
    current = { ...current, truncation: { ...current.truncation, estimatedSizeBytes: length } };
    length = emitted(current).length;
  }
  return { context: current, length };
}

/** Pages `full` (every assembled source and pipeline) to one response within `budgetBytes`. */
export function applyBudget(
  full: WorkspaceContext,
  budgetBytes: number,
  paginationTruncated: string[],
  omittedDetailKinds: string[] = [],
  offsets: ContextPageOffsets = {},
): WorkspaceContext {
  const sources = full.dataSources;
  const pipelines = full.pipelines;
  const sStart = Math.min(Math.max(offsets.dataSourceOffset ?? 0, 0), sources.length);
  const pStart = Math.min(Math.max(offsets.pipelineOffset ?? 0, 0), pipelines.length);
  // sources assembled by the context's own fetch fall short of the caller's total (more than 200 sources)
  const sourcesBeyondFetch = full.counts.dataSources > sources.length;

  const make = (sCount: number, pCount: number, oversizedEntity = false): WorkspaceContext => {
    const sEnd = sStart + sCount;
    const pEnd = pStart + pCount;
    const sourcesLeft = sEnd < sources.length;
    const pipelinesLeft = pEnd < pipelines.length;
    const notes: string[] = [];
    if (sourcesLeft || pipelinesLeft) {
      const span = (start: number, count: number, total: number): string =>
        count === 0
          ? `no entries (of ${total})`
          : `entries ${start + 1}-${start + count} of ${total}`;
      notes.push(
        `Returned data sources: ${span(sStart, sCount, sources.length)}; pipelines: ${span(pStart, pCount, pipelines.length)}. ` +
          `Call again with dataSourceOffset: ${sEnd}, pipelineOffset: ${pEnd} for the rest.`,
      );
    }
    if (sourcesBeyondFetch) {
      notes.push(
        `${full.counts.dataSources} data sources exist but only the first ${sources.length} are assembled here; read the rest with ` +
          `list_data_sources (offset: ${sources.length}).`,
      );
    }
    const truncation: WorkspaceContextTruncation = {
      applied:
        omittedDetailKinds.length > 0 || sourcesLeft || pipelinesLeft || sStart > 0 || pStart > 0,
      budgetBytes,
      estimatedSizeBytes: 0,
      structuralFloorExceedsBudget: false,
      paginationTruncatedResources: paginationTruncated,
      omittedDetailKinds,
      page: {
        dataSources: {
          offset: sStart,
          returned: sCount,
          total: sources.length,
          ...(sourcesLeft ? { nextOffset: sEnd } : {}),
        },
        pipelines: {
          offset: pStart,
          returned: pCount,
          total: pipelines.length,
          ...(pipelinesLeft ? { nextOffset: pEnd } : {}),
        },
        ...(sourcesLeft || pipelinesLeft
          ? { next: { dataSourceOffset: sEnd, pipelineOffset: pEnd } }
          : {}),
        ...(notes.length > 0 ? { note: notes.join(" ") } : {}),
        ...(oversizedEntity ? { oversizedEntity: true as const } : {}),
      },
    };
    return {
      ...full,
      dataSources: sources.slice(sStart, sEnd),
      pipelines: pipelines.slice(pStart, pEnd),
      truncation,
    };
  };
  const fits = (sCount: number, pCount: number): boolean =>
    measure(make(sCount, pCount)).length <= budgetBytes;
  /** The largest count in [lo, hi] for which `ok` holds (`ok` is monotonic: more entities never shrink the text). */
  const largest = (lo: number, hi: number, ok: (n: number) => boolean): number => {
    while (lo < hi) {
      const mid = Math.ceil((lo + hi) / 2);
      if (ok(mid)) lo = mid;
      else hi = mid - 1;
    }
    return lo;
  };

  const sourcesAvailable = sources.length - sStart;
  const pipelinesAvailable = pipelines.length - pStart;
  const floorExceeds = !fits(0, 0);
  let sCount = floorExceeds ? 0 : largest(0, sourcesAvailable, (n) => fits(n, 0));
  let pCount = 0;
  if (!floorExceeds && sCount === sourcesAvailable) {
    pCount = largest(0, pipelinesAvailable, (n) => fits(sCount, n));
  }
  // at least one entity per page when any remain, and the page then says so when that one exceeds the budget
  let oversized = false;
  if (sCount === 0 && pCount === 0) {
    if (sourcesAvailable > 0) sCount = 1;
    else if (pipelinesAvailable > 0) pCount = 1;
    oversized = !floorExceeds && (sCount > 0 || pCount > 0) && !fits(sCount, pCount);
  }
  const { context } = measure(make(sCount, pCount, oversized));
  const withFloor: WorkspaceContext = {
    ...context,
    truncation: { ...context.truncation, structuralFloorExceedsBudget: floorExceeds },
  };
  return measure(withFloor).context;
}
