import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import { NONE, loginFor, openBoard, seedBoard } from "./support/hel2029-backgrounds";
import { scrollTable, tableCard } from "./support/hel2029-pinned";

// HEL-2029 (owner ruling 2026-12-11): the table panel's scroller has no scroll-fade mask. In the running app, on the default
// canvas and on a gradient, both themes, at 1280 and 390 px: the table scroller computes `mask-image: none` and scrolls, and a
// scrolled table is saved as evidence (the sibling surfaces' fades are pinned by their own CSS tests).

test.setTimeout(120_000);

const GRADIENT = {
  background: "transparent",
  gridBackground: "transparent",
  canvas: { kind: "gradient", stops: ["#fde8d8", "#f7d9e6"], direction: "to-bottom" },
};

for (const theme of ["light", "dark"] as const) {
  for (const width of [1280, 390]) {
    for (const [name, appearance] of [
      ["default", NONE],
      ["gradient", GRADIENT],
    ] as const) {
      test(`table scroller has no fade mask: ${name} ${theme} ${width}px`, async ({
        page,
        request,
      }) => {
        await loginFor(page, request, `maskless-${name}-${theme}-${width}`);
        const board = await seedBoard(
          request,
          appearance,
          `maskless-${name}-${theme}-${width}`,
          60,
        );
        await openBoard(page, theme, width, board.dashboardId);
        const card = tableCard(page);
        await card.scrollIntoViewIfNeeded();
        const scroller = card.locator(".panel-content--table");
        const mask = await scroller.evaluate((el) => getComputedStyle(el).maskImage);
        expect(mask, "the table scroller paints no fade mask").toBe("none");
        const moved = await scrollTable(page, "y", 120);
        expect(moved, "the table scrolls").toBeGreaterThan(100);
        await page.screenshot({
          path: evidencePath("HEL-2029", `maskless-table-${name}-${theme}-${width}.png`),
        });
      });
    }
  }
}
