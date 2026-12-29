import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { cells } from "./support/nightly";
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

const readingOrder = titles;

function overlaps(a: Rect, b: Rect): boolean {
  const ox = Math.min(a.x + a.w, b.x + b.w) - Math.max(a.x, b.x);
  const oy = Math.min(a.y + a.h, b.y + b.h) - Math.max(a.y, b.y);
  return ox > 2 && oy > 2;
}

function rectsCollide(a: Item, b: Item): boolean {
  return a.x < b.x + b.w && a.x + a.w > b.x && a.y < b.y + b.h && a.y + a.h > b.y;
}

/** Same validity contract as the app (in bounds, no overlap), for asserting a fixture is really bad. */
function isLayoutValid(items: Item[], cols: number): boolean {
  const inBounds = items.every(
    (i) => i.x >= 0 && i.y >= 0 && i.w >= 1 && i.h >= 1 && i.x + i.w <= cols,
  );
  for (let a = 0; a < items.length; a++)
    for (let b = a + 1; b < items.length; b++) if (rectsCollide(items[a], items[b])) return false;
  return inBounds;
}

/** The API refuses to store an overlapping/out-of-bounds layout, so a stored-bad one is injected into
 * the dashboards list response the browser receives. Register BEFORE navigating. */
async function injectStoredLayout(page: Page, dashboardId: string, layout: Layout) {
  const injections = { count: 0 };
  await page.route(
    (url) => url.pathname === "/api/dashboards",
    async (route) => {
      const response = await route.fetch();
      const body = (await response.json()) as { items: { id: string; layout: Layout }[] };
      for (const d of body.items) {
        if (d.id === dashboardId) {
          d.layout = layout;
          injections.count++;
        }
      }
      await route.fulfill({ response, json: body });
    },
  );
  return injections;
}

/** HEL-1233 (widened by HEL-1260 to incomplete breakpoints): the signed-in owner of a stored-bad or
 * incomplete dashboard sends a one-time repair POST on open. Here the
 * stored-bad layout exists only in the response the browser receives (the server holds a valid one), so
 * the server correctly answers that POST with a no-op carrying ITS layout, and the client adopts it,
 * replacing the injected layout this suite exists to render. Stubbing the POST with a 409 (a documented
 * "layout changed, not applied" response the client logs and ignores) keeps the repair path inert so
 * what is asserted stays the HEL-1023 render-time repair of a layout the server never stored.
 * The owner repair itself is covered by the HEL-1233 jest, route and seam specs. */
async function stubOwnerRepair(page: Page) {
  const calls = { count: 0 };
  await page.route(
    (url) => /\/api\/dashboards\/[^/]+\/layout\/repair$/.test(url.pathname),
    async (route) => {
      calls.count++;
      await route.fulfill({
        status: 409,
        json: { message: "Dashboard layout changed; repair not applied" },
      });
    },
  );
  return calls;
}

// Request volume matters: the default backend rate-limits one user to 120 /api requests per 60s and a
// 429 on /api/auth/me logs the page out. So a state is loaded ONCE and the window is then
// resized with setViewportSize (the grid re-measures and re-layouts live) instead of a goto per width.

test.describe("HEL-1023 derive/repair the breakpoint layout at render", () => {
  test.setTimeout(240_000);

  let seeded: Seeded;
  let layouts: Record<string, Layout>;

  test.beforeEach(async ({ page, request }) => {
    // HEL-1300: `isolate` so no live app page races the seeding below; the first app load is openAt's goto.
    const { email } = await registerAndLogin(page, request, { ...AUTH, isolate: true });
    // Logged per registration (was an `afterAll` summary, which would forbid parallel mode).
    console.log(`[HEL-1023 e2e] throwaway user registered: ${email}`);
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

  // A and B are valid layouts (unauthored/partial breakpoints), so they are saved through the API.
  // C and D are STORED-BAD (out-of-bounds / overlapping): the server now rejects writing them
  // (HEL-1071), so they are injected at the HTTP boundary instead (see injectStoredLayout).
  const invalidStates = ["A_lg_only", "B_partial", "C_lg_coords_everywhere", "D_md_overlap"];
  const injectedStates = new Set(["C_lg_coords_everywhere", "D_md_overlap"]);

  for (const state of invalidStates) {
    test(
      `${state}: no overlap, inside the container, no PATCH on view, at every width`,
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        let injections: { count: number } | null = null;
        if (injectedStates.has(state)) {
          // Save a VALID lg through the API, then substitute the stored-bad layout in the dashboards
          // response the browser receives.
          const seed = await request.patch(`/api/dashboards/${seeded.dashboardId}/update`, {
            data: { fields: ["layout"], dashboard: { layout: { lg: layouts[state].lg } } },
            headers: CSRF_HEADER,
          });
          expect(seed.status()).toBe(200);
          // The intercept must bite: the injected layout is genuinely invalid at some breakpoint.
          expect(
            (Object.keys(COLS) as Bp[]).some((bp) => !isLayoutValid(layouts[state][bp], COLS[bp])),
            `${state} fixture must be stored-bad`,
          ).toBe(true);
          injections = await injectStoredLayout(page, seeded.dashboardId, layouts[state]);
          await stubOwnerRepair(page);
        } else {
          const patch = await request.patch(`/api/dashboards/${seeded.dashboardId}/update`, {
            data: { fields: ["layout"], dashboard: { layout: layouts[state] } },
            headers: CSRF_HEADER,
          });
          expect(patch.status()).toBe(200);
          // HEL-1260: A and B are valid but INCOMPLETE (empty / partial breakpoints), which the owner
          // repair now also writes on open; keep it inert so the render-time derivation is what is asserted.
          await stubOwnerRepair(page);
        }
        const layoutPatches: string[] = [];
        page.on("request", (r) => {
          if (r.method() === "PATCH" && r.url().includes(`/api/dashboards/${seeded.dashboardId}/`))
            layoutPatches.push(r.url());
        });
        // One theme: overlap, containment and requests only.
        // sweep: the other theme runs nightly
        for (const theme of cells(["light"], ["dark"])) {
          for (const win of windows) {
            await openAt(page, seeded.dashboardId, win.width, theme);
            const { rects, container } = await settledRects(page, 8, win.container);
            const label = `${state} ${theme} @${win.width} (${win.bp})`;
            expect(container, label).not.toBeNull();
            expect(Math.round(container!.w), `${label} container`).toBe(win.container);
            if (win.bp === "stack") {
              // Phone stack: one column, no horizontal page overflow, reading order of lg
              // (P1..P8) preserved by the derived xs.
              expect(
                rects.map((r) => r.title),
                label,
              ).toEqual(readingOrder);
              expect(
                await page.evaluate(
                  () => document.documentElement.scrollWidth <= window.innerWidth,
                ),
                label,
              ).toBe(true);
            } else {
              for (const r of rects) {
                expect(r.x, `${label} ${r.title} left`).toBeGreaterThanOrEqual(container!.x - 2);
                expect(r.x + r.w, `${label} ${r.title} right`).toBeLessThanOrEqual(
                  container!.x + container!.w + 2,
                );
              }
              for (let a = 0; a < rects.length; a++)
                for (let b = a + 1; b < rects.length; b++)
                  expect(
                    overlaps(rects[a], rects[b]),
                    `${label} ${rects[a].title}/${rects[b].title}`,
                  ).toBe(false);
              // No dead vertical band: a derived/repaired layout is compacted, so consecutive rows
              // are separated by at most the grid margin, never a cascade-bumped hole.
              let bottom = Math.min(...rects.map((r) => r.y));
              for (const r of [...rects].sort((a, b) => a.y - b.y)) {
                expect(r.y - bottom, `${label} dead band above ${r.title}`).toBeLessThanOrEqual(40);
                bottom = Math.max(bottom, r.y + r.h);
              }
              // Reading order (y, then x) of the lg source is preserved when it is the source.
              if (state !== "D_md_overlap") {
                const order = [...rects]
                  .sort((a, b) => Math.round(a.y) - Math.round(b.y) || a.x - b.x)
                  .map((r) => r.title);
                expect(order, `${label} reading order`).toEqual(readingOrder);
              }
            }
            // Viewing (and resizing across breakpoints) never persists and never raises the dirty UI.
            await expect(page.getByText("Unsaved changes")).toHaveCount(0);
            await expect(page.getByRole("button", { name: "Save now" })).toHaveCount(0);
          }
        }
        expect(layoutPatches).toHaveLength(0);
        if (injections)
          expect(injections.count, `${state} injected layout was served`).toBeGreaterThan(0);
      },
    );
  }
});
