import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { AUTH, openTablePicker, seedTable, TABLES } from "./support/hel2097MovePicker";

// HEL-2097 owner item 1 -- above the phone width a coarse pointer (touch) still gets the in-place table picker, whose
// compact options and Cancel meet the 44 px floor by a sized `::after` hit expander, not by painted 44 px boxes
// (DESIGN.md section 3). Proven by bisecting each control's real hit extent with `elementFromPoint` on both axes
// (threshold 44 minus the sampling step, never a literal 44) and by the painted box staying compact. The fixture's "Q1"
// option is short and sits next to another option. Measurements are `H|...`.
test.describe.configure({ mode: "parallel", timeout: 90_000 });
test.use({ viewport: { width: 1024, height: 900 }, hasTouch: true });

const STEP = 0.5;

for (const { kind, moving } of TABLES) {
  test(`${kind} table picker: hit extent >= 44 px on both axes, painted box compact`, async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: `h-${kind}`, isolate: true });
    await seedTable(page, kind, moving);
    await page.goto(`/${kind}`);
    await expect(page.locator("main").getByRole("rowgroup", { name: "Folder Raw" })).toBeVisible();
    await openTablePicker(page, kind, moving);
    const group = page.locator("main").getByRole("group", { name: `Move ${moving} to folder` });
    await expect(group).toBeVisible();
    expect(await page.evaluate(() => matchMedia("(pointer: coarse)").matches)).toBe(true);
    const results = await group.evaluate((g, step) => {
      return [...g.querySelectorAll<HTMLElement>("button")].map((b) => {
        b.scrollIntoView({ block: "center", inline: "center" });
        const r = b.getBoundingClientRect();
        const cx = r.left + r.width / 2;
        const cy = r.top + r.height / 2;
        const hits = (x: number, y: number) => {
          const el = document.elementFromPoint(x, y);
          return el === b || (el !== null && b.contains(el));
        };
        const extent = (axis: "x" | "y") => {
          let lo = 0;
          let hi = 0;
          while (
            lo < 200 &&
            hits(axis === "x" ? cx - lo - step : cx, axis === "y" ? cy - lo - step : cy)
          )
            lo += step;
          while (
            hi < 200 &&
            hits(axis === "x" ? cx + hi + step : cx, axis === "y" ? cy + hi + step : cy)
          )
            hi += step;
          return lo + hi;
        };
        return {
          name: (b.textContent ?? "").trim(),
          w: r.width,
          h: r.height,
          x: extent("x"),
          y: extent("y"),
        };
      });
    }, STEP);
    console.log(`H|${kind}|${JSON.stringify(results)}`);
    expect(results.map((r) => r.name)).toEqual([
      "Raw",
      "Finance",
      "Q1",
      "Archive",
      "Unfiled",
      "Cancel",
    ]);
    for (const r of results) {
      expect(r.x, `${r.name} horizontal hit extent`).toBeGreaterThanOrEqual(44 - STEP * 2);
      expect(r.y, `${r.name} vertical hit extent`).toBeGreaterThanOrEqual(44 - STEP * 2);
      // Painted compact: the floor is met by the expander, never by growing the box.
      expect(r.h, `${r.name} painted height`).toBeLessThan(40);
    }
  });
}
