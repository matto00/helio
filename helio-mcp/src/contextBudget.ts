/**
 * The response-size budget: `applyBudget` and the truncation record it writes.
 *
 * Split from `context.ts` (HEL-1945), moved verbatim; `context.ts` re-exports the public names.
 */

import type { WorkspaceContext } from "./context.js";

export interface WorkspaceContextTruncation {
  applied: boolean;
  budgetBytes: number;
  estimatedSizeBytes: number;
  structuralFloorExceedsBudget: boolean;
  paginationTruncatedResources: string[];
  /** HEL-865 design.md D4: which kinds of per-entity detail concise mode omitted from this
   *  response. ALWAYS present (`[]`, never omitted/undefined) — mirrors this file's other
   *  "always present, empty when there's nothing to report" fields (HEL-861/HEL-890 convention,
   *  `helioApi.ts:104-137`), so an omitting response is never indistinguishable from one with the
   *  field unset. Empty for every full-mode response. */
  omittedDetailKinds: string[];
}

/** Env-var-overridable default budget (design.md D8/D9 precedent, carried
 *  forward) — same value and same env-var name as before. `200000` (~200K
 *  UTF-16 code units) if unset or unparseable. */
function readDefaultBudgetBytes(): number {
  const raw = process.env["WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES"];
  if (raw === undefined) return 200_000;
  const parsed = Number(raw);
  return Number.isFinite(parsed) && Number.isInteger(parsed) ? parsed : 200_000;
}
export const DEFAULT_BUDGET_BYTES: number = readDefaultBudgetBytes();

export const PLACEHOLDER_TRUNCATION: WorkspaceContextTruncation = {
  applied: false,
  budgetBytes: 0,
  estimatedSizeBytes: 0,
  structuralFloorExceedsBudget: false,
  paginationTruncatedResources: [],
  omittedDetailKinds: [],
};

/** HEL-865 design.md D2: the fixed set of detail kinds concise mode omits — per-step projected
 *  column lists (replaced by a count) and per-source `inferredSchema` listings (replaced by a
 *  field count). Named here once so the truncation report and the projection below agree. */
export const CONCISE_OMITTED_DETAIL_KINDS: string[] = [
  "pipelineStepOutputColumns",
  "dataSourceInferredSchema",
];

/** Which of `dataSources`/`dashboards` were truncated by their `limit=200`
 *  fetch (compares each already-fetched page's `items.length` against its
 *  reported `total` — no new request). `[]` when none were truncated.
 *  `pipelines`/`outputs` are not paginated resources on this endpoint
 *  (`listPipelines`/`fetchAllOutputs` fetch every page already). */
export function paginationTruncatedResources(
  sourcesPage: { items: unknown[]; total: number },
  dashboardsPage: { items: unknown[]; total: number },
): string[] {
  const result: string[] = [];
  if (sourcesPage.items.length < sourcesPage.total) result.push("dataSources");
  if (dashboardsPage.items.length < dashboardsPage.total) result.push("dashboards");
  return result;
}

/** The CORE context's serialized size — every field of `context` EXCEPT
 *  `truncation` itself (avoids a field describing a size that includes its
 *  own not-yet-known serialized length). */
function coreSize(context: WorkspaceContext): number {
  const { truncation: _truncation, ...core } = context;
  return JSON.stringify(core).length;
}

/** Measures `context`'s serialized size against `budgetBytes` and reports the
 *  outcome (design.md Decision 6): no tiered shedding — the new,
 *  types/metrics-free shape (schema-only Outputs, no sample rows/column
 *  stats/join hints) is expected to be well under cap without a separate
 *  truncation strategy, verified by the 25-source/43-pipeline fixture test.
 *  `structuralFloorExceedsBudget: true` reports the (expected-never) case
 *  where even this already-slim shape exceeds `budgetBytes` — resources are
 *  never dropped to chase the budget further, mirroring the prior tiered
 *  system's D5 structural-floor contract at its own now-single tier. */
export function applyBudget(
  context: WorkspaceContext,
  budgetBytes: number,
  paginationTruncated: string[],
  omittedDetailKinds: string[] = [],
): WorkspaceContext {
  const size = coreSize(context);
  const exceeds = size > budgetBytes;
  return {
    ...context,
    truncation: {
      applied: omittedDetailKinds.length > 0,
      budgetBytes,
      estimatedSizeBytes: size,
      structuralFloorExceedsBudget: exceeds,
      paginationTruncatedResources: paginationTruncated,
      omittedDetailKinds,
    },
  };
}
