/**
 * The `buildWorkspaceContext` fan-out (and the helpers only it uses): fetches every section, assembles the `WorkspaceContext` and applies the budget.
 *
 * Split from `context.ts` (HEL-1945), moved verbatim; `context.ts` re-exports the public names.
 */

import type { HelioApi } from "./helioApi.js";
import { createLimiter, limitApi } from "./requestLimiter.js";
import type {
  AssertionSummaryResponse,
  ConnectorSummary,
  OutputResponse,
  RowCountContractResponse,
} from "./types.js";
import { buildAgentContext } from "./contextAgent.js";
import {
  DEFAULT_BUDGET_BYTES,
  PLACEHOLDER_TRUNCATION,
  CONCISE_OMITTED_DETAIL_KINDS,
  paginationTruncatedResources,
} from "./contextBudget.js";
import { applyBudget, type ContextPageOffsets } from "./contextPage.js";
import {
  MAX_IN_FLIGHT,
  buildOutputSummariesByPipeline,
  type WorkspaceContextOutputSummary,
  type WorkspaceContext,
} from "./context.js";
import {
  fetchContextDetails,
  warnContextDetailsFallback,
  fetchContextAnalyze,
  warnContextAnalyzeFallback,
  mapAnalyzedSteps,
} from "./contextPipelineDetails.js";

/** Flatten a `RowCountContractResponse` discriminated union to a display string (HEL-400
 *  design.md Decision 5): `"exactly-one"`, `"at-most-param:<paramName>"`, or `"unbounded"`. */
function flattenRowCount(rowCount: RowCountContractResponse): string {
  switch (rowCount.kind) {
    case "exactly-one":
      return "exactly-one";
    case "at-most-param":
      return `at-most-param:${rowCount.paramName}`;
    case "unbounded":
      return "unbounded";
  }
}

// ── Assertion trustworthiness (HEL-581 design.md Decisions 3/4) ──────────

/** The zero-valued `lastRunAssertions` default — used when a pipeline has no
 *  `assert` step, has never run, or its run-history fetch itself fails.
 *  Mirrors the backend's own zero-valued `AssertionSummary()` default and
 *  this file's `AGENT_PREFERENCES_EMPTY` precedent for a shared "always
 *  present, empty when there's nothing to report" constant. */
const ZERO_ASSERTION_SUMMARY: AssertionSummaryResponse = {
  passed: 0,
  warnFailed: 0,
  errorFailed: 0,
  failures: [],
};

// ── Connectors (HEL-828 design.md Decision 5) ────────────────────────────

/** Fetches the caller's Connectors via `GET /api/connectors` (`HelioApi.listConnectorInstances`)
 *  — its OWN separate, independently `.catch`-guarded call, mirroring `buildAgentContext`'s
 *  precedent immediately above (design.md Decision 5's "degrade that one section to empty"
 *  contract): a failed fetch degrades `connectors` to `[]`, never fails the whole
 *  `get_workspace_context`/`buildWorkspaceContext` call. Already the slim, explicitly
 *  allow-listed `id`/`name`/`kind`/`host` projection (`HelioApi.listConnectorInstances`) —
 *  never the full `ConnectorMeta` shape. */
async function buildConnectors(api: HelioApi): Promise<ConnectorSummary[]> {
  try {
    return await api.listConnectorInstances();
  } catch {
    return [];
  }
}

/** Fetches every Output the caller owns, across every pipeline, in as few
 *  pages as the `total` requires (`limit=200` per page, mirroring this
 *  file's other list fetches) — bounded to a sane max page count so a
 *  pagination bug elsewhere can never spin this into an unbounded loop. */
async function fetchAllOutputs(api: HelioApi): Promise<OutputResponse[]> {
  const items: OutputResponse[] = [];
  let offset = 0;
  const limit = 200;
  const maxPages = 50; // 10,000 Outputs — far beyond any real workspace
  for (let page = 0; page < maxPages; page++) {
    const result = await api.listAllOutputs(limit, offset);
    items.push(...result.items);
    if (items.length >= result.total || result.items.length === 0) break;
    offset += limit;
  }
  return items;
}

/** Distinct panelIds referenced across all four breakpoints of a layout. */
function panelCount(layout: {
  lg: Array<{ panelId: string }>;
  md: Array<{ panelId: string }>;
  sm: Array<{ panelId: string }>;
  xs: Array<{ panelId: string }>;
}): number {
  const ids = new Set<string>();
  for (const bp of [layout.lg, layout.md, layout.sm, layout.xs]) {
    for (const item of bp) ids.add(item.panelId);
  }
  return ids.size;
}

/** `budgetBytes` (HEL-377 design.md D7/D9): defaults to `DEFAULT_BUDGET_BYTES`
 *  (env-var overridable, same convention as the backend's own default) so
 *  existing callers with a single argument are unaffected. `applyBudget` is
 *  the LAST step before returning — a pure in-memory pass over the
 *  already-bounded structure built above (no new fetch).
 *
 *  `concise` (HEL-865 design.md D2/D3): opt-in, defaults to `false` so every existing caller keeps
 *  every field value it had. The full response is NOT strictly byte-identical to the pre-change
 *  output: it additively gains `truncation.omittedDetailKinds: []`, which D4 requires always be
 *  present rather than `undefined`. No pre-existing field changes. When `true`, omits depth (never breadth — every data source and
 *  pipeline entry the full response would have returned is still present): each pipeline step's
 *  `outputColumns` list is replaced by `outputColumnCount`, and each data source's `inferredSchema`
 *  is replaced by `inferredSchemaFieldCount`. Every Output's own `schema` is retained in full in
 *  both modes (design D2 — it is the field-mapping grounding source). */
export async function buildWorkspaceContext(
  unlimitedApi: HelioApi,
  budgetBytes: number = DEFAULT_BUDGET_BYTES,
  concise = false,
  offsets: ContextPageOffsets = {},
): Promise<WorkspaceContext> {
  // HEL-1619: one limiter per call; every request below goes through it (see `MAX_IN_FLIGHT`).
  const api = limitApi(unlimitedApi, createLimiter(MAX_IN_FLIGHT));
  // HEL-521 (420-C) design.md Decision 6: kicked off here (concurrently with the fail-fast
  // Promise.all below) but deliberately NOT a member of that array — buildAgentContext's own
  // two fetches are already independently `.catch`-guarded, so a rejection here can never fail
  // this whole call, only degrade `agentContext`'s corresponding section.
  const agentContextPromise = buildAgentContext(api);
  // HEL-828 design.md Decision 5: same "kicked off concurrently, own independent catch,
  // deliberately NOT a member of the fail-fast Promise.all below" pattern as agentContextPromise
  // immediately above — buildConnectors is already self-`.catch`-guarded, so a rejection here
  // can never fail this whole call, only degrade `connectors` to `[]`.
  const connectorsPromise = buildConnectors(api);
  // HEL-907 design.md Decision 6 / HEL-1617: same pattern — Outputs are fetched and grouped
  // independently (`fetchAllOutputs`/`buildOutputSummariesByPipeline`), each Output's placement
  // lookup already self-`.catch`-guarded (`fetchPlacements`). The promise carries its OWN catch so
  // it can never reject: it is started before the fail-fast Promise.all below and awaited only
  // after it, so an unguarded rejection would be orphaned (an unhandled rejection that kills the
  // process) whenever it settles first. A failure degrades only the `outputs` field of each
  // pipeline (to `[]`) and sets the top-level `outputsError`, never the whole call.
  const outputsByPipelinePromise: Promise<{
    map: Map<string, WorkspaceContextOutputSummary[]>;
    error?: string;
  }> = fetchAllOutputs(api)
    .then((outputs) => buildOutputSummariesByPipeline(api, outputs))
    .then(
      (map) => ({ map }),
      (err: unknown) => ({
        map: new Map<string, WorkspaceContextOutputSummary[]>(),
        error: err instanceof Error ? err.message : String(err),
      }),
    );

  // HEL-1619: every pipeline's steps + latest-run assertions in one request, same pattern as
  // above (self-catching, started now, awaited after the fail-fast group); `null` = per-pipeline reads.
  const contextDetailsPromise = fetchContextDetails(api);
  // HEL-1625: every pipeline's analyze steps + warnings in one request, same pattern.
  const contextAnalyzePromise = fetchContextAnalyze(api);

  const [sourcesPage, dashboardsPage, pipelineSummaries, pipelineShapes] = await Promise.all([
    api.listDataSources(),
    api.listDashboards(),
    api.listPipelines(),
    api.listPipelineShapes(),
  ]);

  const { map: outputsByPipeline, error: outputsError } = await outputsByPipelinePromise;

  const contextDetails = await contextDetailsPromise;
  if (contextDetails) {
    const absent = pipelineSummaries.filter((p) => !contextDetails.has(p.id)).length;
    if (absent > 0) {
      warnContextDetailsFallback(`omitted ${absent} of ${pipelineSummaries.length} pipelines`);
    }
  }

  const contextAnalyze = await contextAnalyzePromise;
  if (contextAnalyze) {
    const absent = pipelineSummaries.filter((p) => !contextAnalyze.has(p.id)).length;
    if (absent > 0) {
      warnContextAnalyzeFallback(`omitted ${absent} of ${pipelineSummaries.length} pipelines`);
    }
  }

  // Analyze per pipeline only for a pipeline the analyze batch did not cover; plus -- only for a pipeline the
  // batched read did not cover -- one run-history and one steps read.
  const pipelines = await Promise.all(
    pipelineSummaries.map(async (summary) => {
      const base = {
        id: summary.id,
        name: summary.name,
        roots: summary.roots,
        lastRunStatus: summary.lastRunStatus,
        lastRunAt: summary.lastRunAt,
        lastRunRowCount: summary.lastRunRowCount,
        tag: summary.tag ?? null,
      };
      // HEL-581 design.md Decision 3: `analyzePipeline` (steps/stepsError) and
      // `getPipelineRunHistory` (lastRunAssertions) are fetched concurrently
      // via Promise.all, but each in its OWN independent try/catch — a
      // run-history-specific failure must never blank out `steps` or produce
      // a misleading `stepsError`, and vice versa.
      const detail = contextDetails?.get(summary.id);
      const [stepsResult, lastRunAssertions, laneTreeResult] = await Promise.all([
        (async () => {
          try {
            const batched = contextAnalyze?.get(summary.id);
            return mapAnalyzedSteps(batched ?? (await api.analyzePipeline(summary.id)), concise);
          } catch (err) {
            return { steps: [], stepsError: (err as Error).message };
          }
        })(),
        (async () => {
          // HEL-1619: `latestRunAssertions` is omitted when the pipeline has never run, exactly
          // as `history[0]?.assertions` was undefined for an empty history.
          if (detail) return detail.latestRunAssertions ?? ZERO_ASSERTION_SUMMARY;
          try {
            const history = await api.getPipelineRunHistory(summary.id);
            return history[0]?.assertions ?? ZERO_ASSERTION_SUMMARY;
          } catch {
            return ZERO_ASSERTION_SUMMARY;
          }
        })(),
        // HEL-914 task 6.6: its OWN independent try/catch, same "one section's failure never
        // blanks another" discipline as steps/lastRunAssertions above -- a getPipeline failure
        // degrades ONLY laneTree to [], never steps or lastRunAssertions.
        (async () => {
          try {
            // HEL-1619: the batched read's steps, else `GET /:id/steps` alone (`getPipeline` also
            // fetched the summary, which this never used).
            const steps = detail ? detail.steps : await api.listPipelineSteps(summary.id);
            const pipelineOutputs = outputsByPipeline.get(summary.id) ?? [];
            const outputIdsByStep = new Map<string, string[]>();
            for (const o of pipelineOutputs) {
              if (!o.nodeStepId) continue;
              const existing = outputIdsByStep.get(o.nodeStepId);
              if (existing) existing.push(o.id);
              else outputIdsByStep.set(o.nodeStepId, [o.id]);
            }
            return steps.map((s) => ({
              id: s.id,
              parentId: s.parentStepId ?? null,
              rootId: s.rootId ?? "",
              op: s.type,
              outputIds: outputIdsByStep.get(s.id) ?? [],
            }));
          } catch {
            return [];
          }
        })(),
      ]);

      return {
        ...base,
        ...stepsResult,
        lastRunAssertions,
        laneTree: laneTreeResult,
        outputs: outputsByPipeline.get(summary.id) ?? [],
      };
    }),
  );

  const agentContext = await agentContextPromise;
  const connectors = await connectorsPromise;

  const context: WorkspaceContext = {
    generatedAt: new Date().toISOString(),
    counts: {
      dataSources: sourcesPage.total,
      pipelines: pipelineSummaries.length,
      dashboards: dashboardsPage.total,
    },
    dataSources: sourcesPage.items.map((s) => {
      const inferredSchema = (s.inferredSchema ?? []).map((f) => ({
        name: f.name,
        type: f.dataType,
      }));
      return {
        id: s.id,
        name: s.name,
        type: s.type,
        tag: s.tag ?? null,
        ...(concise ? { inferredSchemaFieldCount: inferredSchema.length } : { inferredSchema }),
        ...(s.pagingWarning ? { pagingWarning: s.pagingWarning } : {}),
      };
    }),
    pipelines,
    dashboards: dashboardsPage.items.map((d) => ({
      id: d.id,
      name: d.name,
      panelCount: panelCount(d.layout),
      // HEL-1785: the caller's role; an older server that ignores include=shared omits it.
      ...(d.accessRole ? { accessRole: d.accessRole } : {}),
    })),
    pipelineShapes: pipelineShapes.map((s) => ({
      id: s.id,
      label: s.label,
      description: s.description,
      paramsSchema: s.paramsSchema,
      outputRowCount: flattenRowCount(s.outputContract.rowCount),
      outputDescription: s.outputContract.description,
    })),
    // HEL-377: overwritten unconditionally by `applyBudget` below — see
    // `PLACEHOLDER_TRUNCATION`.
    truncation: PLACEHOLDER_TRUNCATION,
    agentContext,
    connectors,
    ...(outputsError !== undefined ? { outputsError } : {}),
  };

  return applyBudget(
    context,
    budgetBytes,
    paginationTruncatedResources(sourcesPage, dashboardsPage),
    concise ? CONCISE_OMITTED_DETAIL_KINDS : [],
    offsets,
  );
}
