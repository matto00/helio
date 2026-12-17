import type { EChartsOption } from "echarts";

import { toSeriesArray } from "../../../utils/chartAppearance";
import { CHART_LEGEND_CLEARANCE_PX, REFERENCE_LABEL_CLEARANCE_PX } from "./compactChartMetrics";

/** A chart with no stored legend setting and at most one drawn series shows no legend: it would repeat the panel title.
 *  Runs on the built cartesian option BEFORE `tightenGridEdges`, so the grid reserves no room for it. A pie is exempt
 *  (its legend names the slices). Returns the option and whether the legend was hidden here. */
export function hideAutomaticLegend(built: EChartsOption): {
  option: EChartsOption;
  hidden: boolean;
} {
  if (toSeriesArray(built).length > 1) return { option: built, hidden: false };
  return {
    option: { ...built, legend: { ...(built.legend as object), show: false } },
    hidden: true,
  };
}

/** The "vs" overlay makes a second series: bring the automatic legend back and give the grid its room. The automatic
 *  legend sits at the top (`legendPositionProps`), which is the grid's top inset. */
export function restoreAutomaticLegend(built: EChartsOption): EChartsOption {
  const grid = built.grid as { top?: number } | undefined;
  return {
    ...built,
    legend: { ...(built.legend as object), show: true },
    grid: { ...grid, top: (grid?.top ?? 0) + CHART_LEGEND_CLEARANCE_PX },
  };
}

/** A reference line's label sits above its line, so a line on the value-axis maximum needs this much room above the
 *  plot. Raises (never lowers) the top inset; a shown legend already gives more. */
export function reserveReferenceLabelRoom(built: EChartsOption): EChartsOption {
  const grid = built.grid as { top?: number } | undefined;
  return {
    ...built,
    grid: { ...grid, top: Math.max(grid?.top ?? 0, REFERENCE_LABEL_CLEARANCE_PX) },
  };
}
