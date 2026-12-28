import type { Output } from "./output";
import type { AnalyzeStepResult, SchemaField } from "./pipelineStepAnalyze";
import type { PipelineStep } from "./pipelineStepUnion";

// HEL-910 final sweep: `outputDataTypeName`/`outputDataTypeId` removed from
// `PipelineAnalyzeResponse`, `Pipeline`, and `PipelineSummary` -- the
// backend's real wire shapes (`PipelineAnalyzeProtocol.scala`,
// `PipelineProtocol.scala`) have never carried these fields, and nothing in
// this codebase read them off any of these types (the only reader,
// `selectPipelineNameByOutputTypeId`, was itself dead -- zero non-test
// consumers -- and was removed alongside these fields; see HEL-910
// evaluation-1.md CR1).
// HEL-969: mirrors the backend's per-root analyze response shape -- one
// entry per pipeline root, replacing the single scalar name/schema pair
// HEL-913 retired when it moved a pipeline's source from a scalar to a
// `roots[]` array (`PipelineAnalyzeProtocol.scala`).
//
// A per-root display name is deliberately OMITTED here, not missing a
// rename. At the time HEL-969 wrote this, the analyze wire response sent
// one spelled with a `source`-prefix that this ticket's AC3 barred from
// appearing anywhere under `frontend/src` (a mechanical grep, comments
// included), leaving no name that was both AC3-compliant and truthful.
//
// HEL-975 has since renamed that backend field to `dataSourceName`,
// matching the sibling `PipelineRootSummaryResponse.dataSourceName`
// convention -- so a truthful, AC3-compliant name is now available. The
// field remains omitted here anyway, not because a name is unavailable but
// because nothing in this codebase reads it today (grep-confirmed zero
// consumers); adding it back with no consumer would be unrequested scope.
// Extra JSON keys are unremarkable in TypeScript, so this is a safe,
// honest gap, not a lossy one. The next person who needs this value should
// add `dataSourceName: string` here under its real name, not re-guess one.
export interface RootSourceSchema {
  rootId: string;
  sourceSchema: SchemaField[];
}

// HEL-1092: mirrors `PipelineCostEstimator.CostReason` / `CostVerdict` on the wire
// (`PipelineAnalyzeProtocol.scala`'s `CostReasonResponse`/`CostVerdictResponse`). Always
// present on `analyze` (non-concise); deny-by-default -- `autoRunnable` is true iff `reasons`
// is empty.
export interface CostReason {
  code: string;
  detail: string;
  stepId?: string;
}

// HEL-1096 design.md D1: true iff the requesting user is the pipeline's owner or holds an
// editor grant on it -- the same check `POST /api/pipelines/:id/run` enforces -- set
// regardless of `autoRunnable`.
export interface CostVerdict {
  autoRunnable: boolean;
  estimatedRows?: number;
  stepCount: number;
  reasons: CostReason[];
  canRun: boolean;
}

// HEL-1235: one schema-only, NON-BLOCKING analyze finding (`PipelineAnalyzeProtocol.scala`'s
// `AnalyzeWarningResponse`). Computed from the inferred schemas with no row reads, so it can be a
// misleading hint when a stored schema is stale. Never sets `validationError`, never affects `costVerdict`; shown on the StepCard (HEL-1414).
export type AnalyzeWarningCode =
  | "field-not-in-input-schema"
  | "join-key-type-mismatch"
  | "join-column-renamed"
  | "numeric-op-on-text-field"
  | "text-function-on-numeric-field"
  | "invalid-filter-config"
  | "literal-type-mismatch";

export interface AnalyzeWarning {
  stepId: string;
  code: AnalyzeWarningCode;
  message: string;
}

export interface PipelineAnalyzeResponse {
  id: string;
  name: string;
  sourceSchemas: RootSourceSchema[];
  steps: AnalyzeStepResult[];
  costVerdict: CostVerdict;
  // The backend always sends this (empty when there are none).
  warnings: AnalyzeWarning[];
  // HEL-1648: the caller's permission on the pipeline and nothing else (unlike `costVerdict.canRun` it does not
  // go false on an invalid step). Gates sampling of a shared pipeline's sources.
  callerRole: PipelineCallerRole;
}

export type PipelineCallerRole = "owner" | "editor" | "viewer";

// HEL-1235: the opt-in `?concise=true` per-node shape; `warnings` (messages only) is omitted on
// nodes without any. No frontend caller consumes the concise shape today.
export interface ConciseAnalyzeNode {
  path: string;
  op: string;
  validationError?: string;
  warnings?: string[];
}

// Extracted from `types/models.ts` in CS4 cycle 1.

export interface Pipeline {
  id: string;
  name: string;
}

// HEL-969: mirrors the backend's `PipelineRootSummaryResponse` -- a pipeline
// binds to one or more sources via `roots[]`, not the pair of removed
// scalar id/name fields HEL-913 retired.
export interface PipelineRoot {
  id: string;
  dataSourceId: string;
  dataSourceName: string;
}

// HEL-968 task 7.1: mirrors the backend's `RemovePipelineRootResponse` (R7
// phase 2 step 3) -- `DELETE /api/pipelines/:id/roots/:rootId`'s response,
// reporting what the removal destroyed so the caller can surface it without
// re-deriving the count client-side.
export interface RemovePipelineRootResponse {
  removedStepCount: number;
  removedOutputCount: number;
}

export interface PipelineSummary {
  id: string;
  name: string;
  roots: PipelineRoot[];
  lastRunStatus: "succeeded" | "failed" | null;
  lastRunAt: string | null;
  lastRunRowCount: number | null;
  // HEL-873: `null`/absent means NOT RECORDED (predates this capability) --
  // a distinct state from `false`, never rendered as "complete". See
  // `RunTruncationRecord`'s own doc.
  lastRunTruncated?: boolean | null;
  // HEL-1579 (V135): the latest run's per-step row counts, step id -> count. Absent/`null` means NOT
  // RECORDED (never run, or the latest run failed/was blocked/reaped): the spine shows "—", never 0.
  lastRunStepRowCounts?: Record<string, number> | null;
  ownerId?: string | null;
  // HEL-1022: "last edited", distinct from `lastRunAt` ("last run", `null` for a never-run
  // pipeline) -- the field the pipelines list's default recency sort actually needs. The wire
  // response always includes these (backend default `""` only for a not-yet-persisted preview
  // DTO); optional here so existing fixtures/mocks built before this field existed don't all
  // need updating just to satisfy the type.
  createdAt?: string;
  updatedAt?: string;
  /** HEL-2077: present ONLY on the items of `GET /api/pipelines`: the caller's role on that pipeline (`owner` for their
   *  own and on every item of an owner-only list; `editor`/`viewer` on one shared with them). Read it through
   *  `pipelineListRole`, never directly. */
  accessRole?: PipelineCallerRole;
  /** HEL-1629: present ONLY on `GET /api/pipelines/:id` (never the list): the `pipeline` fingerprint
   *  `POST /api/pipelines/:id/draft/save` compares in its own transaction. */
  fingerprint?: string;
  /** HEL-2288: present only on `GET` and `PATCH /api/pipelines/:id`, and only when the pipeline uses a source that bills
   *  for every read: the ids of those sources. */
  billedSourceIds?: string[];
  /** HEL-1629: present only on `GET /api/pipelines/:id?definition=true`: the steps and Outputs `fingerprint` was computed
   *  from, read from the SAME snapshot. This is what a draft is based on. */
  definition?: { steps: PipelineStep[]; outputs: Output[] };
}

export type RunStatus = "queued" | "running" | "succeeded" | "failed";

export interface RunStatusResponse {
  runId: string;
  status: RunStatus;
  /** At most the first 10 rows of the run (HEL-1696); `rowCount` is the total. */
  rows?: Record<string, unknown>[];
  rowCount?: number;
  rowsTruncated?: boolean;
  error?: string;
}

// HEL-576: `AssertionSummary` is always present on `PipelineRunRecord`,
// zero-valued (not absent/undefined) for a run with no `assert` steps —
// mirrors the backend's `AssertionSummary` default-valued convention so
// consumers never need to null-check it.
export interface AssertionFailureDetail {
  kind: string;
  field: string | null;
  severity: "warn" | "error";
  message: string | null;
}

export interface AssertionSummary {
  passed: number;
  warnFailed: number;
  errorFailed: number;
  failures: AssertionFailureDetail[];
}

// HEL-873: mirrors the backend's `TruncatedReadResponse` (one entry per
// truncated read, primary included).
export interface TruncatedReadRecord {
  dataSourceName: string;
  rowsRead: number;
  // spray-json OMITS a `None` Option field from the wire rather than sending `null`
  // (skeptic-final-1.md non-blocking note) -- optional, not `| null`-required, to match what the
  // backend's `TruncatedReadResponse` (jsonFormat3 over `Option[Long]`) actually sends.
  availableRowCount?: number | null;
}

// HEL-873: the persisted three-state truncation signal on a run record.
// `truncated` is derived, never independently writable. `reads` is ALWAYS
// present when this whole object is present -- empty on a recorded, complete
// run (present-and-empty beats absent, HEL-890). This object being absent on
// `PipelineRunRecord.truncation` (`undefined`) is the distinct NOT-RECORDED
// state -- never collapsed into `truncated: false`.
export interface RunTruncationRecord {
  truncated: boolean;
  // Both fields below are optional, not `| null`-required (skeptic-final-1.md non-blocking
  // note): spray-json omits an absent `Option[Long]`/`Option[String]` field from the wire rather
  // than sending `null` -- a live complete run returns `{"truncated":false,"reads":[]}`, with
  // neither key present at all. Every reader already treats them as possibly-missing
  // (`?.primaryAvailableRowCount`/`?.notice ?? null`), so this only makes the type honest.
  primaryAvailableRowCount?: number | null;
  reads: TruncatedReadRecord[];
  notice?: string | null;
  // HEL-1901: one entry per source whose paged read stopped after page one without an error in this run. Absent is
  // NOT RECORDED (an older run, or a value the server could not read) and renders nothing; `[]` is recorded, none.
  pagingStops?: PagingStopRecord[];
}

export type PagingStopReason = "page_size_clamped" | "next_path_missing";

// HEL-1901: `message` is composed by the server when the record is read; show it verbatim.
export interface PagingStopRecord {
  dataSourceName: string;
  reason: PagingStopReason;
  rowsRead: number;
  message: string;
  requestedPageSize?: number;
  returnedPageSize?: number;
  path?: string;
}

/** Every value the backend writes as a run's trigger source (`TriggerSource` in `PipelineRunService.scala`); the run-record
 *  schema's `triggerSource` enum lists the same four (held by `runHistory.contract.test.ts`). */
export const TRIGGER_SOURCES = ["manual", "scheduled", "external", "auto-run"] as const;
export type TriggerSource = (typeof TRIGGER_SOURCES)[number];

export interface PipelineRunRecord {
  id: string;
  pipelineId: string;
  status: "queued" | "running" | "succeeded" | "failed" | "dry_run";
  startedAt: string;
  completedAt: string | null;
  rowCount: number | null;
  errorLog: string | null;
  triggerSource: TriggerSource;
  assertions: AssertionSummary;
  // Absent means NOT RECORDED -- see `RunTruncationRecord`'s own doc.
  truncation?: RunTruncationRecord;
}

export type GrantRole = "viewer" | "editor";

export interface PermissionGrant {
  granteeId: string | null;
  role: GrantRole;
  createdAt: string;
}
