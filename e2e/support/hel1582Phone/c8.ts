import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { registerAndLogin } from "../auth";
import { evidencePath } from "../evidencePath";
import { settleTransitions } from "../settleTransitions";
import { type Viewport, sheet, sweepFloor } from "./floor";
import { AUTH, openPipeline, seedPipeline } from "./seed";

export function registerC8Test(size: Viewport) {
  // 390 runs on pull requests; 375 and 768 are nightly.
  const tag = size.width === 390 ? [] : ["@nightly"];
  test(
    `AC4 (C8): every step kind's editor in the sheet clears the 44px touch floor by real hit area at ${size.width}x${size.height}`,
    {
      tag,
    },
    async ({ page, request }) => {
      // HEL-2299: the 768 sweep runs nightly (.github/workflows/e2e-slow.yml), not in PR CI. 390 stays on pull requests.
      test.skip(
        size.width === 768 && process.env.HELIO_E2E_SLOW !== "1",
        "slow lane only (HELIO_E2E_SLOW=1): runs in .github/workflows/e2e-slow.yml (nightly + dispatch)",
      );
      test.setTimeout(480_000);
      await page.setViewportSize(size);
      await registerAndLogin(page, request, { ...AUTH, label: `touch-kinds${size.width}` });
      const pipelineId = await seedPipeline(page, true);
      await openPipeline(page, pipelineId);
      const rows = page.locator(".spine-row__select");
      const count = await rows.count();
      expect(count).toBeGreaterThanOrEqual(10);
      const counts: Record<string, number> = {};
      const allFailures: string[] = [];
      for (let i = 0; i < count; i++) {
        const label = (await rows.nth(i).locator(".spine-row__title").textContent()) ?? `row ${i}`;
        await rows.nth(i).scrollIntoViewIfNeeded();
        await rows.nth(i).tap();
        await expect(sheet(page)).toBeVisible();
        await sheet(page).evaluate((el) =>
          Promise.all(el.getAnimations().map((a) => a.finished.catch(() => undefined))),
        );
        await settleTransitions(page);
        counts[`${i + 1} ${label}`] = await sweepFloor(
          page,
          sheet(page),
          `sheet ${label}`,
          false,
          allFailures,
        );
        await sheet(page).getByRole("button", { name: "Close" }).tap();
        await expect(sheet(page)).toBeHidden();
      }
      writeFileSync(
        evidencePath("HEL-1582", `touch-floor-sheet-kinds-${size.width}x${size.height}.json`),
        JSON.stringify(counts, null, 2),
      );
      expect(allFailures, allFailures.join("\n")).toEqual([]);
    },
  );
}
