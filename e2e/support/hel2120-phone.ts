import { expect, test } from "@playwright/test";
import { CONTRACT_RATIO } from "../../frontend/src/theme/contrastFloor";
import { attachApiRequestCounter } from "./apiRequestCounter";
import {
  NONE,
  contrast,
  loginFor,
  openBoard,
  parseCssColor,
  seedBoard,
} from "./hel2029-backgrounds";
import {
  SURVEY,
  cellGroups,
  checkRegion,
  chipRowRegion,
  colorOf,
  expectCanvas,
  expectNoPlate,
  expectSlotHeight,
  isDefault,
  patchAppearance,
  refreshLineRegion,
  shot,
  type Theme,
} from "./hel2120-text-contrast";

// HEL-2120 (phone, 390 px): the refresh line and the dashboard chip row sit straight on the canvas, with theme text. Both
// are measured on the same load of a pipeline-fed board with a second dashboard (so the chip row has an inactive chip).
// Each test is one user; cells are partitioned across users (see `hel2120-text-contrast.ts`). One theme per spec file
// (`hel2120-text-contrast-phone-light|dark.spec.ts`) keeps each file near the median shard weight.

const CSRF = { "X-Helio-Requested-With": "1" };

/** Registers the phone tests of one theme; called from the spec file's top level. */
export function registerPhoneTests(theme: Theme): void {
  test.setTimeout(240_000);
  for (const [index, cells] of cellGroups(theme).entries()) {
    test(`phone refresh line and chip row contrast: ${theme}, group ${index}`, async ({
      page,
      request,
    }) => {
      const counter = attachApiRequestCounter(page);
      await loginFor(page, request, `phone-${theme}-${index}`);
      // seedBoard names the dashboard "hel2029 <label>": a one-letter label keeps its chip short.
      const board = await seedBoard(page.request, NONE, "x");
      const second = await page.request.post("/api/dashboards", {
        data: { name: "B" },
        headers: CSRF,
      });
      expect(second.status(), await second.text()).toBeLessThan(300);

      for (const cell of cells) {
        await patchAppearance(page, board.dashboardId, cell.appearance);
        await openBoard(page, theme, 390, board.dashboardId);
        await expectCanvas(page, cell);
        const line = page.locator(".dashboard-refresh-line").first();
        await expect(line.locator(".dashboard-refresh-line__text")).not.toHaveText("", {
          timeout: 30_000,
        });
        await expect(line).not.toHaveAttribute("data-reserved", /.*/);
        const row = page.locator(".dashboard-chip-row").first();
        await expect(row.locator(".dashboard-chip")).toHaveCount(2);
        await page.waitForTimeout(400);

        const inactive = row.locator(".dashboard-chip:not(.dashboard-chip--active)").first();
        await checkRegion(page, {
          surface: "refresh-line",
          cell,
          theme,
          clip: await refreshLineRegion(line),
          texts: {
            text: await colorOf(line.locator(".dashboard-refresh-line__text")),
            button: await colorOf(line.locator(".dashboard-refresh-line__button")),
          },
          minPixels: 200,
        });
        await checkRegion(page, {
          surface: "chip-row",
          cell,
          theme,
          clip: await chipRowRegion(row),
          texts: { inactive: await colorOf(inactive) },
          minPixels: 500,
        });
        await expectSlotHeight(line, `${cell.name} ${theme}`);
        if (isDefault(cell)) {
          await expectNoPlate(line, "refresh line default");
          await expectNoPlate(row, "chip row default");
        }
        // The active chip paints its own opaque fill: its text is checked against that, never the region.
        const active = row.locator(".dashboard-chip--active").first();
        const fill = await active.evaluate((el) => getComputedStyle(el).backgroundColor);
        const activeContrast = contrast(await colorOf(active), parseCssColor(fill));
        console.log(
          `HEL2120 active-chip ${cell.name} ${theme} contrast=${activeContrast.toFixed(2)}`,
        );
        if (!SURVEY) {
          expect
            .soft(activeContrast, `active chip ${cell.name} ${theme}`)
            .toBeGreaterThanOrEqual(CONTRACT_RATIO);
        }
        await shot(page, `phone-${cell.name}-${theme}`);
      }
      await counter.settle();
      console.log(`HEL2120 requests phone ${theme} g${index}: ${counter.describe()}`);
      expect(counter.report().count429, "no 429").toBe(0);
    });
  }
}
