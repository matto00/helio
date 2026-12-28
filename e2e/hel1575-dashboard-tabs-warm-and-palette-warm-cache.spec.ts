import { expect, test } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  ctrlOpen,
  expectSavedActive,
  expectTableRendered,
  openThreeTabs,
  PANELS,
  recorder,
  ROWS,
  secondContext,
  seedWorkspace,
  tablist,
  tabNamed,
  tabOrder,
  VIEWPORT,
  warmEntryCount,
  warmEntryCountAfterSignOut,
} from "./support/hel1575-dashboard-tabs";

// HEL-1575 -- dashboard tabs (open/replace/close/reorder, warm cache, logout wipe) and the palette ask box.
// One of the `hel1575-dashboard-tabs-*.spec.ts` parts (HEL-1789 split the spec so CI's file-level sharding can place them on
// different legs); the shared helpers, the seeding and the rationale live in support/hel1575-dashboard-tabs.ts.
// Every test registers its own user and seeds its own dashboards, so the parts share no state.

test.describe.configure({ mode: "parallel" });

test.describe("HEL-1575 dashboard tabs", () => {
  test.setTimeout(180_000);

  test("a warm switch makes no panel-list or rows request; reload within the TTL is warm; a second context restores the tabs", async ({
    page,
    request,
    browser,
  }) => {
    const ws = await openThreeTabs(page, request);
    const net = recorder(page);

    let from = net.mark();
    await tabNamed(page, "Tabs B").click();
    await expectTableRendered(page, "Tabs B");
    await tabNamed(page, "Tabs C").click();
    await expectTableRendered(page, "Tabs C");
    await tabNamed(page, "Tabs A").click();
    await expectTableRendered(page, "Tabs A");
    await page.waitForTimeout(1_500);
    expect(net.since(from, PANELS), "warm switch: panel list requests").toEqual([]);
    expect(net.since(from, ROWS), "warm switch: rows requests").toEqual([]);

    // Reload within the TTL: the active dashboard comes from the browser-stored copy.
    await expect.poll(() => warmEntryCount(page)).toBeGreaterThanOrEqual(2);
    await expectSavedActive(page, ws.dashboards["Tabs A"]);
    from = net.mark();
    await page.reload();
    await expectTableRendered(page, "Tabs A");
    await expect(tabNamed(page, "Tabs A")).toHaveAttribute("aria-selected", "true");
    await page.waitForTimeout(1_500);
    expect(net.since(from, PANELS), "reload within TTL: panel list requests").toEqual([]);
    expect(net.since(from, ROWS), "reload within TTL: rows requests").toEqual([]);
    // ...and so is a lazily restored other tab.
    from = net.mark();
    await tabNamed(page, "Tabs B").click();
    await expectTableRendered(page, "Tabs B");
    await page.waitForTimeout(1_000);
    expect(net.since(from, PANELS), "restored tab B: panel list requests").toEqual([]);
    expect(net.since(from, ROWS), "restored tab B: rows requests").toEqual([]);
    await expectSavedActive(page, ws.dashboards["Tabs B"]);

    // A second browser context (another device): same tabs, same order, same active tab, and it loads fine.
    const other = await secondContext(browser, page);
    try {
      const second = await other.newPage();
      await second.goto("/dashboards");
      await expect(tablist(second)).toBeVisible();
      expect(await tabOrder(second)).toEqual(["Tabs A", "Tabs B", "Tabs C"]);
      await expect(tabNamed(second, "Tabs B")).toHaveAttribute("aria-selected", "true");
      await expectTableRendered(second, "Tabs B");
    } finally {
      await other.close();
    }
  });

  test("an expired tab (16 minutes) refetches its panels", async ({ page, request }) => {
    await page.setViewportSize(VIEWPORT);
    await page.clock.install({ time: new Date() });
    await registerAndLogin(page, request, AUTH);
    const ws = await seedWorkspace(request);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");
    await ctrlOpen(page, "Tabs B");
    await tabNamed(page, "Tabs B").click();
    await expectTableRendered(page, "Tabs B");
    const net = recorder(page);

    // Within the TTL: warm.
    let from = net.mark();
    await tabNamed(page, "Tabs A").click();
    await expectTableRendered(page, "Tabs A");
    await page.waitForTimeout(800);
    expect(net.since(from, PANELS)).toEqual([]);

    // Past it: B was left 16 minutes ago, so the switch refetches its panels.
    await tabNamed(page, "Tabs B").click();
    await expectTableRendered(page, "Tabs B");
    await tabNamed(page, "Tabs A").click();
    await expectTableRendered(page, "Tabs A");
    // HEL-1681 item 5: the app measures its server-clock offset as `serverNow - Date.now()` on every change-signals response
    // (HEL-1575 D4/D7). `fastForward` jumps only the CLIENT clock and also fires the signals poll; a response that lands
    // after the jump would measure an offset of -16 minutes and cancel it, so the tab would no longer be expired by the
    // time of the click (the request-after-click race made this test fail about 1 run in 8 under 2 workers). Real time
    // passing would move the server's clock too: shift `serverNow` by the same 16 minutes once the jump has happened.
    let jumped = false;
    await page.route("**/api/dashboard-changes**", async (route) => {
      const response = await route.fetch();
      if (!jumped) return route.fulfill({ response });
      const body = await response.json();
      body.serverNow = new Date(Date.parse(body.serverNow) + 16 * 60_000).toISOString();
      return route.fulfill({ response, json: body });
    });
    jumped = true;
    await page.clock.fastForward("16:00");
    from = net.mark();
    await tabNamed(page, "Tabs B").click();
    await expect.poll(() => net.since(from, PANELS).length).toBeGreaterThanOrEqual(1);
    expect(net.since(from, PANELS)[0]).toContain(ws.dashboards["Tabs B"]);
    await expectTableRendered(page, "Tabs B");
    // Expired means the rows too, not only the panel list.
    await expect.poll(() => net.since(from, ROWS).length).toBeGreaterThanOrEqual(1);
  });

  test("logout clears the browser-stored warm copy", async ({ page, request }) => {
    await openThreeTabs(page, request, { form: true });
    await expect.poll(() => warmEntryCount(page)).toBeGreaterThanOrEqual(1);
    await page.getByRole("button", { name: "User menu" }).click();
    await page.getByRole("menuitem", { name: "Sign out" }).click();
    await page.waitForURL("/login");
    // The database is deleted, or, if a browser keeps the shell, holds no entries.
    await expect.poll(() => warmEntryCountAfterSignOut(page)).toBe(0);
  });

  test("logout with an already-expired session (the sign-out request answers 401) still clears the warm copy", async ({
    page,
    request,
  }) => {
    await openThreeTabs(page, request, { form: true });
    await expect.poll(() => warmEntryCount(page)).toBeGreaterThanOrEqual(1);
    await page.route("**/api/auth/logout", (route) =>
      route.fulfill({ status: 401, json: { message: "Unauthorized" } }),
    );
    await page.getByRole("button", { name: "User menu" }).click();
    await page.getByRole("menuitem", { name: "Sign out" }).click();
    await page.waitForURL("/login");
    // The 401 interceptor hard-navigates to /login on top of the SPA's own redirect.
    await expect.poll(() => warmEntryCountAfterSignOut(page)).toBe(0);
  });

  test("reload of the only, never-left dashboard is warm: no panel list or rows request", async ({
    page,
    request,
  }) => {
    await page.setViewportSize(VIEWPORT);
    await registerAndLogin(page, request, AUTH);
    const ws = await seedWorkspace(request, ["Tabs A"]);
    const net = recorder(page);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");
    // Never switch tabs: the active tab's copy must reach the browser store on its own, without pagehide.
    await expect.poll(() => warmEntryCount(page), { timeout: 15_000 }).toBeGreaterThanOrEqual(1);

    const from = net.mark();
    await page.reload();
    await expectTableRendered(page, "Tabs A");
    await page.waitForTimeout(1_500);
    expect(net.since(from, PANELS), "reload of the active dashboard: panel list requests").toEqual(
      [],
    );
    expect(net.since(from, ROWS), "reload of the active dashboard: rows requests").toEqual([]);
  });
});
