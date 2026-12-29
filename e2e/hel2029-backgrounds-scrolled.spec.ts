import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { evidencePath } from "./support/evidencePath";
import { NIGHTLY } from "./support/nightly";
import { loginFor, openBoard, seedBoard } from "./support/hel2029-backgrounds";
import {
  canvasCases,
  pinFirstColumn,
  scrollTable,
  shotStats,
  tableCard,
} from "./support/hel2029-pinned";

// HEL-2029 task 5.2 / design.md D5 (second half; the pinned-body and pinned-fill tests are in hel2029-backgrounds-pinned.spec.ts,
// split off by HEL-2093 so the two halves run as separate serial units): rows scrolled under the sticky header, and under the
// pinned column, are not legible (the pixels change by at most a quarter of the legible-text spread), measured from rendered
// pixels in both themes, at 1280 and 390 px, on a soft gradient, a strong (scrimmed) gradient and a scrimmed flat preset,
// with screenshots as evidence.

test.setTimeout(180_000);

const LEAK_FRACTION = 0.25;

for (const theme of ["light", "dark"] as const) {
  for (const width of [1280, 390]) {
    for (const c of canvasCases(theme)) {
      // At 390 px one case per theme stays on pull requests (HEL-2299): scrimmed in light, unscrimmed in dark. The
      // nightly run holds the others.
      const onPr =
        width !== 390 || c.name === (theme === "light" ? "scrimmed-flat" : "soft-gradient");
      if (onPr === NIGHTLY) continue;
      test(
        `scrolled rows are not legible under the header or the pinned column: ${c.name} ${theme} ${width}px`,
        {
          tag: "@nightly",
        },
        async ({ page, request }) => {
          await loginFor(page, request, `leak-${c.name}-${theme}-${width}`);
          const board = await seedBoard(
            request,
            c.appearance,
            `leak-${c.name}-${theme}-${width}`,
            60,
            true,
          );
          await openBoard(page, theme, width, board.dashboardId);
          const card = tableCard(page);
          await card.scrollIntoViewIfNeeded();
          await pinFirstColumn(page);
          await scrollTable(page, "y", 0);
          await scrollTable(page, "x", 0);

          // Header: the same strip with nothing under it, then with a body row scrolled beneath it.
          const th = page.locator("thead th").nth(1);
          const hb = (await th.boundingBox())!;
          const headerClip = { x: hb.x, y: hb.y, width: hb.width, height: hb.height };
          const headerBefore = await page.screenshot({ clip: headerClip });
          await scrollTable(page, "y", 40);
          const headerAfter = await page.screenshot({ clip: headerClip });
          const headerStats = await shotStats(page, headerBefore, headerAfter);

          // The legible-text spread: a body cell of the same width, with its text, at the same scroll position.
          const bodyCell = card.locator("tbody tr").nth(4).locator("td").nth(1);
          const bb = (await bodyCell.boundingBox())!;
          const bodyShot = await page.screenshot({
            clip: { x: bb.x, y: bb.y, width: bb.width, height: bb.height },
          });
          const bodyStats = await shotStats(page, bodyShot, bodyShot);

          // Pinned column: the pinned cell with nothing beside it scrolled under it, then with the notes scrolled beneath.
          await scrollTable(page, "y", 0);
          const pinned = card.locator("tbody td.ui-data-grid__pinned-cell").nth(2);
          const pb = (await pinned.boundingBox())!;
          const pinnedClip = { x: pb.x, y: pb.y, width: pb.width, height: pb.height };
          const pinnedBefore = await page.screenshot({ clip: pinnedClip });
          const maxX = await scrollTable(page, "x", 220);
          const pinnedAfter = await page.screenshot({ clip: pinnedClip });
          const pinnedStats = await shotStats(page, pinnedBefore, pinnedAfter);
          await page.screenshot({
            path: evidencePath("HEL-2029", `scrolled-${c.name}-${theme}-${width}.png`),
          });

          const result = {
            case: c.name,
            theme,
            width,
            maxScrollX: maxX,
            headerLeak: headerStats.maxDelta,
            pinnedLeak: pinnedStats.maxDelta,
            legibleSpread: bodyStats.rangeAfter,
          };
          console.log(`HEL2029-LEAK ${JSON.stringify(result)}`);
          writeFileSync(
            evidencePath("HEL-2029", `leak-${c.name}-${theme}-${width}.json`),
            JSON.stringify(result, null, 2),
          );
          expect(maxX, "the table scrolls horizontally under the pinned column").toBeGreaterThan(
            100,
          );
          expect(bodyStats.rangeAfter, "a body cell has legible text").toBeGreaterThan(60);
          expect(headerStats.maxDelta, "rows under the header").toBeLessThanOrEqual(
            bodyStats.rangeAfter * LEAK_FRACTION,
          );
          expect(pinnedStats.maxDelta, "rows under the pinned column").toBeLessThanOrEqual(
            bodyStats.rangeAfter * LEAK_FRACTION,
          );
        },
      );
    }
  }
}
