import { expect, test, type Locator, type Page } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  CSRF,
  THEMES,
  controlBox,
  log,
  near,
  post,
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

/** The title's box, and its card's width: what the "Live" badge of a narrow card must not change (HEL-2258). */
async function titleBox(
  page: Page,
  dashboardId: string,
  badges: number,
): Promise<{ card: number; w: number; h: number }> {
  await page.goto(`/dashboards/${dashboardId}`);
  const title = page.getByRole("heading", { name: "Total viewers" });
  await expect(title).toBeVisible();
  // The badge arrives with the Output's metadata, after the title: measure only once it is there.
  await expect(page.locator(".panel-live-badge")).toHaveCount(badges);
  return title.evaluate((el) => {
    const r = el.getBoundingClientRect();
    const card = el.closest(".panel-grid-card")!.getBoundingClientRect();
    return { card: Math.round(card.width), w: Math.round(r.width), h: Math.round(r.height) };
  });
}

test.describe("HEL-2034 panel header icon buttons", () => {
  // A real browser: the fault is where the title and the badge are laid out.
  // The "Live" badge of a narrow card takes no room from the title.
  test("HEL-2258: narrow card title", { tag: "@layout" }, async ({ page, request }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "header-live", isolate: true });
    const seeded = await seedBranchPipeline(page);
    const dashboard = await post<{ id: string }>(page, "/api/dashboards", { name: "live narrow" });
    const panel = await post<{ id: string }>(page, "/api/panels", {
      dashboardId: dashboard.id,
      title: "Total viewers",
      type: "output",
      config: { outputId: seeded.outputId },
    });
    // One column of six at this width: a card of about 145 px.
    const item = { panelId: panel.id, x: 0, y: 0, w: 1, h: 5 };
    const layout = { lg: [item], md: [item], sm: [item], xs: [item] };
    const patched = await page.request.patch(`/api/dashboards/${dashboard.id}/update`, {
      data: { fields: ["layout"], dashboard: { layout } },
      headers: CSRF,
    });
    expect(patched.status(), await patched.text()).toBeLessThan(300);
    await page.setViewportSize({ width: 1280, height: 900 });

    const without = await titleBox(page, dashboard.id, 0);
    expect(without.card).toBeLessThan(220);
    // A 1-minute schedule shows the badge and is allowed on every tier.
    const scheduled = await page.request.put(`/api/pipelines/${seeded.pipelineId}/schedule`, {
      data: { kind: "interval", expression: "1m", timezone: "UTC", enabled: true },
      headers: CSRF,
    });
    expect(scheduled.status(), await scheduled.text()).toBeLessThan(300);
    const withBadge = await titleBox(page, dashboard.id, 1);
    await expect(page.locator(".panel-live-badge")).toHaveText("Live");
    log("live narrow title", { without, withBadge });
    expect(withBadge).toEqual(without);
    // The dot is drawn inside the card, left of the title.
    const dot = await page.locator(".panel-live-badge__text").evaluate((el) => {
      const chip = el.parentElement!.getBoundingClientRect();
      const card = el.closest(".panel-grid-card")!.getBoundingClientRect();
      return { left: chip.left - card.left, width: chip.width };
    });
    expect(dot.left).toBeGreaterThanOrEqual(0);
    expect(dot.width).toBeGreaterThan(0);
  });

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
