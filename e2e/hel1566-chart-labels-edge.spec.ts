import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import {
  expectAllLabels,
  flat,
  openDashboard,
  settled,
  type Measure,
} from "./support/hel1566-chart-defaults";

// HEL-1566 -- the bar category labels at the edges of the width fit, on a live dashboard with no overrides:
//   * the dashboard zoom (a CSS scale) does not change the width the fit uses, so all labels show at 0.5x and 1.5x;
//   * a stored x-axis name still leaves room for every label, and the name is drawn;
//   * eight date strings as categories all show;
//   * a canvas exactly on a 32px width step shows every label;
//   * on a 390x844 phone, light and dark, the labels all show (screenshots in e2e-evidence/HEL-1566).
// Each test uses its own user (the general /api limit is 120 requests per user per 60 s).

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
const ENDPOINTS = EIGHT.slice(0, 5);
// Dates written the way people name days: not ISO, so the column stays text and the axis stays a category axis.
const DATES = Array.from({ length: 8 }, (_, i) => `${i + 1} Oct 2026`);
const STEP_PX = 32;

const bar = (cats: string[]): Array<[string, number]> =>
  cats.map((c, i) => [c, 100 + ((i * 70) % 290)] as [string, number]);
const BAR = { chartType: "bar" };
/** A stored chart appearance; no legend is stored unless `legend` is given (design D8). */
const stored = (xName: string, yName = "", legend?: { show: boolean; position: string }) => ({
  seriesColors: [],
  tooltip: { enabled: true },
  axisLabels: { x: { show: true, label: xName }, y: { show: true, label: yName } },
  chartType: "bar",
  ...(legend ? { legend } : {}),
});
const IN_OUT: Array<[string, number, string]> = EIGHT.flatMap((c) => [
  [c, 1000000, "in"] as [string, number, string],
  [c, -1000000, "out"] as [string, number, string],
]);

test("1440x720: every label shows under a 0.5x and a 1.5x dashboard zoom", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-zoom",
    "light",
    { width: 1440, height: 720 },
    [{ t: "eight", rows: bar(EIGHT), config: BAR, h: 5 }],
  );
  const clicks = async (name: "Zoom in" | "Zoom out", times: number) => {
    for (let i = 0; i < times; i++) await page.getByRole("button", { name }).click();
    await page.waitForTimeout(600);
  };
  await clicks("Zoom in", 5);
  await expect(page.locator(".panel-list__zoom-level")).toHaveText("150%");
  expectAllLabels(await settled(cards.eight), EIGHT);

  await page.getByRole("button", { name: "Reset zoom" }).click();
  await clicks("Zoom out", 5);
  await expect(page.locator(".panel-list__zoom-level")).toHaveText("50%");
  expectAllLabels(await settled(cards.eight), EIGHT);
});

test("1440x720: a stored x-axis name keeps all five labels and is drawn; eight dates all show", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-name",
    "light",
    { width: 1440, height: 720 },
    [
      { t: "named", rows: bar(ENDPOINTS), config: BAR, h: 5, stored: stored("Endpoint") },
      { t: "dates", rows: bar(DATES), config: BAR, h: 5 },
    ],
  );
  const named = await settled(cards.named);
  // A stored chart appearance without a `legend` keeps the automatic legend (design D8), so this single-series chart draws none.
  expect(named.legend).toBe(false);
  expectAllLabels(named, ENDPOINTS);
  expect(named.texts.some((t) => t.text === "Endpoint")).toBe(true);
  expectAllLabels(await settled(cards.dates), DATES);
});

test("1440x720: eight labels all show beside a stack of opposite signs", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-stack",
    "light",
    { width: 1440, height: 720 },
    [
      {
        t: "stack",
        rows: IN_OUT,
        config: { chartType: "bar", chartOptions: { bar: { stacking: "stacked" } } },
        h: 5,
      },
    ],
  );
  expectAllLabels(await settled(cards.stack), EIGHT);
});

test("1440x720: eight labels all show beside a stored y-axis name", async ({ page, request }) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-yname",
    "light",
    { width: 1440, height: 720 },
    [
      {
        t: "yname",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: stored("", "Response time p95 (ms)", { show: false, position: "top" }),
      },
    ],
  );
  const named = await settled(cards.yname);
  expect(named.legend).toBe(false);
  expect(named.texts.some((t) => t.text === "Response time p95 (ms)")).toBe(true);
  expectAllLabels(named, EIGHT);
});

test("1440x720: eight labels all show beside both axis names, with and without a side legend", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const both = (x: string, legend: { show: boolean; position: string }) =>
    stored(x, "Response time p95 (ms)", legend);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-bothnames",
    "light",
    { width: 1440, height: 720 },
    [
      {
        t: "bothhidden",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: both("API endpoint", { show: false, position: "top" }),
      },
      {
        t: "bothleft",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: both("Endpoint", { show: true, position: "left" }),
      },
      {
        t: "bothright",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: both("Endpoint", { show: true, position: "right" }),
      },
    ],
  );
  for (const id of ["bothhidden", "bothleft", "bothright"]) {
    const m = await settled(cards[id]);
    expect(
      m.texts.some((t) => t.text === "Response time p95 (ms)"),
      `${id} y name`,
    ).toBe(true);
    expectAllLabels(m, EIGHT);
  }
});

test("1440x720: every label shows wherever the real plot holds 5 characters a label, beside ordinary and wide axis names", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-widenames",
    "light",
    { width: 1440, height: 720 },
    [
      {
        t: "wideletters",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: stored("MWMW MWMW", "WMMW WMMW WMMW"),
      },
      {
        t: "capitals",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: stored("API ENDPOINT", "RESPONSE TIME P95 (MS)", { show: false, position: "top" }),
      },
      {
        t: "acquisition",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: stored("Acquisition channel", "Revenue (USD)", { show: false, position: "top" }),
      },
      {
        t: "segment",
        rows: bar(EIGHT),
        config: BAR,
        h: 5,
        stored: stored("Customer segment name", "", { show: false, position: "top" }),
      },
    ],
  );
  // Eight labels of 5 characters at 10px and the 4 px gap need 8 x 34 px = 272 px of plot. Where the plot the chart really
  // drew has that room (measured off the chart, not assumed), every label must be drawn: the fit may not give up on a
  // plot that holds it because its own estimate is conservative. A narrower plot may keep ECharts' thinning.
  // Every chart is checked, and the failures are reported together.
  const failures: string[] = [];
  for (const id of ["wideletters", "capitals", "acquisition", "segment"]) {
    const m = await settled(cards[id]);
    const slot = m.grid!.w / EIGHT.length - 4;
    if (slot < 30) continue;
    try {
      expectAllLabels(m, EIGHT);
    } catch (error) {
      failures.push(`${id} (plot ${m.grid!.w}px): ${String(error).split("\n")[0]}`);
    }
  }
  expect(failures).toEqual([]);
  // The plots of the last two are the ones the earlier fit gave up on (315.5 and 299 px): they must have room, so this
  // test cannot pass by every plot being narrow.
  expect((await settled(cards.acquisition)).grid!.w).toBeGreaterThanOrEqual(272);
  expect((await settled(cards.segment)).grid!.w).toBeGreaterThanOrEqual(272);
});

test("1440x720: a canvas exactly on a 32px width step shows every label", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-step",
    "light",
    { width: 1440, height: 720 },
    [{ t: "eight", rows: bar(EIGHT), config: BAR, h: 5 }],
  );
  let m: Measure | undefined;
  // The canvas grows about half a pixel per viewport pixel, so the 200px sweep passes through several multiples of the step.
  for (let width = 1300; width <= 1500; width += 4) {
    await page.setViewportSize({ width, height: 720 });
    await page.waitForTimeout(250);
    const now = await settled(cards.eight);
    if (now.w % STEP_PX === 0) {
      m = now;
      break;
    }
  }
  expect(m, "a viewport width puts the canvas on a multiple of 32px").toBeDefined();
  expectAllLabels(m!, EIGHT);
  expect(m!.texts.every((t) => flat(t.text).length > 0)).toBe(true);
});

test("1440x720: in a short panel a reference line at the axis maximum has its whole label inside the canvas", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const sales: Array<[string, number]> = [120, 180, 240, 210, 320, 380, 360].map((v, i) => [
    `2026-10-0${i + 1}`,
    v,
  ]);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-goal",
    "light",
    { width: 1440, height: 720 },
    [
      {
        t: "goal",
        rows: sales,
        config: { chartType: "line", referenceLines: [{ value: 400, label: "Goal" }] },
        h: 3,
        time: true,
      },
    ],
  );
  const m = await settled(cards.goal);
  const goal = m.texts.find((t) => t.text === "Goal");
  expect(goal, "the Goal label is drawn").toBeDefined();
  expect(goal!.y, "the Goal label's top edge is inside the canvas").toBeGreaterThanOrEqual(0);
});

for (const theme of ["light", "dark"] as const) {
  test(`${theme} 390x844: labels all show, screenshots saved`, async ({ page, request }) => {
    test.setTimeout(240_000);
    const cards = await openDashboard(
      page,
      request,
      `hel1566-phone-${theme}`,
      theme,
      { width: 390, height: 844 },
      [
        { t: "bar5", rows: bar(ENDPOINTS), config: BAR, h: 5 },
        { t: "dates", rows: bar(DATES.slice(0, 5)), config: BAR, h: 5 },
        {
          t: "goal",
          rows: bar(DATES.slice(0, 5)),
          config: { chartType: "line", referenceLines: [{ value: 400, label: "Goal" }] },
          h: 5,
        },
      ],
    );
    expectAllLabels(await settled(cards.bar5), ENDPOINTS);
    expectAllLabels(await settled(cards.dates), DATES.slice(0, 5));
    for (const name of ["bar5", "dates", "goal"]) {
      await cards[name].screenshot({
        path: evidencePath("HEL-1566", `phone-${theme}-${name}.png`),
      });
    }
  });
}
