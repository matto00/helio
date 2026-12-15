import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import {
  NONE,
  loginFor,
  openBoard,
  parseCssColor,
  seedBoard,
  type Appearance,
} from "./support/hel2029-backgrounds";
import { bounded, openShareView, shareScreenshot } from "./support/hel2029-share-view";

// HEL-2029 task 7.1 -- the Color kind through the editor: set a flat preset, save, reload (the shell carries the `color`
// canvas and the scrim the guard calls for), then a SECOND browser context opens the share view and paints the same flat
// colour on its own host. Both themes; the share view is opened at 1280 and 390 px.

// Measured 12-19 s locally and 17-26 s on CI; a stalled share-view renderer is caught by `openShareView` in seconds, so the
// budget no longer has to cover a 3-minute hang (HEL-2151).
test.setTimeout(90_000);

const CSRF = { "X-Helio-Requested-With": "1" };
// Twilight is dark (scrimmed on the light theme); Paper is light (scrimmed on the dark theme).
const PRESET = { light: "Twilight", dark: "Paper" } as const;
const SCRIMMED = { light: true, dark: true } as const;

for (const theme of ["light", "dark"] as const) {
  for (const width of [1280, 390]) {
    test(`Color kind through the editor, reload and share view: ${theme} ${width}px`, async ({
      page,
      request,
      browser,
    }) => {
      await loginFor(page, request, `color-kind-${theme}-${width}`);
      const board = await seedBoard(request, NONE, `color-kind-${theme}-${width}`);
      await openBoard(page, theme, 1280, board.dashboardId);
      const shell = page.locator(".app-shell");
      await expect(shell).not.toHaveAttribute("data-dashboard-canvas", /.*/);

      await page.getByRole("button", { name: "Customize dashboard appearance" }).click();
      await page.getByRole("radio", { name: "Color" }).click();
      await page.getByRole("button", { name: PRESET[theme], exact: true }).click();
      await expect(shell).toHaveAttribute("data-dashboard-canvas", "color");
      await page.getByRole("button", { name: "Save dashboard style" }).click();
      await expect(page.getByRole("button", { name: "Save dashboard style" })).toHaveCount(0);
      await page.reload();
      await expect(shell).toHaveAttribute("data-dashboard-canvas", "color");
      if (SCRIMMED[theme]) await expect(shell).toHaveAttribute("data-dashboard-scrim", "");
      await page.waitForTimeout(600);
      await page.screenshot({ path: evidencePath("HEL-2029", `color-kind-editor-${theme}.png`) });

      const list = await request.get("/api/dashboards");
      const stored = (
        (await list.json()) as { items: { id: string; appearance: Appearance }[] }
      ).items.find((d) => d.id === board.dashboardId)!;
      expect(stored.appearance.background, "a flat colour is stored").not.toBe("transparent");
      expect(stored.appearance.canvas, "the Color kind stores no canvas").toBeUndefined();

      const share = await request.post(`/api/dashboards/${board.dashboardId}/share-tokens`, {
        data: {},
        headers: CSRF,
      });
      expect(share.status()).toBe(201);
      const { token } = (await share.json()) as { token: string };
      const { context, viewer } = await openShareView(browser, {
        url: `/dashboards/${board.dashboardId}/panels?token=${token}`,
        width,
        theme,
        canvasKind: "color",
        step: `color kind share view ${theme} ${width}px`,
      });
      const host = viewer.locator(".public-dashboard-canvas");
      const paint = await bounded(
        `color kind share view ${theme} ${width}px paint`,
        host.evaluate((el) => getComputedStyle(el, "::before").backgroundColor),
      );
      expect(parseCssColor(paint), "the share host paints the flat colour").not.toEqual([0, 0, 0]);
      expect(paint).not.toMatch(/rgba\(0, 0, 0, 0\)/);
      await shareScreenshot(
        viewer,
        evidencePath("HEL-2029", `color-kind-share-${theme}-${width}.png`),
        `color kind share view ${theme} ${width}px screenshot`,
      );
      await context.close();
    });
  }
}
