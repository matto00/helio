import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";
import { AUTH, CSRF_HEADER } from "./support/hel1574-shell-rail";

// Every test registers its own user and seeds its own data, so tests are independently schedulable.
test.describe.configure({ mode: "parallel" });

// HEL-1574 -- live verification of the icon rail and the resizable, collapsible context list. jsdom evaluates
// no media queries or layout, so the breakpoint boundary (768 is a phone, 769 is the rail shell), the persisted
// width and the phone tab tiling can only be observed in a real browser.

async function shellRenders(page: Page) {
  return {
    rail: await page.locator(".app-rail").count(),
    list: await page.locator(".context-list").count(),
    bottomNav: await page.locator(".bottom-nav").isVisible(),
  };
}

test.describe("HEL-1574 shell rail and context list", () => {
  for (const width of [769, 820, 1280]) {
    test(`renders the rail and the dashboards list at ${width}px, and no bottom nav`, async ({
      page,
      request,
    }) => {
      await page.setViewportSize({ width, height: 900 });
      await registerAndLogin(page, request, { ...AUTH, label: `rail${width}` });
      const rail = page.getByRole("navigation", { name: "Main navigation" });
      await expect(rail).toBeVisible();
      // HEL-1578: sign-in lands on the Home page (rail only, Home current, no context list).
      await expect(page).toHaveURL(/\/home$/);
      await expect(rail.getByRole("link", { name: "Home" })).toHaveAttribute(
        "aria-current",
        "page",
      );
      expect(await shellRenders(page)).toEqual({ rail: 1, list: 0, bottomNav: false });
      await page.goto("/dashboards");
      await expect(rail).toBeVisible();
      for (const name of [
        "Home",
        "Dashboards",
        "Data Sources",
        "Data Pipelines",
        "Connectors",
        "Assistant",
      ]) {
        await expect(rail.getByRole("link", { name })).toBeVisible();
      }
      expect((await page.locator(".app-rail").boundingBox())?.width).toBe(56);
      expect(await shellRenders(page)).toEqual({ rail: 1, list: 1, bottomNav: false });
      await expect(rail.getByRole("link", { name: "Dashboards" })).toHaveAttribute(
        "aria-current",
        "page",
      );
      await expect(rail.getByRole("link", { name: "Home" })).not.toHaveAttribute(
        "aria-current",
        "page",
      );
    });
  }

  test(
    "fits a short window by closing the rail's gaps, and keeps its spacing in a taller one",
    { tag: "@layout" },
    async ({ page, request }) => {
      await page.setViewportSize({ width: 1280, height: 900 });
      await registerAndLogin(page, request, { ...AUTH, label: "shortrail", waitForShell: true });
      await page.goto("/dashboards");
      await expect(page.getByRole("button", { name: "Collapse list" })).toBeVisible();

      // `buttons` counts the 40px items that take part in the layout; a hidden logo takes none.
      const expectRail = async (
        height: number,
        spacing: "normal" | "compact",
        buttons: number,
        logo: "shown" | "hidden" = "shown",
      ) => {
        await page.setViewportSize({ width: 1280, height });
        const [edge, gap, navGap] = spacing === "normal" ? [12, 12, 4] : [4, 4, 0];
        await expect
          .poll(
            () =>
              page.evaluate(() => {
                const box = (selector: string) =>
                  [...document.querySelectorAll(selector)].map((el) => el.getBoundingClientRect());
                const boxes = box(
                  ".app-rail__logo, .app-rail__item, .app-rail .user-menu__trigger",
                ).filter((item) => item.height > 0);
                const [mark] = box(".app-rail__logo");
                const [first, second] = box(".app-rail__nav .app-rail__item");
                return {
                  pageScroll: document.documentElement.scrollHeight - window.innerHeight,
                  outside: boxes.filter((item) => item.top < 0 || item.bottom > window.innerHeight)
                    .length,
                  heights: boxes.map((item) => item.height),
                  edge: boxes[0]!.top,
                  logoGap: mark!.height > 0 ? first!.top - mark!.bottom : null,
                  navGap: second!.top - first!.bottom,
                };
              }),
            { message: `rail at ${height}px` },
          )
          .toEqual({
            pageScroll: 0,
            outside: 0,
            heights: [...Array<number>(buttons).fill(40), 28],
            edge,
            logoGap: logo === "shown" ? gap : null,
            navGap,
          });
      };

      const logo = page.getByRole("link", { name: "Helio home" });
      const home = page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("link", { name: "Home", exact: true });

      await expectRail(400, "compact", 9);
      await expectRail(461, "normal", 9);
      await page.setViewportSize({ width: 1280, height: 900 });
      await page.getByRole("button", { name: "Collapse list" }).click();
      await expect(page.getByRole("button", { name: "Expand list" })).toBeVisible();
      await expectRail(400, "compact", 9, "hidden");
      await home.focus();
      await page.keyboard.press("Shift+Tab");
      await expect(page.locator(".app-rail__logo")).not.toBeFocused();
      await expectRail(441, "compact", 10);
      await expectRail(461, "compact", 10);
      await expectRail(509, "normal", 10);

      // A focused logo stays when the window becomes short, unsquashed although the rail no longer fits.
      await home.focus();
      await page.keyboard.press("Shift+Tab");
      await expect(logo).toBeFocused();
      await page.setViewportSize({ width: 1280, height: 400 });
      await expect(logo).toBeFocused();
      await expect(logo).toHaveCSS("height", "40px");
      await page.keyboard.press("Tab");
      await expectRail(400, "compact", 9, "hidden");
      const dashboards = page
        .getByRole("navigation", { name: "Main navigation" })
        .getByRole("link", { name: "Dashboards" });
      await expect
        .poll(async () => {
          const wash = await page.locator(".app-rail__indicator").boundingBox();
          return wash!.y - (await dashboards.boundingBox())!.y;
        })
        .toBe(0);
    },
  );

  test("exactly 768px is the phone shell: no rail, no context list, the glass bottom nav with Home first", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 768, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "phone768" });
    await expect(page.locator(".bottom-nav")).toBeVisible();
    expect(await shellRenders(page)).toEqual({ rail: 0, list: 0, bottomNav: true });
    await expect(
      page.getByRole("navigation", { name: "Primary" }).getByRole("link").first(),
    ).toHaveAttribute("aria-label", "Home");
    // HEL-1583: the header avatar is gone on the phone; the Me tab is the one user-menu trigger.
    await expect(page.getByRole("button", { name: "User menu" })).toHaveCount(0);
    await expect(
      page.getByRole("navigation", { name: "Primary" }).getByRole("button", { name: "Me" }),
    ).toHaveCount(1);
  });

  test("at 375px the bottom nav tabs are each at least 44px wide and do not overlap", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 375, height: 800 });
    await registerAndLogin(page, request, { ...AUTH, label: "tabs375" });
    const tabs = page.locator(".bottom-nav__tab");
    await expect(tabs).toHaveCount(5); // HEL-1583: Home, Dashboards, Data, Pipelines, Me (every tier)
    const boxes = await tabs.evaluateAll((els) =>
      els.map((el) => {
        const r = el.getBoundingClientRect();
        return { left: r.left, right: r.right, width: r.width };
      }),
    );
    for (const box of boxes) expect(box.width).toBeGreaterThanOrEqual(44);
    for (let i = 1; i < boxes.length; i++) {
      expect(boxes[i]!.left).toBeGreaterThanOrEqual(boxes[i - 1]!.right - 0.5);
    }
    // An owner has the same five tabs (Usage moved into the Me menu), so there is no wider owner bar to prove.
  });

  test("resizes from the keyboard within 200..400 and the width survives a reload", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "resize", waitForShell: true });
    const separator = page.getByRole("separator", { name: "Resize dashboard list" });
    await expect(separator).toHaveAttribute("aria-valuenow", "248");
    await separator.focus();
    await page.keyboard.press("Shift+ArrowRight");
    await expect(separator).toHaveAttribute("aria-valuenow", "312");
    for (let i = 0; i < 10; i++) await page.keyboard.press("ArrowRight");
    await expect(separator).toHaveAttribute("aria-valuenow", "400");
    await page.keyboard.press("Home");
    await expect(separator).toHaveAttribute("aria-valuenow", "200");
    const saved = page.waitForResponse(
      (r) => r.url().includes("/api/users/me/preferences") && r.request().method() === "PATCH",
    );
    await page.keyboard.press("Shift+ArrowRight");
    expect((await saved).status()).toBe(200);
    await page.reload();
    await expect(page.getByRole("separator", { name: "Resize dashboard list" })).toHaveAttribute(
      "aria-valuenow",
      "264",
    );
    expect((await page.locator(".context-list").boundingBox())?.width).toBeCloseTo(264, 0);
  });

  test("a pointer drag clamps at the maximum and issues one preference write", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "drag", waitForShell: true });
    const writes: string[] = [];
    page.on("request", (r) => {
      if (r.url().includes("/api/users/me/preferences")) writes.push(r.method());
    });
    const box = (await page
      .getByRole("separator", { name: "Resize dashboard list" })
      .boundingBox())!;
    const y = box.y + 200;
    await page.mouse.move(box.x + box.width / 2, y);
    await page.mouse.down();
    for (let x = 300; x <= 900; x += 60) await page.mouse.move(x, y);
    await page.mouse.up();
    await expect(page.getByRole("separator", { name: "Resize dashboard list" })).toHaveAttribute(
      "aria-valuenow",
      "400",
    );
    await page.waitForTimeout(600);
    expect(writes).toEqual(["PATCH"]);
  });

  test("collapses to rail-only, keeps every section one click away, and stays collapsed after a reload", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "collapse", waitForShell: true });
    // Register the response wait BEFORE the click: on a fast runner the PATCH can finish before a wait registered
    // after it, which then times out (the CI failure on 0cd7d5e69).
    const saved = page.waitForResponse(
      (r) => r.url().includes("/api/users/me/preferences") && r.request().method() === "PATCH",
    );
    await page.getByRole("button", { name: "Collapse list" }).click();
    await expect(page.locator(".context-list")).toHaveCount(0);
    expect((await saved).status()).toBe(200);
    await page.reload();
    await expect(page.getByRole("button", { name: "Expand list" })).toBeVisible();
    await expect(page.locator(".context-list")).toHaveCount(0);
    await page
      .getByRole("navigation", { name: "Main navigation" })
      .getByRole("link", { name: "Data Pipelines" })
      .click();
    await expect(page).toHaveURL(/\/pipelines$/);
    await page.getByRole("button", { name: "Expand list" }).click();
    await expect(page.getByRole("complementary", { name: "Data Pipelines list" })).toBeVisible();
  });

  test("creates a folder, files a dashboard in it, and both survive a reload", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "folders", isolate: true });
    const created = await page.request.post("/api/dashboards", {
      data: { name: "HEL-1574 Markets" },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(created.status()).toBe(201);
    await page.goto("/dashboards");
    await page.getByRole("button", { name: "New folder" }).click();
    await page.getByRole("textbox", { name: "Folder name" }).fill("Daily");
    await page.getByRole("button", { name: "Create folder" }).click();
    await expect(page.getByRole("region", { name: "Folder Daily" })).toBeVisible();
    await page.getByRole("button", { name: "HEL-1574 Markets actions" }).click();
    await page.getByRole("menuitem", { name: "Move to…" }).click();
    await page
      .getByRole("group", { name: "Move HEL-1574 Markets to folder" })
      .getByRole("button", { name: "Daily" })
      .click();
    const folder = page.getByRole("region", { name: "Folder Daily" });
    await expect(
      folder.getByRole("button", { name: "HEL-1574 Markets", exact: true }),
    ).toBeVisible();
    await page.reload();
    await expect(
      page
        .getByRole("region", { name: "Folder Daily" })
        .getByRole("button", { name: "HEL-1574 Markets", exact: true }),
    ).toBeVisible();
    await expect(page.getByRole("button", { name: "Daily 1" })).toBeVisible();
  });

  test("the Pipelines list is a foldered list of names, not a copy of the table", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "pipelines", waitForShell: true });
    await page.goto("/pipelines");
    const list = page.getByRole("complementary", { name: "Data Pipelines list" });
    // HEL-2035: the Recent and Scheduled groups gave way to the user's own folders; a new user has none.
    await expect(list.getByRole("button", { name: "New folder" })).toBeVisible();
    await expect(list.getByRole("region", { name: "Recent" })).toHaveCount(0);
    await expect(list.getByRole("region", { name: "Scheduled" })).toHaveCount(0);
    // "View all" is for detail pages only: on the list page itself it would point at the page you are on.
    await expect(list.getByRole("link", { name: "View all pipelines" })).toHaveCount(0);
  });

  test("the folder holding the open dashboard can be collapsed, and the saved state survives a reload", async ({
    page,
    request,
  }) => {
    await page.setViewportSize({ width: 1280, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "activefolder", isolate: true });
    const created = await page.request.post("/api/dashboards", {
      data: { name: "HEL-1574 Active" },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(created.status()).toBe(201);
    const dashboardId = ((await created.json()) as { id: string }).id;
    const folder = await page.request.post("/api/dashboard-folders", {
      data: { name: "Holder" },
      headers: { [CSRF_HEADER]: "1" },
    });
    const folderId = ((await folder.json()) as { id: string }).id;
    const filed = await page.request.put(`/api/dashboards/${dashboardId}/folder`, {
      data: { folderId },
      headers: { [CSRF_HEADER]: "1" },
    });
    expect(filed.status()).toBe(204);
    await page.goto("/dashboards");
    const toggle = page.getByRole("button", { name: "Holder 1" });
    const row = page.getByRole("button", { name: "HEL-1574 Active", exact: true });
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await expect(row).toHaveCount(0);
    await page.reload();
    // The saved state is collapsed; navigating into the open dashboard's folder reveals it once.
    await expect(page.getByRole("button", { name: "Holder 1" })).toBeVisible();
    await page.getByRole("button", { name: "Holder 1" }).click();
    await expect(page.getByRole("button", { name: "Holder 1" })).toHaveAttribute(
      "aria-expanded",
      "false",
    );
  });
});
