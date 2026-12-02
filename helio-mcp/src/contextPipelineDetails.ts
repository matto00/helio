/**
 * The batched `context-details` / `context-analyze` fetches (HEL-1619/1625) with their per-pipeline fallbacks, and the analyze-step mapper.
 *
 * Split from `context.ts` (HEL-1945), moved verbatim; `context.ts` re-exports the public names.
 */

import type { HelioApi } from "./helioApi.js";
import { HelioApiError } from "./httpClient.js";
import type {
  PipelineAnalyzeResponse,
  PipelineContextAnalyzeItemResponse,
  PipelineContextDetailsItemResponse,
} from "./types.js";

// ── Batched per-pipeline details (HEL-1619) ──────────────────────────────

/** `GET /api/pipelines/context-details` keyed by pipeline id, or `null` when unavailable. NEVER
 *  rejects: it is started before the fail-fast `Promise.all` and awaited after it (the HEL-1617
 *  orphaned-rejection lesson). `null` makes every pipeline use the per-pipeline reads. A 404 (an
 *  older server) is silent; any other failure -- or a body that is not `{items: [...]}`, i.e. a
 *  client/server shape mismatch -- writes one stderr line, so a silent fallback in production
 *  (about 3.5x the requests) is visible. */
export async function fetchContextDetails(
  api: HelioApi,
): Promise<Map<string, PipelineContextDetailsItemResponse> | null> {
  try {
    const response = await api.getPipelineContextDetails();
    if (!Array.isArray((response as { items?: unknown } | undefined)?.items)) {
      warnContextDetailsFallback("response has no items array");
      return null;
    }
    return new Map(response.items.map((item) => [item.pipelineId, item]));
  } catch (err) {
    if (!(err instanceof HelioApiError && err.status === 404)) {
      warnContextDetailsFallback(err instanceof Error ? err.message : String(err));
    }
    return null;
  }
}

export function warnContextDetailsFallback(reason: string): void {
  process.stderr.write(
    `helio-mcp: GET /api/pipelines/context-details unusable (${reason}); reading each pipeline separately\n`,
  );
}

// ── Batched per-pipeline analyze (HEL-1625) ───────────────────────────────

/** `GET /api/pipelines/context-analyze` keyed by pipeline id, or `null` when unavailable. Same contract as
 *  [[fetchContextDetails]]: NEVER rejects, 404 silent, any other failure or a body without an `items` array writes
 *  one stderr line naming the read. `null` makes every pipeline use `analyzePipeline`. */
export async function fetchContextAnalyze(
  api: HelioApi,
): Promise<Map<string, PipelineContextAnalyzeItemResponse> | null> {
  try {
    const response = await api.getPipelineContextAnalyze();
    if (!Array.isArray((response as { items?: unknown } | undefined)?.items)) {
      warnContextAnalyzeFallback("response has no items array");
      return null;
    }
    // An item without a `steps` array is treated as absent: that pipeline is analyzed per pipeline (and counted in
    // the single "omitted N of M" line) instead of failing inside the step mapping.
    return new Map(
      response.items
        .filter((item) => Array.isArray((item as { steps?: unknown } | undefined)?.steps))
        .map((item) => [item.pipelineId, item]),
    );
  } catch (err) {
    if (!(err instanceof HelioApiError && err.status === 404)) {
      warnContextAnalyzeFallback(err instanceof Error ? err.message : String(err));
    }
    return null;
  }
}

export function warnContextAnalyzeFallback(reason: string): void {
  process.stderr.write(
    `helio-mcp: GET /api/pipelines/context-analyze unusable (${reason}); analyzing each pipeline separately\n`,
  );
}

type AnalyzeInput = {
  steps: PipelineAnalyzeResponse["steps"];
  warnings?: PipelineAnalyzeResponse["warnings"];
};

/** The one step/warning mapping, fed by a batch item or by one pipeline's analyze body, so both paths produce the
 *  same object. HEL-1414: the non-blocking warnings are grouped by step id (an older server may omit the field). */
export function mapAnalyzedSteps(analyzed: AnalyzeInput, concise: boolean) {
  const warningsByStep = new Map<string, Array<{ code: string; message: string }>>();
  for (const w of analyzed.warnings ?? []) {
    const list = warningsByStep.get(w.stepId) ?? [];
    list.push({ code: w.code, message: w.message });
    warningsByStep.set(w.stepId, list);
  }
  return {
    steps: analyzed.steps.map((step) => {
      const outputColumns = step.outputSchema.map((f) => f.name);
      const warnings = warningsByStep.get(step.id);
      return {
        position: step.position,
        type: step.type,
        ...(concise ? { outputColumnCount: outputColumns.length } : { outputColumns }),
        validationError: step.validationError,
        ...(warnings ? { warnings } : {}),
      };
    }),
  };
}
