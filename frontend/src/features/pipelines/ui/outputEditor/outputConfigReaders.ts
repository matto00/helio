import type {
  ChartAggregation,
  ChartTypeOptionsMap,
  MetricAggregation,
} from "../../../panels/types/panel";
import type { ChartType } from "../../../../utils/chartAppearance";
import type { SortState } from "../../../../shared/ui/useSortedRows";
import {
  readConditionalFormats,
  type ConditionalFormatRule,
} from "../../../panels/ui/renderers/conditionalFormatting";
import { sanitizeReferenceMarks } from "../../../../utils/referenceMarks";
import {
  isMetricFormat,
  isTableColumnFormatType,
  isTableDurationUnit,
  type ChartOutputConfig,
  type CollectionOutputConfig,
  type MarkdownOutputConfig,
  type MetricOutputConfig,
  type TableColumnFilters,
  type TableColumnFormatSpec,
  type TableColumnFormats,
  type TableOutputConfig,
  type TimelineOutputConfig,
} from "./outputConfigShapes";

function safeString(value: unknown, fallback = ""): string {
  return typeof value === "string" ? value : fallback;
}

function safeRecord(value: unknown): Record<string, string> {
  if (value && typeof value === "object") {
    const out: Record<string, string> = {};
    for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
      if (typeof v === "string") out[k] = v;
    }
    return out;
  }
  return {};
}

/** HEL-1311 -- a stored `histogram.binCount` outside the server's whole 2-100 range is dropped (the
 *  chart then bins automatically and the editor shows Automatic); every other option passes through. */
function sanitizeChartOptions(raw: unknown): ChartTypeOptionsMap | null {
  if (raw === null || typeof raw !== "object") return null;
  const options = raw as ChartTypeOptionsMap;
  const binCount = (options.histogram as { binCount?: unknown } | undefined)?.binCount;
  if (binCount === undefined) return options;
  const valid =
    Number.isInteger(binCount) && (binCount as number) >= 2 && (binCount as number) <= 100;
  if (valid) return options;
  const { histogram: _histogram, ...rest } = options;
  return rest;
}

export function readChartConfig(config: Record<string, unknown>): ChartOutputConfig {
  const marks = sanitizeReferenceMarks(config.referenceLines, config.referenceBands);
  return {
    chartType: (safeString(config.chartType, "line") as ChartType) || "line",
    fieldMapping: safeRecord(config.fieldMapping),
    aggregation: (config.aggregation as ChartAggregation | null | undefined) ?? null,
    chartOptions: sanitizeChartOptions(config.chartOptions),
    annotation: (config.annotation as string | null | undefined) ?? null,
    referenceLines: marks.lines,
    referenceBands: marks.bands,
  };
}

/** Tolerant read for `columnSort` (HEL-448 design D5): an object with a
 *  string `key` and a `direction` of EXACTLY `"asc"`/`"desc"`, else
 *  `undefined` — a key naming a column absent from the data needs no
 *  special handling here, `useSortedRows` already renders source order for
 *  it (design D2). */
function readColumnSort(value: unknown): SortState<string> | undefined {
  if (value === null || typeof value !== "object") return undefined;
  const candidate = value as Record<string, unknown>;
  if (typeof candidate.key !== "string") return undefined;
  if (candidate.direction !== "asc" && candidate.direction !== "desc") return undefined;
  return { key: candidate.key, direction: candidate.direction };
}

/** Tolerant read for `columnFilters` (HEL-451 design D1): a non-object value
 *  yields `undefined`; a non-string `quick` is dropped; `columns` keeps only
 *  string-valued string keys, dropping anything else silently — mirrors
 *  `readColumnSort`'s tolerance for a config value that predates this field
 *  or was written by a future, looser version of it. */
function readColumnFilters(value: unknown): TableColumnFilters | undefined {
  if (value === null || typeof value !== "object") return undefined;
  const candidate = value as Record<string, unknown>;
  const out: TableColumnFilters = {};
  if (typeof candidate.quick === "string") out.quick = candidate.quick;
  if (candidate.columns && typeof candidate.columns === "object") {
    out.columns = safeRecord(candidate.columns);
  }
  return out;
}

/** Tolerant read for `columnFormats` (HEL-469 design task 1.3): a non-object
 *  value yields `undefined`; an entry whose `type` is not a recognised
 *  `TableColumnFormatType` is DROPPED (not the whole map); an entry naming a
 *  column absent from the current data is left in the map here and simply
 *  never applies at render (task 1.3 — ignored at render, not at read).
 *  Never throws. */
function readColumnFormats(value: unknown): TableColumnFormats | undefined {
  if (value === null || typeof value !== "object") return undefined;
  const out: TableColumnFormats = {};
  for (const [key, entry] of Object.entries(value as Record<string, unknown>)) {
    if (!entry || typeof entry !== "object") continue;
    const candidate = entry as Record<string, unknown>;
    if (!isTableColumnFormatType(candidate.type)) continue;
    const spec: TableColumnFormatSpec = { type: candidate.type };
    if (typeof candidate.decimals === "number") spec.decimals = candidate.decimals;
    if (typeof candidate.currency === "string") spec.currency = candidate.currency;
    if (
      candidate.datePattern === "short" ||
      candidate.datePattern === "medium" ||
      candidate.datePattern === "long" ||
      candidate.datePattern === "full"
    ) {
      spec.datePattern = candidate.datePattern;
    }
    if (spec.type === "duration" && isTableDurationUnit(candidate.unit)) spec.unit = candidate.unit;
    out[key] = spec;
  }
  return out;
}

/** Tolerant read for `pinnedColumns` (HEL-465): a non-array value yields
 *  `undefined`; non-string entries are dropped, mirroring `columnOrder`'s own
 *  read above. */
function readPinnedColumns(value: unknown): string[] | undefined {
  if (!Array.isArray(value)) return undefined;
  return value.filter((v): v is string => typeof v === "string");
}

/** The `conditionalFormats` key is present on a read config only when the stored value is an array, so a
 *  config without rules reads exactly as it did before HEL-1307. */
function formatsField(
  value: unknown,
  kind: "metric" | "collection" | "table",
): { conditionalFormats?: ConditionalFormatRule[] } {
  const rules = readConditionalFormats(value, kind);
  return rules === undefined ? {} : { conditionalFormats: rules };
}

export function readTableConfig(config: Record<string, unknown>): TableOutputConfig {
  return {
    fieldMapping: safeRecord(config.fieldMapping),
    columnOrder: Array.isArray(config.columnOrder) ? (config.columnOrder as string[]) : undefined,
    columnSort: readColumnSort(config.columnSort),
    columnFilters: readColumnFilters(config.columnFilters),
    columnFormats: readColumnFormats(config.columnFormats),
    pinnedColumns: readPinnedColumns(config.pinnedColumns),
    ...formatsField(config.conditionalFormats, "table"),
  };
}

export function readMetricConfig(config: Record<string, unknown>): MetricOutputConfig {
  return {
    fieldMapping: safeRecord(config.fieldMapping),
    aggregation: (config.aggregation as MetricAggregation | null | undefined) ?? null,
    label: typeof config.label === "string" ? config.label : undefined,
    unit: typeof config.unit === "string" ? config.unit : undefined,
    format: isMetricFormat(config.format) ? config.format : null,
    compare: typeof config.compare === "string" ? config.compare : null,
    ...formatsField(config.conditionalFormats, "metric"),
  };
}

export function readMarkdownConfig(config: Record<string, unknown>): MarkdownOutputConfig {
  return {
    content: safeString(config.content),
    fieldMapping: safeRecord(config.fieldMapping),
  };
}

export function readCollectionConfig(config: Record<string, unknown>): CollectionOutputConfig {
  return {
    fieldMapping: safeRecord(config.fieldMapping),
    layout: config.layout === "list" ? "list" : "grid",
    format: isMetricFormat(config.format) ? config.format : null,
    ...formatsField(config.conditionalFormats, "collection"),
  };
}

export function readTimelineConfig(config: Record<string, unknown>): TimelineOutputConfig {
  return {
    fieldMapping: safeRecord(config.fieldMapping),
    sort: config.sort === "desc" ? "desc" : "asc",
  };
}
