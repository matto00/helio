// Default config seeds per op kind (split out of stepNarrowing.ts, HEL-1966; moved verbatim).

import type {
  AggregateConfig as AggregateConfigType,
  AnalyzeWithAiConfig as AnalyzeWithAiConfigType,
  AssertConfig as AssertConfigType,
  CastConfig as CastConfigType,
  ChunkByTokenCountConfig as ChunkByTokenCountConfigType,
  ComputeConfig as ComputeConfigType,
  ConvertFormatConfig as ConvertFormatConfigType,
  DateBucketConfig as DateBucketConfigType,
  DedupeConfig as DedupeConfigType,
  ExtractHeadingsConfig as ExtractHeadingsConfigType,
  FillNullConfig as FillNullConfigType,
  FilterConfig as FilterConfigType,
  GenerateTextConfig as GenerateTextConfigType,
  LimitConfig as LimitConfigType,
  LookupConfig as LookupConfigType,
  PipelineStepConfig,
  PivotConfig as PivotConfigType,
  RenameConfig as RenameConfigType,
  SelectConfig as SelectConfigType,
  SortConfig as SortConfigType,
  SplitTextConfig as SplitTextConfigType,
  StringOpsConfig as StringOpsConfigType,
  UnionConfig as UnionConfigType,
  UnpivotConfig as UnpivotConfigType,
  UpsertSourceConfig as UpsertSourceConfigType,
  WindowConfig as WindowConfigType,
} from "../types/pipelineStep";

/** Empty / default config per kind. Matches the seed shapes used in the
 *  `handleAddStep` flow — kept as a single source of truth so seeding new
 *  steps and parsing the absence of persisted config (legacy in-flight steps
 *  with no body) produce the same shape. */
export function defaultConfigFor(kind: string): PipelineStepConfig {
  switch (kind) {
    case "select":
      return { fields: [] } as SelectConfigType;
    case "rename":
      return { renames: {} } as RenameConfigType;
    case "cast":
      return { casts: {} } as CastConfigType;
    case "filter":
      return { combinator: "AND", conditions: [] } as FilterConfigType;
    case "compute":
      return { column: "", expression: "", type: "number" } as ComputeConfigType;
    case "aggregate":
      return { groupBy: [], aggregations: [] } as AggregateConfigType;
    case "limit":
      return { count: 100 } as LimitConfigType;
    case "sort":
      return { sortBy: [] } as SortConfigType;
    case "join":
      return {
        secondaryInput: { kind: "source", dataSourceId: "" },
        joinKey: "",
        joinType: "inner",
      };
    case "groupby":
      return { groupBy: [], aggColumn: "", aggFunction: "sum" };
    case "splittext":
      return {
        field: "",
        mode: "paragraph",
        headingLevel: 1,
        indexField: "segmentIndex",
      } as SplitTextConfigType;
    case "extractheadings":
      return {
        field: "",
        indexField: "headingIndex",
        levelField: "headingLevel",
      } as ExtractHeadingsConfigType;
    case "chunkbytokencount":
      return {
        field: "",
        targetTokenCount: 500,
        encoding: "o200k_base",
        indexField: "chunkIndex",
        tokenCountField: "tokenCount",
      } as ChunkByTokenCountConfigType;
    case "datebucket":
      return { field: "", granularity: "day" } as DateBucketConfigType;
    case "pivot":
      return { index: [], column: "", values: "", agg: "sum" } as PivotConfigType;
    case "window":
      return {
        partitionBy: [],
        orderBy: [],
        function: "row_number",
        outputColumn: "",
      } as WindowConfigType;
    case "unpivot":
      return {
        idVars: [],
        valueVars: [],
        varName: "variable",
        valueName: "value",
      } as UnpivotConfigType;
    case "dedupe":
      return { keys: [], keep: "first" } as DedupeConfigType;
    case "fillnull":
      return { columns: [], strategy: "constant", value: null } as FillNullConfigType;
    case "stringops":
      return {
        operation: "trim",
        field: "",
        outputColumn: "",
        pattern: null,
        separator: null,
        index: null,
        fields: null,
      } as StringOpsConfigType;
    case "union":
      return {
        secondaryInput: { kind: "source", dataSourceId: "" },
        mode: "byPosition",
      } as UnionConfigType;
    case "lookup":
      return {
        secondaryInput: { kind: "source", dataSourceId: "" },
        sourceKey: "",
        lookupKey: "",
        columns: [],
      } as LookupConfigType;
    case "assert":
      return { rules: [] } as AssertConfigType;
    case "upsertsource":
      // design.md Decision 3/4: `target` is deliberately ABSENT (no synthesized default --
      // HEL-386/620 precedent), `mode` is explicitly seeded to "append" (the toggle's own
      // visible initial selection, matching the backend's own absent-`mode` decode default).
      return { mode: "append" } as UpsertSourceConfigType;
    case "convertformat":
      // design.md D3 -- `from`/`to` are DELIBERATELY ABSENT, not seeded `""`
      // like every sibling string field: a present-and-empty pair is
      // rejected 422 by the backend's `pairError`, while an absent pair
      // passes. This is the load-bearing seed the whole trap this ticket
      // exists to avoid turns on.
      return { field: "" } as ConvertFormatConfigType;
    case "analyzewithai":
      // No honest complete seed exists (design.md D3) -- this kind defers
      // its create until the card's own local state satisfies
      // `isCompleteAiStepConfig`, so this shape is only ever read by the
      // card's own initial local state, never POSTed as-is.
      return { inputField: "", instruction: "", outputSchema: [] } as AnalyzeWithAiConfigType;
    case "generatetext":
      // Same deferred-create rationale as `analyzewithai` above.
      return { inputField: "", instruction: "", outputField: "" } as GenerateTextConfigType;
    default:
      return { fields: [] } as SelectConfigType;
  }
}
