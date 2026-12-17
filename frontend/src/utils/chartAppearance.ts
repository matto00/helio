import type { EChartsOption } from "echarts";

import type { Motion } from "../theme/appearancePrefs";
import type { ChartAppearance } from "../features/panels/types/panel";
import { prefersReducedMotion } from "./prefersReducedMotion";
// HEL-1311 — the chart-type set lives in its own tiny module so the eagerly-bundled code (overlay,
// Inspect, the Output editor) can read it without pulling this file into the main chunk.
import { CHART_TYPES, isChartType, isNonAggregatingChartType } from "./chartTypes";
import type { ChartType } from "./chartTypes";
export { CHART_TYPES, isChartType, isNonAggregatingChartType };
export type { ChartType };

export interface AppearanceResult {
  option: EChartsOption;
  chartType: ChartType;
}

/** Theme tokens ECharts' canvas-rendered chrome (gridlines, tooltip, text)
 *  needs as plain strings — CSS custom properties don't reach into canvas,
 *  so this is the one place that bridges `theme.css` into ECharts option
 *  values. Kept to exactly the tokens callers need (design.md "central
 *  chart-theme integration pass"). */
export interface ChartThemeTokens {
  surfaceStrong: string;
  borderSubtle: string;
  text: string;
  fontSans: string;
  fontMono: string;
  /** HEL-566: `--app-shadow-soft`, applied to the tooltip's `extraCssText`. */
  shadowSoft: string;
  /** HEL-566: `--app-radius-md`, applied to the tooltip's `extraCssText`. */
  radiusMd: string;
  /** HEL-566/HEL-1669: `--app-focus-ring-color`, the hover-emphasis highlight
   *  (a 2-3px non-text indicator on panel surfaces). Deliberately NOT
   *  `--app-accent-strong` (HEL-1669 D2b: that is the primary-button hover fill and is
   *  a light tint in the light theme, which would fall below 3:1 on white panels), and
   *  NOT plain `--app-accent`. The focus-ring colour is JS-derived per accent and
   *  guaranteed >= 3:1 against the theme surfaces. */
  accentEmphasis: string;
  /** HEL-1277: `--app-text-muted`, the subordinate colour of the "vs" comparison overlay series. */
  textMuted: string;
  /** HEL-1311: `--app-accent` (a plain hex), the heatmap colour
   *  scale's hue. Passed through only when it is a colour zrender can parse (hex or rgb[a]). */
  accent: string;
  /** HEL-1306: `--app-success|warning|error`, the reference line/band tones (hex in both themes). Passed
   *  through `parseableOr` like `accent`; never a `-surface` token (`color-mix()`). */
  success: string;
  warning: string;
  error: string;
}

/** Dark-theme literal fallbacks (`theme.css`'s `:root[data-theme="dark"]`
 *  values) for environments with no `document` (SSR, and Jest — every
 *  ChartPanel test mocks `echarts-for-react` down to a plain div, so the
 *  option this builds is asserted directly rather than rendered to a real
 *  canvas). Real browser sessions always resolve the live computed values
 *  instead. `accentEmphasis`'s fallback is `deriveFocusRingColor("#f97316")`, the
 *  focus-ring colour of dark theme's default accent (`DefaultAccentColorByTheme.dark`,
 *  `theme.ts`); only ever used off this SSR/Jest path. */
const FALLBACK_CHART_THEME: ChartThemeTokens = {
  surfaceStrong: "#262320",
  borderSubtle: "rgba(242, 239, 233, 0.09)",
  text: "#f2efe9",
  fontSans: "Schibsted Grotesk, system-ui, sans-serif",
  fontMono: "JetBrains Mono, ui-monospace, monospace",
  shadowSoft: "0 4px 16px rgba(0, 0, 0, 0.35), 0 24px 64px -16px rgba(0, 0, 0, 0.55)",
  radiusMd: "9px",
  accentEmphasis: "#db6513",
  textMuted: "#aaa49c",
  accent: "#f97316",
  success: "#4cc38a",
  warning: "#f5b944",
  error: "#f17b67",
};

/** Hex / rgb[a] only. `getComputedStyle` hands an unresolved `color-mix(...)` back verbatim, which
 *  zrender rejects (the visualMap would fall back to black), so anything else uses the fallback. A
 *  regex rather than zrender's `parse` keeps echarts out of the main bundle. */
const PARSEABLE_COLOR = /^(#[0-9a-f]{3,8}|rgba?\([^)]*\))$/i;

function parseableOr(value: string, fallback: string): string {
  return PARSEABLE_COLOR.test(value) ? value : fallback;
}

/** Reads the app's current theme tokens straight off the document root's
 *  computed style, so ECharts chrome tracks the live light/dark theme (and
 *  any accent-independent token change) without a second, hand-maintained
 *  copy of the palette. Call at render time — the caller is responsible for
 *  re-invoking (and thus re-reading) on theme change; see `ChartPanel`'s
 *  `useTheme` dependency. */
export function resolveChartTheme(host?: Element | null): ChartThemeTokens {
  if (typeof document === "undefined") return FALLBACK_CHART_THEME;
  // HEL-2029 D4 carrier: with a host (the chart's container) the muted and tone tokens are read off the HOST, where a
  // dashboard canvas re-binds `--app-text-muted` and `--panel-tone-*` to values adapted for its backdrop; the tones fall
  // back to the root `--app-*` (which are never re-bound). No host reads the root exactly as before.
  const styles = getComputedStyle(host ?? document.documentElement);
  const read = (name: string, fallback: string) => styles.getPropertyValue(name).trim() || fallback;
  const rootStyles = getComputedStyle(document.documentElement);
  const rootRead = (name: string, fallback: string) =>
    rootStyles.getPropertyValue(name).trim() || fallback;
  const tone = (name: "success" | "warning" | "error") =>
    host
      ? parseableOr(
          read(`--panel-tone-${name}`, rootRead(`--app-${name}`, FALLBACK_CHART_THEME[name])),
          FALLBACK_CHART_THEME[name],
        )
      : parseableOr(read(`--app-${name}`, FALLBACK_CHART_THEME[name]), FALLBACK_CHART_THEME[name]);
  return {
    surfaceStrong: read("--app-surface-strong", FALLBACK_CHART_THEME.surfaceStrong),
    borderSubtle: read("--app-border-subtle", FALLBACK_CHART_THEME.borderSubtle),
    text: read("--app-text", FALLBACK_CHART_THEME.text),
    fontSans: read("--font-sans", FALLBACK_CHART_THEME.fontSans),
    fontMono: read("--font-mono", FALLBACK_CHART_THEME.fontMono),
    shadowSoft: read("--app-shadow-soft", FALLBACK_CHART_THEME.shadowSoft),
    radiusMd: read("--app-radius-md", FALLBACK_CHART_THEME.radiusMd),
    accentEmphasis: read("--app-focus-ring-color", FALLBACK_CHART_THEME.accentEmphasis),
    textMuted: parseableOr(
      read("--app-text-muted", FALLBACK_CHART_THEME.textMuted),
      FALLBACK_CHART_THEME.textMuted,
    ),
    accent: parseableOr(
      read("--app-accent", FALLBACK_CHART_THEME.accent),
      FALLBACK_CHART_THEME.accent,
    ),
    success: tone("success"),
    warning: tone("warning"),
    error: tone("error"),
  };
}

/** Matches `MetricRenderer.formatMetricValue`'s convention (design.md
 *  Decision 1, HEL-297): 2 fraction digits max, no thousands grouping — so a
 *  dashboard's numeric presentation is consistent panel-to-panel instead of
 *  charts alone inheriting ECharts' own comma-grouped default (F-195). */
const chartNumberFormat = new Intl.NumberFormat(undefined, {
  maximumFractionDigits: 2,
  useGrouping: false,
});

/** ECharts `axisLabel`/`tooltip.valueFormatter` callback. Non-numeric inputs
 *  (category axis ticks, string tooltip fields) pass through unchanged. */
export function formatChartNumber(value: unknown): string {
  const n = typeof value === "number" ? value : Number(value);
  return Number.isFinite(n) ? chartNumberFormat.format(n) : String(value);
}

/** The text a tooltip shows where a series has no value (a gap), never `0` or `undefined`. */
export const NO_VALUE_MARK = "—";

/** Tooltip `valueFormatter`: a missing value (a multi-series gap, an unmatched overlay point) reads
 *  `—`; everything else is `formatChartNumber`. HEL-1305 (owner ruling 2). */
export function formatChartTooltipValue(value: unknown): string {
  if (value === null || value === undefined) return NO_VALUE_MARK;
  if (typeof value === "number" && !Number.isFinite(value)) return NO_VALUE_MARK;
  return formatChartNumber(value);
}

/** HEL-572 — the chart type of an APPEARANCE: `appearance.chart.chartType`,
 *  defaulting `"line"` when unset. This reads the panel appearance ONLY. It is
 *  not the dashboard's precedence: `ChartOutputPanel` and `PanelCard` resolve
 *  stored chartType -> bound Output `config.chartType` -> line with
 *  `resolvePanelChartType` (HEL-1351, HEL-1304) and hand this an appearance
 *  that already carries the resolved type. Mirrors
 *  `appearanceToEChartsOption`'s own derivation; exported so the click
 *  handler (`useChartClickHandler`) reads the SAME type from that resolved
 *  appearance without a second, divergence-prone copy of this fallback. */
export function resolveChartType(chart: ChartAppearance | undefined): ChartType {
  return (chart?.chartType as ChartType | undefined) ?? "line";
}

function legendPositionProps(position: string): Record<string, unknown> {
  switch (position) {
    case "top":
      return { orient: "horizontal", top: 0, left: "center" };
    case "bottom":
      return { orient: "horizontal", bottom: 0, left: "center" };
    case "left":
      return { orient: "vertical", left: 0, top: "middle" };
    case "right":
      return { orient: "vertical", right: 0, top: "middle" };
    default:
      return { orient: "horizontal", top: 0, left: "center" };
  }
}

export function appearanceToEChartsOption(
  chart: ChartAppearance,
  themeTokens: ChartThemeTokens = resolveChartTheme(),
): AppearanceResult {
  const chartType: ChartType = resolveChartType(chart);
  // `buildChartOption` hides this legend again when none is stored and the chart draws at most one series.
  const legend = chart.legend ?? { show: true, position: "top" };
  // F-024: gridlines/axis-lines/ticks were never theme-aware (no color at
  // all → ECharts' own default, which is a bright white/black streak
  // depending on theme). Wire them to the same subtle border token the rest
  // of the app's chrome uses.
  const axisLineStyle = { lineStyle: { color: themeTokens.borderSubtle } };
  const option: EChartsOption = {
    legend: {
      show: legend.show,
      ...legendPositionProps(legend.position),
    },
    // F-025: tooltip previously had no backgroundColor/borderColor/textStyle
    // — a stark unstyled white box in dark theme. HEL-566: `extraCssText`
    // carries shadow/radius — the tooltip is a real DOM element positioned
    // over the canvas, so box-shadow/border-radius aren't reachable through
    // ECharts' typed tooltip props (design.md Decision 1). `textStyle`'s
    // `fontFamily` is `fontMono` (not `fontSans`, unlike the rest of the
    // chart's chrome) so the tooltip's numeric values render tabular, mono —
    // mirroring the axis-label convention already in place (Decision 2).
    tooltip: {
      show: chart.tooltip.enabled,
      // Stable DOM hook: the tooltip is a real element inside the chart's host, so e2e specs read
      // its text through this class instead of the whole card (whose `Updated <date>` label would
      // otherwise leak into digit assertions).
      className: "chart-tooltip",
      backgroundColor: themeTokens.surfaceStrong,
      borderColor: themeTokens.borderSubtle,
      borderWidth: 1,
      textStyle: { color: themeTokens.text, fontFamily: themeTokens.fontMono },
      valueFormatter: formatChartTooltipValue,
      extraCssText: `box-shadow: ${themeTokens.shadowSoft}; border-radius: ${themeTokens.radiusMd};`,
    },
    // F-196: canvas text never set fontFamily, so it rendered in the
    // browser default sans rather than the app's `--font-sans`.
    textStyle: { fontFamily: themeTokens.fontSans },
    xAxis: {
      type: "category",
      // F-095: an empty label omits `name` entirely (undefined) rather than
      // rendering a placeholder-looking `name: ""` axis title.
      name: chart.axisLabels.x.label || undefined,
      axisLabel: { show: chart.axisLabels.x.show, fontFamily: themeTokens.fontMono },
      axisLine: axisLineStyle,
      axisTick: axisLineStyle,
      splitLine: axisLineStyle,
    },
    yAxis: {
      type: "value",
      name: chart.axisLabels.y.label || undefined,
      axisLabel: {
        show: chart.axisLabels.y.show,
        fontFamily: themeTokens.fontMono,
        formatter: formatChartNumber,
      },
      axisLine: axisLineStyle,
      axisTick: axisLineStyle,
      splitLine: axisLineStyle,
    },
  };
  if (chart.seriesColors.length > 0) {
    option.color = chart.seriesColors;
  }
  return { option, chartType };
}

/** Reads `option.series` as an array regardless of whether ECharts' own
 *  single-object-or-array shape is in play — mirrors `chartTypeOptions.ts`'s
 *  private `seriesArray` helper (kept as its own small copy here rather than
 *  a cross-module import: both files read the same built-option shape at a
 *  different point in `ChartPanel`'s assembly pipeline, and the two-line
 *  duplication is cheaper than the coupling). */
export function toSeriesArray(option: EChartsOption): Array<Record<string, unknown>> {
  const series = option.series;
  if (Array.isArray(series)) return series as Array<Record<string, unknown>>;
  if (series) return [series as Record<string, unknown>];
  return [];
}

/** Design D3 — axis-trigger tooltip for shared-x, multi-series bar/line
 *  charts only. Runs as a post-merge pass over the FINAL series array (called
 *  from `ChartPanel.tsx` after `dataOption`'s real series are known — see
 *  Decision 3's placement rationale), unlike the rest of the tooltip config,
 *  which `appearanceToEChartsOption` sets before series count is known. Pie
 *  has no axis; scatter's x/y are both continuous value axes with no natural
 *  category comparison; a single-series bar/line keeps the existing
 *  item-trigger tooltip unchanged. */
export function applyAxisTriggerTooltip(
  option: EChartsOption,
  chartType: ChartType,
): EChartsOption {
  if (chartType !== "bar" && chartType !== "line") return option;
  if (toSeriesArray(option).length <= 1) return option;
  return {
    ...option,
    tooltip: {
      ...(option.tooltip as object),
      trigger: "axis",
      axisPointer: { type: chartType === "bar" ? "shadow" : "line" },
    },
  };
}

/** Design D4 — subtle, `--app-focus-ring-color`-colored hover emphasis on every
 *  series (series/point highlight), gated on a live `prefers-reduced-motion`
 *  read: when reduced motion is requested, the emphasis state change is
 *  instant (`animation: false` on the series) rather than omitted outright —
 *  the requirement is "no animated transition," not "no emphasis." Runs as
 *  its own post-merge pass (see `applyAxisTriggerTooltip` above) for the same
 *  reason: it needs the final, real series array. */
export function applyHoverEmphasis(
  option: EChartsOption,
  themeTokens: ChartThemeTokens = resolveChartTheme(),
  reducedMotion: boolean = prefersReducedMotion(),
): EChartsOption {
  const series = toSeriesArray(option);
  if (series.length === 0) return option;
  const emphasis = {
    focus: "series",
    itemStyle: { borderColor: themeTokens.accentEmphasis, borderWidth: 2 },
    lineStyle: { color: themeTokens.accentEmphasis, width: 3 },
  };
  return {
    ...option,
    series: series.map((s) => ({
      ...s,
      emphasis: { ...((s.emphasis as object | undefined) ?? {}), ...emphasis },
      ...(reducedMotion ? { animation: false } : {}),
    })),
  } as EChartsOption;
}

export interface ChartMotionParams {
  /** The effective Motion level (`useMotion()`). */
  motion: Motion;
  /** True until the chart's entrance has played (see `useChartEntranceMotion`). */
  entrance: boolean;
  /** `--motion-duration-standard` in ms, read from the cascade by the caller. */
  durationMs: number;
}

/** HEL-1034 / HEL-1573 -- the chart's animation timing, from the motion tokens rather than ECharts' 1000ms default.
 *
 *  - Full, entrance open: entrance and update animations run over `durationMs` on the library's closest curve to the
 *    token ease-out (`cubicOut`).
 *  - Full, after the entrance: `animationDuration: 0` so a rebuilt option (`notMerge`) does not replay the entrance;
 *    `animationDurationUpdate` keeps the token so in-chart interaction (legend toggle, dataZoom) still animates.
 *  - Subtle: no entrance or update animation, but `animation` stays on so the hover-emphasis colour fade survives.
 *  - Off: `animation: false` (hover emphasis is already instant through `applyHoverEmphasis`). */
export function applyChartMotion(
  option: EChartsOption,
  { motion, entrance, durationMs }: ChartMotionParams,
): EChartsOption {
  if (motion === "off") return { ...option, animation: false };
  if (motion === "subtle") {
    return { ...option, animationDuration: 0, animationDurationUpdate: 0 };
  }
  return {
    ...option,
    animationDuration: entrance ? durationMs : 0,
    animationDurationUpdate: durationMs,
    animationEasing: "cubicOut",
    animationEasingUpdate: "cubicOut",
  };
}
