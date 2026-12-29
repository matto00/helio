import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import { recorded, seedHome } from "./support/homeLoadProbe";
import { cells } from "./support/nightly";
import { TOLERANCE, loadHome, setup } from "./support/hel1665-home-phone-stability";

// HEL-2030 -- Home's key numbers strip needs each shelf dashboard's panels and Outputs, so it can only arrive after
// the page has painted. Owner ruling 2026-12-09 (ticket.md, Owner Rulings): an account WITH key numbers lets the shelf
// and the run timeline move down once by the strip's rendered height plus the one row gap that comes with its grid
// row, and nothing else moves; an account without
// key numbers still gets 0px (HEL-1665's "Timeline does not move on load"). The HEL-1665 matrix seeds table Outputs
// only, so it never exercised the strip. This spec samples the shelf's and the timeline card's top on EVERY animation
// frame from first paint until the strip is settled.

test.describe.configure({ mode: "parallel" });
test.setTimeout(180_000);

// Layout tops only, no colour: one theme per size.
const CASES = cells<{ theme: "light" | "dark"; width: number; height: number }>(
  [
    { theme: "dark", width: 375, height: 812 },
    { theme: "light", width: 1280, height: 900 },
  ],
  [
    { theme: "light", width: 375, height: 812 },
    { theme: "dark", width: 1280, height: 900 },
  ],
);

/** Distinct values of a per-frame series, merged within the layout tolerance. */
function steps(values: (number | null)[]): number[] {
  const out: number[] = [];
  for (const v of values) {
    if (v === null) continue;
    if (out.length === 0 || Math.abs(out[out.length - 1] - v) > TOLERANCE) out.push(v);
  }
  return out;
}

for (const { theme, width, height } of CASES) {
  test(
    `Home load with a key number (${width}x${height} ${theme}): the shelf and the timeline move by the strip's footprint (height plus one row gap), once`,
    {
      tag: "@nightly",
    },
    async ({ page, request }) => {
      await setup(page, theme, { width, height });
      await seedHome(page, request, `keynum${theme}${width}`, { metric: true });
      const { start } = await loadHome(page, "dashboards-first");
      const strip = page.locator(".home-keynums");
      await expect(strip).toBeVisible({ timeout: 30_000 });
      await page.waitForTimeout(600);
      const frames = (await recorded(page)).samples.slice(start);
      const layout = await page.evaluate(() => {
        const strip = document.querySelector(".home-keynums") as HTMLElement;
        const page = document.querySelector(".home-page") as HTMLElement;
        const gap = parseFloat(getComputedStyle(page).rowGap) || 0;
        return { height: strip.getBoundingClientRect().height, gap };
      });
      const runsSteps = steps(frames.map((s) => s.runsTop));
      const shelfSteps = steps(frames.map((s) => s.shelfTop));
      const expected = layout.height + layout.gap;
      const result = {
        runsSteps,
        shelfSteps,
        stripHeight: layout.height,
        gap: layout.gap,
        expected,
      };
      console.log(`HEL2030-KEYNUMS ${JSON.stringify({ theme, width, ...result })}`);
      writeFileSync(
        evidencePath("HEL-2030", `keynums-load-${width}-${theme}.json`),
        JSON.stringify(result, null, 2),
      );
      await expect(strip.locator(".home-keynum")).toHaveCount(1);
      // One move (first value, then settled value), nothing after it.
      expect(runsSteps, "run timeline card top moves once").toHaveLength(2);
      expect(shelfSteps, "shelf top moves once").toHaveLength(2);
      // By exactly the strip's rendered height plus the page's one row gap, give or take 1px.
      expect(
        Math.abs(runsSteps[1] - runsSteps[0] - expected),
        "timeline shift",
      ).toBeLessThanOrEqual(1);
      expect(Math.abs(shelfSteps[1] - shelfSteps[0] - expected), "shelf shift").toBeLessThanOrEqual(
        1,
      );
    },
  );

  test(
    `Home load with no key numbers (${width}x${height} ${theme}): nothing moves (0px)`,
    {
      tag: "@nightly",
    },
    async ({ page, request }) => {
      await setup(page, theme, { width, height });
      await seedHome(page, request, `nokey${theme}${width}`);
      const { start } = await loadHome(page, "dashboards-first");
      await page.waitForTimeout(1500);
      const frames = (await recorded(page)).samples.slice(start);
      expect(await page.locator(".home-keynums").count(), "no strip rendered").toBe(0);
      expect(steps(frames.map((s) => s.runsTop)), "run timeline card top").toHaveLength(1);
      expect(steps(frames.map((s) => s.shelfTop)), "shelf top").toHaveLength(1);
    },
  );
}
