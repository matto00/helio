import type {
  AggFn,
  ChartAggregation,
  ChartTypeOptionsMap,
  MetricAggregation,
} from "../../../panels/types/panel";
import type { ChartType } from "../../../../utils/chartAppearance";
import type { CapabilityColumn, NodeCapabilities } from "../../types/output";
import type { SelectOption } from "../../../../shared/ui/index";
import type { SortState } from "../../../../shared/ui/useSortedRows";
import type { ConditionalFormatRule } from "../../../panels/ui/renderers/conditionalFormatting";
import type { ReferenceBand, ReferenceLine } from "../../../../utils/referenceMarks";

export interface ChartOutputConfig {
  chartType: ChartType;
  fieldMapping: Record<string, string>;
  aggregation?: ChartAggregation | null;
  chartOptions?: ChartTypeOptionsMap | null;
  annotation?: string | null;
  /** HEL-1306: sanitized (`sanitizeReferenceMarks`) -- always arrays, [] when none. */
  referenceLines: ReferenceLine[];
  referenceBands: ReferenceBand[];
}

/** HEL-451 design D1 — `columnFilters` is itself a small object (`quick` +
 *  `columns`), but it is stored as ONE flat sibling key on `TableOutputConfig`
 *  (never nested inside `columnSort` or a shared container), matching the
 *  ruling `columnSort` already established: it is replaced wholesale on every
 *  write, which is exactly the semantics wanted here — clearing a column's
 *  filter must not leave a stale key behind. */
export interface TableColumnFilters {
  /** Case-insensitive contains, matched across every visible column's
   *  rendered (`formatCell`) text. */
  quick?: string;
  /** Per-column case-insensitive contains, matched against that column's
   *  rendered text only. Multiple entries AND together. */
  columns?: Record<string, string>;
}

/** HEL-469 — a table-column-specific format vocabulary, deliberately
 *  SEPARATE from `MetricFormat` (design D2): the domains differ (a column
 *  can be a date; a metric can be a percent), but the two NAMES that
 *  overlap (`number`, `currency`) are reused verbatim so the surfaces do
 *  not drift into synonyms. Do NOT rename or re-point `MetricFormat`. */
export const TABLE_COLUMN_FORMAT_TYPES = [
  "number",
  "currency",
  "date",
  "text",
  "duration",
] as const;
export type TableColumnFormatType = (typeof TABLE_COLUMN_FORMAT_TYPES)[number];

export function isTableColumnFormatType(value: unknown): value is TableColumnFormatType {
  return TABLE_COLUMN_FORMAT_TYPES.some((t) => t === value);
}

/** HEL-1308 -- the input unit of a `duration` column; absent = seconds. */
export const TABLE_DURATION_UNITS = ["s", "ms"] as const;
export type TableDurationUnit = (typeof TABLE_DURATION_UNITS)[number];

export function isTableDurationUnit(value: unknown): value is TableDurationUnit {
  return TABLE_DURATION_UNITS.some((u) => u === value);
}

/** One column's format spec. `decimals` (number) and `currency`/`decimals`
 *  (currency) are options only that format honours; `datePattern` only
 *  `date` honours — an option irrelevant to the chosen `type` is simply
 *  ignored by the formatter (design D3). */
export interface TableColumnFormatSpec {
  type: TableColumnFormatType;
  /** `number`/`currency` — fixed fraction digits; absent = locale default. */
  decimals?: number;
  /** `currency` — an explicit ISO 4217 code (design D2 divergence #1: never
   *  hardcoded, unlike `MetricRenderer.tsx:28`'s `"USD"`). Absent → `"USD"`. */
  currency?: string;
  /** `date` — one of `Intl.DateTimeFormatOptions.dateStyle`'s values.
   *  Absent → `"medium"`. */
  datePattern?: "short" | "medium" | "long" | "full";
  /** `duration` -- the unit of the stored value (HEL-1308); absent = seconds. */
  unit?: TableDurationUnit;
}

/** Keyed by column name, one entry per formatted column. Columns with no
 *  entry render unformatted (`formatCell`), exactly as before this ticket. */
export type TableColumnFormats = Record<string, TableColumnFormatSpec>;

export interface TableOutputConfig {
  fieldMapping: Record<string, string>;
  columnOrder?: string[];
  /** HEL-448 — persisted `{ key, direction }`, same vocabulary as
   *  `useSortedRows`/`SortableTh` at runtime, no translation layer. Named
   *  `columnSort`, not `sort` — `TimelineOutputConfig.sort` below is a
   *  different type in this same file. This is a FLAT sibling of
   *  `columnOrder`, not a nested container, because `OutputService
   *  .mergeConfig` is a shallow merge (each top-level key replaces) — any nested
   *  container here would be replaced wholesale on every unrelated patch.
   *  HEL-451 (columnFilters), HEL-465 (pinnedColumns) and HEL-469
   *  (columnFormats) should each land as their OWN flat sibling here too,
   *  never nested inside this field or a shared container. */
  columnSort?: SortState<string> | null;
  /** HEL-451 — see `TableColumnFilters` doc comment above for why this is a
   *  flat sibling rather than nested inside `columnSort`. */
  columnFilters?: TableColumnFilters | null;
  /** HEL-469 — same flat-sibling reasoning; keyed by column name, read
   *  tolerantly (`readColumnFormats`). A clear MUST write `{}`, never omit
   *  the key — `mergeConfig`'s shallow merge leaves an omitted key intact
   *  (design D3b), which is exactly wrong for clearing. */
  columnFormats?: TableColumnFormats;
  /** HEL-465 — a leading, contiguous run of `columnOrder`'s keys (design.md
   *  Decision 1); flat sibling for the same shallow-merge reason as every
   *  other field here. Clearing MUST write `[]`, never omit the key
   *  (design.md Decision 6). */
  pinnedColumns?: string[];
  /** HEL-1307 -- ordered threshold rules (first match wins); flat sibling like every key here. A clear MUST
   *  write `[]`, never omit the key (shallow merge). */
  conditionalFormats?: ConditionalFormatRule[];
}

/** Numeric display style for `metric`/`collection baseType: metric` renderers
 *  (HEL-876). `undefined`/absent behaves exactly like the pre-HEL-876 default
 *  (2 max fraction digits, no thousands grouping) — this is a purely additive
 *  config field, no existing Output loses its current rendering. */
export const METRIC_FORMATS = [
  "number",
  "integer",
  "currency",
  "percent",
  "duration",
  "durationMs",
] as const;
export type MetricFormat = (typeof METRIC_FORMATS)[number];

export function isMetricFormat(value: unknown): value is MetricFormat {
  return METRIC_FORMATS.some((f) => f === value);
}

export interface MetricOutputConfig {
  fieldMapping: Record<string, string>;
  aggregation?: MetricAggregation | null;
  label?: string;
  unit?: string;
  format?: MetricFormat | null;
  /** HEL-1275 — `config.compare` (`previous_run | 1d | 7d | 30d | custom:<ISO-8601 duration>`);
   *  `null`/absent means no comparison. */
  compare?: string | null;
  /** HEL-1307 -- ordered threshold rules (first match wins); flat sibling like every key here. A clear MUST
   *  write `[]`, never omit the key (shallow merge). */
  conditionalFormats?: ConditionalFormatRule[];
}

export interface MarkdownOutputConfig {
  content: string;
  fieldMapping: Record<string, string>;
}

export interface CollectionOutputConfig {
  fieldMapping: Record<string, string>;
  layout: "grid" | "list";
  /** `baseType: metric` items' numeric display style (HEL-876) — same
   *  semantics/values as `MetricOutputConfig.format`, applied per-item via
   *  `CollectionRenderer`'s `MetricRenderer` reuse. */
  format?: MetricFormat | null;
  /** HEL-1307 -- ordered threshold rules (first match wins); flat sibling like every key here. A clear MUST
   *  write `[]`, never omit the key (shallow merge). */
  conditionalFormats?: ConditionalFormatRule[];
}

export interface TimelineOutputConfig {
  fieldMapping: Record<string, string>;
  sort: "asc" | "desc";
}

export function isAggFn(value: string): value is AggFn {
  return (
    value === "count" || value === "sum" || value === "avg" || value === "min" || value === "max"
  );
}

/** Column options for a bound field-select, derived from capabilities-at-node
 *  (task 5.1/5.2) instead of a DataType's fields/computedFields. */
export function columnOptions(capabilities: NodeCapabilities | undefined): SelectOption[] {
  if (!capabilities) return [];
  return capabilities.columns.map((c: CapabilityColumn) => ({ value: c.name, label: c.name }));
}

export function aggColumnOptions(capabilities: NodeCapabilities | undefined): SelectOption[] {
  return [{ value: "", label: "— None —" }, ...columnOptions(capabilities)];
}
