import { expect, test, type Browser, type BrowserContext, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import {
  CSRF,
  file,
  moveViaPicker,
  newFolder,
  post,
  saved,
  seedFolder,
  seedPipeline,
  seedSource,
} from "./support/resourceFolders";

// HEL-2077 -- a pipeline shared with a user (a named viewer or editor grant) is on their Pipelines overview and in the
// side list, marked "Shared", with Move to and drag but no Share or Delete, and only in the user's own folders. jsdom has
// no layout, no drag and no reload, so the lists, the gestures, the persistence across a reload, the revoke and the
// theme and phone-sheet looks are observed here.
test.describe.configure({ mode: "parallel" });

const AUTH = { prefix: "hel2077", displayName: "HEL-2077" } as const;

/** A second signed-in browser context (the grantee). Registering sets the session cookie on the context. */
async function newGrantee(browser: Browser, label: string, width = 1280, height = 900) {
  const context: BrowserContext = await browser.newContext({
    baseURL: `http://localhost:${process.env.DEV_PORT}`,
    viewport: { width, height },
  });
  const page = await context.newPage();
  await registerUser(context.request, { ...AUTH, label });
  return { context, page, id: await currentUserId(context.request) };
}

test("a grantee lists, marks and files shared pipelines in their own folders, and a revoke removes them", async ({
  page,
  request,
  browser,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  await registerAndLogin(page, request, { ...AUTH, label: "owner", isolate: true });
  const source = await seedSource(page.request, "Owner source");
  const viewerPipe = await seedPipeline(page.request, "Viewer pipe", source);
  const editorPipe = await seedPipeline(page.request, "Editor pipe", source);
  await seedPipeline(page.request, "Private pipe", source);
  const finance = await seedFolder(page.request, "pipeline", "Finance");
  await file(page.request, "pipelines", viewerPipe, finance);
  const grantee = await newGrantee(browser, "grantee");
  await post(page.request, `/api/pipelines/${viewerPipe}/permissions`, {
    granteeId: grantee.id,
    role: "viewer",
  });
  await post(page.request, `/api/pipelines/${editorPipe}/permissions`, {
    granteeId: grantee.id,
    role: "editor",
  });

  const gp = grantee.page;
  await gp.goto("/pipelines");
  const main = gp.locator("main");
  // Both shared pipelines are rows, marked, with neither Share nor Delete; the ungranted one is not there.
  await expect(main.getByRole("link", { name: "Viewer pipe (Shared)" })).toBeVisible();
  await expect(main.getByRole("link", { name: "Editor pipe (Shared)" })).toBeVisible();
  await expect(main.getByRole("link", { name: /Private pipe/ })).toHaveCount(0);
  await expect(main.getByRole("button", { name: /^(Delete|Share) / })).toHaveCount(0);
  // None of the owner's folders (or the name "Finance") reaches the grantee.
  await expect(gp.getByText("Finance")).toHaveCount(0);
  expect(await (await grantee.context.request.get("/api/pipeline-folders")).json()).toEqual({
    folders: [],
    assignments: [],
  });

  // Move to files a shared row in the grantee's own folder, and the filing survives a reload.
  await newFolder(gp, "Shared work");
  await moveViaPicker(gp, "Viewer pipe", "Shared work");
  await gp.reload();
  await expect(
    main
      .getByRole("rowgroup", { name: "Folder Shared work" })
      .getByRole("link", { name: "Viewer pipe (Shared)" }),
  ).toBeVisible();

  // The side list marks the shared rows too, and a shared row is dragged onto the grantee's own folder.
  const list = gp.getByRole("complementary", { name: "Data Pipelines list" });
  const sideRow = list
    .getByRole("link", { name: "Editor pipe (Shared)" })
    .locator("xpath=ancestor::li");
  await saved(gp, "PUT", "/folder", () =>
    sideRow.dragTo(list.getByRole("region", { name: "Folder Shared work" })),
  );
  await expect(
    list
      .getByRole("region", { name: "Folder Shared work" })
      .getByRole("link", { name: "Editor pipe (Shared)" }),
  ).toBeVisible();

  // The owner's folders, the owner's filing and the pipeline itself are untouched.
  const filed = (await (await grantee.context.request.get("/api/pipeline-folders")).json()) as {
    assignments: { itemId: string }[];
  };
  expect(filed.assignments.map((a) => a.itemId).sort()).toEqual([viewerPipe, editorPipe].sort());
  const ownerView = (await (await page.request.get("/api/pipeline-folders")).json()) as {
    folders: { name: string }[];
    assignments: { itemId: string; folderId: string }[];
  };
  expect(ownerView.folders.map((f) => f.name)).toEqual(["Finance"]);
  expect(ownerView.assignments).toEqual([{ itemId: viewerPipe, folderId: finance }]);
  const owned = (await (await page.request.get("/api/pipelines")).json()) as { name: string }[];
  expect(owned.map((p) => p.name).sort()).toEqual(["Editor pipe", "Private pipe", "Viewer pipe"]);

  // Revoking drops the pipeline from the grantee's lists on the next load. The loaded list is never refetched, so
  // the page is reloaded before the check.
  const revoked = await page.request.delete(
    `/api/pipelines/${viewerPipe}/permissions/${grantee.id}`,
    { headers: CSRF },
  );
  expect(revoked.status()).toBeLessThan(300);
  await gp.reload();
  await expect(main.getByRole("link", { name: "Editor pipe (Shared)" })).toBeVisible();
  await expect(main.getByRole("link", { name: /Viewer pipe/ })).toHaveCount(0);
  await expect(list.getByRole("link", { name: /Viewer pipe/ })).toHaveCount(0);
  await grantee.context.close();
});

async function phoneSheetShot(gp: Page, shot: string) {
  // The list is loaded on the overview, so the sheet is opened after an in-app navigation to the detail route.
  await gp.goto("/pipelines");
  await gp.getByRole("link", { name: "Shared pipe (Shared)" }).click();
  await expect(gp.getByRole("link", { name: "Back to pipelines" })).toBeVisible();
  await gp.getByRole("button", { name: /Switch data pipelines/i }).click();
  const dialog = gp.getByRole("dialog");
  await expect(dialog.getByText("Shared", { exact: true })).toBeVisible();
  await gp.screenshot({ path: evidencePath("HEL-2077", shot), fullPage: true });
}

for (const theme of ["light", "dark"] as const) {
  for (const viewport of [
    { width: 1280, height: 900 },
    { width: 390, height: 844 },
  ]) {
    test(`evidence screenshots: ${theme} ${viewport.width}px`, async ({
      page,
      request,
      browser,
    }) => {
      await page.setViewportSize(viewport);
      await registerAndLogin(page, request, {
        ...AUTH,
        label: `shot${theme}${viewport.width}`,
        isolate: true,
      });
      const source = await seedSource(page.request, "Orders");
      const own = await seedPipeline(page.request, "Mine pipe", source);
      const shared = await seedPipeline(page.request, "Shared pipe", source);
      const grantee = await newGrantee(
        browser,
        `g${theme}${viewport.width}`,
        viewport.width,
        viewport.height,
      );
      await post(page.request, `/api/pipelines/${shared}/permissions`, {
        granteeId: grantee.id,
        role: "viewer",
      });
      expect(own).toBeTruthy();
      const gp = grantee.page;
      await gp.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await seedFolder(grantee.context.request, "pipeline", "Shared work");
      await gp.goto("/pipelines");
      const main = gp.locator("main");
      await expect(main.getByRole("link", { name: "Shared pipe (Shared)" })).toBeVisible();
      await gp.screenshot({
        path: evidencePath("HEL-2077", `overview-${theme}-${viewport.width}.png`),
        fullPage: true,
      });
      await main.getByRole("button", { name: "Move Shared pipe", exact: true }).click();
      await expect(main.getByRole("group", { name: "Move Shared pipe to folder" })).toBeVisible();
      await gp.screenshot({
        path: evidencePath("HEL-2077", `move-to-${theme}-${viewport.width}.png`),
        fullPage: true,
      });
      if (viewport.width < 600) {
        await phoneSheetShot(gp, `phone-sheet-${theme}-${viewport.width}.png`);
      }
      await grantee.context.close();
    });
  }
}
