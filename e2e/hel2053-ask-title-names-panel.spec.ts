import { expect, test, type Page } from "@playwright/test";

import { evidencePath } from "./support/evidencePath";
import {
  VIEWPORTS,
  api,
  seedWorld,
  newUser,
  openDashboard,
  type Viewport,
} from "./support/hel1746-ask-ui";

// HEL-2053 -- the ask drawer (desktop) and sheet (phone) are titled for the panel: `Ask about "<title>"`, the dialog's
// accessible name is that full string, and a 160-character title is clamped to two lines in the header (visual only; the
// full text stays in the DOM). No /ask request is made, so the backend's model key does not matter. Throwaway user,
// plain address, deleted by exact id in the run's global teardown.

/** 160 characters (the schema maximum) including one long unbroken token, so `overflow-wrap: anywhere` is exercised. */
const LONG_TITLE =
  `Quarterly revenue and cost by region ${"U".repeat(60)} and product line with every late adjustment shown here`
    .slice(0, 160)
    .trim();

async function openAskFor(page: Page, viewport: Viewport, title: string) {
  if (viewport.name === "desktop") {
    await page.getByRole("button", { name: `${title} panel actions` }).click();
    await page.getByRole("menuitem", { name: "Ask about this panel" }).click();
  } else {
    await page
      .locator(".mobile-panel-stack__item", { hasText: title.slice(0, 20) })
      .first()
      .click();
    await page.getByRole("button", { name: "Ask about this panel" }).click();
  }
}

for (const theme of ["light", "dark"] as const)
  for (const viewport of VIEWPORTS) {
    test(`ask title names the panel and a 160-character title is clamped to two lines (${theme} ${viewport.name})`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      expect(LONG_TITLE.length).toBeGreaterThan(150);
      await page.setViewportSize({ width: viewport.width, height: viewport.height });
      await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await newUser(page, request, `title-${viewport.name}`, "beta");
      const world = await seedWorld(request, `hel2053 ${viewport.name}`);
      await api(
        request,
        "post",
        "/api/panels",
        {
          dashboardId: world.dashboardId,
          title: LONG_TITLE,
          type: "output",
          config: { outputId: world.output1 },
        },
        201,
      );

      await openDashboard(page, world.dashboardId);
      await openAskFor(page, viewport, LONG_TITLE);

      const fullName = `Ask about "${LONG_TITLE}"`;
      const dialog = page.getByRole("dialog", { name: fullName });
      await expect(dialog).toBeVisible();
      // The accessible name is the whole string, never the clamped text.
      await expect(dialog).toHaveAccessibleName(fullName);
      const heading = dialog.locator(".ui-modal__title");
      await expect(heading).toHaveText(fullName);
      await expect(heading.locator("span")).toHaveAttribute("title", fullName);

      // The dialog's entrance animates its size: read the settled geometry.
      await expect
        .poll(async () =>
          heading.evaluate((el) => {
            const style = getComputedStyle(el);
            const lineHeight = parseFloat(style.lineHeight);
            return {
              // Non-vacuous: the title really overflows two lines before the clamp is credited.
              overflows: el.scrollHeight > el.clientHeight,
              twoLines: el.clientHeight <= 2 * lineHeight + 1,
            };
          }),
        )
        .toEqual({ overflows: true, twoLines: true });

      // Weak guard (the dialog has a fixed max width, so this is not proof of the clamp): no wider than 540 / the viewport.
      await expect
        .poll(() => dialog.evaluate((el) => Math.round(el.getBoundingClientRect().width)))
        .toBe(viewport.name === "desktop" ? 540 : viewport.width);
      expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(
        viewport.width,
      );

      await page.screenshot({
        path: evidencePath("HEL-2053", `ask-title-${theme}-${viewport.name}.png`),
      });
    });
  }
