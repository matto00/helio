import type { Output } from "./output";

// PipelineStep — discriminated union over `type` (CS2c-3a wire shape).
//
// Each subtype carries its own typed `config` shape — no JSON.parse /
// JSON.stringify at consumer sites. Use the `type` discriminator to narrow
// before accessing config fields. Extracted from `./models.ts` so the panel
// + pipeline-step ADTs each live in their own file.

export interface RenameConfig {
  renames: Record<string, string>;
}
export interface FilterCondition {
  field: string;
  operator: string;
  value?: string | null;
}
export interface FilterConfig {
  combinator: string;
  conditions: FilterCondition[];
}
// HEL-911 (design.md Decisions 1/1a): the discriminated secondary input shared by
// join/union/lookup, replacing each op's flat second-source id field
// (rightDataSourceId/otherDataSourceId/referenceDataSourceId). No legacy shape --
// a config still carrying the flat field is rejected by the backend, not silently
// upgraded.
export type SecondaryInput =
  | { kind: "source"; dataSourceId: string }
  | { kind: "lane"; stepId: string };

export interface JoinConfig {
  secondaryInput: SecondaryInput;
  joinKey: string;
  joinType: string;
}
export interface ComputeConfig {
  column: string;
  expression: string;
  type?: string | null;
}
export interface GroupByConfig {
  groupBy: string[];
  aggColumn: string;
  aggFunction: string;
}
export interface CastConfig {
  casts: Record<string, string>;
}
export interface SelectConfig {
  fields: string[];
}
export interface LimitConfig {
  count: number;
}
export interface SortKey {
  field: string;
  direction: string;
}
export interface SortConfig {
  sortBy: SortKey[];
}
export interface AggregateField {
  name: string;
  type: string;
}
export interface Aggregation {
  alias: string;
  fn: string;
  field: string;
  /** Percentile position, 0-100 inclusive. Required for, and only valid on, `percentile`. */
  p?: number;
}
export interface AggregateConfig {
  groupBy: AggregateField[];
  aggregations: Aggregation[];
}
export interface SplitTextConfig {
  field: string;
  mode: "paragraph" | "heading";
  headingLevel: number;
  indexField: string;
}
export interface ExtractHeadingsConfig {
  field: string;
  indexField: string;
  levelField: string;
}
export interface ChunkByTokenCountConfig {
  field: string;
  targetTokenCount: number;
  encoding: "o200k_base" | "cl100k_base";
  indexField: string;
  tokenCountField: string;
}
export interface DateBucketConfig {
  field: string;
  granularity: "day" | "week" | "month" | "quarter" | "year";
  outputColumn?: string | null;
}
export interface PivotConfig {
  index: string[];
  column: string;
  values: string;
  agg: "sum" | "count" | "avg" | "min" | "max" | "first";
}
export type WindowFunction =
  | "row_number"
  | "rank"
  | "dense_rank"
  | "running_sum"
  | "lag"
  | "lead"
  | "rolling_avg"
  | "rolling_sum"
  | "rolling_min"
  | "rolling_max"
  | "rolling_count";
export interface WindowConfig {
  partitionBy: string[];
  orderBy: SortKey[];
  function: WindowFunction;
  field?: string | null;
  outputColumn: string;
  offset?: number | null;
  /** HEL-1316: rolling_* only. An integer in 1..1000. */
  frameSize?: number | null;
  /** HEL-1316: rolling_* only; the server defaults an absent value to "rows". */
  frameUnit?: "rows" | "days" | null;
}
export interface UnpivotConfig {
  idVars: string[];
  valueVars: string[];
  varName: string;
  valueName: string;
}
export interface DedupeConfig {
  keys: string[];
  keep: "first" | "last";
}
export type FillNullStrategy = "constant" | "forwardFill" | "mean" | "median" | "mode";
export interface FillNullConfig {
  columns: string[];
  strategy: FillNullStrategy;
  value?: string | null;
}
export type StringOpsOperation = "trim" | "upper" | "lower" | "split" | "extractRegex" | "concat";
export interface StringOpsConfig {
  operation: StringOpsOperation;
  field: string;
  outputColumn: string;
  pattern?: string | null;
  separator?: string | null;
  index?: number | null;
  fields?: string[] | null;
}
export type UnionMode = "byPosition" | "byName";
export interface UnionConfig {
  secondaryInput: SecondaryInput;
  mode: UnionMode;
}
export interface LookupConfig {
  secondaryInput: SecondaryInput;
  sourceKey: string;
  lookupKey: string;
  columns: string[];
}
export interface AssertRule {
  kind: string;
  field?: string | null;
  params: Record<string, unknown>;
  severity: string;
}
export interface AssertConfig {
  rules: AssertRule[];
}
// HEL-1102 (design.md Decision 1/4): mirrors the backend's `UpsertTarget`
// (`UpsertSourceConfig.scala`) -- a `kind`-discriminated target object,
// matching `SecondaryInput`'s established two-case-object convention rather
// than a flat id field. `mode` is a plain string on the wire (not a closed
// union type there — `UpsertMode.All` is a runtime Vector, not a Scala enum),
// narrowed to `"append" | "replace"` here since those are the only two
// values the write path accepts.
export type UpsertTarget =
  | { kind: "newSource"; name: string }
  | { kind: "existingSource"; dataSourceId: string };
export type UpsertMode = "append" | "replace";
export interface UpsertSourceConfig {
  // Absent on an incomplete draft (design.md Decision 3) -- the backend's
  // own `decode` tolerates an absent `target` the same way.
  target?: UpsertTarget;
  mode: UpsertMode;
}

// HEL-1109 (design.md D2/D3): `from`/`to` are deliberately optional -- the
// seed omits both (an absent pair passes `pairError`; a present-and-empty
// pair is rejected 422), and a legacy/agent-authored step may carry a pair
// outside `SupportedPairs`, which the card must preserve rather than coerce.
export type ConvertFormatFrom = "csv" | "json" | "text" | "markdown";
export type ConvertFormatTo = "csv" | "json" | "text" | "markdown";
export interface ConvertFormatConfig {
  field: string;
  from?: ConvertFormatFrom;
  to?: ConvertFormatTo;
  outputField?: string | null;
}

// HEL-1109 (design.md D4): order is contractual -- an ordered array, never
// an object (spray-json would re-sort JsObject keys).
export type OutputSchemaFieldType = "string" | "integer" | "float" | "boolean";
export interface OutputSchemaField {
  name: string;
  type: OutputSchemaFieldType;
}
export interface AnalyzeWithAiConfig {
  inputField: string;
  instruction: string;
  outputSchema: OutputSchemaField[];
}

export interface GenerateTextConfig {
  inputField: string;
  instruction: string;
  outputField: string;
}

interface BasePipelineStep {
  id: string;
  pipelineId: string;
  position: number;
  createdAt: string;
  updatedAt: string;
  // HEL-412: the backend always serializes `enabled` (never omitted), but
  // this field stays `Option`-shaped on the wire type per the codebase's
  // spray-json Option-omission precedent — normalized to a real boolean
  // (`enabled ?? true`) at the service boundary in `pipelineService.ts`.
  enabled?: boolean;
  // HEL-908 task 3.4: mirrors the backend `PipelineStepProtocol.parentStepId`
  // (HEL-904/HEL-906) — `None`/absent for the pipeline's root step, otherwise
  // the id of the step this one is chained under. A step reached through its
  // parent's position-0 child is a TRUNK continuation; any other child is a
  // TAIL root (design.md decision 1). Never omitted by the backend for a
  // persisted step, but stays optional here since a freshly created
  // (not-yet-persisted) local `Step` may not have one yet.
  parentStepId?: string | null;
  // HEL-968 task 2.1/2.2: mirrors the backend `PipelineStepProtocol.rootId`
  // (HEL-913 task 7.6a) -- the id of the `PipelineRoot` this step's lane
  // originates from. Never omitted by the backend for a persisted step
  // (every `fromDomain` call site passes it), but stays optional here for
  // the same not-yet-persisted-local-step reason `parentStepId` does.
  rootId?: string | null;
}

export interface RenameStep extends BasePipelineStep {
  type: "rename";
  config: RenameConfig;
}
export interface FilterStep extends BasePipelineStep {
  type: "filter";
  config: FilterConfig;
}
export interface JoinStep extends BasePipelineStep {
  type: "join";
  config: JoinConfig;
}
export interface ComputeStep extends BasePipelineStep {
  type: "compute";
  config: ComputeConfig;
}
export interface GroupByStep extends BasePipelineStep {
  type: "groupby";
  config: GroupByConfig;
}
export interface CastStep extends BasePipelineStep {
  type: "cast";
  config: CastConfig;
}
export interface SelectStep extends BasePipelineStep {
  type: "select";
  config: SelectConfig;
}
export interface LimitStep extends BasePipelineStep {
  type: "limit";
  config: LimitConfig;
}
export interface SortStep extends BasePipelineStep {
  type: "sort";
  config: SortConfig;
}
export interface AggregateStep extends BasePipelineStep {
  type: "aggregate";
  config: AggregateConfig;
}
export interface SplitTextStep extends BasePipelineStep {
  type: "splittext";
  config: SplitTextConfig;
}
export interface ExtractHeadingsStep extends BasePipelineStep {
  type: "extractheadings";
  config: ExtractHeadingsConfig;
}
export interface ChunkByTokenCountStep extends BasePipelineStep {
  type: "chunkbytokencount";
  config: ChunkByTokenCountConfig;
}
export interface DateBucketStep extends BasePipelineStep {
  type: "datebucket";
  config: DateBucketConfig;
}
export interface PivotStep extends BasePipelineStep {
  type: "pivot";
  config: PivotConfig;
}
export interface WindowStep extends BasePipelineStep {
  type: "window";
  config: WindowConfig;
}
export interface UnpivotStep extends BasePipelineStep {
  type: "unpivot";
  config: UnpivotConfig;
}
export interface DedupeStep extends BasePipelineStep {
  type: "dedupe";
  config: DedupeConfig;
}
export interface FillNullStep extends BasePipelineStep {
  type: "fillnull";
  config: FillNullConfig;
}
export interface StringOpsStep extends BasePipelineStep {
  type: "stringops";
  config: StringOpsConfig;
}
export interface UnionStep extends BasePipelineStep {
  type: "union";
  config: UnionConfig;
}
export interface LookupStep extends BasePipelineStep {
  type: "lookup";
  config: LookupConfig;
}
export interface AssertStep extends BasePipelineStep {
  type: "assert";
  config: AssertConfig;
}
export interface UpsertSourceStep extends BasePipelineStep {
  type: "upsertsource";
  config: UpsertSourceConfig;
}
export interface ConvertFormatStep extends BasePipelineStep {
  type: "convertformat";
  config: ConvertFormatConfig;
}
export interface AnalyzeWithAiStep extends BasePipelineStep {
  type: "analyzewithai";
  config: AnalyzeWithAiConfig;
}
export interface GenerateTextStep extends BasePipelineStep {
  type: "generatetext";
  config: GenerateTextConfig;
}

export type PipelineStep =
  | RenameStep
  | FilterStep
  | JoinStep
  | ComputeStep
  | GroupByStep
  | CastStep
  | SelectStep
  | LimitStep
  | SortStep
  | AggregateStep
  | SplitTextStep
  | ExtractHeadingsStep
  | ChunkByTokenCountStep
  | DateBucketStep
  | PivotStep
  | WindowStep
  | UnpivotStep
  | DedupeStep
  | FillNullStep
  | StringOpsStep
  | UnionStep
  | LookupStep
  | AssertStep
  | UpsertSourceStep
  | ConvertFormatStep
  | AnalyzeWithAiStep
  | GenerateTextStep;

export type PipelineStepConfig =
  | RenameConfig
  | FilterConfig
  | JoinConfig
  | ComputeConfig
  | GroupByConfig
  | CastConfig
  | SelectConfig
  | LimitConfig
  | SortConfig
  | AggregateConfig
  | SplitTextConfig
  | ExtractHeadingsConfig
  | ChunkByTokenCountConfig
  | DateBucketConfig
  | PivotConfig
  | WindowConfig
  | UnpivotConfig
  | DedupeConfig
  | FillNullConfig
  | StringOpsConfig
  | UnionConfig
  | LookupConfig
  | AssertConfig
  | UpsertSourceConfig
  | ConvertFormatConfig
  | AnalyzeWithAiConfig
  | GenerateTextConfig;

export type PipelineStepKind = PipelineStep["type"];

// Compile-time proof that `PipelineStepKind` (derived from `PipelineStep`)
// actually admits the three new kinds -- a passing `typecheck` alone proves
// nothing here since a mistakenly-omitted union member would still typecheck
// as a narrower derived type.
type _AdmitsNewKinds = "convertformat" extends PipelineStepKind
  ? "analyzewithai" extends PipelineStepKind
    ? "generatetext" extends PipelineStepKind
      ? true
      : never
    : never
  : never;
const _admitsNewKinds: _AdmitsNewKinds = true;
void _admitsNewKinds;

export interface SchemaField {
  name: string;
  type: string;
}

interface BaseAnalyzeStep {
  id: string;
  position: number;
  inputSchema: SchemaField[];
  outputSchema: SchemaField[];
  validationError?: string;
}

export interface RenameAnalyzeStep extends BaseAnalyzeStep {
  type: "rename";
  config: RenameConfig;
}
export interface FilterAnalyzeStep extends BaseAnalyzeStep {
  type: "filter";
  config: FilterConfig;
}
export interface JoinAnalyzeStep extends BaseAnalyzeStep {
  type: "join";
  config: JoinConfig;
}
export interface ComputeAnalyzeStep extends BaseAnalyzeStep {
  type: "compute";
  config: ComputeConfig;
}
export interface GroupByAnalyzeStep extends BaseAnalyzeStep {
  type: "groupby";
  config: GroupByConfig;
}
export interface CastAnalyzeStep extends BaseAnalyzeStep {
  type: "cast";
  config: CastConfig;
}
export interface SelectAnalyzeStep extends BaseAnalyzeStep {
  type: "select";
  config: SelectConfig;
}
export interface LimitAnalyzeStep extends BaseAnalyzeStep {
  type: "limit";
  config: LimitConfig;
}
export interface SortAnalyzeStep extends BaseAnalyzeStep {
  type: "sort";
  config: SortConfig;
}
export interface AggregateAnalyzeStep extends BaseAnalyzeStep {
  type: "aggregate";
  config: AggregateConfig;
}
export interface SplitTextAnalyzeStep extends BaseAnalyzeStep {
  type: "splittext";
  config: SplitTextConfig;
}
export interface ExtractHeadingsAnalyzeStep extends BaseAnalyzeStep {
  type: "extractheadings";
  config: ExtractHeadingsConfig;
}
export interface ChunkByTokenCountAnalyzeStep extends BaseAnalyzeStep {
  type: "chunkbytokencount";
  config: ChunkByTokenCountConfig;
}
export interface DateBucketAnalyzeStep extends BaseAnalyzeStep {
  type: "datebucket";
  config: DateBucketConfig;
}
export interface PivotAnalyzeStep extends BaseAnalyzeStep {
  type: "pivot";
  config: PivotConfig;
}
export interface WindowAnalyzeStep extends BaseAnalyzeStep {
  type: "window";
  config: WindowConfig;
}
export interface UnpivotAnalyzeStep extends BaseAnalyzeStep {
  type: "unpivot";
  config: UnpivotConfig;
}
export interface DedupeAnalyzeStep extends BaseAnalyzeStep {
  type: "dedupe";
  config: DedupeConfig;
}
export interface FillNullAnalyzeStep extends BaseAnalyzeStep {
  type: "fillnull";
  config: FillNullConfig;
}
export interface StringOpsAnalyzeStep extends BaseAnalyzeStep {
  type: "stringops";
  config: StringOpsConfig;
}
export interface UnionAnalyzeStep extends BaseAnalyzeStep {
  type: "union";
  config: UnionConfig;
}
export interface LookupAnalyzeStep extends BaseAnalyzeStep {
  type: "lookup";
  config: LookupConfig;
}
export interface AssertAnalyzeStep extends BaseAnalyzeStep {
  type: "assert";
  config: AssertConfig;
}
export interface UpsertSourceAnalyzeStep extends BaseAnalyzeStep {
  type: "upsertsource";
  config: UpsertSourceConfig;
}
export interface ConvertFormatAnalyzeStep extends BaseAnalyzeStep {
  type: "convertformat";
  config: ConvertFormatConfig;
}
export interface AnalyzeWithAiAnalyzeStep extends BaseAnalyzeStep {
  type: "analyzewithai";
  config: AnalyzeWithAiConfig;
}
export interface GenerateTextAnalyzeStep extends BaseAnalyzeStep {
  type: "generatetext";
  config: GenerateTextConfig;
}

export type AnalyzeStepResult =
  | RenameAnalyzeStep
  | FilterAnalyzeStep
  | JoinAnalyzeStep
  | ComputeAnalyzeStep
  | GroupByAnalyzeStep
  | CastAnalyzeStep
  | SelectAnalyzeStep
  | LimitAnalyzeStep
  | SortAnalyzeStep
  | AggregateAnalyzeStep
  | SplitTextAnalyzeStep
  | ExtractHeadingsAnalyzeStep
  | ChunkByTokenCountAnalyzeStep
  | DateBucketAnalyzeStep
  | PivotAnalyzeStep
  | WindowAnalyzeStep
  | UnpivotAnalyzeStep
  | DedupeAnalyzeStep
  | FillNullAnalyzeStep
  | StringOpsAnalyzeStep
  | UnionAnalyzeStep
  | LookupAnalyzeStep
  | AssertAnalyzeStep
  | UpsertSourceAnalyzeStep
  | ConvertFormatAnalyzeStep
  | AnalyzeWithAiAnalyzeStep
  | GenerateTextAnalyzeStep;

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
// misleading hint when a stored schema is stale. Never sets a step's `validationError` and never
// affects `costVerdict`. Rendered on the warned step's StepCard (HEL-1414).
export type AnalyzeWarningCode =
  | "field-not-in-input-schema"
  | "join-key-type-mismatch"
  | "join-column-renamed"
  | "numeric-op-on-text-field"
  | "text-function-on-numeric-field"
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
  /** HEL-1629: present ONLY on `GET /api/pipelines/:id` (never the list): the `pipeline` fingerprint
   *  `POST /api/pipelines/:id/draft/save` compares in its own transaction. */
  fingerprint?: string;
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
