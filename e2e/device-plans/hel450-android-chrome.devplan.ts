import { expect, test, type Browser, type Page, type TestInfo } from "@playwright/test";
import { evidencePath } from "../support/evidencePath";
import { uiLogin } from "../support/isolateLivePage";
import { LIVE_STACK_ITEMS } from "../support/panelGridReady";
import { ALL_KINDS, SWITCH_NAMES, seedAllKinds, type Seeded } from "./hel450-seed";
import { assertSizing, openDashboard, titlesFor } from "./hel450-sizing";
import {
  TICKET,
  attachWatch,
  flushWatches,
  paceApiBudget,
  measurement,
  phone,
  rotate,
  shot,
  status,
  unexpectedConsoleErrors,
  watch,
  type Orientation,
  type PhoneOptions,
  type Theme,
} from "./hel450-support";

// HEL-450: the Android Chrome emulation run of notes/mobile-pwa-handoff.md section 6, items 1, 2, 3 (in-tab parts),
// 5 and 6. Pixel 7 descriptor on desktop headless Chromium, so an EMULATED pass is not an Android Chrome pass. Layout
// corruption and the PWA surface are in hel450-layout-pwa.devplan.ts; the real-device rows in hel450-real-device.devplan.ts.
// One test per plan step. A failing assertion is the defect record: it is never softened.

// No serial mode: one step's FAIL must not skip the steps after it (a failed test restarts the worker and re-seeds).

let seeded: Seeded;
let storage: NonNullable<PhoneOptions["storageState"]>;
let baseURL: string;

// eslint-disable-next-line no-empty-pattern -- Playwright requires a destructured first argument
test.afterEach(({}, info) => flushWatches(info));
test.beforeEach(() => paceApiBudget());

test.beforeAll(async ({ playwright }, info) => {
  baseURL = info.project.use.baseURL as string;
  const api = await playwright.request.newContext({ baseURL });
  seeded = await seedAllKinds(api);
  storage = await api.storageState();
  await api.dispose();
});

const signedIn = (browser: Browser, o: Orientation, t: Theme) =>
  phone(browser, baseURL, { storageState: storage, orientation: o, colorScheme: t });

test("S01 [6.1] the preview serves a production build and loads without console errors", async ({
  browser,
  request,
}, info) => {
  status(info, "EMULATED");
  for (const path of ["/", "/pipelines"]) {
    const res = await request.get(path);
    expect(res.status(), `${path} status`).toBeLessThan(300);
    const html = await res.text();
    expect(html).not.toContain("/@vite/client");
    if (path === "/pipelines")
      expect(html).toMatch(/<script[^>]+type="module"[^>]+src="\/assets\/[^"]+\.js"/);
  }
  const { context, page } = await phone(browser, baseURL);
  const w = watch(page);
  await page.goto("/login");
  await expect(page.locator("#email")).toBeVisible();
  await page.waitForTimeout(1500);
  attachWatch(info, w);
  measurement(info, "userAgent", await page.evaluate(() => navigator.userAgent));
  measurement(info, "chromium", browser.version());
  await shot(page, info, "s01-login-portrait-light.png");
  expect(unexpectedConsoleErrors(w), "no console error on first load").toEqual([]);
  expect(w.pageErrors).toEqual([]);
  await context.close();
});

test("S02 [6.2] password login through the UI lands on Home", async ({ browser }, info) => {
  status(info, "EMULATED");
  const { context, page } = await phone(browser, baseURL);
  const w = watch(page);
  await uiLogin(page, seeded.creds);
  await expect(page).toHaveURL(/\/home$/);
  await expect(page.getByRole("navigation", { name: "Primary" })).toBeVisible();
  attachWatch(info, w);
  await shot(page, info, "s02-home-portrait-light.png");
  await context.close();
});

test("S02b [6.2] the Google button renders and starts OAuth at /api/auth/google/start (intercepted)", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await phone(browser, baseURL);
  let starts = 0;
  await page.route("**/api/auth/google/start", async (route) => {
    starts += 1;
    await route.fulfill({
      status: 200,
      contentType: "application/json",
      body: JSON.stringify({
        authorizationUrl: "https://accounts.google.com/o/oauth2/v2/auth?state=hel450",
      }),
    });
  });
  await page.route("https://accounts.google.com/**", (r) =>
    r.fulfill({ status: 200, contentType: "text/html", body: "<title>blocked</title>" }),
  );
  await page.goto("/login");
  const button = page.locator(".google-signin-btn");
  if ((await button.count()) === 0) {
    // The keyless lane backend may hide the button: that is a recorded observation, not a failure.
    status(info, "OBSERVED");
    measurement(info, "googleButton", "not rendered on /login with the keyless lane backend");
    await context.close();
    return;
  }
  await expect(button).toBeVisible();
  await button.click();
  await expect.poll(() => starts, { timeout: 10_000 }).toBe(1);
  measurement(info, "googleStartRequests", starts);
  await context.close();
});

const CELLS: [Orientation, Theme][] = [
  ["portrait", "light"],
  ["portrait", "dark"],
  ["landscape", "light"],
  ["landscape", "dark"],
];

for (const [o, t] of CELLS) {
  test(`S03 [6.5] sizing, one of every PanelKind: ${o} ${t}`, async ({ browser }, info) => {
    status(info, "EMULATED");
    const { context, page } = await signedIn(browser, o, t);
    const w = watch(page);
    await openDashboard(page, seeded.dashboardId, o);
    await shot(page, info, `s03-${o}-${t}-viewport.png`);
    if (o === "portrait") await panelShots(page, info, t);
    // Metric whitespace and chart aspect are recorded (JUDGMENT) alongside the numeric checks below.
    info.annotations.push({
      type: "judgment",
      description: "metric whitespace and chart aspect: owner reads the screenshots",
    });
    attachWatch(info, w);
    await assertSizing(page, info, o, `${o}-${t}`);
    await context.close();
  });
}

async function panelShots(page: Page, info: TestInfo, t: Theme): Promise<void> {
  const titles = titlesFor("portrait");
  for (const title of titles) {
    const slug = title.toLowerCase().replace(/\s+/g, "-");
    const item =
      title === "Divider"
        ? page.locator(".mobile-panel-stack__item--divider").first()
        : page
            .locator(LIVE_STACK_ITEMS)
            .filter({ hasText: new RegExp(`^${title}`) })
            .first();
    await item.screenshot({ path: evidencePath(TICKET, `s03-portrait-${t}-${slug}.png`) });
  }
  info.annotations.push({
    type: "screenshot",
    description: `s03-portrait-${t}-<kind>.png (${titles.length})`,
  });
}

for (const t of ["light", "dark"] as const) {
  test(`S04 [6.2] rotate portrait, landscape, portrait with the dashboard open: ${t}`, async ({
    browser,
  }, info) => {
    status(info, "EMULATED");
    const { context, page } = await signedIn(browser, "portrait", t);
    const w = watch(page);
    await openDashboard(page, seeded.dashboardId, "portrait");
    await assertSizing(page, info, "portrait", `rot1-${t}`);
    await rotate(page, "landscape");
    await expect(page.locator(LIVE_STACK_ITEMS).first()).toBeVisible({ timeout: 30_000 });
    await page.waitForTimeout(1500);
    measurement(
      info,
      "landscapeMount",
      await page.evaluate(() => ({
        stackItems: document.querySelectorAll(".mobile-panel-stack__item").length,
        gridItems: document.querySelectorAll(".react-grid-item").length,
        innerWidth: window.innerWidth,
        gridContainerWidth:
          document.querySelector(".panel-list")?.getBoundingClientRect().width ?? null,
      })),
    );
    await shot(page, info, `s04-landscape-${t}.png`);
    await assertSizing(page, info, "landscape", `rot2-${t}`);
    await rotate(page, "portrait");
    await expect(page.locator(LIVE_STACK_ITEMS).first()).toBeVisible({ timeout: 30_000 });
    await page.waitForTimeout(1500);
    await assertSizing(page, info, "portrait", `rot3-${t}`);
    attachWatch(info, w);
    expect(w.pageErrors, "no crash across rotation").toEqual([]);
    await context.close();
  });
}

test("S06 [6.6] switch between three dashboards without page.goto: portrait (chip row and title sheet)", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await signedIn(browser, "portrait", "light");
  await page.goto(`/dashboards/${seeded.dashboardId}`); // the entry; every switch below is in-app UI
  const chips = page.getByRole("group", { name: "Dashboards" });
  await expect(chips).toBeVisible({ timeout: 30_000 });
  await chips.getByRole("button", { name: new RegExp(SWITCH_NAMES[0]) }).click();
  await expect(page).toHaveURL(new RegExp(`/dashboards/${seeded.otherIds[0]}$`));
  await expect(page.locator(LIVE_STACK_ITEMS).first()).toContainText(SWITCH_NAMES[0]);
  await page.getByRole("button", { name: /^Switch dashboard/i }).click();
  const sheet = page.getByRole("dialog");
  await expect(sheet).toBeVisible();
  await shot(page, info, "s06-title-sheet-portrait.png");
  await sheet.getByRole("button", { name: SWITCH_NAMES[1], exact: true }).click();
  // The displayed dashboard is the assertion here; S06c asserts the URL follows it (it does not: a defect).
  await expect(page.locator("h1").first()).toContainText(SWITCH_NAMES[1]);
  await expect(page.locator(LIVE_STACK_ITEMS).first()).toContainText(SWITCH_NAMES[1]);
  await chips.getByRole("button", { name: new RegExp(ALL_KINDS) }).click();
  await expect(page.locator("h1").first()).toContainText(ALL_KINDS);
  await context.close();
});

test("S06c [6.6] the URL follows a dashboard picked from the phone title sheet", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await signedIn(browser, "portrait", "light");
  await page.goto(`/dashboards/${seeded.dashboardId}`);
  await page.getByRole("button", { name: /^Switch dashboard/i }).click();
  await page
    .getByRole("dialog")
    .getByRole("button", { name: SWITCH_NAMES[1], exact: true })
    .click();
  await expect(page.locator("h1").first()).toContainText(SWITCH_NAMES[1]);
  measurement(info, "urlAfterSheetPick", page.url());
  await shot(page, info, "defect-s06c-sheet-pick-url.png");
  await expect(page, "the URL names the dashboard now shown").toHaveURL(
    new RegExp(`/dashboards/${seeded.otherIds[1]}$`),
  );
  await context.close();
});

test("S06d [6.6] the URL follows a dashboard picked from the landscape context list", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await signedIn(browser, "landscape", "light");
  await page.goto(`/dashboards/${seeded.dashboardId}`);
  await page.locator(".context-list").getByText(SWITCH_NAMES[1], { exact: true }).click();
  await expect(page.locator("h1").first()).toContainText(SWITCH_NAMES[1]);
  measurement(info, "urlAfterListPick", page.url());
  await shot(page, info, "defect-s06d-list-pick-url.png");
  await expect(page, "the URL names the dashboard now shown").toHaveURL(
    new RegExp(`/dashboards/${seeded.otherIds[1]}$`),
  );
  await context.close();
});

test("S06b [6.6] switch between three dashboards without page.goto: landscape (desktop chrome, tabs)", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await signedIn(browser, "landscape", "light");
  await page.goto(`/dashboards/${seeded.dashboardId}`); // the entry; every switch below is in-app UI
  // At 915px the shell shows the rail and the Dashboards context list (the open-dashboards tab strip holds only the
  // current dashboard), so the list rows are the switcher.
  const tab = (name: string) => page.locator(".context-list").getByText(name, { exact: true });
  await expect(tab(SWITCH_NAMES[0])).toBeVisible({ timeout: 30_000 });
  await tab(SWITCH_NAMES[0]).click();
  await expect(page.locator("h1").first()).toContainText(SWITCH_NAMES[0]);
  await tab(SWITCH_NAMES[1]).click();
  await expect(page.locator("h1").first()).toContainText(SWITCH_NAMES[1]);
  await tab(ALL_KINDS).click();
  await expect(page.locator("h1").first()).toContainText(ALL_KINDS);
  await shot(page, info, "s06b-switcher-landscape.png");
  await context.close();
});

test("S07 [6.3 in-tab] back is never a trap; bottom nav reaches every section; nested route and sheet", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await signedIn(browser, "portrait", "light");
  const w = watch(page);
  await page.goto("/home");
  const nav = page.getByRole("navigation", { name: "Primary" });
  await expect(nav).toBeVisible({ timeout: 30_000 });
  const path = () => new URL(page.url()).pathname;
  const landed: Record<string, string> = {};
  for (const tab of ["Dashboards", "Data", "Pipelines", "Home"]) {
    const before = path();
    await nav.getByRole("link", { name: tab, exact: true }).click();
    await expect(nav.getByRole("link", { name: tab, exact: true })).toHaveAttribute(
      "aria-current",
      "page",
    );
    landed[tab] = path();
    expect(path(), `${tab} navigates`).not.toBe(before);
    await page.goBack();
    await expect.poll(path, { message: `back from ${tab} returns to ${before}` }).toBe(before);
    await page.goForward();
    await expect(nav.getByRole("link", { name: tab, exact: true })).toHaveAttribute(
      "aria-current",
      "page",
    );
  }
  measurement(info, "navLanded", landed);
  await nav.getByRole("button", { name: "Me" }).click();
  await expect(page.getByRole("menu")).toBeVisible();
  await page.keyboard.press("Escape");
  // A nested route: pipelines list, then one pipeline, then back.
  await nav.getByRole("link", { name: "Pipelines", exact: true }).click();
  const list = path();
  await page.locator("a[href^='/pipelines/']").first().click();
  await expect.poll(path).not.toBe(list);
  await page.goBack();
  await expect.poll(path, { message: "back from a nested route returns to the list" }).toBe(list);
  // An open sheet: back dismisses it or leaves to the previous screen; it never leaves the sheet open on a new route.
  await page.goto(`/dashboards/${seeded.dashboardId}`);
  await page.getByRole("button", { name: /^Switch dashboard/i }).click();
  await expect(page.getByRole("dialog")).toBeVisible();
  await page.goBack();
  await expect(page.getByRole("dialog")).toHaveCount(0);
  attachWatch(info, w);
  await context.close();
});

for (const t of ["light", "dark"] as const) {
  test(`S07b [6.3 in-tab] light/dark and accent screenshots: ${t}`, async ({ browser }, info) => {
    status(info, "JUDGMENT");
    const { context, page } = await signedIn(browser, "portrait", t);
    await page.goto("/home");
    await expect(page.getByRole("navigation", { name: "Primary" })).toBeVisible({
      timeout: 30_000,
    });
    await page.waitForTimeout(1500);
    measurement(
      info,
      "dataTheme",
      await page.evaluate(() => document.documentElement.dataset.theme ?? null),
    );
    await shot(page, info, `s07b-home-${t}.png`);
    await openDashboard(page, seeded.dashboardId, "portrait");
    await shot(page, info, `s07b-dashboard-${t}.png`);
    await context.close();
  });
}
