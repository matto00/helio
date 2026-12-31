/**
 * Pipeline analyze response shapes and the `run_pipeline` result envelope.
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

export interface SchemaField {
  name: string;
  type: string;
}

/** `PipelineAnalyzeResponse.sourceSchemaDrift` (HEL-462) — absent when there is no baseline yet
 *  (the pipeline has never run successfully) or the current source schema matches the baseline
 *  exactly. Mirrors `PipelineAnalyzeProtocol.scala`'s `SourceSchemaDriftResponse`/
 *  `TypeChangedColumnResponse`. */
export interface TypeChangedColumnResponse {
  name: string;
  previousType: string;
  currentType: string;
}
export interface SourceSchemaDriftResponse {
  addedColumns: SchemaField[];
  removedColumns: SchemaField[];
  typeChangedColumns: TypeChangedColumnResponse[];
}

/** One pipeline root's own source schema, keyed by root id. Mirrors the backend's
 *  `RootSourceSchemaResponse` (HEL-913 task 7.2c). */
export interface RootSourceSchemaResponse {
  rootId: string;
  dataSourceName: string;
  sourceSchema: SchemaField[];
}

/** `GET /api/pipelines/:id/analyze` — steps with per-step input/output schema. Mirrors the
 *  backend's `PipelineAnalyzeProtocol.scala` `PipelineAnalyzeResponse` (HEL-907 evaluator-final
 *  round-2 CR5: `outputDataTypeName`/`outputDataTypeId` REMOVED -- neither exists on that case
 *  class; `analyze_pipeline` passes the server JSON through verbatim, so this interface was
 *  purely a stale, unused type-level claim, never an agent-visible defect on its own).
 *  evaluator-final round-3 non-blocking note: `sourceSchemaDrift` was missing entirely -- the
 *  inverse defect (under- rather than over-specification) -- added here for symmetry with the
 *  real 6-field case class (`jsonFormat6`), omitted on the wire when `None` (spray-json drops
 *  `Option = None`), so read as optional here too.
 *  HEL-913 task 7.2c: the retired scalar `sourceDataSourceName`/`sourceSchema` pair is REPLACED
 *  outright by `sourceSchemas` (one entry per root, keyed by root id) -- the `pipeline-analyze-api`
 *  spec delta's own SHALL, unmet until this task (5.9 root-keyed the internal grounding only). */
/** HEL-1092: mirrors `PipelineCostEstimator.CostReason` on the wire (`CostReasonResponse`).
 *  `stepId` omitted on the wire when the reason is pipeline-level, not step-specific. */
export interface CostReasonResponse {
  code: string;
  detail: string;
  stepId?: string;
}

/** HEL-1092: mirrors `PipelineCostEstimator.CostVerdict` on the wire (`CostVerdictResponse`).
 *  Always present on `analyze` (non-concise); deny-by-default -- `autoRunnable` is true iff
 *  `reasons` is empty. `estimatedRows` is omitted on the wire when no estimate was available. */
export interface CostVerdictResponse {
  autoRunnable: boolean;
  estimatedRows?: number;
  stepCount: number;
  reasons: CostReasonResponse[];
  /** False when the caller may not run the pipeline (not owner/editor) OR an enabled step has a
   *  `validationError` (HEL-1266; then `reasons` carries a `step-config-invalid` entry naming the
   *  step). A permission denial carries no reason code. */
  canRun: boolean;
}

/** HEL-1235: one schema-only, NON-BLOCKING analyze finding — mirrors the backend's
 *  `AnalyzeWarningResponse`. Computed from the inferred schemas with no row reads, so a stale
 *  stored schema can yield a misleading hint (the wording states that it is "inferred"). Never
 *  sets a step's `validationError` and never affects `costVerdict.canRun`/`autoRunnable`/`reasons`.
 *  NOT the same as `propose_pipeline`'s `warnings: string[]` (which drive `applyReady`) or a run's
 *  warnings (`run_pipeline`). `stepId` is the proposal's client step id on the proposal analyze. */
export interface AnalyzeWarning {
  stepId: string;
  code:
    | "field-not-in-input-schema"
    | "join-key-type-mismatch"
    | "join-column-renamed"
    | "numeric-op-on-text-field"
    | "text-function-on-numeric-field"
    | "literal-type-mismatch"
    | "invalid-filter-config";
  message: string;
}

export interface PipelineAnalyzeResponse {
  id: string;
  name: string;
  sourceSchemas: RootSourceSchemaResponse[];
  steps: Array<{
    id: string;
    position: number;
    type: string;
    config: unknown;
    inputSchema: SchemaField[];
    outputSchema: SchemaField[];
    validationError: string | null;
  }>;
  sourceSchemaDrift?: SourceSchemaDriftResponse;
  costVerdict: CostVerdictResponse;
  /** HEL-1235: always present (empty when none). */
  warnings: AnalyzeWarning[];
  /** HEL-1648: the caller's permission on the pipeline and nothing else (unlike `costVerdict.canRun` it does not
   *  go false on an invalid step). Full analyze response only. */
  callerRole: "owner" | "editor" | "viewer";
}

/** `GET /api/pipelines/:id/analyze?concise=true` — HEL-914's opt-in per-node projection, reachable
 *  from the MCP surface as of HEL-865 (design.md D5). A WHOLLY SEPARATE top-level shape from
 *  `PipelineAnalyzeResponse` (`{nodes}` vs `{id,name,sourceSchemas,steps}`) — mirrors the backend's
 *  `PipelineAnalyzeProtocol.scala` `PipelineAnalyzeConciseResponse`/`ConciseAnalyzeNode` and
 *  `schemas/pipelines/pipeline-analyze-concise-response.schema.json`. `validationError` is omitted
 *  (not `null`) on the wire when the node has no validation error — spray-json drops `Option = None`. */
export interface ConciseAnalyzeNode {
  path: string;
  op: string;
  validationError?: string;
  /** HEL-1235: this node's non-blocking warning messages; omitted when the node has none. */
  warnings?: string[];
}
export interface PipelineAnalyzeConciseResponse {
  nodes: ConciseAnalyzeNode[];
}

/** `POST /api/pipelines/:id/run` — synchronous run result (rows already written).
 *
 *  HEL-861: `sourceTruncated`/`sourceAvailableRowCount`/`truncationNotice` surface the backend's
 *  1000-row run cap honestly — `sourceTruncated: true` means the run computed everything
 *  (including any filter/sort/aggregate) over only a partial read of the source, and
 *  `truncationNotice` is the server-composed sentence explaining exactly that, verbatim.
 *
 *  HEL-1696: `rows` is a preview of at most the first 10 rows of the run's terminal frame; `rowCount` is the frame's total
 *  and `rowsTruncated` is `true` when the two differ (the full rows are stored: `get_output_rows`). `rowsTruncated` is
 *  optional here so the client tolerates an older server that never sends it. */
export interface RunResultResponse {
  rows: Record<string, unknown>[];
  rowCount: number;
  rowsTruncated?: boolean;
  stepRowCounts?: Record<string, number>;
  sourceRowCount?: number;
  runId?: string;
  sourceTruncated?: boolean;
  sourceAvailableRowCount?: number;
  truncationNotice?: string;
  /** HEL-890: per-source truncation detail -- one entry per truncated read, PRIMARY source
   *  included when the primary itself was truncated, empty when nothing was truncated. This is
   *  the machine-readable form of `truncationNotice`'s prose. */
  truncatedReads?: {
    dataSourceName: string;
    rowsRead: number;
    availableRowCount?: number;
    /** HEL-1013: present only for a paged read that stopped at the row cap; the pages fetched. */
    pagesFetched?: number;
    /** HEL-1012: the row cap this read was held to (the source's `rowCap`, else the default 1000). */
    rowCap: number;
    /** HEL-583: present only when a prefix/glob source left matching objects out; the objects read. */
    objectsRead?: number;
    /** HEL-606: present only for an incremental webhook source that had dropped older rows. */
    olderRowsDropped?: number;
    /** HEL-2279: present only for an incremental SQL source with new rows its last sync did not read. */
    moreRowsWaiting?: boolean;
  }[];
}
