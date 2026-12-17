import type { EChartsOption } from "echarts";

import type { ChartTypeOptionsMap, PanelAppearance } from "../types/panel";
import {
  appearanceToEChartsOption,
  applyAxisTriggerTooltip,
  applyHoverEmphasis,
  toSeriesArray,
} from "../../../utils/chartAppearance";
import type { ChartThemeTokens } from "../../../utils/chartAppearance";
import { prefersReducedMotion } from "../../../utils/prefersReducedMotion";
import { defaultChartAppearance, resolveChartTextColor } from "../../../theme/appearance";
import type { Theme } from "../../../theme/theme";
import { applyChartTypeOptions } from "../../../utils/chartTypeOptions";
import type { GroupedAggregate } from "../../../utils/aggregate";
import {
  CHART_GRID_EDGE_INSET_PX,
  CHART_LEGEND_CLEARANCE_PX,
  CHART_OUTER_BOUNDS_MARGIN_PX,
  COMPACT_AXIS_LABEL_FONT_SIZE,
  COMPACT_GRID_INSET_PX,
} from "./compactChartMetrics";
import { applyLabelRoomPasses } from "./chartLabelRoomPass";
import { hideAutomaticLegend, restoreAutomaticLegend } from "./automaticLegend";
import { applyCompactMode, legendSide } from "./chartCompactPass";
import { buildAggregateDataOption, buildDataOption } from "./chartDataOptions";
import type { ChartOverlay } from "../history/chartOverlay";
import { applyChartOverlay } from "./chartOverlayOption";
import { relabelBlankCategory } from "../../../utils/blankLabel";
import type { ReferenceMarks } from "../../../utils/referenceMarks";
import { applyReferenceMarks } from "./referenceMarksOption";
import { timeAxisMinInterval } from "../../../utils/chartTimeAxis";
import type { ChartFieldTypes } from "../../../utils/chartTimeAxis";
import { resolveChartPlan } from "../../../utils/chartTimePlan";
import { applyTimeAxisTooltip, plottedInstants } from "./timeAxisOption";
import {
  applyHeatmapTheme,
  categoryLabelShowAll,
  categoryXLabelShowAll,
  fontSizeOf,
  mergeHeatmapYAxis,
  showsEveryCategoryLabel,
} from "./heatmapHistogramOptions";

// `type`/`data` only — no placeholder `name` (unlike the persisted-appearance
// default, `defaultChartAppearance` in theme/appearance.ts, this is never
// actually surfaced: the option-assembly below always reconstructs `xAxis`/
// `yAxis` from `dataOption/appearanceOption` and never falls back to this
// object's own `name`). Kept type-shaped so `EChartsOption` inference below
// still holds when data/appearance are both absent (see the "no data" tests).
export const defaultOption: EChartsOption = {
  legend: { show: true },
  xAxis: { type: "category", data: [] },
  yAxis: { type: "value" },
  series: [{ type: "line" }],
};

export { COMPACT_AXIS_LABEL_FONT_SIZE, COMPACT_GRID_INSET_PX };

export {
  COMPACT_LEGEND_CLEARANCE_HORIZONTAL_PX,
  COMPACT_LEGEND_CLEARANCE_VERTICAL_PX,
} from "./chartCompactPass";

/** Inputs to `buildChartOption` — the appearance/data/compact inputs the
 *  original inline `useMemo` closed over, plus the already-resolved
 *  `themeTokens` (design.md D2: `useChartOption.ts`'s own `useMemo` callback
 *  calls `resolveChartTheme()` and passes the result in here — this function
 *  never reads `theme`/`accentColor`/`themeSyncTick` directly, since it isn't
 *  a React hook and has no dependency array for them to justify). */
export interface BuildChartOptionParams {
  appearance?: PanelAppearance;
  rawRows?: string[][] | null;
  headers?: string[] | null;
  fieldMapping?: Record<string, string> | null;
  /** HEL-292: precomputed groupBy aggregate. Only applied when the rendered
   *  `chartType` is `bar`/`line`/`pie` (HEL-624) — scatter (or an absent
   *  aggregate) falls back to the existing per-row `rawRows` path unchanged. */
  chartAggregate?: GroupedAggregate | null;
  /** HEL-248: persisted per-chart-type display options. The active chart type's
   *  entry is applied to the built option; entries for other types are ignored
   *  on render but preserved in storage. */
  chartOptions?: ChartTypeOptionsMap | null;
  /** HEL-1277: a labelled "vs" comparison series (single-series line/bar with a category x axis
   *  only; see `applyChartOverlay` for every ignore rule). */
  overlay?: ChartOverlay | null;
  /** HEL-1306: the Output's static reference lines and bands (see `applyReferenceMarks`). */
  referenceMarks?: ReferenceMarks | null;
  /** HEL-1305: field name -> declared schema type. A `timestamp` x field plots on a time axis
   *  (line, scatter, vertical bar); absent -> every chart keeps its category axis. */
  fieldTypes?: ChartFieldTypes | null;
  effectiveCompact: boolean;
  /** HEL-1444 / HEL-1566: the label rows the compact plot has room for (`valueAxisLabelRows`); absent when the
   *  default split count fits. Only a value-type y axis is capped, and a second category-label line or a reference
   *  label's room each take a row off it. */
  valueAxisLabelRows?: number;
  /** HEL-1566: the canvas width stepped to 32px, passed for bar charts only; absent or 0 builds the labels as before. */
  barLabelWidth?: number;
  measuredPieLegendOverlap: boolean;
  themeTokens: ChartThemeTokens;
  theme: Theme;
}

/** Pull the plot to the canvas edges. ECharts' own grid default (`left: '15%'`, `right: '10%'`, `top: 65`,
 *  `bottom: 80`) left a wide band beside the y-axis labels and, on a short canvas (a 5-row panel's ~190px), squeezed
 *  the plot to a ~50px strip with its value labels stacked. ECharts 6's default `outerBoundsMode: 'auto'` (outer
 *  bounds = the whole canvas, `outerBoundsContain: 'all'`) already shrinks the grid so axis labels and names stay on
 *  the canvas, so a small inset is enough on every side, plus room for a top/bottom legend on its side. NOT
 *  `containLabel: true`: that switches to `outerBoundsMode: 'same'`, where the labels must fit INSIDE the inset rect.
 *  A side holding a vertical legend keeps the ECharts default. Runs before the type options, heatmap theme and compact
 *  pass, which spread `grid` (the compact pass sets its own insets). */
const CHART_OUTER_BOUNDS = {
  left: CHART_OUTER_BOUNDS_MARGIN_PX,
  right: CHART_OUTER_BOUNDS_MARGIN_PX,
  top: CHART_OUTER_BOUNDS_MARGIN_PX,
  bottom: CHART_OUTER_BOUNDS_MARGIN_PX,
};

function tightenGridEdges(built: EChartsOption): EChartsOption {
  const side = legendSide(built.legend as Record<string, unknown> | undefined);
  const legendShown = (built.legend as { show?: boolean } | undefined)?.show !== false;
  const onLegendSide = (which: typeof side) => legendShown && side === which;
  const horizontal = (which: "left" | "right") =>
    onLegendSide(which) ? {} : { [which]: CHART_GRID_EDGE_INSET_PX };
  const vertical = (which: "top" | "bottom") => ({
    [which]: CHART_GRID_EDGE_INSET_PX + (onLegendSide(which) ? CHART_LEGEND_CLEARANCE_PX : 0),
  });
  return {
    ...built,
    grid: {
      ...(built.grid as object),
      ...horizontal("left"),
      ...horizontal("right"),
      ...vertical("top"),
      ...vertical("bottom"),
      // The labels' measured box excludes the mono font's descenders, so a label held exactly at the canvas edge
      // lost its last pixels ("Europe"): keep the outer bounds a few px inside the canvas.
      outerBounds: CHART_OUTER_BOUNDS,
    },
  };
}

// F-231 — this used to rebuild the full ECharts option object on every
// render. `useChartOption.ts`'s `useMemo` memoizes on the actual inputs that
// can change its shape; this function itself is a plain, memo-free
// computation over already-resolved inputs.
export function buildChartOption({
  appearance,
  rawRows,
  headers,
  fieldMapping,
  chartAggregate,
  chartOptions,
  overlay,
  referenceMarks,
  fieldTypes,
  effectiveCompact,
  valueAxisLabelRows,
  barLabelWidth,
  measuredPieLegendOverlap,
  themeTokens,
  theme,
}: BuildChartOptionParams): EChartsOption {
  // HEL-1178: an absent `appearance.chart` renders with the default chart
  // appearance (`defaultChartAppearance`) so tooltip/axes/fonts are themed. Render-time only — the stored appearance is never written.
  // HEL-1566: that default stores no legend, so the legend is automatic unless the stored appearance carries one.
  const chartAppearance = appearance?.chart ?? defaultChartAppearance;
  const automaticLegend = chartAppearance.legend === undefined;
  const { option: appearanceOption } = appearanceToEChartsOption(chartAppearance, themeTokens);

  // HEL-1508 — chart type, aggregate-vs-raw and the time-axis decision come from the one resolver
  // `ChartRenderer` also calls for its "rows not shown" footnote, so the two can never disagree.
  const plan = resolveChartPlan({
    appearance,
    rawRows,
    headers,
    fieldMapping,
    chartAggregate,
    chartOptions,
    fieldTypes,
  });
  const { chartType, timeCtx } = plan;
  let dataOption: Partial<EChartsOption> = {};
  if (plan.source === "aggregate" && chartAggregate) {
    dataOption = buildAggregateDataOption(chartAggregate, chartType, timeCtx, plan.timePlan);
  } else if (plan.source === "rows" && rawRows && headers) {
    dataOption = buildDataOption(
      rawRows,
      headers,
      fieldMapping,
      chartType,
      chartOptions?.scatter,
      chartOptions?.histogram,
      timeCtx,
      plan.timePlan,
    );
  }
  // The primary plotted instants, read before any overlay joins (it can never change the tooltip).
  const timeInstants = plottedInstants(dataOption);

  const isPie = chartType === "pie";

  const textColor = resolveChartTextColor(theme, appearance, themeTokens.text);
  const textStyleOverride = { color: textColor };
  // F-196: `appearanceOption.textStyle` is where chartAppearance.ts wires
  // `fontFamily: --font-sans` (and the tooltip/axisLabel equivalents). Every
  // spot below that renders its own `textStyle`-shaped object must MERGE
  // that base in rather than replace it outright, or the color override
  // silently drops the font — the bug this finding described (legend text
  // rendering in ECharts' canvas-default font instead of the app's).
  const baseTextStyle = (appearanceOption.textStyle as object | undefined) ?? {};
  const textStyle = { ...baseTextStyle, ...textStyleOverride };

  // HEL-1311: a heatmap's y axis is the data option's category axis, not the appearance's value axis.
  const yAxisBase = mergeHeatmapYAxis(
    chartType,
    dataOption,
    defaultOption.yAxis as object,
    appearanceOption.yAxis as object,
  ) as { axisLabel?: object };

  let built: EChartsOption;
  if (isPie) {
    const { xAxis: _axA, yAxis: _ayA, ...appearOpt } = appearanceOption;
    const { xAxis: _axD, yAxis: _ayD, series: _sD, ...defaultOpt } = defaultOption;
    built = {
      ...defaultOpt,
      ...dataOption,
      ...appearOpt,
      backgroundColor: "transparent",
      textStyle,
      legend: {
        ...(dataOption.legend as object),
        ...(appearOpt.legend as object),
        textStyle: {
          ...baseTextStyle,
          ...((appearOpt.legend as { textStyle?: object } | undefined)?.textStyle ?? {}),
          ...textStyleOverride,
        },
      },
    };
  } else {
    built = {
      ...defaultOption,
      ...dataOption,
      ...appearanceOption,
      backgroundColor: "transparent",
      textStyle,
      xAxis: {
        ...(dataOption.xAxis as object),
        ...(appearanceOption.xAxis as object),
        // HEL-1305 — the appearance's category type must not clobber the data builder's time axis.
        ...(timeInstants ? { type: "time", minInterval: timeAxisMinInterval(timeInstants) } : {}),
        nameTextStyle: textStyle,
        axisLabel: {
          ...(appearanceOption.xAxis as { axisLabel?: object } | undefined)?.axisLabel,
          color: textColor,
          // A time axis has no `interval: auto` thinning like a category axis, so narrow charts
          // would run adjacent labels together.
          ...(timeInstants ? { hideOverlap: true } : {}),
          ...(showsEveryCategoryLabel(chartType)
            ? categoryXLabelShowAll(fontSizeOf(appearanceOption.xAxis))
            : {}),
        },
      },
      yAxis: {
        ...yAxisBase,
        nameTextStyle: textStyle,
        axisLabel: {
          ...yAxisBase.axisLabel,
          color: textColor,
          ...(chartType === "heatmap" ? categoryLabelShowAll(fontSizeOf(yAxisBase)) : {}),
        },
      },
      legend: {
        ...(dataOption.legend as object),
        ...(appearanceOption.legend as object),
        textStyle: {
          ...baseTextStyle,
          ...((appearanceOption.legend as { textStyle?: object } | undefined)?.textStyle ?? {}),
          ...textStyleOverride,
        },
      },
    };
  }

  // Before the grid is sized, so a legend that is not drawn reserves no room (the "vs" overlay brings it back below).
  let legendHiddenAutomatically = false;
  if (!isPie && automaticLegend) {
    const hidden = hideAutomaticLegend(built);
    built = hidden.option;
    legendHiddenAutomatically = hidden.hidden;
  }
  if (!isPie) built = tightenGridEdges(built);

  // HEL-248 — apply the active chart type's persisted display options (line
  // smoothing/markers/area, bar stacking/orientation/gap, pie donut/labels)
  // after appearance merge and before the mobile `compact` pass, so `compact`
  // (HEL-301) stays the last transform and is unchanged.
  built = applyChartTypeOptions(built, chartType, chartOptions);

  // HEL-1311 — the heatmap's colour scale (visualMap) takes its hue from the accent token.
  if (chartType === "heatmap") {
    built = applyHeatmapTheme(built, themeTokens, textColor);
    // The appearance tooltip (spread over the data option above) would drop the cell formatter.
    if (dataOption.tooltip) {
      built = {
        ...built,
        tooltip: { ...(built.tooltip as object), ...(dataOption.tooltip as object) },
      };
    }
  }

  // HEL-1277 — the labelled "vs" overlay joins the series array here so the axis-trigger tooltip
  // and hover-emphasis passes below see it.
  const beforeOverlay = built;
  built = applyChartOverlay(built, chartType, chartOptions, overlay, themeTokens);
  // `applyChartOverlay` returns its input unchanged whenever it draws nothing.
  const overlayApplied = built !== beforeOverlay;
  if (overlayApplied && legendHiddenAutomatically) built = restoreAutomaticLegend(built);

  // HEL-1424 -- an aggregate's null group shows as "(blank)". Done AFTER the overlay aligned on the raw
  // "null" key (so a history overlay keeps its blank-group point) and before every measuring/compact
  // pass below, so anything sized from the category labels sees the rendered "(blank)", not "null".
  if (plan.source === "aggregate" && chartAggregate?.hasNullGroup) {
    built = relabelBlankCategory(built);
  }

  // HEL-1342 — a pie's slice labels are attached text: they ignore the global `textStyle` and, with
  // no colour of their own, fall back to zrender's `#333` fill plus an auto light outline (1.40:1
  // without the outline on the dark surface). Run after `applyChartTypeOptions` so the percent
  // formatter is already merged and preserved. An explicit `color` also suppresses zrender's
  // auto-outline, so no outline carries the contrast. Labels stay outside the slices, on the panel
  // surface, which is the surface the themed legend is measured against.
  const pieSeries = isPie ? toSeriesArray(built) : [];
  if (pieSeries.length > 0) {
    built = {
      ...built,
      series: pieSeries.map((s) => ({
        ...s,
        label: { ...((s.label as object | undefined) ?? {}), color: textColor },
      })),
    } as EChartsOption;
  }

  // HEL-566 D3/D4 — axis-trigger tooltip (shared-x, multi-series bar/line)
  // and hover-emphasis styling both need the FINAL series array (after
  // chart-type options, so a normalized-stacking or scatter-grouping pass
  // above has already settled series count/shape), so both run as their
  // own post-merge passes here, mirroring `applyChartTypeOptions`
  // immediately above rather than folding into `appearanceToEChartsOption`
  // — which runs before `dataOption`'s real series are known (design.md
  // Decision 3).
  built = applyAxisTriggerTooltip(built, chartType);
  if (timeInstants) built = applyTimeAxisTooltip(built, timeInstants);
  built = applyHoverEmphasis(built, themeTokens, prefersReducedMotion());

  // HEL-1306 -- the reference marks' carrier series joins LAST among the series passes, so the overlay,
  // the tooltip trigger and hover emphasis above see exactly the series they always have.
  const beforeMarks = built;
  built = applyReferenceMarks(
    built,
    chartType,
    chartOptions,
    referenceMarks,
    themeTokens,
    textColor,
    !effectiveCompact,
  );
  const marksDrawn = built !== beforeMarks;

  built = applyCompactMode(built, {
    effectiveCompact,
    overlayApplied,
    isPie,
    measuredPieLegendOverlap,
    chartType,
  });

  // HEL-1444 / HEL-1566 -- room for a reference label and bar category labels; a short canvas gets fewer value-axis
  // labels instead of overprinted ones.
  if (isPie) return built;
  return applyLabelRoomPasses(built, {
    chartType,
    chartOptions,
    referenceMarks,
    marksDrawn,
    effectiveCompact,
    barLabelWidth,
    valueAxisLabelRows,
  });
}
