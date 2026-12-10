import type { EChartsOption } from "echarts";

import type { ChartType } from "../../../utils/chartTypes";
import { COMPACT_AXIS_LABEL_FONT_SIZE, COMPACT_GRID_INSET_PX } from "./compactChartMetrics";
import {
  categoryLabelLineHeight,
  categoryXLabelMargin,
  compactHeatmapVisualMap,
  HEATMAP_COMPACT_CLEARANCE_PX,
  showsEveryCategoryLabel,
} from "./heatmapHistogramOptions";

/** HEL-1351 design D6 — extra grid inset on the legend's side when a compact chart keeps its legend
 *  because an overlay is drawn: a one-row 10px legend (horizontal) or a narrow label column
 *  (vertical, for a left/right legend). Just enough to clear it, never the full default margins. */
export const COMPACT_LEGEND_CLEARANCE_HORIZONTAL_PX = 22;
export const COMPACT_LEGEND_CLEARANCE_VERTICAL_PX = 90;
const COMPACT_LEGEND_ITEM_SIZE_PX = 10;

/** The side of the grid a (non-pie) legend sits on, from the keys `legendPositionProps` sets. */
export function legendSide(
  legend: Record<string, unknown> | undefined,
): "top" | "bottom" | "left" | "right" {
  if (legend?.bottom !== undefined) return "bottom";
  if (legend?.orient === "vertical") return legend.right !== undefined ? "right" : "left";
  return "top";
}

/** HEL-1885 -- the compact-mode pass of `buildChartOption` (the measured-size legend hiding, the compact
 *  legend and the compact grid/axis sizing), moved verbatim out of its body. Every parameter is a local the
 *  moved range reads; the caller applies the result at the same point, the last step before the value-axis
 *  split cap. */
export function applyCompactMode(
  built: EChartsOption,
  {
    effectiveCompact,
    overlayApplied,
    isPie,
    measuredPieLegendOverlap,
    chartType,
  }: {
    effectiveCompact: boolean;
    overlayApplied: boolean;
    isPie: boolean;
    measuredPieLegendOverlap: boolean;
    chartType: ChartType;
  },
): EChartsOption {
  // F-026 — a pie's own outer data-labels extend well outside its donut
  // radius, so a top/bottom legend collides with them at a *taller*
  // measured height than the generic compact tier below is set for.
  // Independent of `effectiveCompact` so a default-sized (`h: 4`) pie
  // panel clears the collision even though it's well above the generic
  // small-chart threshold.
  //
  // HEL-1351 design D6 — a compact chart that actually DRAWS an overlay keeps its legend (the
  // overlay's label is otherwise reachable only through the tooltip): the legend then follows the
  // panel's own appearance (an explicit `show: false` stays hidden), in compact form below.
  const hideLegendForMeasuredSize =
    (effectiveCompact && !overlayApplied) || (isPie && measuredPieLegendOverlap);

  if (hideLegendForMeasuredSize) {
    built = { ...built, legend: { ...(built.legend as object), show: false } };
  }

  const legendOpt = built.legend as Record<string, unknown> | undefined;
  const compactLegendShown = effectiveCompact && overlayApplied && legendOpt?.show !== false;
  if (compactLegendShown) {
    built = {
      ...built,
      legend: {
        ...legendOpt,
        type: "scroll",
        itemWidth: COMPACT_LEGEND_ITEM_SIZE_PX,
        itemHeight: COMPACT_LEGEND_ITEM_SIZE_PX,
        textStyle: {
          ...(legendOpt?.textStyle as object | undefined),
          fontSize: COMPACT_AXIS_LABEL_FONT_SIZE,
        },
      },
    };
  }

  if (effectiveCompact && !isPie) {
    const side = legendSide(legendOpt);
    const clearance =
      side === "left" || side === "right"
        ? COMPACT_LEGEND_CLEARANCE_VERTICAL_PX
        : COMPACT_LEGEND_CLEARANCE_HORIZONTAL_PX;
    const inset = (edge: typeof side) =>
      COMPACT_GRID_INSET_PX + (compactLegendShown && side === edge ? clearance : 0);
    // The heatmap's colour scale sits under the grid; keep its room in compact mode too.
    const bottomInset = chartType === "heatmap" ? HEATMAP_COMPACT_CLEARANCE_PX : inset("bottom");
    if (chartType === "heatmap") {
      built = compactHeatmapVisualMap(built, COMPACT_AXIS_LABEL_FONT_SIZE);
    }
    built = {
      ...built,
      // F-028 — an explicit small inset + `containLabel` so ECharts
      // reserves only the space the (shrunk) axis labels/names actually
      // need, instead of its own default percentage-based grid margins,
      // which ate nearly the whole plot area on a ~140px-tall mobile
      // chart canvas.
      grid: {
        ...(built.grid as object),
        top: inset("top"),
        right: inset("right"),
        bottom: bottomInset,
        left: inset("left"),
        containLabel: true,
      },
      xAxis: {
        ...(built.xAxis as object),
        axisLabel: {
          ...(built.xAxis as { axisLabel?: object } | undefined)?.axisLabel,
          fontSize: COMPACT_AXIS_LABEL_FONT_SIZE,
          // The normal-mode lineHeight/textMargin inherited through the spread are sized for the 12px font.
          ...(showsEveryCategoryLabel(chartType)
            ? {
                lineHeight: categoryLabelLineHeight(COMPACT_AXIS_LABEL_FONT_SIZE),
                textMargin: categoryXLabelMargin(COMPACT_AXIS_LABEL_FONT_SIZE),
              }
            : {}),
        },
        nameTextStyle: {
          ...(built.xAxis as { nameTextStyle?: object } | undefined)?.nameTextStyle,
          fontSize: COMPACT_AXIS_LABEL_FONT_SIZE,
        },
      },
      yAxis: {
        ...(built.yAxis as object),
        axisLabel: {
          ...(built.yAxis as { axisLabel?: object } | undefined)?.axisLabel,
          fontSize: COMPACT_AXIS_LABEL_FONT_SIZE,
          ...(chartType === "heatmap"
            ? { lineHeight: categoryLabelLineHeight(COMPACT_AXIS_LABEL_FONT_SIZE) }
            : {}),
        },
        nameTextStyle: {
          ...(built.yAxis as { nameTextStyle?: object } | undefined)?.nameTextStyle,
          fontSize: COMPACT_AXIS_LABEL_FONT_SIZE,
        },
      },
    };
  }

  return built;
}
