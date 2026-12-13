import { expect, test, type Browser, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { post, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2078 fold-in 2 (covers HEL-2095): on a direct deep link to /pipelines/:id in a fresh page, the navigation surface
// lists the same pipelines as after in-app navigation, including one shared with the user. At 390 px that surface is the
// phone item sheet (it showed "Build your first pipeline" because nothing loaded the pipelines list on that route); at
// 1280 px it is the side list. Each test opens the deep link in a NEW page of the signed-in context, so no Redux state
// survives from an earlier navigation. Probe lines are logged as `P|...`.
test.describe.configure({ mode: "parallel", timeout: 90_000 });

const AUTH = { prefix: "hel2078d", displayName: "HEL-2078 deep link" } as const;
const OWN = ["Revenue pipeline", "Ops pipeline"] as const;
const SHARED = "Shared pipe";

async function seed(page: Page, browser: Browser, baseURL: string) {
  const source = await seedSource(page.request, "Orders source");
  const ids: string[] = [];
  for (const name of OWN) ids.push(await seedPipeline(page.request, name, source));
  const me = await currentUserId(page.request);
  const owner = await browser.newContext({ baseURL });
  await registerUser(owner.request, { ...AUTH, label: "owner" });
  const ownerSource = await seedSource(owner.request, "Owner source");
  const shared = await seedPipeline(owner.request, SHARED, ownerSource);
  await post(owner.request, `/api/pipelines/${shared}/permissions`, {
    granteeId: me,
    role: "viewer",
  });
  await owner.close();
  return ids[0];
}

test.describe("at 390 px", () => {
  test.use({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });

  test("the pipelines sheet lists owned and shared pipelines after a cold deep link", async ({
    page,
    request,
    browser,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "deep390", isolate: true });
    const id = await seed(page, browser, `http://localhost:${process.env.DEV_PORT}`);
    const fresh = await page.context().newPage();
    const listRequests: string[] = [];
    fresh.on("request", (r) => {
      if (/\/api\/pipelines(\?|$)/.test(r.url()) && r.method() === "GET")
        listRequests.push(r.url());
    });
    await fresh.goto(`/pipelines/${id}`);
    await fresh.getByRole("button", { name: /^Switch data pipelines/i }).click();
    const dialog = fresh.getByRole("dialog");
    await expect(dialog).toBeVisible();
    // Give a late list load time to land before reading what the sheet shows.
    await fresh.waitForLoadState("networkidle");
    console.log(`P|390|GET /api/pipelines requests=${listRequests.length}`);
    // HEL-2097: exactly one list request, no double fetch.
    expect(listRequests).toHaveLength(1);
    console.log(`P|390|sheet text=${(await dialog.innerText()).replace(/\n+/g, " / ")}`);
    for (const name of [...OWN, SHARED]) {
      await expect(dialog.getByRole("button", { name: new RegExp(name) })).toBeVisible();
    }
    await expect(dialog.getByText("Build your first pipeline")).toHaveCount(0);
  });
});

test.describe("sources at 390 px", () => {
  test.use({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true });

  // A guard, not a red test: the source detail page loads the sources list itself, so the sources sheet has no cold
  // deep-link gap (which is why the fix covers pipelines only).
  test("the sources sheet lists the user's sources after a cold deep link", async ({
    page,
    request,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "deepsrc", isolate: true });
    const id = await seedSource(page.request, "Orders source");
    await seedSource(page.request, "Spare source");
    const fresh = await page.context().newPage();
    await fresh.goto(`/sources/${id}`);
    await fresh.getByRole("button", { name: /^Switch data sources/i }).click();
    const dialog = fresh.getByRole("dialog");
    await expect(dialog.getByRole("button", { name: /Orders source/ })).toBeVisible();
    await expect(dialog.getByRole("button", { name: /Spare source/ })).toBeVisible();
  });
});

test.describe("at 1280 px", () => {
  test.use({ viewport: { width: 1280, height: 900 } });

  // The desktop half of HEL-2095: whether it reproduces is decided by this run, not assumed.
  test("the side list lists owned and shared pipelines after a cold deep link", async ({
    page,
    request,
    browser,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: "deep1280", isolate: true });
    const id = await seed(page, browser, `http://localhost:${process.env.DEV_PORT}`);
    const fresh = await page.context().newPage();
    const listRequests: string[] = [];
    fresh.on("request", (r) => {
      if (/\/api\/pipelines(\?|$)/.test(r.url()) && r.method() === "GET")
        listRequests.push(r.url());
    });
    await fresh.goto(`/pipelines/${id}`);
    const list = fresh.getByRole("complementary", { name: "Data Pipelines list" });
    await expect(list).toBeVisible();
    await expect(list.getByRole("link").first()).toBeVisible();
    await fresh.waitForLoadState("networkidle");
    console.log(`P|1280|GET /api/pipelines requests=${listRequests.length}`);
    // HEL-2097: exactly one list request, no double fetch.
    expect(listRequests).toHaveLength(1);
    console.log(`P|1280|side list text=${(await list.innerText()).replace(/\n+/g, " / ")}`);
    for (const name of OWN) {
      await expect(list.getByRole("link", { name: new RegExp(name) })).toBeVisible();
    }
    await expect(list.getByRole("link", { name: new RegExp(SHARED) })).toBeVisible();
  });
});
