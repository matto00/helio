import { expect, test } from "@playwright/test";

import {
  openPipeline,
  seedBigPipeline,
  settle,
  setListWidth,
  spineMode,
} from "./support/hel1608-spine-count-overlap";

// HEL-1608: in compact spine rows (narrow desktop pages) the row count shares the summary line. A long count
// ("12,345") must take its own width and never overprint the summary. The HEL-1579 sweep seeds only 14 rows, so
// this spec seeds a source large enough for a 6-character count, with its own seeding.

test("compact spine rows: a 6-character row count never overlaps the summary", async ({
  page,
  request,
}) => {
  test.setTimeout(180_000);
  const pipelineId = await seedBigPipeline(page, request);
  await openPipeline(page, pipelineId);

  for (const listWidth of ["default", "max"] as const) {
    await setListWidth(page, listWidth);
    for (const width of [769, 809, 849, 889, 929, 969, 1009, 1100]) {
      await page.setViewportSize({ width, height: 900 });
      await page.mouse.move(0, 0);
      const rows = await page.evaluate(() =>
        Array.from(document.querySelectorAll<HTMLElement>(".spine-body__spine .spine-row")).map(
          (row) => {
            const rect = (sel: string) =>
              row.querySelector<HTMLElement>(sel)!.getBoundingClientRect();
            const c = rect(".spine-row__count");
            const s = rect(".spine-row__summary");
            const sel = rect(".spine-row__select");
            return {
              label: row.querySelector(".spine-row__title")!.textContent,
              count: row.querySelector(".spine-row__count")!.textContent,
              overlap: Math.min(c.right, s.right) - Math.max(c.left, s.left),
              sameLine: c.top < s.bottom && c.bottom > s.top,
              countInside: c.left >= sel.left - 0.5 && c.right <= sel.right + 0.5,
              summaryW: s.width,
            };
          },
        ),
      );
      expect(rows.length).toBeGreaterThanOrEqual(3);
      for (const r of rows) {
        const at = `${width}px list=${listWidth} "${r.label}" count "${r.count}"`;
        expect(r.count!.length, `${at}: the long count is shown`).toBeGreaterThanOrEqual(5);
        expect(
          r.sameLine && r.overlap > 0,
          `${at}: count overlaps the summary by ${Math.round(r.overlap)}px`,
        ).toBe(false);
        expect(r.countInside, `${at}: count stays inside the row`).toBe(true);
      }
    }
  }
});

const COMPACT_ON_AT_DEFAULT = [769, 809, 849, 889, 929, 969, 1009];

// HEL-1671 item 3: compact mode is actually ON at 769-1009px and OFF at 1100px (list default), and elsewhere it
// follows the spine's own content box. This is a GUARD on existing behaviour (it passes on main); its mutation
// (the 226px threshold lowered) is recorded in the change's evidence.
test("compact mode is on at 769-1009px and off at 1100px (list default); elsewhere it follows the column", async ({
  page,
  request,
}) => {
  test.setTimeout(180_000);
  const pipelineId = await seedBigPipeline(page, request);
  await openPipeline(page, pipelineId);
  for (const listWidth of ["default", "max"] as const) {
    await setListWidth(page, listWidth);
    for (const width of [...COMPACT_ON_AT_DEFAULT, 1024, 1100]) {
      await settle(page, width);
      const mode = await spineMode(page);
      const rows = await page.evaluate(() =>
        Array.from(document.querySelectorAll<HTMLElement>(".spine-body__spine .spine-row")).map(
          (row) => {
            const title = row
              .querySelector<HTMLElement>(".spine-row__title")!
              .getBoundingClientRect();
            const count = row
              .querySelector<HTMLElement>(".spine-row__count")!
              .getBoundingClientRect();
            return {
              display: getComputedStyle(row.querySelector(".spine-row__select")!).display,
              countBelowTitle: count.top >= title.bottom - 0.5,
            };
          },
        ),
      );
      const at = `${width}px list=${listWidth} (content box ${mode.box}px)`;
      if (listWidth === "default" && width <= 1009) {
        expect(mode.compact, `${at}: the ticket says compact is on here`).toBe(true);
      }
      if (listWidth === "default" && width === 1100) {
        expect(mode.compact, `${at}: the ticket says compact is off here`).toBe(false);
      }
      for (const r of rows) {
        expect(r.display, `${at}: select display`).toBe(mode.compact ? "grid" : "flex");
        if (mode.compact) expect(r.countBelowTitle, `${at}: count on the summary line`).toBe(true);
      }
    }
  }
});
