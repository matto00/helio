// Shared builder for the HEL-1566 default-rendering tests (legend, bar category labels, reference-label room).
import type { EChartsOption } from "echarts";

import { defaultChartAppearance } from "../../../theme/appearance";
import type { ChartType } from "../../../utils/chartAppearance";
import type { ChartAppearance } from "../types/panel";
import { buildChartOption } from "./buildChartOption";
import type { BuildChartOptionParams } from "./buildChartOption";
import { tokens } from "./timeAxisTestSupport";

export const HEADERS = ["name", "count", "other"];

export function rowsOf(names: string[], value = (i: number) => (i + 1) * 100): string[][] {
  return names.map((n, i) => [n, String(value(i)), String(i)]);
}

export const ENDPOINTS = [
  "POST /checkout",
  "GET /feed",
  "POST /login",
  "GET /search",
  "PATCH /habits",
];

export interface BuildOpts extends Partial<BuildChartOptionParams> {
  chartType?: ChartType;
  /** Replaces the appearance's chart sub-object fields (e.g. a stored legend or axis name). */
  chart?: Partial<ChartAppearance>;
}

/** Builds with the default chart appearance spread exactly as `resolveChartAppearance` does (no stored legend). */
export function buildDefault(names: string[], opts: BuildOpts = {}): EChartsOption {
  const { chartType = "bar", chart, ...rest } = opts;
  return buildChartOption({
    appearance: {
      background: "transparent",
      color: "inherit",
      transparency: 0,
      chart: { ...defaultChartAppearance, ...chart, chartType },
    },
    rawRows: rowsOf(names),
    headers: HEADERS,
    fieldMapping: { xAxis: "name", yAxis: "count" },
    effectiveCompact: false,
    measuredPieLegendOverlap: false,
    themeTokens: tokens,
    theme: "light",
    ...rest,
  });
}

export type Axis = {
  type?: string;
  name?: string;
  data?: string[];
  axisLabel?: {
    interval?: number;
    hideOverlap?: boolean;
    fontSize?: number;
    lineHeight?: number;
    textMargin?: [number, number];
    formatter?: (value: string) => string;
  };
};
export const xAxisOf = (o: EChartsOption) => o.xAxis as Axis;
export const yAxisOf = (o: EChartsOption) => o.yAxis as Axis;
export const legendOf = (o: EChartsOption) => o.legend as { show?: boolean };
export const gridOf = (o: EChartsOption) => o.grid as { top: number; left: number; right: number };

/** The labels the x axis would draw: each category through its formatter. */
export function drawnLabels(o: EChartsOption, axis: "x" | "y" = "x"): string[] {
  const a = axis === "x" ? xAxisOf(o) : yAxisOf(o);
  const fmt = a.axisLabel?.formatter;
  return (a.data ?? []).map((d) => (fmt ? fmt(d) : d));
}

/** Characters on the first line of a very long unbroken word: the formatter's per-line limit. */
export function charsPerLine(o: EChartsOption, axis: "x" | "y" = "x"): number {
  const a = axis === "x" ? xAxisOf(o) : yAxisOf(o);
  return a.axisLabel!.formatter!("w".repeat(200)).split("\n")[0].length;
}
