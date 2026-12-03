/**
 * The response-size budget: the truncation record (HEL-1765: paging is in `contextPage.ts`).
 *
 * Split from `context.ts` (HEL-1945), moved verbatim; `context.ts` re-exports the public names.
 */

import { READ_RESPONSE_CAP_CHARS } from "./responseCap.js";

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
  /** HEL-1765: which slice of the assembled data sources and pipelines this response holds, and how to fetch the rest.
   *  ALWAYS present. */
  page: WorkspaceContextPage;
}

/** One paged section's slice: `offset`/`returned` of the ASSEMBLED set (`total`), `nextOffset` only while more remain. */
export interface WorkspaceContextPageSection {
  offset: number;
  returned: number;
  total: number;
  nextOffset?: number;
}

export interface WorkspaceContextPage {
  dataSources: WorkspaceContextPageSection;
  pipelines: WorkspaceContextPageSection;
  /** The exact `get_workspace_context` arguments of the next page; absent when everything was returned. */
  next?: { dataSourceOffset: number; pipelineOffset: number };
  note?: string;
  /** Set when one source or pipeline alone made the response exceed the budget (the second flagged over-cap case). */
  oversizedEntity?: true;
}

/** The context's effective byte limit (HEL-1765 D1): `WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES` when set to a positive
 *  integer (an explicit operator choice), else the shared read response cap. */
function readDefaultBudgetBytes(): number {
  const raw = process.env["WORKSPACE_CONTEXT_DEFAULT_BUDGET_BYTES"];
  if (raw === undefined) return READ_RESPONSE_CAP_CHARS;
  const parsed = Number(raw);
  return Number.isInteger(parsed) && parsed > 0 ? parsed : READ_RESPONSE_CAP_CHARS;
}
export const DEFAULT_BUDGET_BYTES: number = readDefaultBudgetBytes();

export const PLACEHOLDER_TRUNCATION: WorkspaceContextTruncation = {
  applied: false,
  budgetBytes: 0,
  estimatedSizeBytes: 0,
  structuralFloorExceedsBudget: false,
  paginationTruncatedResources: [],
  omittedDetailKinds: [],
  page: {
    dataSources: { offset: 0, returned: 0, total: 0 },
    pipelines: { offset: 0, returned: 0, total: 0 },
  },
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
