/** Wire shapes for `GET/POST /api/pipelines/:id/outputs`, `GET/PATCH/DELETE
 *  /api/outputs/:id`, and the node-capabilities/preview endpoints an Output
 *  depends on (HEL-906, P1.3/P1.4 of the Pipelines & Outputs remodel; mirrors
 *  `backend/.../protocols/pipelines/OutputProtocol.scala` and
 *  `NodeCapabilitiesProtocol.scala`). `config`/`schema` mirror the backend's
 *  raw-`JsValue` config field — kept as `unknown` here, narrowed per-kind by
 *  the Output editor.
 *
 *  spray-json omits `Option[T] = None` fields from the wire rather than
 *  sending `null` — `nodeStepId` on `OutputResponse` is `Option[String]` and
 *  therefore ABSENT (not `null`) for an Output on the pipeline root. Treat it
 *  as possibly missing, never `=== null`. */

export type OutputKind =
  | "chart"
  | "table"
  | "metric"
  | "collection"
  | "timeline"
  | "markdown"
  | "insight";

/** Every Output kind, in the backend's `OutputKind.all` order. Keyed by the union so a missing member is a tsc error;
 *  `outputKindDrift.test.ts` compares it with the backend canonical set (`schemas/outputs/output.schema.json`). */
const OUTPUT_KIND_SET: Record<OutputKind, true> = {
  table: true,
  metric: true,
  chart: true,
  collection: true,
  timeline: true,
  markdown: true,
  insight: true,
};
export const OUTPUT_KINDS: readonly OutputKind[] = Object.keys(OUTPUT_KIND_SET) as OutputKind[];

export interface OutputSchemaField {
  name: string;
  type: string;
}

/** HEL-1027 design.md D2/D3 — mirrors the backend's `DataFieldType.category` Structured/Content
 *  split (`domain/model/model.scala`) so the client can gate a table column's server-side
 *  sort/filter eligibility identically to the server, without inferring anything from row data.
 *  Content-category types (`string-body`, `binary-ref`) and any type string the server doesn't
 *  recognize are both "not eligible" here. */
const STRUCTURED_FIELD_TYPES: ReadonlySet<string> = new Set([
  "string",
  "integer",
  "float",
  "boolean",
  "timestamp",
]);

export function isStructuredFieldType(type: string | undefined): boolean {
  return type !== undefined && STRUCTURED_FIELD_TYPES.has(type);
}

export interface Output {
  id: string;
  pipelineId: string;
  nodeStepId?: string;
  /** Names the root an Output on the pipeline root is bound to; absent when `nodeStepId` is set. */
  rootId?: string;
  ownerId: string;
  name: string;
  kind: string;
  config: Record<string, unknown>;
  schema: OutputSchemaField[];
  createdAt: string;
  updatedAt: string;
  /** Number of panels currently bound to this Output. Populated only on
   *  `GET /api/outputs` (list) responses (HEL-909 CR2) — absent/`undefined`
   *  on single-resource endpoints (`GET/PATCH /api/outputs/:id`), which
   *  don't compute it. */
  panelCount?: number;
  /** HEL-1331: read-only. True when the PIPELINE OWNER's tier keeps at least one payload run
   *  (never the viewer's tier). Absent or false means the History toggle renders disabled. */
  historyPayloadsAvailable?: boolean;
  /** HEL-1372: read-only. The payload-history limits the running server enforces (env overrides
   *  included); the editor's help copy renders its figures from here. Absent on older servers. */
  historyPayloadLimits?: HistoryPayloadLimits;
  /** Read-only, `GET /api/outputs/:id` only: the pipeline has an enabled schedule of one minute or faster. */
  live?: boolean;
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

export interface CreateOutputPayload {
  nodeStepId?: string;
  kind: string;
  name: string;
  config?: Record<string, unknown>;
}

export interface UpdateOutputPayload {
  name?: string;
  config?: Record<string, unknown>;
}

export interface OutputPanelPlacement {
  panelId: string;
  dashboardId: string;
}

export interface DeleteOutputResult {
  removedPanelIds: string[];
}

export interface AssertionStatus {
  outputId: string;
  invalid: boolean;
  failedRuleCount: number;
}

/** `GET /api/outputs/:id/filter-capabilities` response (HEL-1188), mirrors backend
 *  `OutputFilterCapabilitiesResponse`. A column absent from `columns` is not filterable at all —
 *  never an empty-`operators` entry. */
export interface OutputFilterCapabilityColumn {
  column: string;
  operators: Array<"contains" | "gte" | "lte" | "eq" | "in">;
  /** HEL-1193: control kinds this column is eligible for (server-computed by the same function
   *  the control-write validator uses). Optional so older fixtures/consumers stay valid. */
  controlKinds?: Array<"date-range" | "dropdown" | "numeric-range" | "text">;
}

export interface OutputFilterCapabilitiesResponse {
  columns: OutputFilterCapabilityColumn[];
}

/** `GET /api/dashboards/:dashboardId/panels/:panelId/output-meta` response (HEL-1190 design.md
 *  D8/D9) — the public/anonymous-safe metadata equivalent of `Output`. Deliberately a NARROWER,
 *  DISTINCT type from `Output` (never a cast) — `ownerId` is the literal type `null` here, always,
 *  so the type system itself blocks a future silent widen-back to a real, non-null owner id on the
 *  public render path (design.md D9's nuance): `usePublicPanelData` always reconstructs this shape
 *  by hand from the wire response, discarding whatever `ownerId` string the backend actually sent,
 *  rather than forwarding it through. Carries no `id`/`pipelineId`/`panelCount` — a public renderer
 *  never needs them. */
export interface PublicOutputMeta {
  kind: string;
  config: Record<string, unknown>;
  schema: OutputSchemaField[];
  ownerId: null;
}

export interface TruncatedRead {
  dataSourceName: string;
  rowsRead: number;
  availableRowCount?: number;
  /** HEL-606: a webhook source in `incremental` mode had dropped this many older rows. The notice beside it says so. */
  olderRowsDropped?: number;
  /** HEL-2279: an incremental SQL source's last read left new rows for the next run. The notice beside it says so. */
  moreRowsWaiting?: boolean;
}

/** Mirrors `RunResultResponse` — the shape a preview or run-history entry
 *  returns for one node. */
export interface RunResult {
  rows: Record<string, unknown>[];
  rowCount: number;
  stepRowCounts: Record<string, number>;
  sourceRowCount: number;
  runId?: string;
  blocked: boolean;
  blockedReason?: string;
  sourceTruncated: boolean;
  sourceAvailableRowCount?: number;
  truncationNotice?: string;
  truncatedReads: TruncatedRead[];
  /** HEL-1696: `rows` is at most the first 10 rows of the frame; `rowCount` is its total and this is `true` when they differ. */
  rowsTruncated: boolean;
}

export interface OutputPreviewEntry {
  outputId: string;
  preview: RunResult;
}

/** `POST /api/pipelines/:id/preview` response envelope — returned both when
 *  `outputId` narrows to one Output and when it's omitted (every Output on
 *  the pipeline). Callers branch on which arm they asked for, not on the
 *  response shape (design.md decision 6a). */
export interface PipelinePreviewResult {
  outputs: OutputPreviewEntry[];
}

export interface CapabilityColumn {
  name: string;
  dataType: string;
  nullable: boolean;
}

export interface Capability {
  bindable: boolean;
  requiredSlots: string[];
  optionalSlots: string[];
  eligibleColumns: Record<string, string[]>;
  reason?: string;
  message?: string;
}

/** `GET /api/pipelines/:id/capabilities?stepId=` response — `stepId` absent
 *  means the pipeline root (no step chosen yet). */
export interface NodeCapabilities {
  stepId?: string;
  columns: CapabilityColumn[];
  capabilities: Record<string, Capability>;
}

export interface ExpressionValidationResult {
  valid: boolean;
  error?: string;
}
