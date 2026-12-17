// Compact-chart sizes shared by `buildChartOption` and `valueAxisLabels` (a leaf module, so the two
// never import each other).

/** `compact` mode (HEL-301, phone stack + F-094/F-026 measured-small panels):
 *  axis-label font size, shrunk from ECharts' default to fit a narrow width
 *  (W5: "fix via ECharts config, not CSS" — this is an ECharts option value,
 *  not a CSS token). */
export const COMPACT_AXIS_LABEL_FONT_SIZE = 10;

/** F-028 — compact-mode grid inset (px). Paired with `containLabel: true` so
 *  ECharts reserves exactly the space the (now-shrunk) axis labels/names
 *  need instead of its own default percentage-based margins, which — on a
 *  ~140px-tall mobile chart canvas — consumed nearly the entire box and left
 *  the plotted series a near-invisible sliver. */
export const COMPACT_GRID_INSET_PX = 8;

/** Normal-mode grid inset (px) on every side. ECharts 6's default outer bounds keep the axis labels and names on
 *  the canvas, so this replaces ECharts' own `15%`/`10%`/`65`/`80` margins (see `buildChartOption.tightenGridEdges`). */
export const CHART_GRID_EDGE_INSET_PX = 12;

/** Extra grid inset on the side of a shown top/bottom legend: one 12px legend row (ECharts' 14px item plus its 5px
 *  padding) and a gap before the plot. */
export const CHART_LEGEND_CLEARANCE_PX = 28;

/** Normal-mode `grid.outerBounds` margin (px): how far inside the canvas edge ECharts keeps axis labels and names. */
export const CHART_OUTER_BOUNDS_MARGIN_PX = 4;

/** Room above the plot for a reference line's label (12px font box, 5px distance, halo) when no legend gives more. */
export const REFERENCE_LABEL_CLEARANCE_PX = 20;

/** The band the compact x-axis labels take under the plot: label line box plus the gap to the axis
 *  (measured at 17px with the 10px font; `containLabel` reserves it inside the canvas). */
export const COMPACT_X_LABEL_BAND_PX = 17;

/** Vertical room one compact axis label needs: its font's line box (1.2 x the size). */
export const COMPACT_LABEL_LINE_BOX_PX = Math.ceil(COMPACT_AXIS_LABEL_FONT_SIZE * 1.2);
