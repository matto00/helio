// Config interfaces of the pipeline step union (split out of pipelineStep.ts, HEL-1966; moved verbatim).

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
