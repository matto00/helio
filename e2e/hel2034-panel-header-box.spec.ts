import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  THEMES,
  controlBox,
  log,
  near,
  seedBranchPipeline,
  seedOutputDashboard,
  setTheme,
  shot,
  type ControlBox,
} from "./support/hel2034-spacing";

// HEL-2034 example 3: refresh, fullscreen, actions-menu trigger and drag handle of a panel header render as one
// identical box (size, radius, border widths and colours). At 768px or narrower the dashboard renders the phone card,
// which carries no header controls at all; if any are present they must still match.
const VIEWPORTS = [1280, 768] as const;

function controls(page: Page): Array<[string, Locator]> {
  return [
    ["refresh", page.locator(".panel-grid-card__refresh-btn")],
    ["fullscreen", page.locator(".panel-grid-card__fullscreen-btn")],
    ["menu", page.locator(".panel-grid-card__actions .actions-menu__trigger")],
    ["handle", page.locator(".panel-grid-card__handle")],
  ];
}

async function measure(page: Page, names: string[]): Promise<ControlBox[]> {
  const out: ControlBox[] = [];
  for (const [name, loc] of controls(page)) {
    if (names.includes(name) && (await loc.count()) > 0) out.push(await controlBox(loc, name));
  }
  return out;
}

function expectOneBox(boxes: ControlBox[], tag: string): void {
  const [first, ...rest] = boxes;
  for (const b of rest) {
    // Width and height are sub-pixel getBoundingClientRect values (24 vs 23.99998), so they use the shared tolerance.
    near(b.width, first.width, `${tag}: ${b.name} width vs ${first.name}`);
    near(b.height, first.height, `${tag}: ${b.name} height vs ${first.name}`);
    for (const key of ["radius", "borderWidths", "borderColors"] as const) {
      expect
        .soft(b[key], `${tag}: ${b.name} ${key} should equal ${first.name} ${key}`)
        .toEqual(first[key]);
    }
  }
}

test.describe("HEL-2034 panel header icon buttons", () => {
  test("the four header controls are one box in view, edit and phone width", async ({
    page,
    request,
  }) => {
    test.setTimeout(180_000);
    await registerAndLogin(page, request, { ...AUTH, label: "header", isolate: true });
    const seeded = await seedBranchPipeline(page);
    const dashboardId = await seedOutputDashboard(page, seeded.outputId);
    for (const theme of THEMES) {
      await page.goto("/sources");
      await setTheme(page, theme);
      for (const width of VIEWPORTS) {
        await page.setViewportSize({ width, height: 900 });
        await page.goto(`/dashboards/${dashboardId}`);
        await expect(page.getByRole("heading", { name: "hel2034 panel" })).toBeVisible();
        const tag = `${theme} ${width}`;
        if (width === 768) {
          const present = await page.locator(".panel-grid-card__actions").count();
          log(`${tag}|header controls present`, present);
          // The phone card renders no header controls; assert it so the scenario's premise fails loudly if a layout
          // ever shows them at 768px (then they must be measured as one box, below).
          expect(present).toBe(0);
          expectOneBox(await measure(page, ["refresh", "fullscreen", "menu", "handle"]), tag);
          continue;
        }
        // View mode: three controls (the handle is edit-only).
        const view = await measure(page, ["refresh", "fullscreen", "menu"]);
        log(`${tag}|view`, view);
        expect(view.map((b) => b.name)).toEqual(["refresh", "fullscreen", "menu"]);
        expectOneBox(view, `${tag} view`);
        await page.getByRole("button", { name: "Edit layout" }).click();
        await expect(page.locator(".panel-grid-card__handle")).toHaveCount(1);
        const edit = await measure(page, ["refresh", "fullscreen", "menu", "handle"]);
        log(`${tag}|edit`, edit);
        expect(edit.map((b) => b.name)).toEqual(["refresh", "fullscreen", "menu", "handle"]);
        expectOneBox(edit, `${tag} edit`);
        await shot(page, `3-panel-header-${theme}`);
      }
    }
  });
});
