// Per-kind narrowing helpers, select through window (split out of stepNarrowing.ts, HEL-1966; moved verbatim).

import type {
  AggregateConfig as AggregateConfigType,
  CastConfig as CastConfigType,
  ChunkByTokenCountConfig as ChunkByTokenCountConfigType,
  ComputeConfig as ComputeConfigType,
  DateBucketConfig as DateBucketConfigType,
  DedupeConfig as DedupeConfigType,
  ExtractHeadingsConfig as ExtractHeadingsConfigType,
  FillNullConfig as FillNullConfigType,
  FilterConfig as FilterConfigType,
  LimitConfig as LimitConfigType,
  PivotConfig as PivotConfigType,
  RenameConfig as RenameConfigType,
  SelectConfig as SelectConfigType,
  SortConfig as SortConfigType,
  SplitTextConfig as SplitTextConfigType,
  StringOpsConfig as StringOpsConfigType,
  UnpivotConfig as UnpivotConfigType,
  WindowConfig as WindowConfigType,
} from "../types/pipelineStep";
import type { Step } from "../types/step";
import type { AggregateConfigValue } from "../ui/stepConfigs/AggregateConfig";
import type { ChunkByTokenCountConfigValue } from "../ui/stepConfigs/ChunkByTokenCountConfig";
import type { ComputeConfigValue } from "../ui/stepConfigs/ComputeFieldConfig";
import {
  DATE_BUCKET_GRANULARITIES,
  type DateBucketConfigValue,
} from "../ui/stepConfigs/DateBucketConfig";
import type { DedupeConfigValue } from "../ui/stepConfigs/DedupeConfig";
import type { ExtractHeadingsConfigValue } from "../ui/stepConfigs/ExtractHeadingsConfig";
import { FILL_NULL_STRATEGIES, type FillNullConfigValue } from "../ui/stepConfigs/FillNullConfig";
import type { FilterConfigValue } from "../ui/stepConfigs/FilterConfig";
import { PIVOT_AGG_FNS, type PivotConfigValue } from "../ui/stepConfigs/PivotConfig";
import type { SortKey } from "../ui/stepConfigs/SortConfig";
import type { SplitTextConfigValue } from "../ui/stepConfigs/SplitTextConfig";
import {
  STRING_OPS_OPERATIONS,
  type StringOpsConfigValue,
} from "../ui/stepConfigs/StringOpsConfig";
import type { UnpivotConfigValue } from "../ui/stepConfigs/UnpivotConfig";
import { WINDOW_FUNCTIONS, type WindowConfigValue } from "../ui/stepConfigs/WindowConfig";

//
// CS2c-3a: configs are already typed objects (the wire shape is a
// discriminated union). These helpers narrow `Step.config` to the kind-specific
// shape — no JSON.parse needed.

export function selectedFieldsOf(step: Step): string[] {
  return step.opType.id === "select" ? (step.config as SelectConfigType).fields : [];
}

export function renamesOf(step: Step): Record<string, string> {
  return step.opType.id === "rename" ? (step.config as RenameConfigType).renames : {};
}

export function castsOf(step: Step): Record<string, string> {
  return step.opType.id === "cast" ? (step.config as CastConfigType).casts : {};
}

export function filterConfigOf(step: Step): FilterConfigValue {
  if (step.opType.id !== "filter") return { combinator: "AND", conditions: [] };
  const cfg = step.config as FilterConfigType;
  return {
    combinator: cfg.combinator === "OR" ? "OR" : "AND",
    conditions: (cfg.conditions ?? []) as FilterConfigValue["conditions"],
  };
}

export function computeConfigOf(step: Step): ComputeConfigValue {
  const empty: ComputeConfigValue = { column: "", expression: "", type: "number" };
  if (step.opType.id !== "compute") return empty;
  const cfg = step.config as ComputeConfigType;
  return {
    column: cfg.column ?? "",
    expression: cfg.expression ?? "",
    type: cfg.type ?? "number",
  };
}

export function limitCountOf(step: Step): number {
  if (step.opType.id !== "limit") return 100;
  const cfg = step.config as LimitConfigType;
  return typeof cfg.count === "number" && cfg.count > 0 ? cfg.count : 100;
}

export function aggregateConfigOf(step: Step): AggregateConfigValue {
  if (step.opType.id !== "aggregate") return { groupBy: [], aggregations: [] };
  const cfg = step.config as AggregateConfigType;
  return {
    groupBy: cfg.groupBy as AggregateConfigValue["groupBy"],
    aggregations: cfg.aggregations as AggregateConfigValue["aggregations"],
  };
}

export function sortConfigOf(step: Step): SortKey[] {
  if (step.opType.id !== "sort") return [];
  const cfg = step.config as SortConfigType;
  return Array.isArray(cfg.sortBy) ? (cfg.sortBy as SortKey[]) : [];
}

export function splitTextConfigOf(step: Step): SplitTextConfigValue {
  const empty: SplitTextConfigValue = {
    field: "",
    mode: "paragraph",
    headingLevel: 1,
    indexField: "segmentIndex",
  };
  if (step.opType.id !== "splittext") return empty;
  const cfg = step.config as SplitTextConfigType;
  return {
    field: cfg.field ?? "",
    mode: cfg.mode === "heading" ? "heading" : "paragraph",
    headingLevel:
      typeof cfg.headingLevel === "number" && cfg.headingLevel > 0 ? cfg.headingLevel : 1,
    indexField: cfg.indexField ?? "segmentIndex",
  };
}

export function extractHeadingsConfigOf(step: Step): ExtractHeadingsConfigValue {
  const empty: ExtractHeadingsConfigValue = {
    field: "",
    indexField: "headingIndex",
    levelField: "headingLevel",
  };
  if (step.opType.id !== "extractheadings") return empty;
  const cfg = step.config as ExtractHeadingsConfigType;
  return {
    field: cfg.field ?? "",
    indexField: cfg.indexField ?? "headingIndex",
    levelField: cfg.levelField ?? "headingLevel",
  };
}

export function chunkByTokenCountConfigOf(step: Step): ChunkByTokenCountConfigValue {
  const empty: ChunkByTokenCountConfigValue = {
    field: "",
    targetTokenCount: 500,
    encoding: "o200k_base",
    indexField: "chunkIndex",
    tokenCountField: "tokenCount",
  };
  if (step.opType.id !== "chunkbytokencount") return empty;
  const cfg = step.config as ChunkByTokenCountConfigType;
  return {
    field: cfg.field ?? "",
    targetTokenCount:
      typeof cfg.targetTokenCount === "number" && cfg.targetTokenCount > 0
        ? cfg.targetTokenCount
        : 500,
    encoding: cfg.encoding === "cl100k_base" ? "cl100k_base" : "o200k_base",
    indexField: cfg.indexField ?? "chunkIndex",
    tokenCountField: cfg.tokenCountField ?? "tokenCount",
  };
}

export function dateBucketConfigOf(step: Step): DateBucketConfigValue {
  const empty: DateBucketConfigValue = { field: "", granularity: "day", outputColumn: "" };
  if (step.opType.id !== "datebucket") return empty;
  const cfg = step.config as DateBucketConfigType;
  const granularity = (DATE_BUCKET_GRANULARITIES as readonly string[]).includes(cfg.granularity)
    ? cfg.granularity
    : "day";
  return {
    field: cfg.field ?? "",
    granularity,
    outputColumn: cfg.outputColumn ?? "",
  };
}

export function pivotConfigOf(step: Step): PivotConfigValue {
  const empty: PivotConfigValue = { index: [], column: "", values: "", agg: "sum" };
  if (step.opType.id !== "pivot") return empty;
  const cfg = step.config as PivotConfigType;
  const agg = (PIVOT_AGG_FNS as readonly string[]).includes(cfg.agg) ? cfg.agg : "sum";
  return {
    index: Array.isArray(cfg.index) ? cfg.index : [],
    column: cfg.column ?? "",
    values: cfg.values ?? "",
    agg,
  };
}

export function unpivotConfigOf(step: Step): UnpivotConfigValue {
  const empty: UnpivotConfigValue = {
    idVars: [],
    valueVars: [],
    varName: "variable",
    valueName: "value",
  };
  if (step.opType.id !== "unpivot") return empty;
  const cfg = step.config as UnpivotConfigType;
  return {
    idVars: Array.isArray(cfg.idVars) ? cfg.idVars : [],
    valueVars: Array.isArray(cfg.valueVars) ? cfg.valueVars : [],
    varName: cfg.varName ?? "variable",
    valueName: cfg.valueName ?? "value",
  };
}

export function dedupeConfigOf(step: Step): DedupeConfigValue {
  const empty: DedupeConfigValue = { keys: [], keep: "first" };
  if (step.opType.id !== "dedupe") return empty;
  const cfg = step.config as DedupeConfigType;
  return {
    keys: Array.isArray(cfg.keys) ? cfg.keys : [],
    keep: cfg.keep === "last" ? "last" : "first",
  };
}

export function fillNullConfigOf(step: Step): FillNullConfigValue {
  const empty: FillNullConfigValue = { columns: [], strategy: "constant", value: null };
  if (step.opType.id !== "fillnull") return empty;
  const cfg = step.config as FillNullConfigType;
  const strategy = (FILL_NULL_STRATEGIES as readonly string[]).includes(cfg.strategy)
    ? cfg.strategy
    : "constant";
  return {
    columns: Array.isArray(cfg.columns) ? cfg.columns : [],
    strategy,
    value: cfg.value ?? null,
  };
}

export function stringOpsConfigOf(step: Step): StringOpsConfigValue {
  const empty: StringOpsConfigValue = {
    operation: "trim",
    field: "",
    outputColumn: "",
    pattern: "",
    separator: "",
    index: 0,
    fields: [],
  };
  if (step.opType.id !== "stringops") return empty;
  const cfg = step.config as StringOpsConfigType;
  const operation = (STRING_OPS_OPERATIONS as readonly string[]).includes(cfg.operation)
    ? cfg.operation
    : "trim";
  return {
    operation,
    field: cfg.field ?? "",
    outputColumn: cfg.outputColumn ?? "",
    pattern: cfg.pattern ?? "",
    separator: cfg.separator ?? "",
    index: typeof cfg.index === "number" ? cfg.index : 0,
    fields: Array.isArray(cfg.fields) ? cfg.fields : [],
  };
}

export function windowConfigOf(step: Step): WindowConfigValue {
  const empty: WindowConfigValue = {
    partitionBy: [],
    orderBy: [],
    function: "row_number",
    field: "",
    outputColumn: "",
    offset: 1,
    frameSize: null,
    frameUnit: "rows",
  };
  if (step.opType.id !== "window") return empty;
  const cfg = step.config as WindowConfigType;
  const fn = (WINDOW_FUNCTIONS as readonly string[]).includes(cfg.function)
    ? cfg.function
    : "row_number";
  return {
    partitionBy: Array.isArray(cfg.partitionBy) ? cfg.partitionBy : [],
    orderBy: Array.isArray(cfg.orderBy) ? (cfg.orderBy as SortKey[]) : [],
    function: fn,
    field: cfg.field ?? "",
    outputColumn: cfg.outputColumn ?? "",
    offset: typeof cfg.offset === "number" && cfg.offset > 0 ? cfg.offset : 1,
    frameSize: typeof cfg.frameSize === "number" && cfg.frameSize > 0 ? cfg.frameSize : null,
    frameUnit: cfg.frameUnit === "days" ? "days" : "rows",
  };
}
