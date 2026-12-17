import { estimatePlot, estimatePlotWidth } from "./barCategoryLabels";
import { buildDefault } from "./defaultChartRendering.testSupport";

// HEL-1566 D3 -- the plot width `applyBarCategoryLabels` assumes, against the plot the running app really drew. The
// "real" column was measured on the dev server in Chromium (ECharts' `coordinateSystem.getRect().width`) on a 496px canvas
// (a half-width, 5-row panel) with 8 endpoint names; every case is a stored bar chart appearance. The estimate must never
// be wider than the real plot (labels fitted to it would overlap), and may be narrower by at most one 10px character per
// label (6px x 8 labels = 48px, plus 4px for the names' whole-pixel rounding), or labels are shortened for no reason.

const NAMES = [
  "POST /checkout",
  "GET /feed",
  "POST /login",
  "GET /search",
  "PATCH /habits",
  "DELETE /session",
  "GET /dashboards",
  "PUT /profile",
];
const CANVAS = 496;
const MAX_NARROWER_PX = 52;

type Side = "top" | "left" | "right";
interface Case {
  id: string;
  real: number;
  x?: string;
  y?: string;
  legend?: Side | "hidden";
  stack?: boolean;
}

const CASES: Case[] = [
  { id: "no names, automatic legend", real: 448 },
  { id: "short y name", real: 448, y: "Count", legend: "top" },
  { id: "long y name (22)", real: 411, y: "Response time p95 (ms)", legend: "top" },
  { id: "long y name (35)", real: 380, y: "A name of thirty-three characters!!", legend: "top" },
  { id: "short x name", real: 389, x: "Endpoint", legend: "top" },
  { id: "long x name (28)", real: 278, x: "API endpoint (checkout flow)", legend: "top" },
  { id: "both names", real: 330, x: "API endpoint", y: "Response time p95 (ms)", legend: "top" },
  {
    id: "both names, legend hidden",
    real: 330,
    x: "API endpoint",
    y: "Response time p95 (ms)",
    legend: "hidden",
  },
  {
    id: "both names, left legend",
    real: 350.6,
    x: "Endpoint",
    y: "Response time p95 (ms)",
    legend: "left",
  },
  {
    id: "both names, right legend",
    real: 352,
    x: "Endpoint",
    y: "Response time p95 (ms)",
    legend: "right",
  },
  {
    id: "both names, top legend, very long y",
    real: 317.5,
    x: "Endpoint",
    y: "Average monthly recurring revenue",
    legend: "top",
  },
  { id: "x name, left legend", real: 350.6, x: "Endpoint", legend: "left" },
  { id: "y name, right legend", real: 373.4, y: "Response time p95 (ms)", legend: "right" },
  {
    id: "both names, opposite-sign stack",
    real: 352,
    x: "Endpoint",
    y: "Response time p95 (ms)",
    legend: "top",
    stack: true,
  },
  { id: "opposite-sign stack, no names", real: 413, stack: true, legend: "top" },
  {
    id: "two very long names",
    real: 199.5,
    x: "Requests per second per host",
    y: "Average monthly recurring revenue",
    legend: "top",
  },
  // Capitals, digits and wide letters are wider than lower case in the sans font (measured 0.58 to 1.0 em a character
  // against 0.48 for mixed case), so the estimate is per character class.
  { id: "capitals, y name", real: 404.5, y: "RESPONSE TIME P95 (MS)", legend: "top" },
  { id: "capitals, x name", real: 244, x: "API ENDPOINT (CHECKOUT FLOW)", legend: "top" },
  {
    id: "capitals, both names, legend hidden",
    real: 311.5,
    x: "API ENDPOINT",
    y: "RESPONSE TIME P95 (MS)",
    legend: "hidden",
  },
  {
    id: "capitals, both names, left legend",
    real: 333.5,
    x: "ENDPOINT",
    y: "RESPONSE TIME P95 (MS)",
    legend: "left",
  },
  {
    id: "capitals, both names, right legend",
    real: 333.5,
    x: "ENDPOINT",
    y: "RESPONSE TIME P95 (MS)",
    legend: "right",
  },
  {
    id: "wide letters M and W, both names",
    real: 314,
    x: "MWMW MWMW",
    y: "WMMW WMMW WMMW",
    legend: "top",
  },
  {
    id: "digits, both names",
    real: 305.5,
    x: "0123456789 0123",
    y: "0123456789 0123456789",
    legend: "top",
  },
  { id: "@ and %, both names", real: 350, x: "@@@@%%%%", y: "@%@% @%", legend: "top" },
];

function built(c: Case) {
  const stackRows = NAMES.flatMap((n) => [
    [n, "1000000", "in"],
    [n, "-1000000", "out"],
  ]);
  return buildDefault(NAMES, {
    barLabelWidth: 0,
    ...(c.stack
      ? {
          rawRows: stackRows,
          fieldMapping: { xAxis: "name", yAxis: "count", series: "other" },
          chartOptions: { bar: { stacking: "stacked" as const } },
        }
      : {}),
    chart: {
      ...(c.legend
        ? {
            legend: {
              show: c.legend !== "hidden",
              position: c.legend === "hidden" ? "top" : c.legend,
            },
          }
        : {}),
      ...(c.x || c.y
        ? {
            axisLabels: {
              x: { show: true, label: c.x ?? "" },
              y: { show: true, label: c.y ?? "" },
            },
          }
        : {}),
    },
  });
}

describe("the plot width assumed for a bar chart's labels, against the plot the app drew", () => {
  it.each(CASES)("$id: never wider than the real $real px, at most 52px narrower", (c) => {
    const estimate = estimatePlotWidth(built(c), { width: CANVAS, compact: false, markValues: [] });
    expect(estimate).toBeLessThanOrEqual(c.real);
    // the bound the 5-character allowance relies on: the real plot is never wider than the estimate plus its bound
    const { undershootPx } = estimatePlot(built(c), {
      width: CANVAS,
      compact: false,
      markValues: [],
    });
    expect(c.real - estimate).toBeLessThanOrEqual(undershootPx);
    expect(c.real - estimate).toBeLessThanOrEqual(MAX_NARROWER_PX);
  });
});
