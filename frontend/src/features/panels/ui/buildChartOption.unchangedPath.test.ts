// GUARD (HEL-1305 task 3.9 / design D11d, labelled as such): green on a correct tree, red only by
// mutation. Whole built options are deep-compared with what main (3eb0cc893) built for the same
// inputs, so any drift in the legend, tooltip, axes or series of a chart that is not a timestamp-x
// line/scatter/vertical bar fails. The one allowed difference is owner ruling 2: a multi-series gap
// cell main plotted as 0 is now null (listed per case in `gaps`). Formatter functions compare as
// `expect.any(Function)` (the tooltip wrapper is a new function).
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import {
  CHART_GRID_EDGE_INSET_PX,
  CHART_LEGEND_CLEARANCE_PX,
  CHART_OUTER_BOUNDS_MARGIN_PX,
  REFERENCE_LABEL_CLEARANCE_PX,
} from "./compactChartMetrics";
import { build } from "./timeAxisTestSupport";
import { SNAPSHOT_FILE, UNCHANGED_CASES } from "./unchangedPathCases";

const frozen = JSON.parse(readFileSync(resolve(__dirname, SNAPSHOT_FILE), "utf8")) as Record<
  string,
  unknown
>;

/** The frozen JSON with its "__fn__" markers turned back into function matchers. */
function revive(value: unknown): unknown {
  if (value === "__fn__") return expect.any(Function);
  if (Array.isArray(value)) return value.map(revive);
  if (value !== null && typeof value === "object") {
    return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, revive(v)]));
  }
  return value;
}

/** HEL-1584 D10: the built option's series now carry a stable `id` (`chartDataOptions.withSeriesIds`), which main's frozen
 *  option does not. That added field is the ONLY accepted difference: it is removed from the series before comparing, and
 *  `chartDataOptions.seriesIds.test.ts` pins the ids themselves. Every other field still has to match main's. */
function withoutSeriesIds(option: unknown): unknown {
  const bag = option as { series?: unknown };
  if (!Array.isArray(bag.series)) return option;
  return {
    ...bag,
    series: bag.series.map((entry: Record<string, unknown>) => {
      // The reference-marks carrier already had its id on main; only the ids added by `withSeriesIds` come off.
      if (entry.id === "__helio_reference_marks__") return entry;
      const { id: _id, ...rest } = entry;
      return rest;
    }),
  };
}

/** flat-panels-redesign: a non-pie chart's grid now replaces ECharts' default margins (main set none, so ECharts used
 *  `15%`/`10%`/`65`/`80`) with `CHART_GRID_EDGE_INSET_PX` on every side plus `CHART_LEGEND_CLEARANCE_PX` on a shown
 *  top/bottom legend's side and a `CHART_OUTER_BOUNDS_MARGIN_PX` outer-bounds margin; a vertical legend's side keeps the default. That grid change is the ONLY accepted
 *  difference: it is applied to main's frozen option here, and an edge main's option already set (the compact pass's
 *  own insets, the heatmap's colour-scale bottom) keeps main's value. Every other field still has to match main's. */
function withTightGridEdges(expected: Record<string, unknown>): void {
  if (expected.xAxis === undefined) return; // pie: no cartesian grid
  const legend = expected.legend as
    | { orient?: string; right?: unknown; bottom?: unknown; show?: boolean }
    | undefined;
  const shown = legend?.show !== false;
  const side =
    legend?.bottom !== undefined
      ? "bottom"
      : legend?.orient === "vertical"
        ? legend.right !== undefined
          ? "right"
          : "left"
        : "top";
  const on = (which: string) => shown && side === which;
  expected.grid = {
    ...(on("left") ? {} : { left: CHART_GRID_EDGE_INSET_PX }),
    ...(on("right") ? {} : { right: CHART_GRID_EDGE_INSET_PX }),
    top: CHART_GRID_EDGE_INSET_PX + (on("top") ? CHART_LEGEND_CLEARANCE_PX : 0),
    bottom: CHART_GRID_EDGE_INSET_PX + (on("bottom") ? CHART_LEGEND_CLEARANCE_PX : 0),
    outerBounds: {
      left: CHART_OUTER_BOUNDS_MARGIN_PX,
      right: CHART_OUTER_BOUNDS_MARGIN_PX,
      top: CHART_OUTER_BOUNDS_MARGIN_PX,
      bottom: CHART_OUTER_BOUNDS_MARGIN_PX,
    },
    ...(expected.grid as object | undefined),
  };
}

const CARRIER_IDS = ["__helio_reference_marks__", "__helio_reference_band_labels__"];

/** HEL-1566 D7, difference 1: main's legend was always shown; a non-pie chart with no stored legend setting that draws
 *  at most one series (carriers and the pie excluded) now shows none and reserves no room for it. Applied to main's
 *  frozen option BEFORE `withTightGridEdges`, which then sizes the grid for a hidden legend. */
function withAutomaticLegend(expected: Record<string, unknown>, stored: boolean): void {
  if (stored || expected.xAxis === undefined) return;
  const drawn = (expected.series as Array<{ id?: string }>).filter(
    (s) => !CARRIER_IDS.includes(s.id ?? ""),
  );
  if (drawn.length > 1) return;
  expected.legend = { ...(expected.legend as object), show: false };
}

/** HEL-1566 D7, difference 2: a reference line drawn on a vertical value axis raises the top inset to at least
 *  `REFERENCE_LABEL_CLEARANCE_PX`. Applied after `withTightGridEdges`. */
function withReferenceLabelRoom(expected: Record<string, unknown>): void {
  const series = expected.series as Array<{ markLine?: { data: Array<Record<string, unknown>> } }>;
  const vertical = series.some((s) => s.markLine?.data.some((d) => d.yAxis !== undefined));
  if (!vertical) return;
  const grid = expected.grid as { top: number };
  grid.top = Math.max(grid.top, REFERENCE_LABEL_CLEARANCE_PX);
}

function expectedFor(name: string, gaps: Array<[number, number]> = [], stored = false): unknown {
  const expected = JSON.parse(JSON.stringify(frozen[name])) as {
    series: Array<{ data: unknown[] }>;
  };
  withAutomaticLegend(expected as unknown as Record<string, unknown>, stored);
  withTightGridEdges(expected as unknown as Record<string, unknown>);
  withReferenceLabelRoom(expected as unknown as Record<string, unknown>);
  for (const [s, i] of gaps) {
    expect(expected.series[s].data[i]).toBe(0);
    expected.series[s].data[i] = null;
  }
  return revive(expected);
}

describe("GUARD: charts that are not timestamp-x line/scatter/vertical bar build main's option", () => {
  it("covers every case in the frozen snapshot", () => {
    expect(Object.keys(frozen).sort()).toEqual(UNCHANGED_CASES.map((c) => c.name).sort());
  });

  it("a single-series chart with a STORED legend keeps main's legend and its room", () => {
    const stored = { show: true, position: "top" } as const;
    for (const name of ["line single", "bar single", "scatter", "histogram"]) {
      const kase = UNCHANGED_CASES.find((c) => c.name === name)!;
      const option = build(kase.chartType, { ...kase.args, legend: stored });
      expect(withoutSeriesIds(option)).toEqual(expectedFor(name, kase.gaps, true));
    }
  });

  describe.each(UNCHANGED_CASES.map((c) => [c.name, c] as const))("%s", (name, kase) => {
    it.each(
      kase.fieldTypes.map(
        (f) => [JSON.stringify(f ?? null) + (f === undefined ? " (absent)" : ""), f] as const,
      ),
    )("fieldTypes %s", (_label, fieldTypes) => {
      const option = build(kase.chartType, { ...kase.args, fieldTypes });
      expect(withoutSeriesIds(option)).toEqual(expectedFor(name, kase.gaps));
    });
  });
});
