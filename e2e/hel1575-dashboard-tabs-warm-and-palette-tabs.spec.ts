import { expect, test } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  ctrlOpen,
  expectSaved,
  expectSavedActive,
  expectTableRendered,
  list,
  NAMES,
  openThreeTabs,
  PANELS,
  recorder,
  seedWorkspace,
  tablist,
  tabNamed,
  tabOrder,
  VIEWPORT,
} from "./support/hel1575-dashboard-tabs";

// HEL-1575 -- dashboard tabs (open/replace/close/reorder, warm cache, logout wipe) and the palette ask box.
// One of the `hel1575-dashboard-tabs-*.spec.ts` parts (HEL-1789 split the spec so CI's file-level sharding can place them on
// different legs); the shared helpers, the seeding and the rationale live in support/hel1575-dashboard-tabs.ts.
// Every test registers its own user and seeds its own dashboards, so the parts share no state.

test.describe.configure({ mode: "parallel" });

test.describe("HEL-1575 dashboard tabs", () => {
  test.setTimeout(180_000);

  test("open, activate, replace, close and reorder by mouse and keyboard; the order survives a reload", async ({
    page,
    request,
  }) => {
    await page.setViewportSize(VIEWPORT);
    await registerAndLogin(page, request, AUTH);
    const ws = await seedWorkspace(request);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");
    await expect(tablist(page)).toBeVisible();
    expect(await tabOrder(page)).toEqual(["Tabs A"]);

    // Ctrl-click opens a background tab: no navigation, selection unchanged.
    // A background tab opens right after the active one: opening C then B gives A, B, C.
    await ctrlOpen(page, "Tabs C");
    await ctrlOpen(page, "Tabs B");
    expect(await tabOrder(page)).toEqual(["Tabs A", "Tabs B", "Tabs C"]);
    await expect(tabNamed(page, "Tabs A")).toHaveAttribute("aria-selected", "true");

    // A middle-click opens a background tab too (a duplicate opens nothing new).
    await list(page)
      .getByRole("button", { name: "Tabs B", exact: true })
      .click({ button: "middle" });
    expect(await tabOrder(page)).toEqual(["Tabs A", "Tabs B", "Tabs C"]);

    // Clicking an open tab activates it and navigates.
    await tabNamed(page, "Tabs B").click();
    await expect(tabNamed(page, "Tabs B")).toHaveAttribute("aria-selected", "true");
    await expectTableRendered(page, "Tabs B");

    // Keyboard reorder: Alt+Shift+Right moves the focused tab one place and keeps focus on it.
    await tabNamed(page, "Tabs B").focus();
    await page.keyboard.press("Alt+Shift+ArrowRight");
    expect(await tabOrder(page)).toEqual(["Tabs A", "Tabs C", "Tabs B"]);
    await expect(tabNamed(page, "Tabs B")).toBeFocused();
    await page.keyboard.press("Alt+Shift+ArrowLeft");
    await page.keyboard.press("Alt+Shift+ArrowLeft");
    expect(await tabOrder(page)).toEqual(["Tabs B", "Tabs A", "Tabs C"]);

    // Mouse reorder: drag C onto the left half of B.
    const wrapper = (name: string) => page.locator(".dashboard-tab", { hasText: name });
    await wrapper("Tabs C").dragTo(wrapper("Tabs B"), { targetPosition: { x: 4, y: 12 } });
    expect(await tabOrder(page)).toEqual(["Tabs C", "Tabs B", "Tabs A"]);

    // Reload: the saved order and the active tab come back.
    await expectSaved(
      page,
      [ws.dashboards["Tabs C"], ws.dashboards["Tabs B"], ws.dashboards["Tabs A"]],
      ws.dashboards["Tabs B"],
    );
    await page.goto("/dashboards"); // a fresh document; the URL of a deep-linked start would beat the saved active tab
    await expect(tablist(page)).toBeVisible();
    expect(await tabOrder(page)).toEqual(["Tabs C", "Tabs B", "Tabs A"]);
    await expect(tabNamed(page, "Tabs B")).toHaveAttribute("aria-selected", "true");

    // Keyboard close: Delete closes the focused (active) tab; the right neighbour becomes active.
    await tabNamed(page, "Tabs B").focus();
    await page.keyboard.press("Delete");
    expect(await tabOrder(page)).toEqual(["Tabs C", "Tabs A"]);
    await expect(tabNamed(page, "Tabs A")).toHaveAttribute("aria-selected", "true");
    await expectTableRendered(page, "Tabs A");

    // Pointer close of an inactive tab leaves the active one alone.
    await page.locator('button[title="Close Tabs C"]').click({ force: true });
    expect(await tabOrder(page)).toEqual(["Tabs A"]);
    await expect(tabNamed(page, "Tabs A")).toHaveAttribute("aria-selected", "true");

    // Closing the last tab shows the empty state, and it stays empty after a reload.
    await tabNamed(page, "Tabs A").focus();
    await page.keyboard.press("Delete");
    await expect(page.getByText("No dashboard open")).toBeVisible();
    await expect(page.locator(".dashboard-tab")).toHaveCount(0);
    await expectSaved(page, [], null);
    await page.goto("/dashboards");
    await expect(page.locator(".dashboard-tab")).toHaveCount(0);
  });

  test("touch: a tap on a tab's left edge lands in that tab, not on the previous tab's close expander", async ({
    browser,
    request,
  }) => {
    const context = await browser.newContext({
      baseURL: test.info().project.use.baseURL,
      viewport: VIEWPORT,
      hasTouch: true,
    });
    try {
      const page = await context.newPage();
      await registerAndLogin(page, request, AUTH);
      const ws = await seedWorkspace(request);
      await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
      await expectTableRendered(page, "Tabs A");
      await ctrlOpen(page, "Tabs C");
      await ctrlOpen(page, "Tabs B");
      await expect(page.locator(".dashboard-tab")).toHaveCount(3);
      expect(await page.evaluate(() => matchMedia("(pointer: coarse)").matches)).toBe(true);
      const hits = await page.evaluate(() => {
        const tabs = [...document.querySelectorAll<HTMLElement>(".dashboard-tab")];
        return tabs.slice(1).map((tab) => {
          const box = tab.getBoundingClientRect();
          const hit = document.elementFromPoint(box.left + 0.5, box.top + box.height / 2);
          return hit?.closest(".dashboard-tab") === tab;
        });
      });
      expect(hits).toEqual([true, true]);
    } finally {
      await context.close();
    }
  });

  test("a plain list click replaces the active tab and keeps the others", async ({
    page,
    request,
  }) => {
    await page.setViewportSize(VIEWPORT);
    await registerAndLogin(page, request, AUTH);
    const ws = await seedWorkspace(request);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");
    await ctrlOpen(page, "Tabs B");
    await list(page).getByRole("button", { name: "Tabs C", exact: true }).click();
    await expectTableRendered(page, "Tabs C");
    expect(await tabOrder(page)).toEqual(["Tabs C", "Tabs B"]);
    await expect(tabNamed(page, "Tabs C")).toHaveAttribute("aria-selected", "true");
  });

  test("open-tab mode: the + button opens the palette listing dashboards, and a pick opens a new active tab", async ({
    page,
    request,
  }) => {
    await page.setViewportSize(VIEWPORT);
    await registerAndLogin(page, request, AUTH);
    const ws = await seedWorkspace(request);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expectTableRendered(page, "Tabs A");

    await page.getByRole("button", { name: "Open a dashboard in a new tab" }).click();
    const dialog = page.getByRole("dialog");
    const search = dialog.getByRole("combobox", { name: "Search dashboards" });
    await expect(search).toBeVisible();
    await expect(search).toHaveAttribute("placeholder", "Open a dashboard in a new tab");
    // Dashboards only, every one listed for an empty query; no Ask action.
    for (const name of NAMES) {
      await expect(dialog.getByRole("option", { name: new RegExp(name) })).toBeVisible();
    }
    await search.fill("Tabs C");
    await expect(dialog.getByRole("option", { name: /Ask the assistant/ })).toHaveCount(0);
    await dialog.getByRole("option", { name: /Tabs C/ }).click();
    await expectTableRendered(page, "Tabs C");
    expect(await tabOrder(page)).toEqual(["Tabs A", "Tabs C"]);
    await expect(tabNamed(page, "Tabs C")).toHaveAttribute("aria-selected", "true");
  });

  test("a /dashboards/:id deep link beats the saved active tab, with no panel request for another dashboard", async ({
    page,
    request,
  }) => {
    const ws = await openThreeTabs(page, request);
    await tabNamed(page, "Tabs C").click();
    await expectTableRendered(page, "Tabs C");
    await expectSavedActive(page, ws.dashboards["Tabs C"]);

    const net = recorder(page);
    await page.goto(`/dashboards/${ws.dashboards["Tabs A"]}`);
    await expect(tabNamed(page, "Tabs A")).toHaveAttribute("aria-selected", "true");
    await expectTableRendered(page, "Tabs A");
    expect(await tabOrder(page)).toEqual(["Tabs A", "Tabs B", "Tabs C"]);
    const panelRequests = net.all().filter((c) => PANELS.test(c));
    for (const request of panelRequests) {
      expect(request, "only the deep-linked dashboard may load panels").toContain(
        ws.dashboards["Tabs A"],
      );
    }
    expect(net.all().some((c) => c.includes(ws.dashboards["Tabs C"]) && PANELS.test(c))).toBe(
      false,
    );
    expect(net.all().some((c) => c.includes(ws.dashboards["Tabs B"]) && PANELS.test(c))).toBe(
      false,
    );
  });

  test("deleting an open dashboard: the active one moves to its neighbour, an inactive one just loses its tab", async ({
    page,
    request,
  }) => {
    await openThreeTabs(page, request);
    await tabNamed(page, "Tabs B").click();
    await expectTableRendered(page, "Tabs B");

    const deleteFromList = async (name: string) => {
      // The kebab is revealed on row hover.
      await list(page).getByRole("button", { name, exact: true }).hover();
      await list(page)
        .getByRole("button", { name: `${name} actions` })
        .click();
      await page.getByRole("menuitem", { name: "Delete" }).click();
      await list(page).getByRole("button", { name: "Confirm" }).click();
    };

    await deleteFromList("Tabs B");
    await expect.poll(() => tabOrder(page)).toEqual(["Tabs A", "Tabs C"]);
    await expect(tabNamed(page, "Tabs C")).toHaveAttribute("aria-selected", "true");
    await expectTableRendered(page, "Tabs C");

    await deleteFromList("Tabs A");
    await expect.poll(() => tabOrder(page)).toEqual(["Tabs C"]);
    await expect(tabNamed(page, "Tabs C")).toHaveAttribute("aria-selected", "true");
  });
});
