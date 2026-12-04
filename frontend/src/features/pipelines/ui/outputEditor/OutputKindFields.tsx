// Per-kind config field groups for `OutputEditorSheet.tsx` (task 5.1/5.2/5.3/
// 5.4). Reuses the panel-editor presentational field-group components
// verbatim (they're already generic on `SelectOption[]`, not `DataType` --
// verified against their source before this file was written) re-pointed at
// capabilities-at-node column options instead of a bound DataType's fields
// (design.md decision 3). `MetricPicker`/`useMetricBindingState`/
// `DataTypePicker` are NOT used here -- HEL-903 dropped the `Metric`/
// `DataType` entities, so the metric-kind slot below is just the field+reduce
// value control plus label/unit, matching design.md decision 3's "collapse
// into the sheet's metric-kind slot".

import { Select, type SelectOption } from "../../../../shared/ui/index";
import type { ChartType } from "../../../../utils/chartAppearance";
import { isNonAggregatingChartType } from "../../../../utils/chartTypes";
import { ChartAggregationFields } from "../../../panels/ui/editors/ChartAggregationFields";
import { ChartDisplayFields } from "../../../panels/ui/editors/ChartDisplayFields";
import { TableDisplayFields } from "../../../panels/ui/editors/TableDisplayFields";
import type { BoundOrLiteralState } from "../../../panels/ui/editors/useBoundOrLiteralState";
import type {
  BarChartOptions,
  LineChartOptions,
  PieChartOptions,
  ScatterChartOptions,
  HistogramChartOptions,
} from "../../../panels/types/panel";
import type { ChartCompareBlocker } from "../../../panels/history/chartOverlay";
import { ChartCompareField } from "./ChartCompareField";
import { ChartSlotFields } from "./ChartSlotFields";
import { ReferenceMarksField } from "./ReferenceMarksField";
import type { ReferenceMarks } from "../../../../utils/referenceMarks";
import { HistogramBinCountField } from "./HistogramBinCountField";
import { METRIC_COMPARE_OPTIONS } from "./compareOptions";
import type { TableColumnRow } from "./useOutputTableColumns";
import type { ColumnFormatSelection } from "./useOutputColumnFormats";

export {
  MarkdownKindFields,
  METRIC_FORMAT_OPTIONS,
  MetricKindFields,
  SimpleMappingFields,
} from "./OutputKindFieldsMore";

export { METRIC_COMPARE_OPTIONS };

const CHART_TYPE_OPTIONS: SelectOption[] = [
  { value: "line", label: "Line" },
  { value: "bar", label: "Bar" },
  { value: "pie", label: "Pie" },
  { value: "scatter", label: "Scatter" },
  { value: "heatmap", label: "Heatmap" },
  { value: "histogram", label: "Histogram" },
];

interface ChartKindFieldsProps {
  fieldOptions: SelectOption[];
  chartType: ChartType;
  onChartTypeChange: (t: ChartType) => void;
  groupByValue: string;
  onGroupByChange: (v: string) => void;
  valueFieldValue: string;
  onValueFieldChange: (v: string) => void;
  aggFnValue: string;
  onAggFnChange: (v: string) => void;
  line: LineChartOptions;
  onLineChange: (patch: Partial<LineChartOptions>) => void;
  bar: BarChartOptions;
  onBarChange: (patch: Partial<BarChartOptions>) => void;
  pie: PieChartOptions;
  onPieChange: (patch: Partial<PieChartOptions>) => void;
  scatter: ScatterChartOptions;
  onScatterChange: (patch: Partial<ScatterChartOptions>) => void;
  /** HEL-1311: the stored `fieldMapping` and its setter (heatmap / histogram slot pickers only). */
  chartFieldMapping: Record<string, string>;
  onChartFieldChange: (slot: string, value: string) => void;
  /** Columns the server reports eligible for a chart `yAxis` (numeric), from capabilities-at-node. */
  numericColumns: string[];
  onBinCountInvalidChange: (invalid: boolean) => void;
  histogram: HistogramChartOptions;
  onHistogramChange: (patch: Partial<HistogramChartOptions>) => void;
  annotationState: BoundOrLiteralState;
  /** HEL-1350 — `"none"` or a `config.compare` token. */
  compareValue: string;
  onCompareChange: (v: string) => void;
  /** HEL-1350 — what in THIS Output's config rules the dashboard "vs" overlay out, if anything. */
  compareBlocker: ChartCompareBlocker | null;
  /** HEL-1306 -- the committed reference lines/bands and the draft-validity callback (blocks Save). */
  referenceMarks: ReferenceMarks;
  onReferenceMarksChange: (marks: ReferenceMarks) => void;
  onReferenceMarksInvalidChange: (invalid: boolean) => void;
  normalizedStack: boolean;
}

/** Chart types that draw reference lines/bands (pie and heatmap have no value axis to mark). */
const REFERENCE_MARK_CHART_TYPES: ChartType[] = ["bar", "line", "scatter", "histogram"];

export function ChartKindFields({
  fieldOptions,
  chartType,
  onChartTypeChange,
  groupByValue,
  onGroupByChange,
  valueFieldValue,
  onValueFieldChange,
  aggFnValue,
  onAggFnChange,
  line,
  onLineChange,
  bar,
  onBarChange,
  pie,
  onPieChange,
  scatter,
  onScatterChange,
  chartFieldMapping,
  onChartFieldChange,
  numericColumns,
  onBinCountInvalidChange,
  histogram,
  onHistogramChange,
  annotationState,
  compareValue,
  onCompareChange,
  compareBlocker,
  referenceMarks,
  onReferenceMarksChange,
  onReferenceMarksInvalidChange,
  normalizedStack,
}: ChartKindFieldsProps) {
  return (
    <>
      <div className="output-editor-sheet__data-section">
        <label className="output-editor-sheet__data-label" htmlFor="output-chart-type">
          Chart type
        </label>
        <Select
          id="output-chart-type"
          ariaLabel="Chart type"
          value={chartType}
          onChange={(v) => onChartTypeChange(v as ChartType)}
          options={CHART_TYPE_OPTIONS}
        />
      </div>
      {chartType === "heatmap" || chartType === "histogram" ? (
        <ChartSlotFields
          chartType={chartType}
          fieldMapping={chartFieldMapping}
          onFieldChange={onChartFieldChange}
          allColumns={fieldOptions.filter((o) => o.value !== "")}
          numericColumns={numericColumns}
        />
      ) : null}
      {isNonAggregatingChartType(chartType) ? (
        <div className="output-editor-sheet__data-section">
          <span className="output-editor-sheet__data-label">Aggregation</span>
          <p className="output-editor-sheet__type-hint">
            {chartType === "scatter"
              ? "Aggregation isn't available for scatter — each point plots a raw row."
              : chartType === "histogram"
                ? "Aggregation isn't available for histogram — it counts the rows into bins."
                : "Aggregation isn't available for heatmap — rows with the same column and row are summed into one cell."}
          </p>
        </div>
      ) : (
        <ChartAggregationFields
          fieldOptions={fieldOptions}
          groupByValue={groupByValue}
          onGroupByChange={onGroupByChange}
          valueFieldValue={valueFieldValue}
          onValueFieldChange={onValueFieldChange}
          aggFnValue={aggFnValue}
          onAggFnChange={onAggFnChange}
        />
      )}
      {chartType === "histogram" ? (
        <HistogramBinCountField
          binCount={histogram.binCount}
          onChange={(binCount) => onHistogramChange({ binCount })}
          onInvalidChange={onBinCountInvalidChange}
        />
      ) : null}
      <ChartDisplayFields
        chartType={chartType}
        line={line}
        onLineChange={onLineChange}
        bar={bar}
        onBarChange={onBarChange}
        pie={pie}
        onPieChange={onPieChange}
        scatter={scatter}
        onScatterChange={onScatterChange}
        fieldOptions={fieldOptions}
        isBound={fieldOptions.length > 0}
        annotationState={annotationState}
      />
      {REFERENCE_MARK_CHART_TYPES.includes(chartType) ? (
        <ReferenceMarksField
          marks={referenceMarks}
          onChange={onReferenceMarksChange}
          onInvalidChange={onReferenceMarksInvalidChange}
          normalizedStack={chartType === "bar" && normalizedStack}
        />
      ) : null}
      <ChartCompareField
        value={compareValue}
        onChange={onCompareChange}
        blocker={compareBlocker}
        chartType={chartType}
      />
    </>
  );
}

interface TableKindFieldsProps {
  columns: TableColumnRow[];
  onToggleVisible: (key: string) => void;
  onMoveUp: (index: number) => void;
  onMoveDown: (index: number) => void;
  onMoveToTop: (index: number) => void;
  onMoveToBottom: (index: number) => void;
  /** HEL-469 — per-column format selection ("none" | format type), keyed by
   *  column name; a column with no entry is treated as "none". */
  columnFormats: Record<string, ColumnFormatSelection>;
  onFormatChange: (key: string, type: ColumnFormatSelection) => void;
}

export function TableKindFields({
  columns,
  onToggleVisible,
  onMoveUp,
  onMoveDown,
  onMoveToTop,
  onMoveToBottom,
  columnFormats,
  onFormatChange,
}: TableKindFieldsProps) {
  return (
    <TableDisplayFields
      density="normal"
      onDensityChange={() => {
        // Density isn't part of the Output config model yet -- table Outputs
        // render at normal density only until a real consumer needs it.
      }}
      columns={columns}
      onToggleVisible={onToggleVisible}
      onMoveUp={onMoveUp}
      onMoveDown={onMoveDown}
      onMoveToTop={onMoveToTop}
      onMoveToBottom={onMoveToBottom}
      hasStoredWidths={false}
      resetWidthsPending={false}
      onResetWidths={() => {}}
      columnFormats={columnFormats}
      onFormatChange={onFormatChange}
    />
  );
}
