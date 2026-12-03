import { expect, test } from "@playwright/test";
import { isolateLivePage } from "./support/isolateLivePage";
import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  COLS,
  CSRF_HEADER,
  openAt,
  seedDashboard,
  settledRects,
  states,
  titles,
  windows,
  type Bp,
  type Item,
  type Layout,
  type Rect,
  type Seeded,
} from "./support/hel1023-breakpoint-layout-derivation";

// HEL-1288 — parallel mode, scoped to this file: every test registers its own user and seeds its
// own data (no shared user/dashboard, no beforeAll/afterAll), so tests are independently
// schedulable — they spread across the 2 workers and across `--shard` boundaries instead of
// forming one serial group.
test.describe.configure({ mode: "parallel" });

// HEL-1023 — a breakpoint with no usable saved layout must be derived/repaired AT RENDER so panels
// never overlap or leave the container, while a valid authored layout renders exactly as saved and
// a mere view never persists anything. Real browser, real RGL, geometry read from the rendered
// `.react-grid-item` rects (never the store). Mixed kinds: markdown, image, chart (output panel
// bound to a pipeline chart output), text, divider.
//
// Container width, not window width, picks the breakpoint: container = window - 352 with the rail and
// the default-width context list open (56 + 248 + 48 of page padding), window - 24 at the phone shell (HEL-1583: 12px `.panel-list` inset per side).
// Windows used: 1900 (lg), 1500 (md), 1200 (sm), 1120 (container exactly 768 = sm), 400 (phone stack).

const GRID_MARGIN = 12; // HEL-1576: the desktop grid gutter is `--space-3` (12px)
const ROW_HEIGHT = 52;

function expectedRect(item: Item, container: Rect, cols: number): Rect {
  const colW = (container.w - GRID_MARGIN * (cols - 1)) / cols;
  return {
    title: item.panelId,
    x: container.x + item.x * (colW + GRID_MARGIN),
    y: container.y + item.y * (ROW_HEIGHT + GRID_MARGIN),
    w: item.w * colW + (item.w - 1) * GRID_MARGIN,
    h: item.h * ROW_HEIGHT + (item.h - 1) * GRID_MARGIN,
  };
}

test.describe("HEL-1023 derive/repair the breakpoint layout at render", () => {
  test.setTimeout(240_000);

  let seeded: Seeded;
  let layouts: Record<string, Layout>;

  test.beforeEach(async ({ page, request }) => {
    const { email } = await registerAndLogin(page, request, AUTH);
    // Logged per registration (was an `afterAll` summary, which would forbid parallel mode).
    console.log(`[HEL-1023 e2e] throwaway user registered: ${email}`);
    // HEL-1300: seeding below must not race the live post-login `/home` (its mount fetches and the
    // owner layout repair); the first app load is then openAt's goto.
    await isolateLivePage(page);
    seeded = await seedDashboard(request);
    layouts = states(seeded.ids);
  });

  test.afterEach(async ({ request }) => {
    // Exact id only; panels cascade with their dashboard.
    // Retry on 429 so a rate-limited cleanup never leaks the dashboard.
    for (let attempt = 0; attempt < 6; attempt++) {
      const res = await request.delete(`/api/dashboards/${seeded.dashboardId}`, {
        headers: CSRF_HEADER,
      });
      if (res.status() !== 429) return;
      await new Promise((r) => setTimeout(r, 11_000));
    }
  });

  test("V_valid_with_gaps: a valid authored layout renders exactly as saved at every breakpoint", async ({
    page,
    request,
  }) => {
    const layout = layouts.V_valid_with_gaps;
    const patch = await request.patch(`/api/dashboards/${seeded.dashboardId}/update`, {
      data: { fields: ["layout"], dashboard: { layout } },
      headers: CSRF_HEADER,
    });
    expect(patch.status()).toBe(200);
    const layoutPatches: string[] = [];
    page.on("request", (r) => {
      if (r.method() === "PATCH" && r.url().includes(`/api/dashboards/${seeded.dashboardId}/`))
        layoutPatches.push(r.url());
    });
    const titleById = Object.fromEntries(
      Object.values(seeded.ids).map((id, i) => [id, titles[i]]),
    ) as Record<string, string>;
    for (const theme of ["light", "dark"] as const) {
      for (const win of windows.filter((w) => w.bp !== "stack")) {
        await openAt(page, seeded.dashboardId, win.width, theme);
        const { rects, container } = await settledRects(page, 8, win.container);
        const bp = win.bp as Bp;
        for (const item of layout[bp]) {
          const want = expectedRect(item, container!, COLS[bp]);
          const got = rects.find((r) => r.title === titleById[item.panelId])!;
          const label = `V ${theme} @${win.width} (${bp}) ${got.title}`;
          expect(Math.abs(got.x - want.x), `${label} x`).toBeLessThan(2);
          expect(Math.abs(got.y - want.y), `${label} y`).toBeLessThan(2);
          expect(Math.abs(got.w - want.w), `${label} w`).toBeLessThan(2);
          expect(Math.abs(got.h - want.h), `${label} h`).toBeLessThan(2);
        }
      }
    }
    expect(layoutPatches).toHaveLength(0);
  });
});
