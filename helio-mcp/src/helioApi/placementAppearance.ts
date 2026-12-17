/**
 * Appearance normalization for `place_outputs` items (HEL-1312). Split from `panels.ts`.
 *
 * Deliberately NOT `withCompleteChartAppearance`: that base carries `chartType: "line"` and
 * "X Axis"/"Y Axis" labels. A panel's own `appearance.chart.chartType` wins over its Output's
 * `config.chartType`, so inventing one would silently turn a bar Output into a line chart, and the
 * placeholder labels would render as literal axis titles.
 */

/** The backend's `ChartAppearance.Default.copy(chartType = None)`
 *  (`ChartAppearance.scala`), so a create-time chart equals what place-then-
 *  `update_panel_appearance` stores (the PATCH merge never invents `chartType`, nor a `legend`:
 *  HEL-1566 D8, an absent legend is the automatic legend, so none is sent unless the caller gave one). */
const PLACEMENT_CHART_BASE: Record<string, unknown> = {
  seriesColors: [
    "#5470c6",
    "#91cc75",
    "#fac858",
    "#ee6666",
    "#73c0de",
    "#3ba272",
    "#fc8452",
    "#9a60b4",
  ],
  tooltip: { enabled: true },
  axisLabels: { x: { show: true, label: "" }, y: { show: true, label: "" } },
};

/** Complete a placement's `chart` appearance (shallow overlay, matching `ChartAppearance.applyPatch`).
 *  Null-valued chart keys are dropped first: on PATCH a null resets the field to the default (which
 *  the base already holds), and on create a null is a 400. A non-chart appearance passes through. */
export function placementAppearance(appearance: Record<string, unknown>): Record<string, unknown> {
  const chart = appearance.chart;
  if (chart === null) {
    // A null `chart` on create is a 400; on PATCH it resets to default (no chart for a placement).
    const { chart: _dropped, ...rest } = appearance;
    return rest;
  }
  if (!chart || typeof chart !== "object" || Array.isArray(chart)) return appearance;
  const supplied = Object.fromEntries(
    Object.entries(chart as Record<string, unknown>).filter(([, value]) => value !== null),
  );
  return { ...appearance, chart: { ...PLACEMENT_CHART_BASE, ...supplied } };
}
