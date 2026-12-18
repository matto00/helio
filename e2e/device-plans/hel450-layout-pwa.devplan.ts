import { expect, test, type APIRequestContext } from "@playwright/test";
import { LIVE_STACK_ITEMS } from "../support/panelGridReady";
import { readLayout, seedAllKinds, type Seeded } from "./hel450-seed";
import { openDashboard } from "./hel450-sizing";
import {
  attachWatch,
  flushWatches,
  paceApiBudget,
  measurement,
  phone,
  rotate,
  status,
  watch,
  type PhoneOptions,
  type Theme,
} from "./hel450-support";

// HEL-450: section 6 item 4 (layout corruption) and the PWA surface (manifest, theme-color metas, service worker,
// beforeinstallprompt), in Pixel 7 emulation on a production build. See hel450-android-chrome.devplan.ts.

// No serial mode: one step's FAIL must not skip the steps after it (a failed test restarts the worker and re-seeds).

let seeded: Seeded;
let storage: NonNullable<PhoneOptions["storageState"]>;
let api: APIRequestContext;
let baseURL: string;

// eslint-disable-next-line no-empty-pattern -- Playwright requires a destructured first argument
test.afterEach(({}, info) => flushWatches(info));
test.beforeEach(() => paceApiBudget());

test.beforeAll(async ({ playwright }, info) => {
  baseURL = info.project.use.baseURL as string;
  api = await playwright.request.newContext({ baseURL });
  seeded = await seedAllKinds(api);
  storage = await api.storageState();
});

test.afterAll(async () => {
  await api.dispose();
});

test("S05 [6.4] the stored layout is byte-identical after open, rotate, background, 35 s and reload", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const before = await readLayout(api, seeded.dashboardId);
  const { context, page } = await phone(browser, baseURL, { storageState: storage });
  const w = watch(page);
  await page.addInitScript(() => {
    document.addEventListener("visibilitychange", () => {
      if (document.visibilityState === "hidden")
        (window as unknown as { __hidden: boolean }).__hidden = true;
    });
  });
  w.phase = "first-open (portrait)";
  await openDashboard(page, seeded.dashboardId, "portrait");
  await page.waitForTimeout(3000);
  // Any write issued while opening is the attributed useStoredLayoutRepair exception; the baseline is read after it.
  const baseline = await readLayout(api, seeded.dashboardId);
  const baselineJson = JSON.stringify(baseline.layout);
  const attributed = w.layoutWrites.length;
  measurement(
    info,
    "layoutBeforeOpenEqualsBaseline",
    JSON.stringify(before.layout) === baselineJson,
  );
  measurement(info, "attributedOpenWrites", w.layoutWrites.slice());

  w.phase = "landscape";
  await rotate(page, "landscape");
  await expect(page.locator(LIVE_STACK_ITEMS).first()).toBeVisible({ timeout: 30_000 });
  await page.waitForTimeout(2500);
  w.phase = "portrait (after rotating back)";
  await rotate(page, "portrait");
  await expect(page.locator(LIVE_STACK_ITEMS).first()).toBeVisible({ timeout: 30_000 });
  await page.waitForTimeout(2500);

  // Backgrounding: freeze through CDP, then try a second foreground page. Headless Chromium normally never reports
  // `hidden`; if it does not, that sub-step is NEEDS-REAL-DEVICE (no overridden getter).
  w.phase = "backgrounded";
  const cdp = await context.newCDPSession(page);
  await cdp.send("Page.setWebLifecycleState", { state: "frozen" }).catch(() => undefined);
  const other = await context.newPage();
  await other.goto("about:blank");
  await other.bringToFront();
  await cdp.send("Page.setWebLifecycleState", { state: "active" }).catch(() => undefined);
  const visibility = await page.evaluate(() => document.visibilityState);
  const everHidden = await page.evaluate(
    () => (window as unknown as { __hidden?: boolean }).__hidden === true,
  );
  measurement(info, "visibilityStateObserved", visibility);
  measurement(
    info,
    "backgroundingSubstep",
    visibility === "hidden" || everHidden
      ? "EMULATED (hidden observed)"
      : "NEEDS-REAL-DEVICE (hidden never observed)",
  );
  await other.close();
  await page.bringToFront();
  w.phase = "waiting 35 s";
  await page.waitForTimeout(35_000);
  w.phase = "after reload";
  await page.reload();
  await expect(page.locator(LIVE_STACK_ITEMS).first()).toBeVisible({ timeout: 30_000 });
  await page.waitForTimeout(3000);

  const after = await readLayout(api, seeded.dashboardId);
  measurement(info, "layoutWritesByPhase", w.layoutWrites);
  measurement(info, "layoutVersion", {
    baseline: baseline.layoutVersion,
    after: after.layoutVersion,
  });
  attachWatch(info, w);
  expect(JSON.stringify(after.layout), "stored layout is byte-identical to the baseline").toBe(
    baselineJson,
  );
  expect(after.layoutVersion, "layoutVersion unchanged").toBe(baseline.layoutVersion);
  expect(w.layoutWrites.slice(attributed), "no layout write after the attributed open").toEqual([]);
  await context.close();
});

test("S08 [PWA] the manifest declares name, standalone display, start_url and reachable icons", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await phone(browser, baseURL);
  await page.goto("/login");
  const href = await page.locator("link[rel=manifest]").getAttribute("href");
  expect(href, "a manifest link").not.toBeNull();
  const res = await page.request.get(new URL(href!, baseURL).toString());
  expect(res.status()).toBe(200);
  const m = (await res.json()) as {
    name: string;
    short_name: string;
    display: string;
    start_url: string;
    theme_color: string;
    background_color: string;
    icons: { src: string; sizes: string; type: string; purpose?: string }[];
  };
  measurement(info, "manifest", m);
  expect(m.name).toBe("Helio");
  expect(m.display).toBe("standalone");
  expect(m.start_url).toBe("/home");
  expect(
    m.icons.some((i) => i.purpose === "maskable"),
    "a maskable icon",
  ).toBe(true);
  for (const icon of m.icons) {
    const r = await page.request.get(new URL(icon.src, baseURL).toString());
    expect(r.status(), icon.src).toBe(200);
    const buf = await r.body();
    const dims = `${buf.readUInt32BE(16)}x${buf.readUInt32BE(20)}`;
    expect(dims, `${icon.src} has its declared size`).toBe(icon.sizes);
  }
  await context.close();
});

for (const os of ["light", "dark"] as const) {
  for (const app of ["light", "dark"] as Theme[]) {
    test(`S09 [PWA] theme-color meta: OS ${os}, in-app theme ${app}`, async ({ browser }, info) => {
      status(info, "OBSERVED");
      const { context, page } = await phone(browser, baseURL, { colorScheme: os, appTheme: app });
      await page.goto("/login");
      await expect(page.locator("html")).toHaveAttribute("data-theme", app);
      const metas = await page.evaluate(() =>
        Array.from(document.querySelectorAll<HTMLMetaElement>("meta[name=theme-color]")).map(
          (m) => ({
            media: m.media,
            content: m.content,
            matches: m.media === "" ? true : window.matchMedia(m.media).matches,
          }),
        ),
      );
      measurement(info, "themeColorMetas", { os, app, metas });
      await context.close();
    });
  }
}

test("S10 [PWA] the service worker registers and controls the page; beforeinstallprompt is observed", async ({
  browser,
}, info) => {
  status(info, "EMULATED");
  const { context, page } = await phone(browser, baseURL);
  await page.addInitScript(() => {
    (window as unknown as { __bip: number }).__bip = 0;
    window.addEventListener("beforeinstallprompt", () => {
      (window as unknown as { __bip: number }).__bip += 1;
    });
  });
  await page.goto("/login");
  const scope = await page.evaluate(async () => (await navigator.serviceWorker.ready).scope);
  expect(scope).toBe(`${baseURL}/`);
  await page.reload();
  await page.waitForTimeout(5000);
  const controlled = await page.evaluate(() => navigator.serviceWorker.controller !== null);
  const bip = await page.evaluate(() => (window as unknown as { __bip: number }).__bip);
  const cdp = await context.newCDPSession(page);
  const installability = await cdp
    .send("Page.getInstallabilityErrors")
    .then((r) => r.installabilityErrors)
    .catch((e: Error) => `unavailable: ${e.message}`);
  measurement(info, "beforeinstallpromptFired", bip);
  measurement(info, "installabilityErrors", installability);
  expect(controlled, "the worker controls the page after a reload").toBe(true);
  await context.close();
});
