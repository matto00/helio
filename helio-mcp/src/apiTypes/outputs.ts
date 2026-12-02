/**
 * Output, capability, history, provenance, preview and insight/ask response shapes.
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

import type { RunResultResponse } from "./pipelineAnalyze.js";

/** One column of an Output/node's shape, as reported by `get_output_capabilities`
 *  (HEL-907 task 3.7 -- replaces the retired `get_panel_capabilities`, which called a route
 *  HEL-904 deleted). */
export interface PanelCapabilityColumnResponse {
  name: string;
  dataType: string;
  nullable: boolean;
}

/** Capability report for one bindable Output kind (HEL-365, retargeted HEL-906 task 3.4).
 *  `eligibleColumns` is advisory (slot key -> column names that fit that slot's column-type
 *  rule), not a bind-time guarantee — the backend does not validate `fieldMapping` column fit
 *  today. `reason`/`message` are omitted on the wire (spray-json drops `Option = None`) unless
 *  `bindable` is `false`. */
export interface PanelCapabilityResponse {
  bindable: boolean;
  requiredSlots: string[];
  optionalSlots: string[];
  eligibleColumns: Record<string, string[]>;
  reason?: string;
  message?: string;
}

/** `GET /api/pipelines/:id/capabilities?stepId=` (HEL-906 task 3.4) -- the node-scoped
 *  successor to the retired `GET /api/types/:id/panel-capabilities`. `stepId` absent means the
 *  pipeline's raw source. */
export interface NodeCapabilitiesResponse {
  stepId?: string;
  columns: PanelCapabilityColumnResponse[];
  capabilities: Record<string, PanelCapabilityResponse>;
}

// ── Outputs (HEL-906/HEL-907) ────────────────────────────────────────────────

/** One column of an Output's persisted, derived schema (`{name, type}` shallow-union over its
 *  materialized rows) -- distinct from `PanelCapabilityColumnResponse` (per-node PROJECTED
 *  schema, `nullable` included, used by `get_output_capabilities`); this one is the Output's own
 *  stored `schema` field. */
export interface OutputSchemaFieldResponse {
  name: string;
  type: string;
}

/** `GET/POST /api/pipelines/:id/outputs`, `GET/PATCH/DELETE /api/outputs/:id`, `GET /api/outputs`
 *  (HEL-906). `config`/`schema` are typed by `kind` -- passed through verbatim, never
 *  reinterpreted here (same convention as panel `config`). */
export interface OutputResponse {
  id: string;
  pipelineId: string;
  nodeStepId?: string;
  ownerId: string;
  name: string;
  kind: string;
  config: unknown;
  schema: OutputSchemaFieldResponse[];
  createdAt: string;
  updatedAt: string;
  /** HEL-913 task 9.9/R12: WHICH root a root-bound Output (`nodeStepId` absent) attaches to.
   *  `nodeStepId`/`rootId` are mutually exclusive at the DB row level (V98's
   *  `(node_step_id IS NULL) <> (root_id IS NULL)` CHECK) -- exactly one is ever present.
   *  Reading `nodeStepId` as "absent means THE root" without also carrying this field is
   *  precisely the null-means-root encoding R12/R15 ban; see
   *  `scripts/check-node-root-encoding.mjs` (Scala) and its TypeScript sibling. */
  rootId?: string;
  /** HEL-1331: read-only; whether the pipeline owner's tier keeps any history payload runs. */
  historyPayloadsAvailable?: boolean;
  /** HEL-1372: read-only; the payload-history limits the server enforces (env overrides included). */
  historyPayloadLimits?: HistoryPayloadLimits;
  /** HEL-1619: how many panels are bound to this Output (`GET /api/outputs` list items carry it).
   *  `0` means `GET /api/outputs/:id/panels` would return `[]`; absent on an older server. */
  panelCount?: number;
}

export interface HistoryPayloadTierLimit {
  maxRuns: number;
  maxAgeDays: number;
}

export interface HistoryPayloadLimits {
  maxRows: number;
  maxBytes: number;
  tiers: {
    free: HistoryPayloadTierLimit;
    beta: HistoryPayloadTierLimit;
    owner: HistoryPayloadTierLimit;
  };
}

export interface OutputsResponse {
  items: OutputResponse[];
}

export interface CreateOutputRequest {
  nodeStepId?: string;
  kind: string;
  name: string;
  config?: Record<string, unknown>;
  /** HEL-913 task 9.5: names WHICH root a root-bound (`nodeStepId` absent) Output attaches to --
   *  without it under multi-root, the backend auto-resolves the pipeline's lowest-positioned
   *  root, never a caller-named one. Mutually exclusive with `nodeStepId` (both -> 400,
   *  mirrors the backend's own R13-style rule); ignored when `nodeStepId` is present (a
   *  step-bound Output's root is implicit). Unnecessary on a genuinely single-root pipeline. */
  rootId?: string;
}

/** `name`/`config` absent means "leave unchanged" -- `config`, when present, is merged into the
 *  stored config (each top-level key replaces) rather than replacing it wholesale; unknown
 *  keys are a 400 (HEL-1313). */
export interface UpdateOutputRequest {
  name?: string;
  config?: Record<string, unknown>;
}

export interface OutputPanelPlacementResponse {
  panelId: string;
  dashboardId: string;
}

export interface DeleteOutputResponse {
  removedPanelIds: string[];
}

/** `GET /api/outputs/:id/assertion-status` (HEL-576, retargeted HEL-906 task 2.5). `invalid` is
 *  true when the Output's own node has at least one persisted error-severity failed assertion on
 *  the pipeline's latest non-dry run. */
export interface AssertionStatusResponse {
  outputId: string;
  invalid: boolean;
  failedRuleCount: number;
}

/** `GET /api/outputs/:id/provenance` (HEL-1206): where an Output's numbers came from. `lastRun` is
 *  `null` when the pipeline never ran a non-dry run; `completedAt`/`rowCount` are `null` when
 *  unknown (`rowCount` is also `null` for an empty/unmaterialized node snapshot). `sources` holds
 *  every data source feeding the Output (trunk roots, then direct join/union/lookup Source
 *  secondaries); `nodePath` is the step-kind chain from the trunk root to the Output's node
 *  (empty for a root-bound Output). No `errorLog` or assertion `observed` values. */
/** `GET /api/outputs/:id/history` (HEL-1273); mirrors schemas/outputs/output-history-response.schema.json.
 *  `value` is non-null only for metric-kind Outputs. `summary` is the stored per-run summary and is
 *  dropped from `points[]` by `get_output_history` unless `includeSummaries` is true. */
export interface OutputHistoryResolvedPoint {
  capturedAt: string;
  rowCount: number;
  value: number | null;
  /** The point's stored chart series (HEL-1277); dropped by `get_output_history` unless `includeSummaries`. */
  series?: Record<string, unknown> | null;
  /** The field/aggregation the stored summary's metric used, or `null` for no metric (HEL-1326). */
  metric?: { field: string; agg: string | null } | null;
}

export interface OutputHistorySparklinePoint {
  capturedAt: string;
  value: number | null;
}

export interface OutputHistoryPoint {
  /** The point's id; usable as `:point` on `GET /api/outputs/:id/history/:point/rows` (HEL-1276). */
  id: string;
  /** True exactly when a stored row payload is linked to this point (HEL-1276). */
  hasPayload: boolean;
  capturedAt: string;
  runId: string | null;
  triggerSource: string;
  rowCount: number;
  summary?: Record<string, unknown>;
}

export interface OutputHistoryResponse {
  outputId: string;
  compare: string | null;
  current: OutputHistoryResolvedPoint | null;
  baseline: OutputHistoryResolvedPoint | null;
  delta: number | null;
  pct: number | null;
  availableFrom: string | null;
  sparkline: OutputHistorySparklinePoint[];
  points: OutputHistoryPoint[];
}

export interface OutputProvenanceResponse {
  outputId: string;
  pipeline: { id: string; name: string };
  sources: { id: string; name: string; kind: string }[];
  nodePath: string[];
  lastRun: { status: string; completedAt: string | null; rowCount: number | null } | null;
  assertions: {
    defined: boolean;
    passed: number;
    failed: number;
    warned: number;
    rootBound: boolean;
  };
}

/** One entry of `POST /api/pipelines/:id/preview?outputId=`'s response (HEL-906 cycle 10) --
 *  present for every previewed Output, one arm (single-Output vs all-Outputs) selected by
 *  whether `outputId` was passed. `preview` reuses `RunResultResponse`'s shape verbatim. */
export interface OutputPreviewEntry {
  outputId: string;
  preview: RunResultResponse;
}

export interface PipelinePreviewResponse {
  outputs: OutputPreviewEntry[];
}

/** One citation of an insight narrative or an ask answer (HEL-1747); mirrors the `citation` def of
 *  `schemas/outputs/output-insight-response.schema.json` and the ask response's citation item. */
export interface InsightCitation {
  id: string;
  outputId: string;
  field: string;
  number?: number;
  date?: string;
  capturedAt?: string;
  isPct: boolean;
}

export type InsightTrigger = "on_run" | "daily" | "manual" | "pin";

/** `GET /api/outputs/:id/insight` (HEL-1747): mirrors `output-insight-response.schema.json`. The
 *  owner/editor-only fields are absent for a viewer. */
export interface OutputInsightResponse {
  outputId: string;
  render: {
    id: string;
    markdown: string;
    citations: InsightCitation[];
    trigger: InsightTrigger;
    createdAt: string;
    runId?: string;
    inputDigest?: string;
    model?: string;
    inputTokens?: number;
    outputTokens?: number;
    cacheCreationTokens?: number;
    cacheReadTokens?: number;
    costMicros?: number;
  } | null;
  lastAttempt: {
    id: string;
    status:
      | "ok"
      | "failed"
      | "skipped_quota"
      | "skipped_unchanged"
      | "skipped_budget"
      | "not_updated";
    trigger: InsightTrigger;
    createdAt: string;
  } | null;
  canRefresh: boolean;
}

/** `POST /api/outputs/:id/insight/refresh` 202 (HEL-1747). */
export interface OutputInsightRefreshResponse {
  outputId: string;
  started: boolean;
}

/** `POST /api/dashboards/:id/ask` 200 (HEL-1747): mirrors `schemas/ask/ask-response.schema.json`. */
export interface AskDashboardResponse {
  answer: string;
  citations: InsightCitation[];
  citedOutputs: Array<{ id: string; name: string }>;
  pin: { pipelineId: string; request: Record<string, unknown> } | null;
}
