import { ESTIMATE_BASE_UNDERSHOOT_PX, estimatePlot } from "./barCategoryLabels";
import {
  buildDefault,
  charsPerLine,
  drawnLabels,
  xAxisOf,
} from "./defaultChartRendering.testSupport";

// HEL-1566 D3 -- the 5-characters-a-line threshold. A panel whose plot has room for 5 characters (8 x 34 = 272 px for eight
// categories, at 10px) must be fitted even when the conservative estimate of its plot falls below that: the estimate is up
// to its own bound too narrow and the canvas width is rounded down to a 32px step. The pairs are the live plots measured on
// a 1440x720 dashboard (496x194 canvas, hidden legend, the eight endpoints), and drew 2 of 8 labels before this was fixed.

const EIGHT = [
  "POST /checkout",
  "GET /feed",
  "POST /login",
  "GET /search",
  "PATCH /habits",
  "DELETE /session",
  "GET /dashboards",
  "PUT /profile",
];
const STEPPED = 480; // 496 rounded down to a 32px step
const hidden = { show: false, position: "top" as const };

const build = (x: string, y: string, width = STEPPED) =>
  buildDefault(EIGHT, {
    barLabelWidth: width,
    chart: {
      legend: hidden,
      axisLabels: { x: { show: true, label: x }, y: { show: true, label: y } },
    },
  });

// [x name, y name, real plot px measured live]
const PAIRS: Array<[string, string, number]> = [
  ["Product category", "Revenue (USD)", 327.5],
  ["Department", "Headcount at end of quarter", 321.5],
  ["Acquisition channel", "Revenue (USD)", 315.5],
  ["MWMW MWMW", "WMMW WMMW WMMW", 314],
  ["Customer segment name", "", 299],
  ["Marketing channel", "Monthly revenue (USD)", 298],
  ["Sales region", "Average monthly recurring revenue", 297.5],
  ["Customer segment", "Response time p95 (ms)", 296],
  ["Acquisition channel", "Response time p95 (ms)", 291],
  ["Customer acquisition source", "Revenue", 278],
];

describe("the 5-character threshold on plots that hold it", () => {
  it.each(PAIRS)(
    "fits x %j / y %j (real plot %d px) at 5 characters, every label drawn",
    (x, y) => {
      const option = build(x, y);
      expect(typeof xAxisOf(option).axisLabel?.formatter).toBe("function");
      expect(charsPerLine(option)).toBeGreaterThanOrEqual(5);
      // two lines, shortened: every label is still its own, and hideOverlap stays on as the safety net
      expect(drawnLabels(option)).toHaveLength(EIGHT.length);
      expect(xAxisOf(option).axisLabel?.hideOverlap).toBe(true);
      expect(xAxisOf(option).axisLabel?.interval).toBe(0);
    },
  );

  it.each(PAIRS)(
    "keeps the real plot of x %j / y %j inside the estimate plus its bound (%d px)",
    (x, y, real) => {
      // the estimate is made on the canvas, not its stepped width: the 16 px between them are the step remainder
      const { plot, undershootPx } = estimatePlot(build(x, y, 496), {
        width: 496,
        compact: false,
        markValues: [],
      });
      expect(plot).toBeLessThanOrEqual(real);
      expect(plot + undershootPx).toBeGreaterThanOrEqual(real);
    },
  );

  it("the base of the bound is what the estimate misses with no names at all", () => {
    const { plot } = estimatePlot(build("", "", 496), {
      width: 496,
      compact: false,
      markValues: [],
    });
    expect(448 - plot).toBeLessThanOrEqual(ESTIMATE_BASE_UNDERSHOOT_PX);
  });
});

describe("the 5-character threshold on plots that cannot hold it", () => {
  it("leaves the automatic thinning where the estimate plus its bound is below 272px", () => {
    // real plot 199.5 px: two very long names
    const option = build("Requests per second per host", "Average monthly recurring revenue");
    expect(xAxisOf(option).axisLabel?.formatter).toBeUndefined();
  });

  it("leaves the thinning where only the width step's remainder could hold 5 characters (not allowed for)", () => {
    // Live, on a 496 px canvas, this plot is 278 px; the fit sees the canvas rounded down to 480, where it is 262, and
    // allowing for the up-to-31 px remainder admitted live plots of 248 to 257 px that drew 4 shortened labels, every
    // other one skipped, where the automatic thinning drew 2 whole ones.
    const option = build("API endpoint (checkout flow)", "");
    expect(xAxisOf(option).axisLabel?.formatter).toBeUndefined();
  });

  it.each([
    ["Requests per second", "Average monthly recurring revenue", 248.5],
    ["Marketing campaign channel", "Monthly revenue", 256.5],
    ["Customer segment name (EMEA)", "", 256],
  ])("leaves the thinning on x %j / y %j (live plot %d px, under 272)", (x, y) => {
    expect(xAxisOf(build(x, y)).axisLabel?.formatter).toBeUndefined();
  });

  it("leaves the thinning on a plot only just too narrow for the allowance", () => {
    // the same names on a canvas a step narrower: bound, remainder and estimate together fall under the minimum
    const wide = build("Customer acquisition source", "Revenue", 480);
    const narrow = build("Customer acquisition source", "Revenue", 416);
    expect(typeof xAxisOf(wide).axisLabel?.formatter).toBe("function");
    expect(xAxisOf(narrow).axisLabel?.formatter).toBeUndefined();
  });
});
