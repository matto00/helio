import {
  expect,
  test,
  type APIRequestContext,
  type Browser,
  type BrowserContext,
  type Page,
  type Request,
} from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { CSRF, post, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2096 -- a pipeline shared with a user shows its schedule's next run in the side list, read-only, the way their own
// pipelines do. jsdom has no layout, no reload and no second session, so the list, the read-only detail chip, the absence of
// any schedule write, the revoke after a FULL reload (the slice reuses a fetch for 60 s) and the themes are observed here.
// Every test registers its own owner and grantee: the general /api budget is per user (120 requests per 60 s).
test.describe.configure({ mode: "parallel" });

const AUTH = { prefix: "hel2096", displayName: "HEL-2096" } as const;
const SAFE_ID = /^[0-9a-f-]{36}$/i;

async function newGrantee(browser: Browser, label: string, width: number, height: number) {
  const context: BrowserContext = await browser.newContext({
    baseURL: `http://localhost:${process.env.DEV_PORT}`,
    viewport: { width, height },
  });
  const page = await context.newPage();
  await registerUser(context.request, { ...AUTH, label });
  return { context, page, id: await currentUserId(context.request) };
}

/** The owner's scheduled pipeline, shared with `granteeId` as a viewer; `next_run_at` is pinned (the scheduler tick would
 *  otherwise fill it in later) so the side list has a next run to show, by the exact pipeline id. */
async function sharedScheduledPipeline(
  owner: APIRequestContext,
  name: string,
  granteeId: string,
): Promise<string> {
  const source = await seedSource(owner, `${name} source`);
  const pipeline = await seedPipeline(owner, name, source);
  const put = await owner.put(`/api/pipelines/${pipeline}/schedule`, {
    data: { kind: "interval", expression: "15m", timezone: "UTC" },
    headers: CSRF,
  });
  expect(put.status(), await put.text()).toBeLessThan(300);
  expect(pipeline).toMatch(SAFE_ID);
  const changed = psql(
    `UPDATE pipeline_schedules SET next_run_at = now() + interval '3 hours' WHERE pipeline_id = '${pipeline}' RETURNING id;`,
    // The owner's id comes from the backend (`GET /api/auth/me`), the anchor db.cjs checks against the connected database.
    { label: "hel2096 next_run_at", anchorUserId: await currentUserId(owner) },
  );
  expect(changed).toHaveLength(1);
  await post(owner, `/api/pipelines/${pipeline}/permissions`, { granteeId, role: "viewer" });
  return pipeline;
}

function scheduleWrites(page: Page): Request[] {
  const writes: Request[] = [];
  page.on("request", (r) => {
    if (/\/api\/pipelines\/[^/]+\/schedule\/?$/.test(r.url()) && r.method() !== "GET") {
      writes.push(r);
    }
  });
  return writes;
}

/** Every `GET /api/pipeline-schedules` (the side list's one read; any query) the page issues from now on. */
function scheduleListReads(page: Page): Request[] {
  const reads: Request[] = [];
  page.on("request", (r) => {
    if (/\/api\/pipeline-schedules\/?(\?|$)/.test(r.url()) && r.method() === "GET") {
      reads.push(r);
    }
  });
  return reads;
}

test("a grantee sees a shared pipeline's next run in the side list, read-only, and a revoke removes it", async ({
  page,
  request,
  browser,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "owner", isolate: true });
  const grantee = await newGrantee(browser, "grantee", 1280, 900);
  const pipeline = await sharedScheduledPipeline(page.request, "Sched shared", grantee.id);
  await seedSource(grantee.context.request, "Grantee only source");

  const gp = grantee.page;
  const writes = scheduleWrites(gp);
  const reads = scheduleListReads(gp);
  await gp.goto("/pipelines");
  const list = gp.getByRole("complementary", { name: "Data Pipelines list" });
  const row = list.getByRole("link", { name: /^Sched shared/ }).locator("xpath=ancestor::li");
  await expect(row).toBeVisible();
  await expect(row.getByText(/^next /)).toBeVisible();
  await expect(list.getByText("Shared", { exact: true })).toBeVisible();
  // the list is one schedule read (counted from before goto up to the row and its meta being visible, not beyond), and
  // the row offers no schedule control
  expect(reads.map((r) => r.url())).toEqual([expect.stringContaining("include=shared")]);
  await expect(row.getByRole("button", { name: /schedule/i })).toHaveCount(0);

  // the row opens the detail page, where the schedule is plain text: not a control, no Add/Edit schedule
  await row.getByRole("link").click();
  await expect(gp).toHaveURL(new RegExp(`/pipelines/${pipeline}$`));
  const chip = gp.locator(".spine-header__chip", { hasText: "Every 15m" });
  await expect(chip).toBeVisible();
  expect(await chip.evaluate((el) => el.tagName.toLowerCase())).toBe("span");
  await expect(gp.getByRole("button", { name: /^(Add|Edit) schedule/ })).toHaveCount(0);
  expect(writes.map((r) => `${r.method()} ${r.url()}`)).toEqual([]);

  // revoke: after a FULL reload the row and its meta are gone
  const revoked = await page.request.delete(
    `/api/pipelines/${pipeline}/permissions/${grantee.id}`,
    { headers: CSRF },
  );
  expect(revoked.status()).toBeLessThan(300);
  await gp.goto("/pipelines");
  await gp.reload();
  await expect(list.getByRole("link", { name: /Sched shared/ })).toHaveCount(0);
  await expect(list.getByText(/^next /)).toHaveCount(0);
  expect(writes).toHaveLength(0);
  await grantee.context.close();
});

// One case (HEL-2299): the phone detail chip is only checked here.
{
  const theme = "light" as const;
  test(`evidence: ${theme} desktop side list and phone detail chip`, async ({
    page,
    request,
    browser,
  }) => {
    await registerAndLogin(page, request, { ...AUTH, label: `shot${theme}`, isolate: true });
    const grantee = await newGrantee(browser, `g${theme}`, 1280, 900);
    const pipeline = await sharedScheduledPipeline(page.request, "Sched shared", grantee.id);
    const own = await seedSource(grantee.context.request, "Own source");
    await seedPipeline(grantee.context.request, "Own pipeline", own);
    const gp = grantee.page;
    await gp.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);

    await gp.goto("/pipelines");
    const list = gp.getByRole("complementary", { name: "Data Pipelines list" });
    await expect(list.getByRole("link", { name: /^Sched shared/ })).toBeVisible();
    await expect(
      list
        .getByRole("link", { name: /^Sched shared/ })
        .locator("xpath=ancestor::li")
        .getByText(/^next /),
    ).toBeVisible();
    await gp.screenshot({ path: evidencePath("HEL-2096", `side-list-${theme}-1280.png`) });

    // 390 px: the side list is not mounted; the schedule is the read-only chip on the detail page
    await gp.setViewportSize({ width: 390, height: 844 });
    await gp.goto(`/pipelines/${pipeline}`);
    await expect(gp.getByRole("complementary", { name: "Data Pipelines list" })).toHaveCount(0);
    const chip = gp.locator(".spine-header__chip", { hasText: "Every 15m" });
    await expect(chip).toBeVisible();
    expect(await chip.evaluate((el) => el.tagName.toLowerCase())).toBe("span");
    await gp.screenshot({ path: evidencePath("HEL-2096", `detail-chip-${theme}-390.png`) });
    await grantee.context.close();
  });
}
