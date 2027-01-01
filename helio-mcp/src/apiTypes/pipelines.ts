/**
 * Pipeline summary, root, schedule, step, run-record and context-details response shapes.
 *
 * Split from `types.ts` (HEL-1945); `types.ts` re-exports everything here. See `types.ts` for what
 * these mirror.
 */

import type { QueryParamsInput, RestPaginationInput, RestRateLimitInput } from "./sources.js";
import type { AnalyzeWarning, PipelineAnalyzeResponse } from "./pipelineAnalyze.js";

export type PagingStopReason = "page_size_clamped" | "next_path_missing";

/** HEL-1901: one paged REST source that stopped early in a run (`PagingStopResponse`). */
export interface PagingStop {
  dataSourceName: string;
  reason: PagingStopReason;
  rowsRead: number;
  message: string;
  requestedPageSize?: number;
  returnedPageSize?: number;
  path?: string;
}

/** HEL-1901: a source's current paging warning (`PagingWarningResponse`). */
export interface PagingWarning {
  reason: PagingStopReason;
  message: string;
  observedAt: string;
}

/** Structural copy of the schema's `TruncatedReadResponse` (types.ts must not import helioApi.ts). */
export interface RunTruncationRead {
  dataSourceName: string;
  rowsRead: number;
  availableRowCount?: number;
  pagesFetched?: number;
  /** HEL-1012: the row cap this read was held to (the source's `rowCap`, else the default 1000). */
  rowCap: number;
  /** HEL-583: present only when a prefix/glob source left matching objects out; the objects read. */
  objectsRead?: number;
  /** HEL-606: present only for an incremental webhook source that had dropped older rows. */
  olderRowsDropped?: number;
  /** HEL-2279: present only for an incremental SQL source with new rows its last sync did not read. */
  moreRowsWaiting?: boolean;
}

/** HEL-873/HEL-1901: the persisted truncation record on a run-history entry. `pagingStops` absent
 *  means not recorded, never none; `[]` means recorded with none. */
export interface RunTruncationRecord {
  truncated: boolean;
  primaryAvailableRowCount?: number;
  reads: RunTruncationRead[];
  notice?: string;
  pagingStops?: PagingStop[];
}

/** One root of a pipeline (HEL-913 R2/R8) — mirrors the backend's
 *  `PipelineProtocol.scala` `PipelineRootSummaryResponse` exactly (three fields,
 *  `jsonFormat3`), position-ordered in `PipelineSummaryResponse.roots`. */
export interface PipelineRootSummaryResponse {
  id: string;
  dataSourceId: string;
  dataSourceName: string;
}

/** `GET /api/pipelines` / `GET /api/pipelines/:id` — summary (no steps). Mirrors the backend's
 *  `PipelineProtocol.scala` `PipelineSummaryResponse` exactly (eight fields, `jsonFormat8`) --
 *  HEL-907 evaluator-final round-2 CR1: `outputDataTypeName`/`outputDataTypeId` REMOVED, since
 *  they haven't existed on this wire shape since HEL-904 (the field was silently `undefined`,
 *  dropped by `JSON.stringify`, never actually reaching an agent). If a caller needs the
 *  pipeline's produced Output id(s), list them via `list_outputs(pipelineId)`.
 *
 *  HEL-913 tasks 7.2a/9.1: the scalar `sourceDataSourceId`/`sourceDataSourceName` pair (the
 *  Stage-1 "lowest-positioned root" convenience fields) is REMOVED outright, replaced by
 *  `roots: PipelineRootSummaryResponse[]` -- a single-root pipeline still has exactly one
 *  entry; a caller that only ever cared about "the" source reads `roots[0]`, which states the
 *  single-root assumption explicitly rather than inheriting it from a field name (design.md
 *  R3: no reader may silently privilege position 0). */
export interface PipelineSummaryResponse {
  id: string;
  name: string;
  roots: PipelineRootSummaryResponse[];
  lastRunStatus: string | null;
  lastRunAt: string | null;
  lastRunRowCount: number | null;
  ownerId?: string | null;
  /** HEL-366: optional free-form grouping tag, set only at create time. Omitted on the wire
   *  when null (spray-json drops `Option = None`) — read as `tag ?? null`. */
  tag?: string | null;
}

/** `POST /api/pipelines`'s `roots[]` element AND `POST /api/pipelines/:id/roots`
 *  (`add_root`)'s request body -- the SAME shape for both (HEL-913 design.md R6, "one shape,
 *  not two"). Mirrors the backend's `CreatePipelineRootRequest` exactly. Exactly one of
 *  `sourceId`/`type` must be given; `csv` is deliberately NOT a supported inline `type` (no
 *  bytes channel exists in a JSON body for the upload path -- create the CSV source first via
 *  `create_csv_data_source` and pass its id via `sourceId`). */
export interface CreatePipelineRootRequest {
  /** Existing-source branch -- id of a caller-owned DataSource to reuse as-is. */
  sourceId?: string;
  /** Inline-source branch -- the new source's kind. HEL-1073: `"static"` remains accepted as a
   *  write-side alias for `"dataset"` for one minor release. */
  type?: "rest_api" | "sql" | "static" | "dataset";
  /** Inline-source branch -- the new source's display name. */
  name?: string;
  sqlConfig?: {
    dialect: string;
    host: string;
    port: number;
    database: string;
    user: string;
    password: string;
    query: string;
    /** HEL-1012: row cap 1..25000 (default 1000). */
    rowCap?: number;
  };
  restConfig?: {
    connectorId?: string;
    url?: string;
    endpoint?: string;
    method?: string;
    queryParams?: QueryParamsInput;
    headers?: Record<string, string>;
    body?: string;
    bodyContentType?: string;
    rootSelector?: string;
    parameters?: Record<string, string>;
    pagination?: RestPaginationInput;
    rateLimit?: RestRateLimitInput;
    /** HEL-1012: row cap 1..25000 (default 1000) and 2xx body limit in bytes 1..16777216 (default 8 MiB). */
    rowCap?: number;
    maxResponseBytes?: number;
  };
  staticConfig?: {
    columns: { name: string; type: string }[];
    rows: unknown[][];
  };
  /** Request-scoped id (never persisted) letting a `steps[]`/`outputs[]` entry in the SAME
   *  `POST /api/pipelines` call name this root via `rootClientId` -- unused by `add_root`. */
  clientId?: string;
}

/** `DELETE /api/pipelines/:id/roots/:rootId` (`remove_root`) response -- mirrors the backend's
 *  `RemovePipelineRootResponse` exactly. Both counts are computed BEFORE the delete, so they
 *  are never undercounted by a DB-level cascade. */
export interface RemovePipelineRootResponse {
  removedStepCount: number;
  removedOutputCount: number;
}

/** `GET`/`PUT /api/pipelines/:id/schedule` (HEL-415) — mirrors the backend's
 *  `PipelineScheduleResponse` (`jsonFormat10`) exactly: `nextRunAt`/
 *  `lastRunAt` are the only optional fields (spray-json drops `Option =
 *  None`); every other field, including `timezone`, is always present. */
export interface PipelineScheduleResponse {
  id: string;
  pipelineId: string;
  kind: string;
  expression: string;
  enabled: boolean;
  timezone: string;
  nextRunAt?: string;
  lastRunAt?: string;
  createdAt: string;
  updatedAt: string;
  /** Present only while the system has set the schedule to 1m: the former interval and why. */
  slowedFrom?: string;
  slowedReason?: string;
}

/** `PUT /api/pipelines/:id/schedule` body — mirrors the backend's
 *  `PutPipelineScheduleRequest(kind, expression, enabled: Option[Boolean],
 *  timezone)` (`jsonFormat4`). `timezone` is REQUIRED server-side; only
 *  `enabled` is optional (absent normalises to `true` server-side — see
 *  `buildSetPipelineScheduleBody` in `tools/scheduleTools.ts`). */
export interface PutPipelineScheduleRequest {
  kind: string;
  expression: string;
  timezone: string;
  enabled?: boolean;
}

/** One step from `GET /api/pipelines/:id/steps`. `config` shape is keyed by
 *  `type` (rename/filter/join/…); passed through untouched. */
export interface PipelineStepResponse {
  id: string;
  type: string;
  position: number;
  config: unknown;
  /** HEL-907/HEL-913: mirrors the backend `PipelineStepResponse` trait's own `parentStepId` --
   *  omitted on the wire (not null) for a trunk (parentless) step. Widened here (HEL-914 task
   *  6.6) because `context.ts`'s lane tree needs it; was already present on the wire, just not
   *  on this narrower client-side type. */
  parentStepId?: string | null;
  /** HEL-913 task 5.9/5.4/7.6a: WHICH pipeline root this step belongs to. Widened alongside
   *  `parentStepId` for the same HEL-914 task 6.6 reason. */
  rootId?: string;
  /** HEL-1069: present ONLY on the `POST /api/pipelines/:id/steps` create response -- the
   *  existing step ids whose parent that insert changed (`[]` when none). */
  reparentedStepIds?: string[];
}

/** One failing assertion rule's detail (HEL-576/HEL-581) — mirrors the
 *  backend's `AssertionFailureDetail`. `field`/`message` are Scala `Option`s
 *  and OMITTED on the wire when `None` (spray-json drops `Option = None`),
 *  so each is `?:` here. */
export interface AssertionFailureDetailResponse {
  kind: string;
  field?: string;
  severity: string;
  message?: string;
}

/** Per-run pass/fail-by-severity assertion summary (HEL-576/HEL-581) —
 *  mirrors the backend's `AssertionSummary`. Every field is REQUIRED on the
 *  wire (backed by a Scala default value, not an `Option`) — zero-valued
 *  (`passed: 0, warnFailed: 0, errorFailed: 0, failures: []`) for a run with
 *  no `assert` steps, never omitted. */
export interface AssertionSummaryResponse {
  passed: number;
  warnFailed: number;
  errorFailed: number;
  failures: AssertionFailureDetailResponse[];
}

/** One item of `GET /api/pipelines/context-details` (HEL-1619): a pipeline's steps (the same
 *  elements as `GET /api/pipelines/:id/steps`) and, when it has ever run, its latest run's
 *  assertion summary (the same value as `run-history[0].assertions`). */
export interface PipelineContextDetailsItemResponse {
  pipelineId: string;
  steps: PipelineStepResponse[];
  /** Omitted (not null) when the pipeline has never run. */
  latestRunAssertions?: AssertionSummaryResponse;
}

export interface PipelineContextDetailsResponse {
  items: PipelineContextDetailsItemResponse[];
}

/** One item of `GET /api/pipelines/context-analyze` (HEL-1625): the `steps` and `warnings` of
 *  `GET /api/pipelines/:id/analyze` for that pipeline, the same elements. A pipeline whose analysis could not
 *  be produced is absent from the response. */
export interface PipelineContextAnalyzeItemResponse {
  pipelineId: string;
  steps: PipelineAnalyzeResponse["steps"];
  warnings: AnalyzeWarning[];
}

export interface PipelineContextAnalyzeResponse {
  items: PipelineContextAnalyzeItemResponse[];
}

/** `GET /api/pipelines/:id/run-history` entry (HEL-581) — mirrors the
 *  backend's `PipelineRunRecord`, sorted most-recent-first (`startedAt
 *  DESC`). `completedAt`/`rowCount`/`errorLog`/`triggeredByTokenId` are
 *  Scala `Option`s and OMITTED on the wire when `None`, so each is `?:`
 *  here; `assertions` is non-optional (backed by a default value, not an
 *  `Option`) and always present. */
export interface PipelineRunRecordResponse {
  id: string;
  pipelineId: string;
  status: string;
  startedAt: string;
  completedAt?: string;
  rowCount?: number;
  errorLog?: string;
  triggerSource: string;
  triggeredByTokenId?: string;
  assertions: AssertionSummaryResponse;
  truncation?: RunTruncationRecord;
}

/** `PATCH /api/pipeline-steps/:id` request body — mirrors the backend's
 *  `UpdatePipelineStepRequest`, MINUS its `type` field (design.md D2):
 *  `PipelineService.updateStep` always 400s on a `type` that differs from the
 *  step's existing kind ("delete and create a new one instead") and no-ops on
 *  a matching one, so there is no successful, meaningful MCP-layer use of it.
 *  `config`/`position` are each independently optional — an omitted field
 *  leaves it unchanged server-side; `config`, when provided, is decoded
 *  against the step's EXISTING kind. This interface is the already-parsed
 *  shape the tool builds a JSON body from; see `updateSchemas.ts`'s
 *  `buildUpdatePipelineStepBody`. */
export interface UpdatePipelineStepRequest {
  config?: Record<string, unknown>;
  position?: number;
}
