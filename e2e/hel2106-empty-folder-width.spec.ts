import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import { seedFolder, seedSource } from "./support/resourceFolders";

// HEL-2106 guard: a sources table whose only folder is empty still takes the 840 px foldered phone layout, because the
// empty folder's header is pinned like any other (HEL-2078). This is a guard, not a regression repro: it is proven red
// by keying `--foldered` off "a folder holds an item" (the header then drifts off the scroller's left edge).
// Measurements are logged as `M|...`.
test.describe.configure({ mode: "parallel", timeout: 90_000 });

for (const width of [375, 390] as const) {
  test.describe(`sources table with only an empty folder at ${width} px`, () => {
    test.use({ viewport: { width, height: 900 } });

    test("keeps the foldered layout and the empty folder header stays pinned", async ({
      page,
      request,
    }) => {
      await registerAndLogin(page, request, {
        prefix: "hel2106",
        displayName: "HEL-2106 empty folder",
        label: `empty-${width}`,
        isolate: true,
      });
      const api = page.request;
      await seedSource(api, "Orders source");
      await seedSource(api, "Spare source");
      await seedFolder(api, "source", "Empty one");

      await page.goto("/sources");
      const trigger = page
        .locator("main")
        .getByRole("button", { name: "Empty one folder actions" });
      await expect(trigger).toBeVisible();
      const name = page.locator("main").getByText("Empty one", { exact: true });

      const at: Record<string, { name: number; trigger: number }> = {};
      let table = 0;
      let scroller = { left: 0, right: 0 };
      for (const end of ["start", "end"] as const) {
        const g = await trigger.evaluate((el, to) => {
          const tbl = el.closest("table") as HTMLElement;
          let node: HTMLElement | null = tbl.parentElement;
          while (node && getComputedStyle(node).overflowX !== "auto") node = node.parentElement;
          if (!node) throw new Error("no overflow-x: auto ancestor");
          node.scrollLeft = to === "end" ? node.scrollWidth : 0;
          const r = node.getBoundingClientRect();
          return { table: tbl.offsetWidth, left: r.left, right: r.right };
        }, end);
        table = g.table;
        scroller = g;
        const nameBox = await name.first().boundingBox();
        const triggerBox = await trigger.boundingBox();
        if (!nameBox || !triggerBox) throw new Error("folder header not laid out");
        at[end] = { name: nameBox.x, trigger: triggerBox.x };
        console.log(
          `M|${width}|scroll-${end}|table=${table}|name x=${nameBox.x.toFixed(1)}|trigger x=${triggerBox.x.toFixed(1)}|scroller ${g.left.toFixed(1)}..${g.right.toFixed(1)}`,
        );
        expect
          .soft(nameBox.x, `folder name inside the scroller at scroll ${end}`)
          .toBeGreaterThanOrEqual(g.left - 0.5);
        expect
          .soft(triggerBox.x + triggerBox.width, `actions trigger inside at scroll ${end}`)
          .toBeLessThanOrEqual(g.right + 0.5);
      }
      expect
        .soft(at.end.name, "folder name does not move between scroll start and end")
        .toBeCloseTo(at.start.name, 0);
      expect
        .soft(at.end.trigger, "actions trigger does not move between scroll start and end")
        .toBeCloseTo(at.start.trigger, 0);
      expect.soft(table, "table keeps the 840 px foldered layout").toBeGreaterThanOrEqual(840);
      expect(scroller.right).toBeGreaterThan(scroller.left);
    });
  });
}
