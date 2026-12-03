import { expect, test } from "@playwright/test";
import { isolateLivePage } from "./support/isolateLivePage";
import { registerAndLogin } from "./support/auth";
import { CSRF_HEADER, AUTH, openSheet } from "./support/hel773-top-anchored-mobile-nav-sheet";

// HEL-1288 — parallel mode, scoped to this file: every test registers its own user and seeds its
// own data (no shared user/dashboard, no beforeAll/afterAll), so tests are independently
// schedulable — they spread across the 2 workers and across `--shard` boundaries instead of
// forming one serial group.
test.describe.configure({ mode: "parallel" });

// HEL-773 — live verification (design.md Risks/Trade-offs; tasks.md 6.1-6.7).
//
// jsdom implements no real layout, `clip-path` compositing, or media-query
// evaluation, so the anchor-position, stacking, tap-target, and reduced-
// motion claims below can't be observed from a DOM-rendering Jest test —
// mirrors `e2e/hel909-output-picker-panel-sheet.spec.ts`'s pattern (run on
// demand via `npm run e2e`, not part of the pre-commit gates). Per the
// session brief: launched via this repo's own `@playwright/test` runner
// (its own browser process), never the shared MCP Playwright session.

test.describe("HEL-773 top-anchored mobile nav sheet — live verification", () => {
  test.beforeEach(async ({ page }) => {
    await page.setViewportSize({ width: 430, height: 900 });
  });

  // Task 6.2 / AC2 — the sheet's top edge tracks the claimed safe-area
  // inset at every supported notch/dynamic-island size, and the probe is
  // proven able to detect a mismatch (the three measured tops differ).
  test("sheet top tracks --app-safe-top at 0/47/59px, forced on document.documentElement only", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "safearea" });
    // HEL-1300: seeding below must not race the live post-login `/home`.
    await isolateLivePage(page);
    const dashboardRes = await page.request.post("/api/dashboards", {
      data: { name: "HEL-773 Safe Area" },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(dashboardRes.status()).toBe(201);
    await page.goto("/dashboards");

    await openSheet(page, /Switch dashboards/i);

    const tops: number[] = [];
    for (const insetPx of [0, 47, 59]) {
      await page.evaluate((px) => {
        document.documentElement.style.setProperty("--app-safe-top", `${px}px`);
      }, insetPx);

      const { sheetTop, barBottom, statusBarRegionOccluded } = await page.evaluate(() => {
        const panel = document.querySelector(".mobile-nav-sheet__panel");
        const bar = document.querySelector(".app-command-bar");
        if (!panel || !bar) throw new Error("sheet or command bar not found");
        const sheetRect = panel.getBoundingClientRect();
        const barRect = bar.getBoundingClientRect();
        // AC2 — no sheet row is ever occluded by the status-bar region
        // (everything above the bar's own bottom edge).
        const firstRow = document.querySelector(".mobile-nav-sheet__item, .ui-empty-state");
        const rowRect = firstRow?.getBoundingClientRect();
        return {
          sheetTop: sheetRect.top,
          barBottom: barRect.bottom,
          statusBarRegionOccluded: rowRect ? rowRect.top < barRect.bottom : false,
        };
      });

      expect(sheetTop).toBeCloseTo(barBottom, 0);
      expect(statusBarRegionOccluded).toBe(false);
      tops.push(sheetTop);
    }

    // The probe must be capable of failing: three distinct forced insets
    // produce three distinct measured tops, so a no-op forced value
    // couldn't silently pass this assertion.
    expect(new Set(tops).size).toBe(3);
  });

  // Task 6.3 / spec "Sheet rows meet the 44px touch-target minimum" —
  // computed-style measurement, never read off the CSS source, at both
  // mobile breakpoints (430 and 768).
  test("every row, the header create action, the empty-branch CTA, and the drag strip compute to >=44px at 430 and 768", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "44px" });
    // HEL-1300: seeding below must not race the live post-login `/home`.
    await isolateLivePage(page);
    const dashboardRes = await page.request.post("/api/dashboards", {
      data: { name: "HEL-773 Tap Target A" },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(dashboardRes.status()).toBe(201);
    const secondDashboardRes = await page.request.post("/api/dashboards", {
      data: { name: "HEL-773 Tap Target B" },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(secondDashboardRes.status()).toBe(201);

    for (const width of [430, 768]) {
      await page.setViewportSize({ width, height: 900 });
      await page.goto("/dashboards");
      await openSheet(page, /Switch dashboards/i);

      const measurements = await page.evaluate(() => {
        function height(el: Element | null): number | null {
          if (!el) return null;
          return parseFloat(getComputedStyle(el).height);
        }
        const row = document.querySelector(".mobile-nav-sheet__item");
        const dragStrip = document.querySelector(".mobile-nav-sheet__drag-strip");
        return { row: height(row), dragStrip: height(dragStrip) };
      });

      expect(measurements.row).not.toBeNull();
      expect(measurements.row!).toBeGreaterThanOrEqual(44);
      expect(measurements.dragStrip).not.toBeNull();
      expect(measurements.dragStrip!).toBeGreaterThanOrEqual(44);

      // Header create action — dashboards always has one. It reaches the
      // floor via a `::after` hit expander now (DESIGN.md §3), so its
      // PAINTED height is deliberately `--control-sm` and a computed-height
      // assertion would be measuring the wrong box. The hit region is what
      // matters and what is asserted here, by walking outward from the
      // control's centre with `elementFromPoint` — the same technique
      // `e2e/support/touchTargetProbe.ts`'s `bisectHitExtent` uses.
      const createActionHit = await page.evaluate(() => {
        const el = document.querySelector(".mobile-nav-sheet__create-action");
        if (!el) return null;
        const rect = el.getBoundingClientRect();
        const cx = rect.left + rect.width / 2;
        const cy = rect.top + rect.height / 2;
        const step = 0.25;
        const walk = (direction: 1 | -1): number => {
          let distance = 0;
          for (;;) {
            const next = distance + step;
            const at = document.elementFromPoint(cx, cy + direction * next);
            if (!at || !(el === at || el.contains(at))) break;
            distance = next;
          }
          return distance;
        };
        return { hitHeight: walk(1) + walk(-1), paintedHeight: rect.height };
      });
      expect(createActionHit).not.toBeNull();
      // Epsilon-adjusted, per DESIGN.md: a correctly abutting hit region
      // legitimately bisects to just under 44px at a 0.25px sampling step.
      expect(createActionHit!.hitHeight).toBeGreaterThanOrEqual(44 - 0.25);
      // The other half of the contract — it must NOT have re-inflated its box.
      expect(createActionHit!.paintedHeight).toBeLessThan(44);

      // Empty-branch CTA — force it by navigating to a section that's empty
      // and has a create action (sources, freshly registered = no sources).
      // Root-cause note (systematic-debugging): `.ui-empty-state__cta` is
      // NOT unique to the sheet — the desktop `SidebarItemList` renders the
      // identical class in its own (CSS-`display:none`-but-still-mounted at
      // phone width) empty state, appearing earlier in DOM order. An
      // unscoped `document.querySelector` silently measured THAT one
      // instead (28px, `--control-sm`, no layout ever runs for a
      // `display:none` subtree so its `min-height` clamp never applies) —
      // scoping to `[role="dialog"]` is the fix, not a change to
      // `MobileNavSheet`/`EmptyState`, which already computed 44px
      // correctly once measured on the right element.
      await page.getByRole("button", { name: "Close" }).click();
      await page.goto("/sources");
      await openSheet(page, /Switch data sources/i);
      const ctaHeight = await page.evaluate(() => {
        const el = document.querySelector('[role="dialog"] .ui-empty-state__cta');
        return el ? parseFloat(getComputedStyle(el).height) : null;
      });
      expect(ctaHeight).not.toBeNull();
      expect(ctaHeight!).toBeGreaterThanOrEqual(44);
    }
  });

  // skeptic-final-1.md CR1 — the header create action's glyph must render at
  // the same ~1em size the rest of the app uses for this identical lucide
  // icon (the empty-branch CTA, the desktop sidebar/main EmptyState CTAs —
  // all backed by the same HEL-548 hooks), not the icon's literal
  // `width="24" height="24"` SVG attributes. Measured via
  // `getBoundingClientRect` on the rendered <svg> itself, scoped to the
  // sheet's own dialog, in both themes — never read off the CSS.
  test("the header create action's icon renders at ~1em, not the lucide SVG's intrinsic 24px, in both themes", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "iconsize" });
    // HEL-1300: seeding below must not race the live post-login `/home`.
    await isolateLivePage(page);
    const dashboardRes = await page.request.post("/api/dashboards", {
      data: { name: "HEL-773 Icon Size" },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(dashboardRes.status()).toBe(201);
    // HEL-1300: the loop below sets localStorage via page.evaluate, which needs the app origin
    // (about:blank has none); this load is also the first one that can see the seeded dashboard.
    await page.goto("/dashboards");

    for (const theme of ["dark", "light"] as const) {
      await page.evaluate((t) => localStorage.setItem("helio-theme", t), theme);
      await page.goto("/dashboards");
      await expect(page.locator("html")).toHaveAttribute("data-theme", theme);
      await openSheet(page, /Switch dashboards/i);

      const size = await page.evaluate(() => {
        const button = document.querySelector('[role="dialog"] .mobile-nav-sheet__create-action');
        const svg = button?.querySelector("svg");
        const rect = svg?.getBoundingClientRect();
        return { width: rect?.width ?? null, height: rect?.height ?? null };
      });

      expect(size.width).not.toBeNull();
      // ~1em of the button's 14px (--text-sm) label — comfortably under the
      // 24px the un-neutralised lucide SVG would render at, with slack for
      // sub-pixel font metrics.
      expect(size.width!).toBeLessThan(16);
      expect(size.width!).toBeGreaterThan(8);
      expect(size.height).toBe(size.width);
    }
  });
});
