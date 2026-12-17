import { expect, test } from "@playwright/test";
import { writeFileSync } from "node:fs";

import { evidencePath } from "./support/evidencePath";
import {
  WIDTHS,
  THEMES,
  type Actor,
  newActor,
  postJson,
  logRequestCount,
  type Board,
  seedBoard,
  deleteBoard,
  openStack,
  checkCounterCard,
} from "./support/hel1791-compact-counter-stack-height";

// HEL-1791 -- a compact counter form card in the single-column panel stack (phone, 768 px, and 1100 px with the sidebar
// open) used to collapse to 30-42 px: `.panel-grid-card` is `container-type: size`, which needs a definite height, and
// the stack's intrinsic-height rule listed no `--form` selector, so the card, its `.crossfade` (flex 1, min-height 0)
// and `.panel-content--form` (overflow-y: auto) all shrank and the counter scrolled inside a 24 px body.
// Measured from rendered boxes (jsdom has no layout). No geometry assertion hardcodes a padding value: the phone-only
// card padding does not apply at 1100 px.

const LABEL = process.env.HEL1791_LABEL ?? "run";

// The editor tests and the per-kind height table share one board, owned by `boardOwner` and granted to `measurer` (in
// the beforeAll) and to each editor test's own editor (in the test). HEL-1830: no owner-role or editor-role geometry
// test spends another test's /api window: each runs as its own principal.
let boardOwner: Actor;
// A third principal for the per-kind height table: the general /api limiter is per principal, and the geometry tests
// already spend most of one user's window on page loads.
let measurer: Actor;
let board: Board;

test.describe("HEL-1791 compact counter height in the panel stack", () => {
  test.setTimeout(90_000);

  test.beforeAll(async ({ browser }) => {
    boardOwner = await newActor(browser, "board-owner");
    measurer = await newActor(browser, "measurer");
    board = await seedBoard(boardOwner.context.request, "board owner", [measurer]);
  });

  test.afterAll(async () => {
    // HEL-1830: the board owner's count (seeding, run wait, the editor grants), logged after its last grant.
    await boardOwner.counted.settle();
    console.log(`REQUEST-COUNT afterAll principal=board-owner ${boardOwner.counted.line()}`);
    await deleteBoard(boardOwner.context.request, board);
    await Promise.all([boardOwner, measurer].map((a) => a.context.close()));
  });

  for (const theme of THEMES) {
    // HEL-1830: each editor theme test is its own principal (the shared editor reached max-60s 72-80 across both), granted
    // `editor` on the shared board by the board owner (whose requests are counted against the board owner).
    test(`editor: the compact counter card shows value, both buttons and the caption with no inner scroll, ${theme}`, async ({
      browser,
    }) => {
      const title = test.info().title;
      const own = await newActor(browser, `editor-${theme}`);
      try {
        await postJson(
          boardOwner.context.request,
          `/api/dashboards/${board.dashboardId}/permissions`,
          { granteeId: own.id, role: "editor" },
        );
        const page = await own.context.newPage();
        try {
          for (const width of WIDTHS) {
            await checkCounterCard(page, "editor", theme, width, {
              id: board.dashboardId,
              items: 7,
            });
          }
        } finally {
          await page.close();
        }
      } finally {
        await logRequestCount(title, `editor-${theme}`, own);
        await own.context.close();
      }
    });
  }

  test("per-kind stack heights at 390/768/1100 (recorded; other kinds must not change)", async () => {
    const page = await measurer.context.newPage();
    const table: Record<string, Record<string, number>> = {};
    try {
      for (const width of WIDTHS) {
        await openStack(page, width, "light", { id: board.dashboardId, items: 7 });
        // Let the chart and image settle so their heights are the steady-state ones.
        await page.waitForTimeout(1500);
        table[String(width)] = await page.evaluate(() => {
          const out: Record<string, number> = {};
          for (const el of Array.from(
            document.querySelectorAll<HTMLElement>(".mobile-panel-stack__item"),
          )) {
            const title =
              el.querySelector(".panel-grid-card__title, h3")?.textContent?.trim() ??
              /mobile-panel-stack__item--(\w+)/.exec(el.className)?.[1] ??
              "unknown";
            out[title.replace(/ \d{10,}$/, "")] =
              Math.round(el.getBoundingClientRect().height * 10) / 10;
          }
          return out;
        });
      }
    } finally {
      await page.close();
      await logRequestCount(test.info().title, "measurer", measurer);
    }
    writeFileSync(
      evidencePath("HEL-1791", `heights-${LABEL}.json`),
      JSON.stringify(table, null, 2),
    );
    for (const width of WIDTHS) {
      expect(Object.keys(table[String(width)]).length, `${width}px: all seven cards measured`).toBe(
        7,
      );
    }
  });
});
