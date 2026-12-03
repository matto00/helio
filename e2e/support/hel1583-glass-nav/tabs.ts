import { writeFileSync } from "node:fs";
import { expect, test } from "@playwright/test";
import { evidencePath } from "../evidencePath";
import { NAV, navGeometry, openAt, settleNav } from "./basics";

export function glassNavTabsTests(theme: "light" | "dark") {
  test("five tabs, the active label visible, exactly one current tab per route; Connectors via Data", async ({
    page,
    request,
  }) => {
    await openAt(page, request, 375, theme, `tabs${theme}`, "/home");
    await expect(page.locator(".bottom-nav__tab")).toHaveCount(5);
    await expect(page.locator(".user-menu__trigger")).toHaveCount(0);
    const names = await page
      .locator(".bottom-nav__tab")
      .evaluateAll((els) => els.map((e) => e.getAttribute("aria-label")));
    expect(names).toEqual(["Home", "Dashboards", "Data", "Pipelines", "Me"]);

    const expectations: [string, string][] = [
      ["/home", "Home"],
      ["/dashboards", "Dashboards"],
      ["/connectors", "Data"],
      ["/settings", "Me"],
    ];
    for (const [path, expected] of expectations) {
      await page.goto(path);
      await expect(page.locator(".bottom-nav")).toBeVisible();
      await settleNav(page);
      const geometry = await navGeometry(page);
      const current = geometry.tabs.filter((t) => t.current !== null);
      expect(
        current.map((t) => t.name),
        path,
      ).toEqual([expected]);
      for (const t of geometry.tabs) {
        if (t.name === expected) {
          expect(t.labelOpacity, `${path}: active label visible`).toBe(1);
          expect(t.label.width, `${path}: active label has width`).toBeGreaterThan(20);
        } else {
          expect(t.labelOpacity, `${path}: ${t.name} label hidden`).toBe(0);
          expect(t.label.width, `${path}: ${t.name} label collapsed`).toBe(0);
        }
      }
    }
    // Me is a menu button, so its current state is "true", never "page".
    await expect(
      page.locator(NAV).getByRole("button", { name: "Me", exact: true }),
    ).toHaveAttribute("aria-current", "true");

    // Connectors via Data: Data -> the Sources | Connectors sub-row -> Connectors; Data stays the one current tab.
    await page.goto("/dashboards");
    await page.getByRole("link", { name: "Data", exact: true }).click();
    await expect(page).toHaveURL(/\/sources$/);
    const row = page.getByRole("navigation", { name: "Data sections" });
    await expect(row).toBeVisible();
    await row.getByRole("link", { name: "Connectors" }).click();
    await expect(page).toHaveURL(/\/connectors$/);
    await expect(page.getByRole("link", { name: "Data", exact: true })).toHaveAttribute(
      "aria-current",
      "page",
    );
    await expect(row.getByRole("link", { name: "Connectors" })).toHaveAttribute(
      "aria-current",
      "page",
    );
  });

  for (const width of [320, 375, 768]) {
    test(`tap targets are at least 44px and do not overlap at ${width}px`, async ({
      page,
      request,
    }) => {
      await openAt(page, request, width, theme, `tap${width}${theme}`);
      for (const active of ["Dashboards", "Pipelines"]) {
        await page.getByRole("link", { name: active, exact: true }).click();
        await expect(page.getByRole("link", { name: active, exact: true })).toHaveAttribute(
          "aria-current",
          "page",
        );
        await settleNav(page);
        const g = await navGeometry(page);
        for (const t of g.tabs) {
          expect(t.tab.width, `${active} active: ${t.name} width`).toBeGreaterThanOrEqual(44 - 0.5);
          expect(t.tab.height, `${active} active: ${t.name} height`).toBeGreaterThanOrEqual(
            44 - 0.5,
          );
        }
        for (let i = 1; i < g.tabs.length; i += 1) {
          expect(
            g.tabs[i].tab.left,
            `${active} active: ${g.tabs[i].name} overlaps`,
          ).toBeGreaterThanOrEqual(g.tabs[i - 1].tab.right - 0.5);
        }
        // The painted hit really is the tab: the element at each tab's centre belongs to that tab.
        for (const t of g.tabs) {
          const owner = await page.evaluate(
            ([x, y]) =>
              document
                .elementFromPoint(x, y)
                ?.closest(".bottom-nav__tab")
                ?.getAttribute("aria-label") ?? null,
            [(t.tab.left + t.tab.right) / 2, (t.tab.top + t.tab.bottom) / 2],
          );
          expect(owner, `${active} active: centre of ${t.name}`).toBe(t.name);
        }
      }
    });
  }

  test("at 320px nothing crosses the capsule, the lozenge stays in its tab, and a long label truncates", async ({
    page,
    request,
  }) => {
    await openAt(page, request, 320, theme, `fit320${theme}`);
    const report: Record<string, unknown> = {};
    for (const active of ["Dashboards", "Pipelines"]) {
      await page.getByRole("link", { name: active, exact: true }).click();
      await expect(page.getByRole("link", { name: active, exact: true })).toHaveAttribute(
        "aria-current",
        "page",
      );
      await settleNav(page);
      const g = await navGeometry(page);
      for (const t of g.tabs) {
        expect(
          t.tab.left,
          `${active}: ${t.name} tab inside the capsule content box (left)`,
        ).toBeGreaterThanOrEqual(g.content.left - 0.5);
        expect(
          t.tab.right,
          `${active}: ${t.name} tab inside the capsule content box (right)`,
        ).toBeLessThanOrEqual(g.content.right + 0.5);
        expect(
          t.label.right,
          `${active}: ${t.name} label inside the capsule content box`,
        ).toBeLessThanOrEqual(g.content.right + 0.5);
        expect(
          t.lozenge.left,
          `${active}: ${t.name} lozenge inside its own tab (left)`,
        ).toBeGreaterThanOrEqual(t.tab.left - 0.5);
        expect(
          t.lozenge.right,
          `${active}: ${t.name} lozenge inside its own tab (right)`,
        ).toBeLessThanOrEqual(t.tab.right + 0.5);
      }
      const activeTab = g.tabs.find((t) => t.active)!;
      report[active] = {
        tabWidth: activeTab.tab.width,
        labelClientWidth: activeTab.labelClientWidth,
        labelScrollWidth: activeTab.labelScrollWidth,
        truncated: activeTab.labelScrollWidth > activeTab.labelClientWidth,
        contentWidth: g.content.right - g.content.left,
      };
      if (active === "Dashboards") {
        expect(
          activeTab.labelScrollWidth,
          "Dashboards label really truncates at 320px",
        ).toBeGreaterThan(activeTab.labelClientWidth);
      }
      await page.screenshot({
        path: evidencePath("HEL-1583", `glass-nav-320-${active.toLowerCase()}-${theme}.png`),
      });
    }
    writeFileSync(
      evidencePath("HEL-1583", `truncation-320-${theme}.json`),
      JSON.stringify(report, null, 2),
    );
    console.log(`HEL1583-TRUNCATION ${theme} ${JSON.stringify(report)}`);
  });
}
