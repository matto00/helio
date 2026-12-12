import { expect, test, type Browser, type Locator, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { CSRF, file, post, seedFolder, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2078 -- the phone item sheet groups dashboards, sources and pipelines by the caller's own folders (creation
// order, then Unfiled), with the saved collapse state, a reveal of the active item's folder on every open, and no
// folder management. jsdom has no layout, no touch and no server, so the grouping, the touch floor, the grantee scoping
// and the requests are observed here at 390 px in both themes.
// Headroom over Playwright's 30 s default: several tests seed two users and open the sheet repeatedly on a slow CI runner.
test.describe.configure({ mode: "parallel", timeout: 60_000 });

const AUTH = { prefix: "hel2078s", displayName: "HEL-2078 sheet" } as const;
const TAG = process.env.HEL2078_EVIDENCE_TAG ?? "after";
const THEMES = ["light", "dark"] as const;
const PHONE = { width: 390, height: 844 } as const;

test.use({ viewport: PHONE, isMobile: true, hasTouch: true, deviceScaleFactor: 2 });

async function setTheme(page: Page, theme: string) {
  await page.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
}

async function openSheet(page: Page, section: RegExp, shot?: string): Promise<Locator> {
  await page.getByRole("button", { name: section }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog).toBeVisible();
  // The sheet as first opened (before any grouping assertion), so a "before" run records what the user saw.
  if (shot !== undefined)
    await page.screenshot({ path: evidencePath("HEL-2078", `${TAG}-${shot}.png`) });
  return dialog;
}

function folderRegion(dialog: Locator, name: string): Locator {
  return dialog.getByRole("region", { name: `Folder ${name}` });
}

function disclosure(dialog: Locator, name: string): Locator {
  return folderRegion(dialog, name)
    .getByRole("button", { expanded: true })
    .or(folderRegion(dialog, name).getByRole("button", { expanded: false }));
}

async function seedDashboards(page: Page) {
  const one = await post<{ id: string }>(page.request, "/api/dashboards", { name: "Board one" });
  await post(page.request, "/api/dashboards", { name: "Board two" });
  const folder = await post<{ id: string }>(page.request, "/api/dashboard-folders", {
    name: "Boards",
  });
  const filed = await page.request.put(`/api/dashboards/${one.id}/folder`, {
    data: { folderId: folder.id },
    headers: CSRF,
  });
  expect(filed.status()).toBe(204);
}

for (const theme of THEMES) {
  test(`dashboards sheet groups by folder, ${theme}`, async ({ page, request }) => {
    await setTheme(page, theme);
    await registerAndLogin(page, request, { ...AUTH, label: `dash-${theme}`, isolate: true });
    await seedDashboards(page);
    await page.goto("/dashboards");
    const dialog = await openSheet(page, /^Switch dashboards/i, `sheet-dashboards-open-${theme}`);
    const boards = folderRegion(dialog, "Boards");
    await expect(boards).toBeVisible();
    await expect(disclosure(dialog, "Boards")).toContainText("1");
    await expect(boards.getByRole("button", { name: /^Board one/ })).toBeVisible();
    const unfiled = dialog.getByRole("region", { name: "Unfiled" });
    await expect(unfiled.getByRole("button", { name: /^Board two/ })).toBeVisible();
    // Grouped rows keep the Share secondary action, and tapping a folder header navigates nowhere and keeps the sheet.
    await expect(boards.getByRole("button", { name: "Share Board one" })).toBeVisible();
    await disclosure(dialog, "Boards").click();
    await expect(dialog).toBeVisible();
    await expect(disclosure(dialog, "Boards")).toHaveAttribute("aria-expanded", "false");
    await expect(boards.getByRole("button", { name: /^Board one/ })).toHaveCount(0);
    await disclosure(dialog, "Boards").click();
    await expect(boards.getByRole("button", { name: /^Board one/ })).toBeVisible();
    await page.screenshot({
      path: evidencePath("HEL-2078", `${TAG}-sheet-dashboards-${theme}.png`),
    });
    const box = await disclosure(dialog, "Boards").boundingBox();
    console.log(`M|${theme}|sheet-dashboards|header h=${box?.height}`);
    expect(box!.height).toBeGreaterThanOrEqual(44 - 0.5);
    await unfiled.getByRole("button", { name: /^Board two/ }).click();
    await expect(dialog).toHaveCount(0);
  });

  test(`sources sheet groups by folder, ${theme}`, async ({ page, request }) => {
    await setTheme(page, theme);
    await registerAndLogin(page, request, { ...AUTH, label: `src-${theme}`, isolate: true });
    const orders = await seedSource(page.request, "Orders source");
    await seedSource(page.request, "Spare source");
    const folder = await seedFolder(page.request, "source", "Raw data");
    await file(page.request, "data-sources", orders, folder);
    await seedFolder(page.request, "source", "Empty drawer");
    await page.goto("/sources");
    const dialog = await openSheet(page, /^Switch data sources/i, `sheet-sources-open-${theme}`);
    await expect(
      folderRegion(dialog, "Raw data").getByRole("button", { name: /Orders source/ }),
    ).toBeVisible();
    await expect(disclosure(dialog, "Empty drawer")).toContainText("0");
    await expect(
      dialog.getByRole("region", { name: "Unfiled" }).getByRole("button", { name: /Spare source/ }),
    ).toBeVisible();
    await page.screenshot({ path: evidencePath("HEL-2078", `${TAG}-sheet-sources-${theme}.png`) });
  });

  test(`pipelines sheet groups by folder and reveals the active folder, ${theme}`, async ({
    page,
    request,
  }) => {
    await setTheme(page, theme);
    await registerAndLogin(page, request, { ...AUTH, label: `pipe-${theme}`, isolate: true });
    const source = await seedSource(page.request, "Orders source");
    const revenue = await seedPipeline(page.request, "Revenue pipeline", source);
    await seedPipeline(page.request, "Ops pipeline", source);
    const finance = await seedFolder(page.request, "pipeline", "Finance");
    await file(page.request, "pipelines", revenue, finance);
    const collapse = await page.request.patch(`/api/pipeline-folders/${finance}`, {
      data: { collapsed: true },
      headers: CSRF,
    });
    expect(collapse.status()).toBeLessThan(300);

    // Navigate in-app so the lists are loaded, then open the sheet on the active pipeline.
    // The folder is saved collapsed, so its row is not on the overview: route in-app through the history API.
    await page.goto("/pipelines");
    await expect(
      page.getByRole("main").getByRole("rowgroup", { name: "Folder Finance" }),
    ).toBeVisible();
    await page.evaluate((id) => {
      window.history.pushState({}, "", `/pipelines/${id}`);
      window.dispatchEvent(new PopStateEvent("popstate"));
    }, revenue);
    await expect(page.getByRole("link", { name: "Back to pipelines" })).toBeVisible();
    const dialog = await openSheet(
      page,
      /^Switch data pipelines/i,
      `sheet-pipelines-open-${theme}`,
    );
    // Saved collapsed, but the folder holding the active pipeline is revealed for this open.
    await expect(disclosure(dialog, "Finance")).toHaveAttribute("aria-expanded", "true");
    await expect(
      folderRegion(dialog, "Finance").getByRole("button", { name: /Revenue pipeline/ }),
    ).toBeVisible();
    await page.screenshot({
      path: evidencePath("HEL-2078", `${TAG}-sheet-pipelines-${theme}.png`),
    });
    // The user collapses it, closes and reopens: revealed again, and the saved state never changed.
    const saved = page.waitForResponse(
      (r) => r.request().method() === "PATCH" && r.url().includes("/api/pipeline-folders/"),
    );
    await disclosure(dialog, "Finance").click();
    expect((await saved).status()).toBeLessThan(300);
    await expect(disclosure(dialog, "Finance")).toHaveAttribute("aria-expanded", "false");
    await page.getByRole("button", { name: "Close" }).click();
    await expect(dialog).toHaveCount(0);
    const reopened = await openSheet(page, /^Switch data pipelines/i);
    await expect(disclosure(reopened, "Finance")).toHaveAttribute("aria-expanded", "true");
    const list = await page.request.get("/api/pipeline-folders");
    const body = (await list.json()) as { folders: { id: string; collapsed: boolean }[] };
    expect(body.folders.find((f) => f.id === finance)?.collapsed).toBe(true);
  });
}

test("the sheet requests only its own kind of folders, and only at phone width", async ({
  page,
  request,
}) => {
  const seen = new Set<string>();
  page.on("request", (req) => {
    const url = new URL(req.url());
    if (url.pathname.includes("-folders")) seen.add(`${req.method()} ${url.pathname}`);
  });
  await registerAndLogin(page, request, { ...AUTH, label: "requests", isolate: true });
  await page.goto("/pipelines");
  await expect(page.getByRole("main")).toBeVisible();
  await page.waitForLoadState("networkidle");
  expect([...seen].sort()).toEqual(["GET /api/pipeline-folders"]);
});

test("a grantee's sheet shows only their own folders, with the Shared subtitle", async ({
  page,
  request,
  browser,
}) => {
  await registerAndLogin(page, request, { ...AUTH, label: "owner", isolate: true });
  const source = await seedSource(page.request, "Owner source");
  const shared = await seedPipeline(page.request, "Shared pipe", source);
  const ownerFolder = await seedFolder(page.request, "pipeline", "Owner private folder");
  await file(page.request, "pipelines", shared, ownerFolder);
  const grantee = await newGrantee(browser, "grantee");
  await post(page.request, `/api/pipelines/${shared}/permissions`, {
    granteeId: grantee.id,
    role: "viewer",
  });
  const own = await seedFolder(grantee.context.request, "pipeline", "Shared work");
  await file(grantee.context.request, "pipelines", shared, own);
  const gp = grantee.page;
  await gp.goto("/pipelines");
  await expect(
    gp.getByRole("main").getByRole("link", { name: "Shared pipe (Shared)" }),
  ).toBeVisible();
  const dialog = await openSheet(gp, /^Switch data pipelines/i);
  const region = folderRegion(dialog, "Shared work");
  await expect(region.getByRole("button", { name: /Shared pipe/ })).toContainText("Shared");
  await expect(dialog.getByRole("region", { name: "Folder Owner private folder" })).toHaveCount(0);
  await expect(dialog.getByText("Owner private folder")).toHaveCount(0);
  await grantee.context.close();
});

async function newGrantee(browser: Browser, label: string) {
  const context = await browser.newContext({
    baseURL: `http://localhost:${process.env.DEV_PORT}`,
    viewport: PHONE,
    isMobile: true,
    hasTouch: true,
  });
  const page = await context.newPage();
  await registerUser(context.request, { ...AUTH, label });
  return { context, page, id: await currentUserId(context.request) };
}

test("with no folders the sheet stays a flat list", async ({ page, request }) => {
  await registerAndLogin(page, request, { ...AUTH, label: "flat", isolate: true });
  await seedSource(page.request, "Only source");
  await page.goto("/sources");
  const dialog = await openSheet(page, /^Switch data sources/i);
  await expect(dialog.getByRole("button", { name: /Only source/ })).toBeVisible();
  await expect(dialog.getByRole("region")).toHaveCount(0);
});
