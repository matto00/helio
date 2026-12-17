import type { ChartType } from "../../../utils/chartAppearance";

// Extracted from `types/models.ts` in CS4 cycle 1.

export interface ChartLegend {
  show: boolean;
  position: "top" | "bottom" | "left" | "right";
}

export interface ChartTooltip {
  enabled: boolean;
}

export interface ChartAxisLabel {
  show: boolean;
  label?: string;
}

export interface ChartAxisLabels {
  x: ChartAxisLabel;
  y: ChartAxisLabel;
}

export interface ChartAppearance {
  seriesColors: string[];
  /** Absent: the legend is automatic (shown only when several series are drawn). A stored value is honoured exactly. */
  legend?: ChartLegend;
  tooltip: ChartTooltip;
  axisLabels: ChartAxisLabels;
  chartType?: ChartType;
}

export interface PanelAppearance {
  background: string;
  color: string;
  transparency: number;
  chart?: ChartAppearance;
}

//
// Reused by `outputConfigTypes.ts` and any surviving aggregate-function
// consumer (pipeline `aggregate` step, `utils/aggregate.ts`). Kept here
// because it predates the Output config split and several files still
// import it from this module.

export type AggFn = "count" | "sum" | "avg" | "min" | "max";

export interface MetricAggregation {
  value: string;
  agg: AggFn;
}

export interface ChartAggregation {
  groupBy: string;
  agg: AggFn;
  yField: string;
}

//
// Mirrors backend `domain/panels/ChartPanel.scala` (`ChartOptions` + per-type
// case classes) — kept here because `outputConfigTypes.ts` (Output-side
// chart config) still references these per-chart-type option shapes.

export interface LineChartOptions {
  /** series.smooth — smooth (spline) line interpolation. */
  smooth?: boolean;
  /** series.showSymbol — render point markers on the line. */
  showPoints?: boolean;
  /** series.areaStyle — fill the area beneath the line. */
  areaFill?: boolean;
}

export interface BarChartOptions {
  /** horizontal swaps the category/value axis roles. */
  orientation?: "vertical" | "horizontal";
  /** stacked → series.stack; normalized → stacked plus a client-side
   *  per-category percent transform with a 0–100% value axis. */
  stacking?: "none" | "stacked" | "normalized";
  /** series.barCategoryGap — spacing between category groups (0–100%). */
  barGapPct?: number;
}

export interface PieChartOptions {
  /** series.radius inner hole size, as a percentage (0 = full pie, 0–90). */
  donutHolePct?: number;
  /** series.label with a percentage formatter. */
  showPercentLabels?: boolean;
}

export interface ScatterChartOptions {
  /** Bound data-column key driving series.symbolSize (bubble sizing). */
  sizeField?: string;
  /** Bound data-column key grouping rows into one series per distinct value. */
  colorField?: string;
}

export interface HistogramChartOptions {
  /** Fixed bin count (whole number 2-100); absent = automatic (Sturges, clamped 1-50). */
  binCount?: number;
}

export interface ChartTypeOptionsMap {
  line?: LineChartOptions;
  bar?: BarChartOptions;
  pie?: PieChartOptions;
  scatter?: ScatterChartOptions;
  histogram?: HistogramChartOptions;
}
