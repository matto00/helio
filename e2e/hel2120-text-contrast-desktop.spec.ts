import { expect, test, type Page } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { attachApiRequestCounter } from "./support/apiRequestCounter";
import { NONE, contrast, loginFor, seedBoard } from "./support/hel2029-backgrounds";
import { DEFAULT_CELL, bannerBand, patchStats, textColors } from "./support/hel2103-banner";
import {
  COLOR_GRID_CELL,
  GRID_CELL,
  SURVEY,
  cellGroups,
  checkRegion,
  colorOf,
  emptyStateRegion,
  expectCanvas,
  expectNoPlate,
  isDefault,
  patchAppearance,
  shot,
  type Theme,
} from "./support/hel2120-text-contrast";

// HEL-2120 (desktop, 1280 px): the text that sits on the canvas outside panels -- the empty state and the grid-colour-only
// error banner -- must keep 4.5:1 on every custom dashboard background. Measured from rendered pixels (an ink-free region
// beside the text: darkest and lightest pixel), see `support/hel2120-text-contrast.ts`. Each test is one user and reloads
// once per background (cells are partitioned across users, never repeated). The cross-filter indicator lives in
// `hel2120-text-contrast-crossfilter.spec.ts` and the phone surfaces in `hel2120-text-contrast-phone-light|dark.spec.ts`.

test.setTimeout(240_000);

const THEMES: Theme[] = ["light", "dark"];
const CSRF = { "X-Helio-Requested-With": "1" };

async function openEmptyDashboard(page: Page, theme: Theme, id: string) {
  await page.setViewportSize({ width: 1280, height: 900 });
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
  await page.goto(`/dashboards/${id}`);
}

for (const theme of THEMES) {
  for (const [index, cells] of cellGroups(theme).entries()) {
    test(`empty state contrast: ${theme}, group ${index}`, async ({ page, request }) => {
      const counter = attachApiRequestCounter(page);
      await loginFor(page, request, `empty-${theme}-${index}`);
      const res = await page.request.post("/api/dashboards", {
        data: { name: "hel2120 empty" },
        headers: CSRF,
      });
      expect(res.status(), await res.text()).toBeLessThan(300);
      const id = ((await res.json()) as { id: string }).id;
      for (const cell of cells) {
        await patchAppearance(page, id, cell.appearance);
        await openEmptyDashboard(page, theme, id);
        const empty = page
          .locator(".panel-list .ui-empty-state--main:not(.panel-grid-card .ui-empty-state)")
          .first();
        await expect(empty, cell.name).toBeVisible({ timeout: 30_000 });
        await expectCanvas(page, cell);
        await page.waitForTimeout(600);
        const texts = {
          title: await colorOf(empty.locator(".ui-empty-state__title")),
          description: await colorOf(empty.locator(".ui-empty-state__description")),
        };
        await checkRegion(page, {
          surface: "empty-state",
          cell,
          theme,
          clip: await emptyStateRegion(page, empty),
          texts,
          minPixels: 2500,
        });
        if (isDefault(cell)) await expectNoPlate(empty, "empty state default");
        await shot(page, `empty-${cell.name}-${theme}`);
      }
      await counter.settle();
      console.log(`HEL2120 requests empty ${theme} g${index}: ${counter.describe()}`);
      expect(counter.report().count429, "no 429").toBe(0);
    });
  }
}

// The grid-colour-only dashboard has no `data-dashboard-canvas`; the error banner (HEL-2103 left it a follow-up) paints
// inside `.panel-list`, whose own background is the grid colour. The panel-list load is forced to fail with a route mock.
for (const theme of THEMES) {
  test(`error banner contrast on grid colours: ${theme}`, async ({ page, request }) => {
    const counter = attachApiRequestCounter(page);
    await loginFor(page, request, `banner-${theme}`);
    const board = await seedBoard(page.request, NONE, "banner");
    // HEL-2171: the app's panel-list read carries `?limit=200`, so the matcher accepts a query string.
    await page.route(new RegExp(`/api/dashboards/${board.dashboardId}/panels(\\?.*)?$`), (route) =>
      route.request().method() === "GET"
        ? route.fulfill({
            status: 500,
            contentType: "application/json",
            body: JSON.stringify({ message: "boom" }),
          })
        : route.continue(),
    );
    await page.setViewportSize({ width: 1280, height: 900 });
    await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
    for (const cell of [DEFAULT_CELL, GRID_CELL, COLOR_GRID_CELL]) {
      await patchAppearance(page, board.dashboardId, cell.appearance);
      await page.goto(`/dashboards/${board.dashboardId}`);
      const banner = page.locator(".panel-list > .status-message--error");
      await expect(banner, cell.name).toBeVisible({ timeout: 30_000 });
      await expectCanvas(page, cell);
      await page.waitForTimeout(600);
      const stats = await patchStats(page, await bannerBand(banner));
      const colors = await textColors(banner);
      const lows = Object.fromEntries(
        Object.entries(colors).map(([k, c]) => [
          k,
          Math.min(contrast(c, stats.min), contrast(c, stats.max)).toFixed(2),
        ]),
      );
      console.log(
        `HEL2120 banner ${cell.name} ${theme} count=${stats.count} min=${JSON.stringify(stats.min)} max=${JSON.stringify(stats.max)} spread=${stats.spread} contrast=${JSON.stringify(lows)}`,
      );
      await shot(page, `banner-${cell.name}-${theme}`);
      if (SURVEY) continue;
      expect.soft(stats.count, `${cell.name}: band size`).toBeGreaterThanOrEqual(1000);
      for (const [part, color] of Object.entries(colors)) {
        for (const [end, pixel] of [
          ["darkest", stats.min],
          ["lightest", stats.max],
        ] as const) {
          expect
            .soft(contrast(color, pixel), `${cell.name} ${part} vs ${end} pixel`)
            .toBeGreaterThanOrEqual(CONTRACT_RATIO);
        }
      }
      expect
        .soft(stats.spread, `${cell.name}: ${isDefault(cell) ? "ink-free" : "uniform plate"}`)
        .toBeLessThanOrEqual(3);
    }
    await counter.settle();
    console.log(`HEL2120 requests banner ${theme}: ${counter.describe()}`);
    expect(counter.report().count429, "no 429").toBe(0);
  });
}
