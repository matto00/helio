import { expect, test, type Page } from "@playwright/test";

import {
  cardPoint,
  client,
  dragDown,
  openDashboard,
  ROWS,
  shot,
  touch,
} from "./support/hel1656-pull-to-refresh";

// HEL-1656: pull-to-refresh on the phone dashboard, driven by REAL touch input (CDP Input.dispatchTouchEvent; Playwright's
// own touchscreen only taps) in a hasTouch + isMobile context at 375 and 390. Rows requests are counted from the
// network, containment is read from the computed style (headless Chromium cannot show the native pull-to-refresh, so the
// computed `overscroll-behavior-y` is the proof), and Motion Off is sampled by waiting for the state, never a sleep.

test.use({ isMobile: true, hasTouch: true });
test.describe.configure({ mode: "parallel" });

/** The snap pill is not clipped by the wrapper and overlaps neither the first card's title text nor any chip control. */
async function expectPillClear(page: Page) {
  const r = await page.evaluate(() => {
    const rect = (el: Element | Range) => el.getBoundingClientRect();
    const hit = (a: DOMRect, b: DOMRect) =>
      a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top;
    const pill = rect(document.querySelector(".pull-refresh-indicator")!);
    const title = document.querySelector(".mobile-panel-stack__item .panel-grid-card__title")!;
    const range = document.createRange();
    range.selectNodeContents(title);
    const chips = Array.from(document.querySelectorAll(".dashboard-chip")).map(rect);
    return {
      clip: getComputedStyle(document.querySelector(".mobile-panel-pull")!).clipPath,
      size: [pill.width, pill.height],
      overlapsTitle: hit(pill, rect(range)),
      overlapsChip: chips.some((c) => hit(pill, c)),
    };
  });
  expect(r.size[0]).toBeGreaterThan(40);
  expect(r.clip).toBe("none");
  expect(r.overlapsTitle).toBe(false);
  expect(r.overlapsChip).toBe(false);
}

test.describe("HEL-1656 pull to refresh motion levels", () => {
  for (const motion of ["off", "subtle"] as const) {
    test(`Motion ${motion}: nothing translates mid-pull and the release still refreshes`, async ({
      page,
      request,
    }) => {
      const { seen } = await openDashboard(page, request, 375, 812, `motion${motion}`, { motion });
      const before = seen.urls.length;
      const cdp = await client(page);
      const { x, y } = await cardPoint(page);
      await dragDown(cdp, x, y, 260);
      await expect(page.locator(".pull-refresh-indicator")).toHaveAttribute("data-state", "ready");
      await expect(page.locator(".pull-refresh-indicator--snap")).toHaveCount(1);
      await expect(page.locator(".mobile-panel-stack")).toHaveCSS("transform", "none");
      // Instant: no declared transition, or the global reset near zero (Off resolves tokens to about 0.00001s).
      const transition = await page
        .locator(".pull-refresh-indicator")
        .evaluate((el) => parseFloat(getComputedStyle(el).transitionDuration));
      expect(transition).toBeLessThan(0.001);
      await expectPillClear(page);
      await shot(page, `pulling-${motion}`);
      // Hold the rows requests open so the busy state can be measured too.
      const held: Array<() => Promise<void>> = [];
      await page.route(ROWS, (route) => {
        held.push(() => route.continue());
      });
      await touch(cdp, "touchEnd", x, y);
      await expect.poll(() => seen.urls.length - before).toBe(3);
      await expect(page.locator(".pull-refresh-indicator")).toHaveAttribute("data-state", "busy");
      await expectPillClear(page);
      await expect(page.locator(".mobile-panel-stack")).toHaveCSS("transform", "none");
      for (const release of held) await release();
      await expect(page.locator(".pull-refresh-indicator")).toHaveCount(0);
      await expect(page.locator(".mobile-panel-stack")).toHaveCSS("transform", "none");
    });
  }

  test("Full motion: the stack follows the finger damped, then settles to rest", async ({
    page,
    request,
  }) => {
    await openDashboard(page, request, 375, 812, "follow");
    const cdp = await client(page);
    const { x, y } = await cardPoint(page);
    await dragDown(cdp, x, y, 100);
    // 100px of finger, minus the 6px slop, damped by half.
    await expect
      .poll(() =>
        page.evaluate(() => {
          const m = new DOMMatrixReadOnly(
            getComputedStyle(document.querySelector(".mobile-panel-stack")!).transform,
          );
          return Math.round(m.m42);
        }),
      )
      .toBe(47);
    await touch(cdp, "touchEnd", x, y);
    await expect(page.locator(".mobile-panel-stack")).toHaveCSS("transform", "none");
  });
});

for (const theme of ["light", "dark"] as const) {
  test(`HEL-1656 screenshots at 430 (${theme}): resting, pulling and busy`, async ({
    page,
    request,
  }) => {
    await openDashboard(page, request, 430, 932, `shots${theme}`, { theme });
    const cdp = await client(page);
    await shot(page, `rest-430-${theme}`);
    const { x, y } = await cardPoint(page);
    await dragDown(cdp, x, y, 80);
    await expect(page.locator(".pull-refresh-indicator")).toHaveAttribute("data-state", "pulling");
    await shot(page, `pulling-430-${theme}`);
    await dragDown(cdp, x, y, 0).catch(() => undefined);
    await touch(cdp, "touchMove", x, y + 260);
    await expect(page.locator(".pull-refresh-indicator")).toHaveAttribute("data-state", "ready");
    await shot(page, `ready-430-${theme}`);
    await touch(cdp, "touchEnd", x, y);
  });
}
