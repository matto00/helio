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
import { HelioApiError } from "./httpClient.js";
import { createLimiter, limitApi } from "./requestLimiter.js";
import type {
  AgentMemoryEntryResponse,
  AgentPreferencesResponse,
  AssertionSummaryResponse,
  ConnectorSummary,
  OutputResponse,
  PipelineAnalyzeResponse,
  PipelineContextAnalyzeItemResponse,
  PipelineContextDetailsItemResponse,
  RowCountContractResponse,
  PagingWarning,
} from "./types.js";

/** HEL-1619: the most HTTP requests one `buildWorkspaceContext` call keeps in flight at once --
 *  every request it sends (fixed fetches included) goes through one limiter of this size. */
export const MAX_IN_FLIGHT = 6;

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

// ── Agent context (HEL-521, 420-C) ───────────────────────────────────────
//
// An INDEPENDENT TypeScript implementation of the identical top-N ranking
// `WorkspaceContextService.rankMemoryEntries`/`AgentMemoryTopN` (Scala)
// enforces — no shared runtime between the backend and helio-mcp, so parity
// is achieved by duplicating the rule (same N, independently defined, design.md
// Decision 6) and testing each side separately. This path NEVER calls a write
// endpoint against `/api/agent/memory` — touching a surfaced entry's
// `lastUsedAt` is reserved for the backend NL-authoring grounding path only
// (design.md Decision 4).

/** Surfaced-memory cap — mirrors the backend's `WorkspaceContextService.AgentMemoryTopN`
 *  (same value, independently defined per design.md Decision 6). */
const AGENT_MEMORY_TOP_N = 20;

/** The all-empty `agentContext.preferences` default — used when the preferences fetch fails
 *  (design.md Decision 6's "degrade that one section to empty" contract), mirroring the
 *  backend's `WorkspaceContextAgentSection.empty.preferences`. */
const AGENT_PREFERENCES_EMPTY: AgentPreferencesResponse = { extras: {} };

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

/** Ranks `entries` most-recently-useful first: entries with a `lastUsedAt` sorted descending by
 *  that timestamp, followed by never-used (`lastUsedAt` absent) entries in their incoming order
 *  (mirrors the backend's `rankMemoryEntries` — "nulls-last"; `listAgentMemory` already returns
 *  newest-`createdAt`-first). Does NOT truncate to `AGENT_MEMORY_TOP_N` itself — callers
 *  `.slice()` separately, so this stays independently unit-testable against an unbounded input. */
export function rankMemoryEntries(entries: AgentMemoryEntryResponse[]): AgentMemoryEntryResponse[] {
  const touched: AgentMemoryEntryResponse[] = [];
  const neverUsed: AgentMemoryEntryResponse[] = [];
  for (const entry of entries) {
    if (entry.lastUsedAt !== undefined) touched.push(entry);
    else neverUsed.push(entry);
  }
  touched.sort((a, b) => Date.parse(b.lastUsedAt as string) - Date.parse(a.lastUsedAt as string));
  return [...touched, ...neverUsed];
}

/** Fetches `agentContext`'s two sources via their OWN separate, independently `.catch`-guarded
 *  calls (design.md Decision 6) — explicitly NOT folded into `buildWorkspaceContext`'s existing
 *  fail-fast `Promise.all([...])`, since a rejection there would fail the WHOLE
 *  `get_workspace_context` call instead of degrading only this section (mirrors the existing
 *  per-pipeline `stepsError` degrade-not-fail precedent, also its own isolated `catch`, not
 *  inside that same `Promise.all`). Never calls `touch` — this is a pure read. */
export async function buildAgentContext(api: HelioApi): Promise<WorkspaceContext["agentContext"]> {
  const [preferences, rawMemory] = await Promise.all([
    api.getAgentPreferences().catch(() => AGENT_PREFERENCES_EMPTY),
    api.listAgentMemory().catch(() => [] as AgentMemoryEntryResponse[]),
  ]);
  return {
    preferences,
    memory: rankMemoryEntries(rawMemory).slice(0, AGENT_MEMORY_TOP_N),
  };
}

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
async function buildOutputSummariesByPipeline(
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

// ── Batched per-pipeline details (HEL-1619) ──────────────────────────────

/** `GET /api/pipelines/context-details` keyed by pipeline id, or `null` when unavailable. NEVER
 *  rejects: it is started before the fail-fast `Promise.all` and awaited after it (the HEL-1617
 *  orphaned-rejection lesson). `null` makes every pipeline use the per-pipeline reads. A 404 (an
 *  older server) is silent; any other failure -- or a body that is not `{items: [...]}`, i.e. a
 *  client/server shape mismatch -- writes one stderr line, so a silent fallback in production
 *  (about 3.5x the requests) is visible. */
async function fetchContextDetails(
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

function warnContextDetailsFallback(reason: string): void {
  process.stderr.write(
    `helio-mcp: GET /api/pipelines/context-details unusable (${reason}); reading each pipeline separately\n`,
  );
}

// ── Batched per-pipeline analyze (HEL-1625) ───────────────────────────────

/** `GET /api/pipelines/context-analyze` keyed by pipeline id, or `null` when unavailable. Same contract as
 *  [[fetchContextDetails]]: NEVER rejects, 404 silent, any other failure or a body without an `items` array writes
 *  one stderr line naming the read. `null` makes every pipeline use `analyzePipeline`. */
async function fetchContextAnalyze(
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

function warnContextAnalyzeFallback(reason: string): void {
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
function mapAnalyzedSteps(analyzed: AnalyzeInput, concise: boolean) {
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

const PLACEHOLDER_TRUNCATION: WorkspaceContextTruncation = {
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
const CONCISE_OMITTED_DETAIL_KINDS: string[] = [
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
      const inferredSchema = (s.inferredSchema?.fields ?? []).map((f) => ({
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
  );
}
