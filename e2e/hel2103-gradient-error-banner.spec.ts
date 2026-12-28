import { expect, test } from "@playwright/test";
import { CONTRACT_RATIO } from "../frontend/src/theme/contrastFloor";
import { attachApiRequestCounter } from "./support/apiRequestCounter";
import { evidencePath } from "./support/evidencePath";
import { uploadSolidImage } from "./support/hel2083-image";
import {
  MAX_DELTA,
  NONE,
  THEME_BASE,
  TINT_ALLOWANCE,
  contrast,
  loginFor,
  meanColor,
  seedBoard,
} from "./support/hel2029-backgrounds";
import {
  GROUPS,
  bannerBand,
  patchStats,
  resolvedErrorSurface,
  textColors,
} from "./support/hel2103-banner";

// HEL-2103 -- the panel-list error banner (an error wash, error-coloured text and a Retry button) must keep 4.5:1 on every
// custom dashboard background. Measured from rendered pixels: the banner's top padding band (ink-free, clear of the border
// and corners) is sampled for its darkest and lightest pixel, and every colour the banner paints must pass against both.
// After the fix the band is the theme base plus the error wash, uniform, whatever the canvas. The list load is forced to
// fail with a route mock (never by breaking the backend). Each test is one user and reloads once per background.

test.setTimeout(240_000);

const CSRF = { "X-Helio-Requested-With": "1" };
const MIN_PIXELS = 1000;

// sweep: each group carries its own width
for (const group of GROUPS) {
  // sweep: contrast of the banner needs both themes
  for (const theme of ["light", "dark"] as const) {
    const { width } = group;
    test(
      `error banner contrast: ${group.name}, ${theme}, ${width}px`,
      { tag: "@colour" },
      async ({ page, request }) => {
        const counter = attachApiRequestCounter(page);
        await loginFor(page, request, `banner-g${GROUPS.indexOf(group)}-${theme}-${width}`);
        const board = await seedBoard(page.request, NONE, "banner");
        // One upload per image cell: a single shared image would show black under the "white" cell too.
        const uploads = new Map<string, string>();
        const cells = theme === "dark" ? (group.darkCells ?? group.cells) : group.cells;
        for (const cell of cells) {
          if (cell.image) {
            uploads.set(cell.name, await uploadSolidImage(page.request, cell.image));
          }
        }
        expect(new Set(uploads.values()).size, "one upload per image cell").toBe(uploads.size);
        const painted: number[] = [];
        // HEL-2171: the app's panel-list read carries `?limit=200`, so the matcher accepts a query string.
        await page.route(
          new RegExp(`/api/dashboards/${board.dashboardId}/panels(\\?.*)?$`),
          (route) =>
            route.request().method() === "GET"
              ? route.fulfill({
                  status: 500,
                  contentType: "application/json",
                  body: JSON.stringify({ message: "boom" }),
                })
              : route.continue(),
        );
        await page.setViewportSize({ width, height: width < 600 ? 844 : 900 });
        await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);

        for (const cell of cells) {
          const imageId = uploads.get(cell.name);
          const appearance = imageId
            ? { ...NONE, canvas: { kind: "image", uploadId: imageId, fit: "cover" } }
            : cell.appearance;
          const patched = await page.request.patch(`/api/dashboards/${board.dashboardId}`, {
            data: { appearance },
            headers: CSRF,
          });
          expect(patched.status(), await patched.text()).toBe(200);
          await page.goto(`/dashboards/${board.dashboardId}`);
          const banner = page.locator(".panel-list > .status-message--error");
          await expect(banner, cell.name).toBeVisible({ timeout: 30_000 });
          const shell = page.locator(".app-shell");
          if (cell.canvas === null) {
            await expect(shell, cell.name).not.toHaveAttribute("data-dashboard-canvas", /.+/);
          } else {
            await expect(shell, cell.name).toHaveAttribute("data-dashboard-canvas", cell.canvas);
          }
          if (imageId) {
            // The shell paints THIS cell's image, and the canvas below the banner is measurably the same.
            await page.waitForFunction(
              (id) =>
                Array.from(document.querySelectorAll(".app-content")).some((el) =>
                  getComputedStyle(el).backgroundImage.includes(id),
                ),
              imageId,
            );
          }
          await page.waitForTimeout(800);
          if (imageId) {
            const box = (await banner.boundingBox())!;
            const beside = await meanColor(page, {
              x: box.x + 8,
              y: box.y + box.height + 40,
              width: 8,
              height: 8,
            });
            console.log(`HEL2103-CANVAS ${cell.name} ${theme} ${JSON.stringify(beside)}`);
            painted.push(beside[0] + beside[1] + beside[2]);
          }

          const stats = await patchStats(page, await bannerBand(banner));
          const colors = await textColors(banner);
          const lows = Object.fromEntries(
            Object.entries(colors).map(([k, c]) => [
              k,
              Math.min(contrast(c, stats.min), contrast(c, stats.max)).toFixed(2),
            ]),
          );
          console.log(
            `HEL2103 ${cell.name} ${theme} ${width}px count=${stats.count} min=${JSON.stringify(stats.min)} p5=${JSON.stringify(stats.p5)} max=${JSON.stringify(stats.max)} mean=${JSON.stringify(stats.mean.map(Math.round))} spread=${stats.spread} contrast=${JSON.stringify(lows)}`,
          );
          await page.screenshot({
            path: evidencePath("HEL-2103", `banner-${cell.name}-${theme}-${width}.png`),
          });
          if (!cell.assert) continue;

          expect.soft(stats.count, `${cell.name}: band size`).toBeGreaterThanOrEqual(MIN_PIXELS);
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
            .soft(MAX_DELTA(stats.mean, THEME_BASE[theme]), `${cell.name}: base plus error tint`)
            .toBeLessThanOrEqual(TINT_ALLOWANCE);
          if (cell.canvas === null) {
            // The default background keeps today's banner: the wash alone over the page, no image layer.
            const style = await banner.evaluate((el) => {
              const cs = getComputedStyle(el);
              return { image: cs.backgroundImage, color: cs.backgroundColor };
            });
            expect.soft(style.image, "default: no background image").toBe("none");
            expect
              .soft(style.color, "default: the resolved error wash")
              .toBe(await resolvedErrorSurface(banner));
            expect.soft(stats.spread, "default: ink-free band").toBeLessThanOrEqual(3);
          } else {
            expect.soft(stats.spread, `${cell.name}: uniform plate`).toBeLessThanOrEqual(3);
          }
        }
        if (uploads.size > 0) {
          const [black, white] = painted;
          expect(
            white - black,
            "the white image paints a lighter canvas than the black one",
          ).toBeGreaterThan(30);
        }
        await counter.settle();
        console.log(`HEL2103 requests ${theme} ${width}px ${group.name}: ${counter.describe()}`);
      },
    );
  }
}
