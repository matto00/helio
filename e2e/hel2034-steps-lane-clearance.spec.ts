import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  THEMES,
  atLeast,
  log,
  measureLaneClearance,
  seedBranchPipeline,
  setTheme,
  shot,
} from "./support/hel2034-spacing";

// HEL-2034 example 1: on the pipeline steps list a branch lane's label and its shaded rows clear the line of every
// ancestor lane by at least --space-2 (8px) at every depth, in both themes, at desktop and phone widths. A label
// keeps --space-1 (4px) above its first row. Computed boxes are measured in the real app (jsdom has no layout).
const VIEWPORTS = [
  { name: "desktop", width: 1280, height: 900 },
  { name: "phone", width: 390, height: 844 },
] as const;
const CLEARANCE = 8;

for (const viewport of VIEWPORTS) {
  test.describe(`HEL-2034 steps-list lane clearance, ${viewport.name} ${viewport.width}px`, () => {
    test.use({ viewport: { width: viewport.width, height: viewport.height } });

    test("labels and rows of every branch depth clear every ancestor lane line", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `lane${viewport.width}`,
        isolate: true,
      });
      const seeded = await seedBranchPipeline(page);
      for (const theme of THEMES) {
        await page.goto("/sources");
        await setTheme(page, theme);
        await page.goto(`/pipelines/${seeded.pipelineId}`);
        // DOM order: filter, sort, [lane 1: B1, [lane 2: B3], B2], compute. Row 3 is the depth-2 step.
        const rows = page.locator(".spine-row__select");
        await expect(rows).toHaveCount(6);
        // The selection survives a reload (a second click would clear it), so click only when nothing is selected.
        await page.waitForLoadState("networkidle");
        const inDepth2 = page.locator(".spine-lane--sub .spine-lane--sub .spine-row--selected");
        if ((await inDepth2.count()) === 0) await rows.nth(3).click();
        await expect(inDepth2).toHaveCount(1);
        const lanes = await measureLaneClearance(page);
        log(`${viewport.name}|${theme}|lanes`, lanes);
        expect(lanes.map((l) => l.depth)).toEqual([1, 2]);
        for (const lane of lanes) {
          const line = Math.max(...lane.ancestorLineRights);
          const tag = `${viewport.name} ${theme} depth ${lane.depth}`;
          atLeast(lane.labelLeft - line, CLEARANCE, `${tag} label to ancestor line`);
          atLeast(lane.rowLeft - line, CLEARANCE, `${tag} first row to ancestor line`);
          atLeast(lane.labelToRow, 4, `${tag} label to first row`);
          if (!Number.isNaN(lane.selectedLeft)) {
            atLeast(lane.selectedLeft - line, CLEARANCE, `${tag} selected row to ancestor line`);
          }
          // Every ancestor line, not only the nearest one.
          for (const right of lane.ancestorLineRights) {
            atLeast(lane.rowLeft - right, CLEARANCE, `${tag} first row to line at ${right}`);
          }
        }
        // The selected row is in the depth-2 lane and is measured explicitly.
        const depth2 = lanes.find((l) => l.depth === 2);
        expect(Number.isNaN(depth2?.selectedLeft ?? Number.NaN)).toBe(false);
        await shot(page, `1-steps-${viewport.name}-${theme}`);
        if (viewport.name === "phone") {
          // Selecting a step opens the "Edit step" sheet over the list at phone width. Close it so the lane labels,
          // lines and shaded rows are visible, and hover the depth-2 row (the shaded row shown) for the evidence shot.
          await page.keyboard.press("Escape");
          await expect(page.getByRole("dialog")).toHaveCount(0);
          await rows.nth(3).hover();
          await shot(page, `1-steps-list-${viewport.name}-${theme}`);
        }
      }
    });
  });
}
