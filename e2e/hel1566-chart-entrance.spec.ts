import { expect, test, type APIRequestContext } from "@playwright/test";
import {
  attachApiRequestCounter,
  MAX_WINDOW_TARGET,
  MAX_WINDOW_WITH_BACKGROUND,
  type ApiRequestCounter,
} from "./support/apiRequestCounter";
import { openDashboard, settled } from "./support/hel1566-chart-defaults";
import { dropFrame, readEntrance, recordEntrance } from "./support/hel1566-entrance";
import { resetRateWindow } from "./support/rateWindowReset";

// HEL-1566 -- the entrance animation of a bar chart plays once on a page load. The category-label fit needs the canvas
// width, which is only known after the chart's wrapper mounts; if the chart is first built without it and then rebuilt,
// echarts-for-react draws the rebuilt option on its temporary instance, disposes that, and the real instance plays the
// entrance again (bars grow, drop back to 0 and grow again). Each frame of each load is sampled: the metric (tallest bar,
// or a line's clip width) may only grow. A line chart is the control: it has no width-dependent option.

const ENDPOINTS = ["POST /checkout", "GET /feed", "POST /login", "GET /search", "PATCH /habits"];
const rows = ENDPOINTS.map((c, i) => [c, 100 + ((i * 70) % 290)] as [string, number]);
const LOADS = 5;
// Seeding and all five loads make more requests than one user's rate window allows (120 a minute), so the window is
// emptied before this load. Each side of it is asserted against the budget below.
const RESET_BEFORE_LOAD = 1;
// Registration carries no session, so it is charged to no user.
const UNCHARGED = "/api/auth/register"; // e2e-user-cleanup: reviewed — a path name, nothing is posted here

/** The seeding goes through the `request` fixture, which the page's counter does not see. */
function countFixtureCalls(request: APIRequestContext, counter: ApiRequestCounter) {
  const original = request.fetch.bind(request);
  request.fetch = (async (target, options) => {
    const url = typeof target === "string" ? target : target.url();
    if (!url.includes(UNCHARGED)) counter.record((options?.method ?? "GET").toUpperCase(), url);
    return original(target, options);
  }) as typeof request.fetch;
}

test("1440x720: a bar chart's entrance plays once per load at 5 and 4 rows, like a line's", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
  const counter = attachApiRequestCounter(page);
  countFixtureCalls(request, counter);
  let beforeReset = 0;
  let backgroundBeforeReset = 0;
  const cards = await openDashboard(
    page,
    request,
    "hel1566-entrance",
    "light",
    { width: 1440, height: 720 },
    [
      { t: "bar5", rows, config: { chartType: "bar" }, h: 5 },
      { t: "bar4", rows, config: { chartType: "bar" }, h: 4 },
      { t: "line5", rows, config: { chartType: "line" }, h: 5 },
    ],
  );
  for (const t of ["bar5", "bar4", "line5"]) await settled(cards[t]);

  await recordEntrance(page, "P bar5", "bar");
  await recordEntrance(page, "P bar4", "bar");
  await recordEntrance(page, "P line5", "line");

  for (let load = 0; load < LOADS; load++) {
    if (load === RESET_BEFORE_LOAD) {
      await counter.settle();
      beforeReset = counter.report().total;
      expect(beforeReset, counter.describe()).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
      backgroundBeforeReset = counter.report().background;
      expect(beforeReset + backgroundBeforeReset).toBeLessThanOrEqual(MAX_WINDOW_WITH_BACKGROUND);
      await resetRateWindow(page);
    }
    await page.reload();
    for (const t of ["bar5", "bar4", "line5"]) {
      await page
        .locator("article", { hasText: `P ${t}` })
        .locator("canvas")
        .first()
        .waitFor();
    }
    await page.waitForTimeout(2500);
    for (const [title, kind] of [
      ["P bar5", "bar"],
      ["P bar4", "bar"],
      ["P line5", "line"],
    ] as const) {
      const sample = await readEntrance(page, title);
      const peak = Math.max(...sample.frames);
      expect(peak, `${title} load ${load}: the sampler saw the ${kind} grow`).toBeGreaterThan(20);
      const drop = dropFrame(sample.frames);
      expect(
        drop,
        `${title} load ${load}: the entrance dropped back at frame ${drop} of ${sample.frames.length}: ${sample.frames.join(",")}`,
      ).toBe(-1);
    }
  }

  // Everything since the reset (the reset call included), whatever time it took: no window can hold more.
  await counter.settle();
  const { total, count429, background } = counter.report();
  console.log(`[HEL-1566 api] before the reset ${beforeReset}, after it ${total - beforeReset}`);
  expect(count429, counter.describe()).toBe(0);
  expect(total - beforeReset, counter.describe()).toBeLessThanOrEqual(MAX_WINDOW_TARGET);
  expect(total - beforeReset + background - backgroundBeforeReset).toBeLessThanOrEqual(
    MAX_WINDOW_WITH_BACKGROUND,
  );
});
