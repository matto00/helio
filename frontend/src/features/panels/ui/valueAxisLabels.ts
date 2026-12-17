import type { EChartsOption } from "echarts";

import {
  COMPACT_GRID_INSET_PX,
  COMPACT_LABEL_LINE_BOX_PX,
  COMPACT_X_LABEL_BAND_PX,
} from "./compactChartMetrics";
import { CHART_COMPACT_HEIGHT_PX } from "./useChartCompact";

/** ECharts' default value-axis split count; a cap at or above it changes nothing. */
const DEFAULT_SPLIT_NUMBER = 5;

/** Most label rows worth reporting: the default split count plus the two extra rows a reference label and a second
 *  category-label line can take, so the number stops changing (and stops rebuilding the option) once it cannot matter. */
const MAX_LABEL_ROWS = DEFAULT_SPLIT_NUMBER + 2;

/** HEL-1444 / HEL-1566 -- how many compact label rows (one font line box each) the plot has room for, or `undefined`
 *  when the canvas is unmeasured or tall enough that ECharts' default split count fits (180px or more). The plot area
 *  is the canvas minus the compact grid insets and the x-axis label band. */
export function valueAxisLabelRows(measuredHeight: number): number | undefined {
  if (!(measuredHeight > 0) || measuredHeight > CHART_COMPACT_HEIGHT_PX) return undefined;
  const plotHeight = measuredHeight - 2 * COMPACT_GRID_INSET_PX - COMPACT_X_LABEL_BAND_PX;
  return Math.min(MAX_LABEL_ROWS, Math.floor(plotHeight / COMPACT_LABEL_LINE_BOX_PX));
}

/** The split cap for `rows` label rows: one split (the axis minimum and maximum) is the floor, and none when the
 *  default split count already fits. */
export function splitCapFromRows(rows: number | undefined): number | undefined {
  if (rows === undefined) return undefined;
  const cap = Math.max(1, rows);
  return cap < DEFAULT_SPLIT_NUMBER ? cap : undefined;
}

/** HEL-1444 -- the most value-axis splits whose labels fit a measured compact canvas without overprinting. */
export function valueAxisSplitCap(measuredHeight: number): number | undefined {
  return splitCapFromRows(valueAxisLabelRows(measuredHeight));
}

/** HEL-1566 D5 -- a second category-label line and the reference label's clearance each take one more label row from
 *  the plot, so they come off the rows before the cap is derived. With no extra the cap is exactly `valueAxisSplitCap`. */
export function splitCapWithExtras(
  rows: number | undefined,
  extraRows: number,
): number | undefined {
  return rows === undefined ? undefined : splitCapFromRows(rows - extraRows);
}

/** Applies the cap to a built option's value-type y axis: `splitNumber`, `hideOverlap` and
 *  `showMinLabel` / `showMaxLabel`. `splitNumber` is only a hint (ECharts rounds the interval to a
 *  nice number), so labels still drawn too close are dropped by `hideOverlap`, and
 *  `showMin/MaxLabel: true` makes a crowded neighbour yield to the axis minimum and maximum, not
 *  the other way round. A category y axis (horizontal bar, heatmap) and an absent cap leave the
 *  option as it was. */
export function applyValueAxisSplitCap(built: EChartsOption, cap: number | undefined) {
  const yAxis = built.yAxis as { type?: string; axisLabel?: object } | undefined;
  if (cap === undefined || yAxis?.type !== "value") return built;
  return {
    ...built,
    yAxis: {
      ...yAxis,
      splitNumber: cap,
      axisLabel: {
        ...yAxis.axisLabel,
        hideOverlap: true,
        showMinLabel: true,
        showMaxLabel: true,
        // zrender sizes a label's overlap box from its text ink (~6px for 10px text), so
        // `hideOverlap` lets labels one ink-height apart through (HEL-1444 cycle 2: "60/30/0" at a
        // 7.5px pitch). A line height of one line box makes the box the real one.
        lineHeight: COMPACT_LABEL_LINE_BOX_PX,
      },
    } as EChartsOption["yAxis"],
  };
}
