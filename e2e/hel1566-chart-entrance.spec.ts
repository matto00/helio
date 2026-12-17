import { expect, test } from "@playwright/test";
import { openDashboard, settled } from "./support/hel1566-chart-defaults";
import { dropFrame, readEntrance, recordEntrance } from "./support/hel1566-entrance";

// HEL-1566 -- the entrance animation of a bar chart plays once on a page load. The category-label fit needs the canvas
// width, which is only known after the chart's wrapper mounts; if the chart is first built without it and then rebuilt,
// echarts-for-react draws the rebuilt option on its temporary instance, disposes that, and the real instance plays the
// entrance again (bars grow, drop back to 0 and grow again). Each frame of each load is sampled: the metric (tallest bar,
// or a line's clip width) may only grow. A line chart is the control: it has no width-dependent option.

const ENDPOINTS = ["POST /checkout", "GET /feed", "POST /login", "GET /search", "PATCH /habits"];
const rows = ENDPOINTS.map((c, i) => [c, 100 + ((i * 70) % 290)] as [string, number]);
const LOADS = 5;

test("1440x720: a bar chart's entrance plays once per load at 5 and 4 rows, like a line's", async ({
  page,
  request,
}) => {
  test.setTimeout(240_000);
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
});
