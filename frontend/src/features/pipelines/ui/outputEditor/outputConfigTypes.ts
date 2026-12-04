// Config shapes stored in `Output.config` (raw JSON on the wire), per
// `OutputKind` (task 5.1). Unlike the retired `PanelConfig` variants these
// carry no bind-target id — a bound field is just a column name resolved
// against capabilities-at-node (`NodeCapabilities.columns`), not a
// type-registry entity (design.md decision 3/HEL-903 dropped the DataType/
// Metric entities).
// Field names otherwise mirror the equivalent `PanelConfig` variant closely
// so a future Output->Panel-config render adapter (task 4.2) stays a
// near-identity mapping.

export {
  aggColumnOptions,
  columnOptions,
  isAggFn,
  isMetricFormat,
  isTableColumnFormatType,
  METRIC_FORMATS,
  TABLE_COLUMN_FORMAT_TYPES,
  TABLE_DURATION_UNITS,
} from "./outputConfigShapes";
export type {
  ChartOutputConfig,
  CollectionOutputConfig,
  MarkdownOutputConfig,
  MetricFormat,
  MetricOutputConfig,
  TableColumnFilters,
  TableColumnFormatSpec,
  TableColumnFormats,
  TableColumnFormatType,
  TableDurationUnit,
  TableOutputConfig,
  TimelineOutputConfig,
} from "./outputConfigShapes";
export {
  readChartConfig,
  readCollectionConfig,
  readMarkdownConfig,
  readMetricConfig,
  readTableConfig,
  readTimelineConfig,
} from "./outputConfigReaders";

// ── insight (HEL-1744; backend contract `domain/outputs/InsightConfig.scala`) ──

export const INSIGHT_PRESETS = ["auto", "delta", "trend", "leaders", "summary"] as const;
export type InsightPresetValue = (typeof INSIGHT_PRESETS)[number];
export const INSIGHT_REFRESHES = ["on_run", "daily", "manual"] as const;
export type InsightRefreshValue = (typeof INSIGHT_REFRESHES)[number];
/** The backend's own limits, mirrored for the editor. */
export const INSIGHT_MAX_PROMPT_CHARS = 2000;
export const INSIGHT_MAX_READ_OUTPUTS = 8;

export const DEFAULT_INSIGHT_PRESET: InsightPresetValue = "auto";
export const DEFAULT_INSIGHT_REFRESH: InsightRefreshValue = "on_run";

export interface InsightOutputConfig {
  /** Absent when the config carries none (the editor then shows the default). */
  preset: InsightPresetValue | undefined;
  refresh: InsightRefreshValue | undefined;
  prompt: string | undefined;
  /** HEL-1743: the per-Output model id; absent means the server default. */
  model: string | undefined;
  /** `null` = no `reads.outputs` stored (the same-node default); an array, even empty, is explicit. */
  readsOutputs: string[] | null;
  /** The stored `reads.windows`, carried unchanged by every edit (the editor never changes them). */
  readsWindows: string[];
}

function stringArray(value: unknown): string[] | null {
  return Array.isArray(value) ? value.filter((v): v is string => typeof v === "string") : null;
}

export function readInsightConfig(config: Record<string, unknown>): InsightOutputConfig {
  const reads =
    typeof config.reads === "object" && config.reads !== null && !Array.isArray(config.reads)
      ? (config.reads as Record<string, unknown>)
      : {};
  return {
    preset: INSIGHT_PRESETS.find((p) => p === config.preset),
    refresh: INSIGHT_REFRESHES.find((r) => r === config.refresh),
    prompt: typeof config.prompt === "string" ? config.prompt : undefined,
    model: typeof config.model === "string" && config.model !== "" ? config.model : undefined,
    readsOutputs: stringArray(reads.outputs),
    readsWindows: stringArray(reads.windows) ?? [],
  };
}
