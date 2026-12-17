// HEL-1566 -- a bar chart with 1 to 8 categories shows every category label: wrapped onto a second line, then
// shortened with an ellipsis, instead of ECharts skipping every other one. The fit is computed (axis labels always use
// the mono font, so a character is 0.6 em wide), not measured.

import type { EChartsOption } from "echarts";

import { formatChartNumber, toSeriesArray } from "../../../utils/chartAppearance";
import { COMPACT_AXIS_LABEL_FONT_SIZE } from "./compactChartMetrics";
import { charWidth, ELLIPSIS, segments, widthOf, wrapCategoryLabel } from "./categoryLabelWrap";
import { categoryLabelLineHeight, fontSizeOf } from "./heatmapHistogramOptions";

export { wrapCategoryLabel };

/** Free space kept between two neighbouring labels. ECharts widens each label's collision box by `textMargin` on both
 *  sides, so the margin is half of this: with a smaller margin `hideOverlap` hides labels the fit allows, with the
 *  ECharts default of 3 it hides every other one below a 6 px gap. */
export const BAR_LABEL_GAP_PX = 4;

const MAX_CATEGORIES = 8;
const MAX_LINES = 2;
const MIN_CHARS_PER_LINE = 5;
const MONO_EM = 0.6;
const NAME_FONT_PX = 12;
/** An axis name is drawn in ECharts' 12px sans font, whose glyph widths differ by class (measured in Chromium, em:
 *  lower case 0.22 to 0.56, mixed-case names 0.44 to 0.50, digits 0.56, capitals 0.28 to 0.78 (names in capitals
 *  0.58 to 0.65), M 0.83, W 0.94, m 0.83, w 0.72, @ 1.02, % 0.89). A class is estimated above the average of a real
 *  name of it, not at its widest glyph (that would shorten labels for no reason): a name of only the widest capitals
 *  (D, G, O, Q) is under-estimated by up to 15%. A full-width (CJK) character is two units of the default. */
const NAME_EM = 0.55;
const NAME_EM_CAPITAL = 0.68;
const NAME_EM_WIDE = 1;
const WIDE_NAME_GLYPH = /[MWm@%]/;
const CAPITAL_NAME_GLYPH = /[A-Zw]/;

/** How far above the real width (measured, em a character) the estimate of a class can be: lower case 0.55 against
 *  0.44, capitals 0.68 against 0.58, M W m @ % 1.0 against 0.80 (names of `MW`; an `@%` name is nearer, 0.95). A CJK
 *  character is estimated at two lower-case units. These bound the error the fit may allow for. */
const NAME_OVERSHOOT_EM = 0.11;
const NAME_OVERSHOOT_EM_WIDE = 0.2;

/** The width in px of an axis name, estimated per character class, and the most it can exceed the real width by. */
function nameWidth(name: string): { px: number; overshootPx: number } {
  let em = 0;
  let overshootEm = 0;
  for (const ch of name) {
    if (charWidth(ch) === 2) {
      em += 2 * NAME_EM;
      overshootEm += 2 * NAME_OVERSHOOT_EM;
    } else if (WIDE_NAME_GLYPH.test(ch)) {
      em += NAME_EM_WIDE;
      overshootEm += NAME_OVERSHOOT_EM_WIDE;
    } else {
      em += CAPITAL_NAME_GLYPH.test(ch) ? NAME_EM_CAPITAL : NAME_EM;
      overshootEm += NAME_OVERSHOOT_EM;
    }
  }
  return { px: em * NAME_FONT_PX, overshootPx: overshootEm * NAME_FONT_PX };
}
const NAME_GAP_PX = 15;
/** What a name needs beyond the margin where the grid has no set margin (beside a side legend): measured 12px (a
 *  4px outer-bounds margin plus the name's own gap), for both sides. */
const DEFAULT_MARGIN_PX = 12;
const VALUE_LABEL_GAP_PX = 8;
const MIN_VALUE_CHARS = 4;
/** ECharts' own grid margins where `buildChartOption` leaves one unset (beside a left/right legend). */
const DEFAULT_LEFT_FRACTION = 0.15;
const DEFAULT_RIGHT_FRACTION = 0.1;
const HORIZONTAL_LABEL_SHARE = 0.35;
const formatters = new Map<string, (value: string) => string>();

/** One formatter per (characters per line, lines), so an identical rebuild yields an identical option. */
function formatterFor(perLine: number, maxLines: number): (value: string) => string {
  const key = `${perLine}x${maxLines}`;
  let fn = formatters.get(key);
  if (!fn) {
    fn = (value: string) => wrapCategoryLabel(String(value), perLine, maxLines);
    formatters.set(key, fn);
  }
  return fn;
}

type Axis = { type?: string; data?: unknown[]; name?: string; axisLabel?: object };

const categoriesOf = (axis: Axis | undefined): string[] | null =>
  axis?.type === "category" &&
  Array.isArray(axis.data) &&
  axis.data.length >= 1 &&
  axis.data.length <= MAX_CATEGORIES
    ? axis.data.map((d) => String(d))
    : null;

function longestValueChars(built: EChartsOption, markValues: number[]): number {
  const series = toSeriesArray(built).filter((s) => Array.isArray(s.data));
  const values: number[] = [...markValues];
  // ECharts stacks positive and negative values apart (a bar goes up from 0 or down from 0), so each category of
  // each stack has two totals, and the sum of opposite signs (1000000 and -1000000 are not 0) is never drawn.
  const stackTotals = new Map<string, number>();
  for (const s of series) {
    (s.data as unknown[]).forEach((cell, i) => {
      const n = typeof cell === "number" ? cell : NaN;
      if (!Number.isFinite(n)) return;
      if (s.stack === undefined) values.push(n);
      else {
        const key = `${String(s.stack)}|${i}|${n < 0 ? "-" : "+"}`;
        stackTotals.set(key, (stackTotals.get(key) ?? 0) + n);
      }
    });
  }
  values.push(...stackTotals.values());
  const longest = Math.max(0, ...values.map((n) => formatChartNumber(n).length));
  return Math.max(longest + 1, MIN_VALUE_CHARS);
}

/** The plot is typically this much wider than estimated with no axis names (measured 12.8 and 13.8 on a 496 px canvas:
 *  448 against 435.2, and 413 against 399.2 beside a stack of opposite signs; the 12 px grid margin is counted on top of
 *  the value labels, which ECharts draws inside it). With short value labels ("0" to "10") it is 19.8 (455 against 435.2),
 *  so the bound is 6 px low there: the effect is only more thinning near the limit, not an overflow. */
export const ESTIMATE_BASE_UNDERSHOOT_PX = 14;

/** The plot's width in px, estimated from the built option of a vertical bar chart on a canvas `width` px wide: the
 *  canvas less the room the value labels and y-axis name take on the left and the x-axis name on the right. */
export function estimatePlotWidth(
  built: EChartsOption,
  params: Pick<BarLabelParams, "width" | "compact" | "markValues">,
): number {
  return estimatePlot(built, params).plot;
}

/** The estimate and the most the real plot can exceed it by (the base error plus what the names' estimates overshoot:
 *  the x name once, the y name by half, as in the estimate itself). The canvas width's own rounding is not in it. */
export function estimatePlot(
  built: EChartsOption,
  { width, compact, markValues }: Pick<BarLabelParams, "width" | "compact" | "markValues">,
): { plot: number; undershootPx: number } {
  const grid = (built.grid ?? {}) as { left?: unknown; right?: unknown };
  const yFont = fontSizeOf(built.yAxis);
  const valueRoom = longestValueChars(built, markValues) * yFont * MONO_EM + VALUE_LABEL_GAP_PX;
  // A compact chart is not reserved for here: it fits with room to spare (a 4-row panel drew every label), though it
  // does draw a stored y-axis name.
  const yName = (built.yAxis as Axis | undefined)?.name;
  const xName = (built.xAxis as Axis | undefined)?.name;
  const yWidth = !compact && typeof yName === "string" ? nameWidth(yName) : null;
  const xWidth = !compact && typeof xName === "string" && xName ? nameWidth(xName) : null;
  const halfYName = yWidth ? Math.ceil(yWidth.px / 2) : 0;
  const xNameRoom = xWidth ? Math.ceil(xWidth.px) + NAME_GAP_PX : 0;
  const undershootPx = Math.ceil(
    ESTIMATE_BASE_UNDERSHOOT_PX + (yWidth?.overshootPx ?? 0) / 2 + (xWidth?.overshootPx ?? 0),
  );
  // The y name is centred over the axis, so ECharts keeps half of it clear of the margin when that is wider than the
  // value labels; the x name sits past the plot's right end. An unset margin (beside a side legend) is a fraction of
  // the canvas and the names must fit inside it.
  const left =
    typeof grid.left === "number"
      ? grid.left + Math.max(valueRoom, halfYName)
      : Math.max(width * DEFAULT_LEFT_FRACTION, valueRoom, DEFAULT_MARGIN_PX + halfYName);
  const right =
    typeof grid.right === "number"
      ? grid.right + xNameRoom
      : Math.max(width * DEFAULT_RIGHT_FRACTION, DEFAULT_MARGIN_PX + xNameRoom);
  return { plot: width - left - right, undershootPx };
}

export interface BarLabelParams {
  chartType: string;
  /** Canvas width in px (stepped); 0 when unknown. */
  width: number;
  compact: boolean;
  /** Every reference line value and band edge: they widen the value axis and so its labels. */
  markValues: number[];
}

interface Fit {
  perLine: number;
  texts: string[];
  shortened: boolean;
  /** A single word is wider than a line, so it is split mid-word. */
  broken: boolean;
}

function fit(names: string[], perLine: number, maxLines: number): Fit {
  const texts = names.map((n) => wrapCategoryLabel(n, perLine, maxLines));
  return {
    perLine,
    texts,
    shortened: texts.some((t, i) => t.includes(ELLIPSIS) && !names[i].includes(ELLIPSIS)),
    broken: names.some((n) => segments(n).some((word) => widthOf(word.trim()) > perLine)),
  };
}

function axisLabelPatch(fontSize: number, perLine: number, maxLines: number) {
  return {
    interval: 0,
    hideOverlap: true,
    fontSize,
    lineHeight: categoryLabelLineHeight(fontSize),
    textMargin: [0, BAR_LABEL_GAP_PX / 2],
    formatter: formatterFor(perLine, maxLines),
  };
}

/** Applies the label fit to the finished option of a bar chart. `extraLines` is how many label lines beyond the first
 *  the x axis now draws (0 or 1), for the value-axis split cap. */
export function applyBarCategoryLabels(
  built: EChartsOption,
  { chartType, width, compact, markValues }: BarLabelParams,
): { option: EChartsOption; extraLines: number } {
  const untouched = { option: built, extraLines: 0 };
  if (chartType !== "bar" || !(width > 0)) return untouched;

  const horizontal =
    categoriesOf(built.yAxis as Axis) !== null && (built.xAxis as Axis)?.type === "value";
  if (horizontal) {
    const yAxis = built.yAxis as Axis;
    const fontSize = fontSizeOf(yAxis);
    const perLine = Math.floor((width * HORIZONTAL_LABEL_SHARE) / (fontSize * MONO_EM));
    if (perLine < MIN_CHARS_PER_LINE) return untouched;
    return {
      option: {
        ...built,
        yAxis: {
          ...yAxis,
          axisLabel: { ...yAxis.axisLabel, ...axisLabelPatch(fontSize, perLine, 1) },
        },
      } as EChartsOption,
      extraLines: 0,
    };
  }

  const xAxis = built.xAxis as Axis;
  const names = categoriesOf(xAxis);
  if (!names) return untouched;

  const { plot, undershootPx } = estimatePlot(built, { width, compact, markValues });
  const slot = plot / names.length - BAR_LABEL_GAP_PX;

  const fitAt = (fontSize: number) =>
    fit(names, Math.floor(slot / (fontSize * MONO_EM)), MAX_LINES);
  const current = fontSizeOf(xAxis);
  let fontSize = current;
  let chosen = fitAt(current);
  if ((chosen.shortened || chosen.broken) && current > COMPACT_AXIS_LABEL_FONT_SIZE) {
    // Shortened or a word split mid-word at 12px: 10px holds more characters, so it wins whenever it is no worse
    // (a mid-word break is accepted only when 10px has to break the word too).
    fontSize = COMPACT_AXIS_LABEL_FONT_SIZE;
    chosen = fitAt(COMPACT_AXIS_LABEL_FONT_SIZE);
  }
  if (chosen.shortened && chosen.perLine < MIN_CHARS_PER_LINE) {
    // The estimate is conservative, so the real plot can be wider than the slot says. When the estimate plus its bound
    // could hold the minimum for every category, fit at exactly the minimum: `hideOverlap` still thins a plot that really
    // is too narrow. Otherwise leave today's automatic thinning. The canvas width's own rounding down to a 32 px step
    // (up to 31 px) is NOT allowed for: measured on live plots of 248 to 257 px, allowing it fitted 4 shortened labels,
    // every other one skipped, where the automatic thinning drew 2 whole ones.
    const mostPlot = plot + undershootPx;
    const mostSlot = mostPlot / names.length - BAR_LABEL_GAP_PX;
    if (Math.floor(mostSlot / (fontSize * MONO_EM)) < MIN_CHARS_PER_LINE) return untouched;
    chosen = fit(names, MIN_CHARS_PER_LINE, MAX_LINES);
  }
  // A slot too narrow for a full-width character cannot be fitted either.
  if (chosen.perLine < 2) return untouched;

  return {
    option: {
      ...built,
      xAxis: {
        ...xAxis,
        axisLabel: { ...xAxis.axisLabel, ...axisLabelPatch(fontSize, chosen.perLine, MAX_LINES) },
      },
    } as EChartsOption,
    extraLines: chosen.texts.some((t) => t.includes("\n")) ? 1 : 0,
  };
}
