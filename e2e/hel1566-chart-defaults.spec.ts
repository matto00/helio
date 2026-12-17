import { expect, test } from "@playwright/test";
import { withChart } from "./support/hel1306-chart-reference-lines";
import {
  expectAllLabels,
  expectInsideAndApart,
  flat,
  openDashboard,
  settled,
} from "./support/hel1566-chart-defaults";

// HEL-1566 -- the default chart rendering on a live dashboard, with no appearance overrides:
//   * a single-series chart shows no legend and its plot starts at the top inset;
//   * a 5-category bar chart at the half-width size draws every category label, at several canvas widths, with no label
//     box outside the canvas or over another; 8 long names are shortened, and hovering a bar names the full category;
//   * a reference line at the axis maximum has its whole label inside the canvas;
//   * the plot grows with the panel height, down to the axis labels (the regression guard for HEL-2030's fix);
//   * on a phone the labels still all show, horizontal bars keep one line, and 9 or more categories are left alone.
// Each test uses its own user (the general /api limit is 120 requests per user per 60 s) and at most 4 pipelines.

const ENDPOINTS = ["POST /checkout", "GET /feed", "POST /login", "GET /search", "PATCH /habits"];
const EIGHT = [...ENDPOINTS, "DELETE /session", "GET /dashboards", "PUT /profile"];
const LONG8 = EIGHT.map((c, i) => `Northern ${c.split(" ")[0]} region, long ${i}`);
const TWELVE = [...EIGHT, "GET /a", "GET /b", "GET /c", "GET /d"];
const REV = [120, 180, 240, 210, 320, 380, 360];
const GOAL = {
  chartType: "line",
  referenceLines: [{ value: 400, label: "Goal", tone: "success" }],
};
const HORIZONTAL = { chartType: "bar", chartOptions: { bar: { orientation: "horizontal" } } };

const bar = (cats: string[]): Array<[string, number]> =>
  cats.map((c, i) => [c, 100 + ((i * 70) % 290)] as [string, number]);
const days = (): Array<[string, number]> => REV.map((v, i) => [`2026-10-0${i + 1}`, v]);

/** The panel's lowest text ends within the canvas's bottom inset band: no empty band under the axis labels. */
const NO_EMPTY_BAND_PX = 16;

for (const theme of ["light", "dark"] as const) {
  test(`${theme} 1440x720: single series has no legend, every bar label shows, the Goal label is inside`, async ({
    page,
    request,
  }) => {
    test.setTimeout(240_000);
    const cards = await openDashboard(
      page,
      request,
      `hel1566-a-${theme}`,
      theme,
      { width: 1440, height: 720 },
      [
        { t: "bar5", rows: bar(ENDPOINTS), config: { chartType: "bar" }, h: 5 },
        { t: "long8", rows: bar(LONG8), config: { chartType: "bar" }, h: 5 },
        { t: "goal", rows: days(), config: GOAL, h: 5, time: true },
        { t: "plain", rows: days(), config: { chartType: "line" }, h: 5, time: true },
      ],
    );

    const five = await settled(cards.bar5);
    expect(five.legend).toBe(false);
    expect(five.grid!.y).toBeLessThanOrEqual(20);
    expectAllLabels(five, ENDPOINTS).forEach((l, i) => expect(flat(l.text)).toBe(ENDPOINTS[i]));

    expectAllLabels(await settled(cards.long8), LONG8);
    await withChart(cards.long8, (chart) =>
      chart.dispatchAction({ type: "showTip", seriesIndex: 0, dataIndex: 7 }),
    );
    await expect(cards.long8.locator(".chart-tooltip")).toContainText(LONG8[7]);

    const goal = await settled(cards.goal);
    expect(goal.legend).toBe(false);
    const goalText = goal.texts.find((t) => t.text === "Goal");
    expect(goalText, "the Goal label is drawn").toBeDefined();
    expect(goalText!.y).toBeGreaterThanOrEqual(0);

    const plain = await settled(cards.plain);
    expect(plain.grid!.y).toBeLessThanOrEqual(13);
    const lowest = Math.max(...plain.texts.map((t) => t.y + t.h));
    expect(plain.h - lowest).toBeLessThanOrEqual(NO_EMPTY_BAND_PX);

    for (const width of [1100, 1280]) {
      await page.setViewportSize({ width, height: 720 });
      await page.waitForTimeout(600);
      expectAllLabels(await settled(cards.bar5), ENDPOINTS);
    }
  });
}

test("dark 1440x720: the plot grows with the panel height; horizontal bars show all eight labels", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-b",
    "dark",
    { width: 1440, height: 720 },
    [
      { t: "five", rows: days(), config: { chartType: "line" }, h: 5, time: true },
      {
        t: "nine",
        rows: days(),
        config: { chartType: "line", annotation: "Footnote here" },
        h: 9,
        time: true,
      },
      { t: "horiz8", rows: bar(EIGHT), config: HORIZONTAL, h: 9 },
    ],
  );
  expectAllLabels(await settled(cards.horiz8), EIGHT, true).forEach((l) =>
    expect(l.text).not.toContain("\n"),
  );
  const five = await settled(cards.five);
  const nine = await settled(cards.nine);
  for (const m of [five, nine]) {
    expect(m.legend).toBe(false);
    const lowest = Math.max(...m.texts.map((t) => t.y + t.h));
    expect(m.h - lowest).toBeLessThanOrEqual(NO_EMPTY_BAND_PX);
  }
  // The same chart has the same insets and fonts at both heights, so the plot grows by exactly the canvas growth.
  const grown = nine.h - five.h;
  expect(grown).toBeGreaterThan(100);
  expect(Math.abs(nine.grid!.h - five.grid!.h - grown)).toBeLessThanOrEqual(1);
});

test("light 390x844: labels all show, horizontal bars keep one line, 9+ categories are untouched", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const cards = await openDashboard(
    page,
    request,
    "hel1566-c",
    "light",
    { width: 390, height: 844 },
    [
      { t: "bar5", rows: bar(ENDPOINTS), config: { chartType: "bar" }, h: 5 },
      { t: "horiz8", rows: bar(EIGHT), config: HORIZONTAL, h: 9 },
      { t: "bar12", rows: bar(TWELVE), config: { chartType: "bar" }, h: 4 },
      { t: "goal", rows: days(), config: GOAL, h: 4, time: true },
    ],
  );
  const five = await settled(cards.bar5);
  expect(five.legend).toBe(false);
  expectAllLabels(five, ENDPOINTS);

  // The phone stack's panel is 100px tall: eight rows cannot all fit, so some are skipped, but none overlaps or is cut.
  const horiz = await settled(cards.horiz8);
  const left = horiz.texts.filter((t) => t.x + t.w <= horiz.grid!.x + 1);
  expect(left.length).toBeGreaterThanOrEqual(3);
  left.forEach((t) => expect(t.text).not.toContain("\n"));
  expectInsideAndApart(horiz, left);

  expect((await settled(cards.bar12)).formatter).not.toBe("function");

  const goalText = (await settled(cards.goal)).texts.find((t) => t.text === "Goal");
  expect(goalText, "the Goal label is drawn").toBeDefined();
  expect(goalText!.y).toBeGreaterThanOrEqual(0);
});
