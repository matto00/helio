import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { evidencePath } from "../evidencePath";
import { navGeometry, openAt, settleNav } from "./basics";
import {
  BACKDROPS,
  type ContrastRow,
  FLOORS,
  grabNav,
  inkContrast,
  ringContrast,
  setBackdrop,
} from "./contrast";

export function glassNavIconTests(theme: "light" | "dark") {
  test("the icon box and its vertical position do not change on activation", async ({
    page,
    request,
  }) => {
    await openAt(page, request, 375, theme, `icon${theme}`);
    const iconOf = async (name: string) =>
      (await navGeometry(page)).tabs.find((t) => t.name === name)!.icon;
    const before = await iconOf("Pipelines");
    const tabBefore = (await navGeometry(page)).tabs.find((t) => t.name === "Pipelines")!.tab;
    await page.getByRole("link", { name: "Pipelines", exact: true }).click();
    await expect(page.getByRole("link", { name: "Pipelines", exact: true })).toHaveAttribute(
      "aria-current",
      "page",
    );
    await settleNav(page);
    const after = await iconOf("Pipelines");
    const tabAfter = (await navGeometry(page)).tabs.find((t) => t.name === "Pipelines")!.tab;
    expect(after.width).toBe(before.width);
    expect(after.height).toBe(before.height);
    expect(Math.abs(after.top - before.top)).toBeLessThanOrEqual(0.5);
    expect(Math.abs(tabAfter.top - tabBefore.top)).toBeLessThanOrEqual(0.5);
  });

  for (const width of [430, 768]) {
    test(`the active pill is content-sized and tabs are evenly spaced at ${width}px`, async ({
      page,
      request,
    }) => {
      await openAt(page, request, width, theme, `size${width}${theme}`);
      const g = await navGeometry(page);
      const active = g.tabs.find((t) => t.active)!;
      const contentWidth = g.content.right - g.content.left;
      expect(active.tab.width, "active tab is not the bar's leftover width").toBeLessThan(
        contentWidth / 2,
      );
      expect(active.lozenge.width).toBeLessThanOrEqual(active.tab.width + 0.5);
      const gaps = [g.tabs[0].tab.left - g.content.left];
      for (let i = 1; i < g.tabs.length; i += 1)
        gaps.push(g.tabs[i].tab.left - g.tabs[i - 1].tab.right);
      gaps.push(g.content.right - g.tabs[g.tabs.length - 1].tab.right);
      const spread = Math.max(...gaps) - Math.min(...gaps);
      console.log(
        `HEL1583-SPACING ${width} ${theme} gaps=${JSON.stringify(gaps.map((x) => Math.round(x * 10) / 10))}`,
      );
      expect(spread, `gaps ${JSON.stringify(gaps)}`).toBeLessThanOrEqual(1.5);
    });
  }
}

export function glassNavContrastTests(theme: "light" | "dark") {
  // The owner's opaque-pill-text-ring ruling: edge >= 3:1 (the ring), label >= 4.5:1, glyphs >= 3:1, measured from
  // rendered pixels over every backdrop the spec names. A shortfall is REPORTED with its numbers (the console line and
  // the JSON evidence), never papered over by changing the treatment.
  for (const width of [320, 375, 768]) {
    test(`active pill contrast from rendered pixels at ${width}px over every backdrop`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await openAt(page, request, width, theme, `ctr${width}${theme}`);
      const rows: ContrastRow[] = [];
      const activeTabs = width === 320 ? ["Dashboards", "Pipelines"] : ["Dashboards"];
      for (const activeName of activeTabs) {
        await page.getByRole("link", { name: activeName, exact: true }).click();
        await expect(page.getByRole("link", { name: activeName, exact: true })).toHaveAttribute(
          "aria-current",
          "page",
        );
        await settleNav(page);
        for (const backdrop of BACKDROPS) {
          await setBackdrop(page, backdrop);
          const g = await navGeometry(page);
          const grab = await grabNav(page);
          const activeTab = g.tabs.find((t) => t.active)!;
          const ring = ringContrast(grab, activeTab.lozenge);
          const inactive = g.tabs.filter((t) => !t.active).map((t) => inkContrast(grab, t.icon));
          rows.push({
            backdrop,
            active: activeName,
            edgeTop: Math.round(ring.top * 100) / 100,
            edgeBottom: Math.round(ring.bottom * 100) / 100,
            label: Math.round(inkContrast(grab, activeTab.label) * 100) / 100,
            activeGlyph: Math.round(inkContrast(grab, activeTab.icon) * 100) / 100,
            minInactiveGlyph: Math.round(Math.min(...inactive) * 100) / 100,
          });
          if (backdrop === "default" || backdrop === "photo") {
            await page.screenshot({
              path: evidencePath(
                "HEL-1583",
                `glass-nav-${width}-${activeName.toLowerCase()}-${backdrop}-${theme}.png`,
              ),
            });
          }
        }
        await setBackdrop(page, "default");
      }
      writeFileSync(
        evidencePath("HEL-1583", `contrast-${width}-${theme}.json`),
        JSON.stringify(rows, null, 2),
      );
      console.log(`HEL1583-CONTRAST ${width} ${theme} ${JSON.stringify(rows)}`);
      for (const row of rows) {
        const where = `${width}px ${theme} ${row.active}/${row.backdrop}`;
        expect(
          Math.min(row.edgeTop, row.edgeBottom),
          `${where}: ring edge >= 3:1`,
        ).toBeGreaterThanOrEqual(FLOORS.edge);
        expect(row.label, `${where}: label >= 4.5:1`).toBeGreaterThanOrEqual(FLOORS.label);
        expect(row.activeGlyph, `${where}: active glyph >= 3:1`).toBeGreaterThanOrEqual(
          FLOORS.glyph,
        );
        expect(row.minInactiveGlyph, `${where}: inactive glyphs >= 3:1`).toBeGreaterThanOrEqual(
          FLOORS.glyph,
        );
      }
    });
  }
}
