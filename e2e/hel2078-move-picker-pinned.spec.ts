import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { setPref } from "./support/hel1572-appearance-preferences";
import { seedTable } from "./support/hel2097MovePicker";

// HEL-2078 fold-in 1, desktop half: at 1280 px with a fine pointer the sources picker keeps the cell inset it had before
// the pinned wrapper existed (`.source-list-table td`: density row padding above and below, space-2 beside), in
// Comfortable and Compact. A named, durable check of the `--folder-pin-extra-pad-*` variables the sources scroller sets:
// dropping them turns it red. The 390 px picker (a bottom sheet since HEL-2097) is covered by
// hel2097-move-picker-sheet.spec.ts: every option and Cancel in view and inside the scroller, the 44 px floor, filing.
// Measurements are logged as `M|...`.
// Headroom over Playwright's 30 s default: each test seeds and opens the picker on a slow CI runner.
test.describe.configure({ mode: "parallel", timeout: 60_000 });

const AUTH = { prefix: "hel2078m", displayName: "HEL-2078 move picker" } as const;

for (const density of ["comfortable", "compact"] as const) {
  test.describe(`sources Move to picker at 1280 px, ${density}`, () => {
    test.use({ viewport: { width: 1280, height: 900 } });

    test("the picker's inset inside its row equals the density row padding", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `mp-1280-${density}`,
        isolate: true,
      });
      await seedTable(page, "sources", "Spare source");
      await setPref(page.request, { density });
      await page.goto("/sources");
      await expect(page.locator("html")).toHaveAttribute("data-density", density);
      const main = page.locator("main");
      await main.getByRole("button", { name: "Move Spare source", exact: true }).click();
      const group = main.getByRole("group", { name: "Move Spare source to folder" });
      await expect(group).toBeVisible();
      const m = await group.evaluate((el) => {
        const row = el.closest("tr")!.getBoundingClientRect();
        const g = el.getBoundingClientRect();
        const probe = document.createElement("div");
        probe.style.cssText = "position:absolute;padding:var(--density-row-pad-y) var(--space-2)";
        document.body.appendChild(probe);
        const cs = getComputedStyle(probe);
        const expected = { y: parseFloat(cs.paddingTop), x: parseFloat(cs.paddingLeft) };
        probe.remove();
        return {
          top: g.top - row.top,
          bottom: row.bottom - g.bottom,
          left: g.left - row.left,
          height: g.height,
          expected,
        };
      });
      console.log(
        `M|${density}|sources-1280|top=${m.top} bottom=${m.bottom} left=${m.left} height=${m.height}|expected y=${m.expected.y} x=${m.expected.x}`,
      );
      // Within 1 px: the collapsed 1 px row border shifts the row box by half a pixel.
      expect(Math.abs(m.top - m.expected.y)).toBeLessThanOrEqual(1);
      expect(Math.abs(m.bottom - m.expected.y)).toBeLessThanOrEqual(1);
      expect(Math.abs(m.left - m.expected.x)).toBeLessThanOrEqual(1);
      expect(m.expected.y).toBe(density === "compact" ? 4 : 8);
      // Fine pointer: the options keep their compact size (the 44 px floor is a coarse-pointer rule).
      const option = group.getByRole("button", { name: "Finance", exact: true });
      expect((await option.boundingBox())!.height).toBeLessThan(40);
    });
  });
}
