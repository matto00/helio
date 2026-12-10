import { expect, test, type Locator, type Page } from "@playwright/test";
import { isolateLivePage } from "./support/isolateLivePage";
import { waitForSettingsAuditTable } from "./support/settingsReady";

import {
  assertHiddenAtWidth,
  bisectHitExtent,
  measureBox,
  sweepSurface,
} from "./support/touchTargetProbe";
import { registerAndLogin } from "./support/auth";
import { assertTypeStyleActive, seedTypeStyle, type TypeStyle } from "./support/typeStyle";

// HEL-1288 — parallel mode, scoped to this file: every test registers its own user and seeds its
// own data (no shared user/dashboard, no beforeAll/afterAll), so tests are independently
// schedulable — they spread across the 2 workers and across `--shard` boundaries instead of
// forming one serial group.
test.describe.configure({ mode: "parallel" });

// HEL-813 — steady-state CI guard for the DESIGN.md 44px mobile touch-
// target floor. Measures RENDERED geometry (`getBoundingClientRect()`) at
// runtime, at 430px and 768px, across the six surfaces enumerated in
// design.md D3. Deliberately NOT built on the `frontend/src/shared/ui/
// *.css.test.ts` text-matching precedent — see ticket.md's "why the
// obvious implementation is a trap". Mirrors `e2e/hel773-*.spec.ts`'s
// register-and-login pattern.
//
// Out of scope (design.md D3, named explicitly, not silently omitted):
// desktop-only surfaces/breakpoints (auth --control-lg, dashboard-builder
// desktop chrome), third-party chart-library internals, and any surface
// unreachable without pre-populated data on a fresh seeded account.

const CSRF_HEADER = "X-Helio-Requested-With";
const WIDTHS = [430, 768] as const;
// HEL-1572 (owner ruling Q2): Mono renders the WHOLE UI in JetBrains Mono, whose wider metrics are the risk to the
// floor, so every surface runs under the default style AND Mono. Each Mono test saves the style server-side and
// asserts it is really on (see support/typeStyle.ts) before measuring.
const STYLES: readonly TypeStyle[] = ["sans", "mono"];

const AUTH = { prefix: "hel813", displayName: "HEL-813", domain: "example.com" } as const;

/** Mirrors hel773's `openSheet` — opens the mobile nav sheet and waits for
 *  the entrance animation to settle before returning, so callers measure
 *  RESTING geometry. */
async function openSheet(page: Page, triggerNameRe: RegExp) {
  await page.getByRole("button", { name: triggerNameRe }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.waitForTimeout(400);
  return page.getByRole("dialog");
}

/** Bisects the real hit extent on BOTH axes for every visible match of an
 *  expander-based control, and asserts the painted box is genuinely compact.
 *
 *  Controls that meet the floor via a `::after` hit expander cannot be
 *  verified by `sweepSurface`, which measures `getBoundingClientRect()` and
 *  would see their (correct) sub-44px painted box as a violation. The box
 *  assertion here is the other half of the contract: it fails if a control
 *  silently regresses BACK to an inflated box, so the two mechanisms stay
 *  distinguishable rather than one quietly becoming the other. */
async function assertExpanderFloor(page: Page, locator: Locator): Promise<void> {
  const count = await locator.count();
  expect(count, "expander-based control must render at least one match").toBeGreaterThan(0);
  let checked = 0;
  for (let i = 0; i < count; i++) {
    const el = locator.nth(i);
    if (!(await el.isVisible())) continue;
    await bisectHitExtent(page, el, "x", 0.25);
    await bisectHitExtent(page, el, "y", 0.25);
    const box = await measureBox(el);
    expect(
      box.height,
      "expander-based control must keep its compact painted box (not re-inflate to 44px)",
    ).toBeLessThan(44);
    checked += 1;
  }
  expect(checked, "at least one visible expander-based control must be measured").toBeGreaterThan(
    0,
  );
}

test.describe("HEL-813 mobile touch-target floor guard", () => {
  for (const style of STYLES)
    for (const width of WIDTHS) {
      test.describe(`at ${width}px [${style}]`, () => {
        // Surface 1 — mobile nav sheet / command bar (design.md D3 item 1).
        // Painted icon buttons (`.app-command-bar .ui-icon-btn`) and the
        // avatar trigger (`.user-menu__trigger`) reach the floor via a sized
        // `::after` hit expander rather than growing the box (HEL-772/777),
        // so they're verified via `elementFromPoint` bisection, not
        // `getBoundingClientRect`/`getComputedStyle`. The sheet's own rows
        // are swept for a real, non-zero visible-floored match.
        test("surface 1: mobile nav sheet / command bar", async ({ page, request }) => {
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `nav-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          // HEL-1300: seeding below must not race the live post-login `/home`.
          await isolateLivePage(page);
          const dashboardRes = await page.request.post("/api/dashboards", {
            data: { name: "HEL-813 Nav" },
            headers: { [CSRF_HEADER]: "1" },
          });
          expect(dashboardRes.status()).toBe(201);
          await page.goto("/dashboards");
          await assertTypeStyleActive(page, style);

          // ::after-expander bisection — command bar "Open assistant" icon
          // button (DESIGN.md Control-metrics / HEL-772/777), and the
          // bottom nav's Me tab, which replaced the phone header's avatar
          // trigger (HEL-1583) and keeps a real 44px tab box.
          // HEL-2032: the dashboard view's bar has no assistant button; it is on every other route (Home here).
          await expect(page.getByRole("button", { name: "Open assistant" })).toHaveCount(0);
          await page.goto("/home");
          const assistantBtn = page.getByRole("button", { name: "Open assistant" });
          await bisectHitExtent(page, assistantBtn, "x", 0.25);
          await bisectHitExtent(page, assistantBtn, "y", 0.25);
          await page.goto("/dashboards");

          await expect(page.locator(".user-menu__trigger")).toHaveCount(0);
          const meTab = page.getByRole("navigation", { name: "Primary" }).getByRole("button", {
            name: "Me",
          });
          await bisectHitExtent(page, meTab, "x", 0.25);
          await bisectHitExtent(page, meTab, "y", 0.25);

          // Sheet rows — real, non-zero visible-floored match for the surface.
          const dialog = await openSheet(page, /Switch dashboards/i);
          // The sheet's ROWS keep a real 44px box — a full-height row is the
          // phone idiom — so they remain the surface's box-floored match.
          await sweepSurface(page, {
            selectors: [".mobile-nav-sheet__item"],
            scope: dialog,
          });
          // The create action is a compact painted button and moved to the
          // expander mechanism, so it is verified by hit extent.
          await assertExpanderFloor(page, dialog.locator(".mobile-nav-sheet__create-action"));
        });

        // Surface 2 (design.md D3 item 2) + Requirement D4 discriminator, in
        // one flow: the Preferences "Default series colors" section renders
        // a native `input[type="color"]` swatch (DESIGN.md's own named
        // exemption) directly beside a floored `.ui-icon-btn` ("Remove
        // series color") in the same row — proving the guard distinguishes
        // floored from intentionally-unfloored controls, not just that it
        // blanket-flags every small control.
        test("surface 2 + D4 discriminator: settings preferences color swatch row", async ({
          page,
          request,
        }) => {
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `settings-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          await page.goto("/settings");
          await assertTypeStyleActive(page, style);
          await waitForSettingsAuditTable(page);
          await page.getByRole("button", { name: "Add color" }).click();

          // `.ui-icon-btn` moved to the expander mechanism app-wide, so this
          // row no longer has a box-floored control and `sweepSurface` (which
          // measures the painted box) cannot express it. The D4 discriminator
          // is preserved and in fact sharpened: the icon button must clear the
          // floor by HIT EXTENT while keeping a compact box, and the swatch
          // beside it must clear neither — so "floored" and "intentionally
          // unfloored" stay distinguishable, which is this surface's whole job.
          await assertExpanderFloor(
            page,
            page.locator(".preferences-editor__swatch-row .ui-icon-btn"),
          );

          const swatch = page
            .locator('.preferences-editor__swatch-row input[type="color"]')
            .first();
          const swatchBox = await measureBox(swatch);
          expect(swatchBox.visible).toBe(true);
          expect(swatchBox.width).toBeLessThan(44);
          expect(swatchBox.height).toBeLessThan(44);
        });

        // Surface 3 (design.md D3 item 3) — toast dismiss control (HEL-535).
        // Fires a real toast via the Personal access tokens "Copy" action.
        test("surface 3: toast dismiss control", async ({ page, request, context }) => {
          await context.grantPermissions(["clipboard-read", "clipboard-write"]);
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `toast-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          await page.goto("/settings");
          await assertTypeStyleActive(page, style);
          await waitForSettingsAuditTable(page);

          await page.fill("#api-token-name", "HEL-813 token");
          await page.getByRole("button", { name: "Create token" }).click();
          await page.getByRole("button", { name: "Copy" }).click();
          await expect(page.locator(".toast")).toBeVisible();

          await sweepSurface(page, { selectors: [".toast__close"] });
        });

        // Surface 4 (design.md D3 item 4) — empty-state CTA (Modal/EmptyState
        // shared chrome, HEL-319/548). A fresh account has zero data sources.
        test("surface 4: empty-state CTA", async ({ page, request }) => {
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `emptystate-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          await page.goto("/sources");
          await assertTypeStyleActive(page, style);
          // Scoped to the main content region — `.ui-empty-state__cta` is NOT
          // unique to it: the desktop `SidebarItemList` renders the identical
          // class in its own (CSS-`display:none`-but-still-mounted at phone
          // width) empty state, appearing earlier in DOM order (same
          // ambiguity e2e/hel773-*.spec.ts's root-cause note documents).
          const main = page.locator("#app-main-content");
          await expect(main.locator(".ui-empty-state__cta")).toBeVisible();

          await sweepSurface(page, { selectors: [".ui-empty-state__cta"], scope: main });
        });

        // Surface 5 (design.md D3 item 5) — ui-select (HEL-314), reached via
        // the "Create pipeline" modal's data-source `Select` once at least
        // one data source exists. (The dashboard-switcher's own
        // `.actions-menu__trigger` kebab lives in the context list (desktop-
        // only, `display: none` below 768px) and PanelCard's collapses to a
        // title-only `.mobile-panel-stack__header` at phone widths with no
        // kebab at all — neither is phone-reachable, so `ui-select` is this
        // surface's real candidate.)
        //
        // Swept on BOTH the trigger (`.ui-select__trigger`) and the OPEN
        // OPTION LIST (`.ui-select__option`) — the trigger's `getComputedStyle`
        // reports exactly `height: 44px`, but its actual rendered
        // `getBoundingClientRect()` height reliably measures a hair under
        // 44px. HEL-818 investigated this gap (originally left as a
        // follow-up rather than fixed inline here) and settled it with
        // evidence rather than assuming either outcome:
        //
        // - The box model itself is clean: `border-box` sizing, a 1px border,
        //   zero padding, no `calc()`, `line-height: 19.6px` well inside the
        //   content box, and `getComputedStyle` correctly reports
        //   `min-height: 44px` on the element itself. Dumping the full
        //   ancestor chain (`.ui-select` up through the Create Pipeline
        //   modal's nested flex containers) showed the SAME "round computed
        //   style vs. fractional rendered rect" pattern on every ancestor —
        //   this is Chromium distributing fractional pixels across a chain of
        //   nested flex containers, not a `.ui-select__trigger`-specific CSS
        //   defect.
        // - It is, however, the SAME mechanism class HEL-935 already
        //   documented for `.ui-select__option` (ambient sub-pixel rendering,
        //   not HEL-897's unrelated probe-race `extent 0`) — just a larger
        //   and far more consistent magnitude, because the trigger sits
        //   inside a deeper nested-flex ancestor chain (a modal form) than the
        //   option list (a simpler popover). A 120-sample re-measurement (60
        //   repeats each at 430px/768px) never hit exactly `44`, with a worst
        //   gap of `0.6600341796875px` — larger than HEL-935's original
        //   `0.5`-epsilon covered. `RENDERED_BOX_EPSILON_PX` was recalibrated
        //   to `0.75` off that evidence (see its doc comment in
        //   `touchTargetProbe.ts` for the full trail) rather than left
        //   uncovered or "fixed" with a CSS change that would not address a
        //   real defect (there isn't one in the component's own CSS).
        test("surface 5: ui-select trigger + option list", async ({ page, request }) => {
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `uiselect-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          // HEL-1300: seeding below must not race the live post-login `/home`.
          await isolateLivePage(page);
          const sourceRes = await page.request.post("/api/data-sources", {
            data: {
              name: "HEL-813 Source",
              type: "static",
              columns: [{ name: "a", type: "string" }],
              rows: [["x"]],
            },
            headers: { [CSRF_HEADER]: "1" },
          });
          expect(sourceRes.status()).toBe(201);
          await page.goto("/pipelines");
          await assertTypeStyleActive(page, style);
          await page.getByRole("button", { name: "New pipeline" }).click();
          const dialog = page.getByRole("dialog");
          await expect(dialog).toBeVisible();

          await sweepSurface(page, { selectors: [".ui-select__trigger"], scope: dialog });

          await dialog.locator(".ui-select__trigger").click();
          await expect(dialog.locator(".ui-select__option").first()).toBeVisible();

          await sweepSurface(page, { selectors: [".ui-select__option"], scope: dialog });
        });

        // Surface 6 (design.md D3 item 6) — panel-list zoom controls (HEL-781)
        // and the dashboard-actions trigger. The zoom widget is genuinely
        // hidden (not merely small) at 430px, so at that width the surface's
        // real measured control is the command bar's "Dashboard actions"
        // kebab — which is where "Add panel" moved when the panel-list header
        // bar (count pill + `.panel-list__add`) was removed. That button no
        // longer exists, so it cannot be the surface's anchor any more.
        test("surface 6: panel-list zoom + dashboard-actions controls", async ({
          page,
          request,
        }) => {
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `panellist-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          // HEL-1300: seeding below must not race the live post-login `/home`.
          await isolateLivePage(page);
          const dashboardRes = await page.request.post("/api/dashboards", {
            data: { name: "HEL-813 PanelList" },
            headers: { [CSRF_HEADER]: "1" },
          });
          expect(dashboardRes.status()).toBe(201);
          await page.goto("/dashboards");
          await assertTypeStyleActive(page, style);
          await expect(page.getByRole("heading", { name: /HEL-813 PanelList/ })).toBeVisible();

          // HEL-1583 D2: the zoom widget is not rendered on the whole phone shell.
          await assertHiddenAtWidth(page.locator(".panel-list__zoom-widget"));

          await assertExpanderFloor(page, page.locator(".app-command-bar .actions-menu__trigger"));
        });

        // Surface 7 (HEL-824 design.md Decision 5) — the Connectors page: the
        // empty-state CTA on a fresh account, then the create modal's controls
        // once open, then list-row actions (test/edit/delete) once a connector
        // exists.
        test("surface 7: Connectors page", async ({ page, request }) => {
          await page.setViewportSize({ width, height: 900 });
          await registerAndLogin(page, request, { ...AUTH, label: `connectors-${width}-${style}` });
          await seedTypeStyle(page.request, style);
          await page.goto("/connectors");
          await assertTypeStyleActive(page, style);

          const main = page.locator("#app-main-content");
          await expect(main.locator(".ui-empty-state__cta")).toBeVisible();
          await sweepSurface(page, { selectors: [".ui-empty-state__cta"], scope: main });

          await main.locator(".ui-empty-state__cta").click();
          const createDialog = page.getByRole("dialog", { name: "Add connector" });
          await expect(createDialog).toBeVisible();
          // Settle wait — mirrors surface 5's own intervening action before its first
          // sweep. `Modal.css`'s entrance animation (`ui-modal-in`, `--transition-slow`
          // = 0.28s) starts at `scale(0.985)`; sweeping immediately after `toBeVisible()`
          // catches the dialog mid-animation (44 * 0.985 = 43.34, under the 44px floor)
          // even though the buttons are genuinely 44px once settled. Wait past
          // `--transition-slow` before measuring rendered geometry.
          await page.waitForTimeout(400);
          await assertExpanderFloor(page, createDialog.locator(".connectors-page__btn"));

          await createDialog.locator("#create-connector-name").fill("HEL-813 Connector");
          await createDialog
            .locator("#create-connector-base-url")
            .fill("https://api.hel813.example.com");
          await createDialog.getByRole("button", { name: "Create connector" }).click();
          await expect(createDialog).toBeHidden();
          // Scoped to the list row, not a bare page-wide text match — the success
          // toast ALSO renders "HEL-813 Connector" text (twice: the visually-hidden
          // live-region echo plus the visible toast), which a page.getByText() would
          // ambiguously resolve to 3 elements.
          await expect(
            main.locator(".connectors-page__name-cell", { hasText: "HEL-813 Connector" }),
          ).toBeVisible();

          // HEL-1022: the row's own actions were condensed into an `ActionsMenu`,
          // and below 1100px "Test connection" folds into that menu too — so at
          // BOTH widths this suite runs (430/768) a row contains no
          // `.connectors-page__btn` at all. Probing only that class still passes,
          // but it resolves to the toolbar's "Add connector" button and silently
          // stops covering the row-level control this surface exists to guard
          // (verified: 0 matches under `tbody` at 430px). Probe the row trigger
          // explicitly, and keep the toolbar assertion as its own check.
          await assertExpanderFloor(page, main.locator("tbody .actions-menu__trigger").first());
          await assertExpanderFloor(page, main.locator(".connectors-page__btn"));
        });
      });
    }
});
