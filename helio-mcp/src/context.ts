/**
 * Workspace context serializer (HEL-222, retargeted HEL-907 task 3.8 per
 * design.md Decision 6).
 *
 * Produces one compact, agent-readable snapshot of everything an agent needs
 * to reason about before composing a dashboard: data sources (with their
 * `inferredSchema`), pipelines (with their ordered steps, each step's output
 * columns, and their Outputs — kind/schema/placements), and dashboards.
 * types/metrics were dropped entirely (HEL-904 retired the DataType/Metric
 * model) — a pipeline's panel-bindable surface is now its `outputs[]`
 * (`WorkspaceContextOutputSummary`), not an implicit single output DataType.
 *
 * Implementation is a CLIENT-SIDE FAN-OUT over existing endpoints, per the
 * brief's guidance to start simple and only add a backend `/api/context`
 * aggregation if fan-out proves too chatty. Call budget (HEL-1619), P pipelines, Op Outputs with
 * panels, D distinct hosting dashboards: 8 fixed (sources, dashboards, pipelines, shapes,
 * preferences, memory, connectors, one outputs page) + 1 `GET /api/pipelines/context-details`
 * (every pipeline's steps and latest-run assertions at once) + 1 `GET /api/pipelines/context-analyze`
 * (HEL-1625: every pipeline's analyze steps and warnings at once) + A analyze (only the pipelines absent
 * from that batch) + Op placements + D dashboard exports: 8 + 2 + Op + D + A, constant in P. An older
 * server answering 404 to a batched read costs P more per read instead (steps and run-history for
 * context-details, analyze for context-analyze). At most `MAX_IN_FLIGHT` requests are in flight. Before HEL-1619
 * it was 8 + 4P + (one per Output) + D with no cap: 339 requests, 220 in flight, on a
 * 55-pipeline / 110-Output workspace. See README "Context serializer" for the measured cost and
 * the escalation trigger.
 */

import {
  createPanelControlsLookup,
  type ContextControl,
  type PanelControlsLookup,
} from "./contextControls.js";
import type { HelioApi } from "./helioApi.js";
import type {
  AgentMemoryEntryResponse,
  AgentPreferencesResponse,
  AssertionSummaryResponse,
  ConnectorSummary,
  OutputResponse,
  PagingWarning,
} from "./types.js";
import type { WorkspaceContextTruncation } from "./contextBudget.js";

/** HEL-1945: the budget, agent-context, pipeline-details and `buildWorkspaceContext` code lives in `context*.ts`
 *  siblings and is re-exported here, so every importer keeps `./context.js`. */
export { DEFAULT_BUDGET_BYTES, paginationTruncatedResources } from "./contextBudget.js";
export { applyBudget } from "./contextPage.js";
export type {
  WorkspaceContextTruncation,
  WorkspaceContextPage,
  WorkspaceContextPageSection,
} from "./contextBudget.js";
export { rankMemoryEntries, buildAgentContext } from "./contextAgent.js";
export { buildWorkspaceContext } from "./contextBuild.js";

/** HEL-1619: the most HTTP requests one `buildWorkspaceContext` call keeps in flight at once --
 *  every request it sends (fixed fetches included) goes through one limiter of this size. */
export const MAX_IN_FLIGHT = 6;

// ── Outputs grouping (HEL-907 design.md Decision 6) ──────────────────────
//
// Pipelines are now summarized by their Outputs (kind, schema, placements),
// not an implicit single output DataType. Grouped from ONE paginated
// `listAllOutputs` fetch (all of the caller's Outputs across every
// pipeline), not a per-pipeline `listOutputsByPipeline` fan-out — keeps the
// call budget flat in pipeline count instead of growing it further.

export interface WorkspaceContextOutputSummary {
  id: string;
  name: string;
  kind: string;
  /** `null` means this Output is root-bound (`nodeStepId` absent on the wire — spray-json omits
   *  `Option = None`) -- see `rootId` below for WHICH root, under multi-root (HEL-913 R12). */
  nodeStepId: string | null;
  /** HEL-913 task 9.9/R12: WHICH root a root-bound Output (`nodeStepId: null`) attaches to.
   *  Mutually exclusive with `nodeStepId` at the DB row level -- exactly one is ever non-null.
   *  Emitting `nodeStepId: null` WITHOUT this field is precisely the null-means-root encoding
   *  R12/R15 ban; see `scripts/check-node-root-encoding.mjs` (Scala) and its TypeScript sibling. */
  rootId: string | null;
  schema: Array<{ name: string; type: string }>;
  /** `controls` (HEL-1193): that output panel's configured controls; `[]` when none or when the
   *  hosting dashboard's export could not be read. */
  placements: Array<{ dashboardId: string; panelId: string; controls: ContextControl[] }>;
}

/** Placements for one Output, degrading to `[]` on a failed fetch (mirrors
 *  this file's other "degrade the one section, never fail the whole call"
 *  precedent) rather than failing the whole `get_workspace_context` call
 *  over one Output's placement lookup. */
async function fetchPlacements(
  api: HelioApi,
  outputId: string,
  controlsFor: PanelControlsLookup,
): Promise<WorkspaceContextOutputSummary["placements"]> {
  try {
    const placements = await api.listOutputPanels(outputId);
    return await Promise.all(
      placements.map(async (p) => ({
        dashboardId: p.dashboardId,
        panelId: p.panelId,
        controls: await controlsFor(p.dashboardId, p.panelId),
      })),
    );
  } catch {
    return [];
  }
}

/** Groups `outputs` by `pipelineId` and resolves each one's placements
 *  concurrently, returning a `Map` keyed by pipelineId for O(1) lookup while
 *  building each pipeline's entry below. */
export async function buildOutputSummariesByPipeline(
  api: HelioApi,
  outputs: OutputResponse[],
): Promise<Map<string, WorkspaceContextOutputSummary[]>> {
  const controlsFor = createPanelControlsLookup(api);
  const byId = await Promise.all(
    outputs.map(async (o) => ({
      pipelineId: o.pipelineId,
      summary: {
        id: o.id,
        name: o.name,
        kind: o.kind,
        nodeStepId: o.nodeStepId ?? null,
        rootId: o.rootId ?? null,
        schema: o.schema.map((f) => ({ name: f.name, type: f.type })),
        // HEL-1619: `panelCount === 0` is the same fact `GET /api/outputs/:id/panels` would answer
        // (`[]`); only an absent count (older server) still asks.
        placements: o.panelCount === 0 ? [] : await fetchPlacements(api, o.id, controlsFor),
      } satisfies WorkspaceContextOutputSummary,
    })),
  );
  const grouped = new Map<string, WorkspaceContextOutputSummary[]>();
  for (const { pipelineId, summary } of byId) {
    const existing = grouped.get(pipelineId);
    if (existing) existing.push(summary);
    else grouped.set(pipelineId, [summary]);
  }
  return grouped;
}

export interface WorkspaceContext {
  generatedAt: string;
  counts: {
    dataSources: number;
    pipelines: number;
    dashboards: number;
  };
  dataSources: Array<{
    id: string;
    name: string;
    type: string;
    tag: string | null;
    /** HEL-907 design.md Decision 6: the source's own inferred schema
     *  (`name`/`type` pairs only — no nullability/displayName, matching
     *  `Output.schema`'s own slim shape) — replaces the retired per-DataType
     *  `columns`/`sampleRows`/`columnStats`. `[]` when the source has never
     *  had its schema inferred.
     *
     *  HEL-865 design.md D2: in concise mode this array is replaced by
     *  `inferredSchemaFieldCount` (the list's element count) instead — the two
     *  keys are mutually exclusive per entry, mirroring the analyze half's
     *  mode-dependent shape (`PipelineAnalyzeResponse` vs `{nodes}`). Full mode
     *  never carries `inferredSchemaFieldCount`, so this field is unchanged in
     *  the default response. */
    inferredSchema?: Array<{ name: string; type: string }>;
    inferredSchemaFieldCount?: number;
    /** HEL-1932: relayed verbatim when present: the source's last paged read stopped early, so its rows are incomplete. */
    pagingWarning?: PagingWarning;
  }>;
  pipelines: Array<{
    id: string;
    name: string;
    /** HEL-913 tasks 7.2b/9.1: replaces the removed `sourceDataSourceId`/`sourceDataSourceName`
     *  scalar pair -- one entry per root, position-ordered, mirroring the backend's
     *  `PipelineRootSummaryResponse[]` exactly. */
    roots: Array<{ id: string; dataSourceId: string; dataSourceName: string }>;
    lastRunStatus: string | null;
    lastRunAt: string | null;
    lastRunRowCount: number | null;
    /** HEL-366: free-form grouping key; `null` when unset. */
    tag: string | null;
    /** HEL-865 design.md D2: in concise mode each step's `outputColumns` list is replaced by
     *  `outputColumnCount` (the list's element count) instead — mutually exclusive per entry,
     *  same pattern as `dataSources[].inferredSchema`/`inferredSchemaFieldCount` above. Full mode
     *  never carries `outputColumnCount`, so this field is unchanged in the default response. */
    steps: Array<{
      position: number;
      type: string;
      outputColumns?: string[];
      outputColumnCount?: number;
      validationError: string | null;
      /** HEL-1414: this step's schema-only, NON-BLOCKING analyze warnings (hints that do not
       *  affect whether the pipeline can run). Kept in full in concise mode too. Omitted when none. */
      warnings?: Array<{ code: string; message: string }>;
    }>;
    /** set when the analyze fan-out for this pipeline failed */
    stepsError?: string;
    /** HEL-914 task 6.6: the compact lane tree -- per node its id, parent id, originating root
     *  id, op kind, and the ids of Outputs bound to it. No configs, no schemas, no sample rows.
     *  Mirrors the backend's `WorkspaceContextPipeline.laneTree` (`GET /api/workspace/context`)
     *  -- this file re-derives it client-side from `getPipeline`'s steps + `outputsByPipeline`
     *  (already fetched for `outputs` below) rather than calling that route, matching every
     *  other field in this interface's own "MCP composes from several REST calls" convention.
     *  Degrades to `[]` alongside `steps`/`stepsError` on the SAME fetch failure. */
    laneTree: Array<{
      id: string;
      parentId: string | null;
      rootId: string;
      op: string;
      outputIds: string[];
    }>;
    /** HEL-581: the pipeline's latest-run assertion trustworthiness summary, sourced from
     *  GET /api/pipelines/:id/run-history's most-recent entry's `assertions` field. ALWAYS
     *  present (never omitted) — zero-valued (`{passed:0,warnFailed:0,errorFailed:0,failures:[]}`)
     *  when the pipeline has no `assert` step, has never run, or the run-history fetch itself
     *  fails. Fetched in its OWN independent try/catch, separate from `steps`/`stepsError`
     *  (design.md Decision 3) — a run-history failure degrades only this field, never blanking
     *  out `steps` or producing a misleading `stepsError`. */
    lastRunAssertions: AssertionSummaryResponse;
    /** HEL-907 design.md Decision 6: this pipeline's Outputs — kind, schema, placements — the
     *  panel-bindable surface, replacing the retired implicit single `outputDataTypeId`/
     *  `outputDataTypeName`. ALWAYS present (`[]`, never omitted) for a pipeline with no Outputs
     *  yet. */
    outputs: WorkspaceContextOutputSummary[];
  }>;
  dashboards: Array<{
    id: string;
    name: string;
    panelCount: number;
    accessRole?: "owner" | "editor" | "viewer";
  }>;
  /** Smart pipeline shape catalog (HEL-391/402) — the shape vocabulary a planning agent can pick
   *  from via add_outputs_from_shape, rather than inventing shape ids. `outputRowCount` flattens
   *  `RowCountContract` to a string. */
  pipelineShapes: Array<{
    id: string;
    label: string;
    description: string;
    paramsSchema: Array<{
      name: string;
      label: string;
      dataType: string;
      required: boolean;
      description: string;
    }>;
    outputRowCount: string;
    outputDescription: string;
  }>;
  /** HEL-377: the deterministic byte-budget outcome — see `applyBudget`. ALWAYS present. */
  truncation: WorkspaceContextTruncation;
  /** HEL-521 (420-C): the caller's agent-authoring preferences plus up to 20 of their
   *  most-recently-useful `AgentMemoryEntry` records, ranked by `lastUsedAt` descending
   *  (never-used entries last) — mirrors the backend's `WorkspaceContextResponse.agentContext`.
   *  ALWAYS present (an object, never omitted) — degrades to an empty/all-default `preferences`
   *  object and/or an empty `memory` array when the corresponding fetch fails (see
   *  `buildAgentContext`). Fetching this NEVER touches any memory entry's `lastUsedAt` —
   *  touching is reserved for the backend NL-authoring grounding path only (design.md
   *  Decision 4). */
  agentContext: {
    preferences: AgentPreferencesResponse;
    memory: AgentMemoryEntryResponse[];
  };
  /** HEL-828 design.md Decision 5/6: the caller's Connectors, each carrying only
   *  `id`/`name`/`kind`/`host` — no credential field of any kind, and no
   *  `config`/`defaultHeaders` value. ALWAYS present (an array, never omitted) — degrades to
   *  `[]` when the `GET /api/connectors` fetch fails (see `buildConnectors`), never failing the
   *  whole call. Lets an agent see what it can author a REST source against without a separate
   *  `list_connectors` call. */
  connectors: ConnectorSummary[];
  /** HEL-1617: present ONLY when the Outputs fetch failed (e.g. a 429 past the retry budget) --
   *  every pipeline's `outputs` is then `[]`, and this carries the failure message so an agent can
   *  tell "fetch failed" from "no Outputs" (mirrors `stepsError`). Omitted on success. */
  outputsError?: string;
}
