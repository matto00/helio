import { expect, test, type Browser, type BrowserContext, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { CSRF, post, seedPipeline, seedSource } from "./support/resourceFolders";

// HEL-2094 -- the command palette's search and Recent section include pipelines shared with the user (a named viewer or
// editor grant), marked "Shared", and a revoked grant drops the pipeline from both on the next palette open, with no
// reload, including a visit recorded before the revoke. jsdom cannot observe the shared session's real list re-read, the
// persisted localStorage entry or the two themes, so they are observed here. The palette has no phone entry point
// (the shortcut is its only opener, and the tab bar's "+" opens a dashboards-only mode), so the 390 px shots open it
// with the shortcut.
test.describe.configure({ mode: "parallel" });

const AUTH = { prefix: "hel2094", displayName: "HEL-2094", waitForShell: true } as const;
const RECENT_KEY = "helio.recentVisits";

async function newGrantee(browser: Browser, label: string, width = 1280, height = 900) {
  const context: BrowserContext = await browser.newContext({
    baseURL: `http://localhost:${process.env.DEV_PORT}`,
    viewport: { width, height },
  });
  const page = await context.newPage();
  await registerUser(context.request, { ...AUTH, label });
  return { context, page, id: await currentUserId(context.request) };
}

async function openPalette(page: Page) {
  await page.evaluate(() => (document.activeElement as HTMLElement | null)?.blur());
  await expect
    .poll(
      async () => {
        await page.keyboard.press(process.platform === "darwin" ? "Meta+k" : "Control+k");
        return page.locator(".command-palette[open]").count();
      },
      { timeout: 10000 },
    )
    .toBeGreaterThan(0);
}

async function closePalette(page: Page) {
  await page.keyboard.press("Escape");
  await expect(page.locator(".command-palette[open]")).toHaveCount(0);
}

/** An in-app navigation to `/` (no document load): the list read the palette makes is then the only fresh one. */
async function pushHome(page: Page) {
  await page.evaluate(() => {
    window.history.pushState({}, "", "/home");
    window.dispatchEvent(new PopStateEvent("popstate"));
  });
  await expect(page).toHaveURL(/\/home$/);
}

async function storedPipelineIds(page: Page): Promise<string[]> {
  return page.evaluate((key) => {
    const raw = window.localStorage.getItem(key);
    if (raw === null) return [];
    const parsed: unknown = JSON.parse(raw);
    const entries = Array.isArray(parsed)
      ? parsed
      : ((parsed as { entries?: unknown[] }).entries ?? []);
    return (entries as { kind: string; id: string }[])
      .filter((e) => e.kind === "pipeline")
      .map((e) => e.id);
  }, RECENT_KEY);
}

async function revoke(owner: Page, pipelineId: string, granteeId: string) {
  const res = await owner.request.delete(`/api/pipelines/${pipelineId}/permissions/${granteeId}`, {
    headers: CSRF,
  });
  expect(res.status()).toBeLessThan(300);
}

test("a viewer and an editor grantee find and revisit shared pipelines; a revoke drops them from Recent and search", async ({
  page,
  browser,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  // The owner only seeds and revokes over `page.request` here, so it registers on the page's own context (the session
  // cookie lands there) instead of a UI login plus a shell load the test never uses (HEL-2118: ~7 s of a 30 s budget).
  await registerUser(page.request, { ...AUTH, label: "owner" });
  const source = await seedSource(page.request, "Palette source");
  const viewerPipe = await seedPipeline(page.request, "Palette viewer pipe", source);
  const editorPipe = await seedPipeline(page.request, "Palette editor pipe", source);
  await seedPipeline(page.request, "Palette private pipe", source);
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
  await gp.getByRole("main").getByRole("link", { name: "Palette viewer pipe (Shared)" }).click();
  await expect(gp.getByRole("heading", { name: "Palette viewer pipe" })).toBeVisible();
  await gp.goto("/pipelines");
  await gp.getByRole("main").getByRole("link", { name: "Palette editor pipe (Shared)" }).click();
  await expect(gp.getByRole("heading", { name: "Palette editor pipe" })).toBeVisible();
  expect((await storedPipelineIds(gp)).sort()).toEqual([viewerPipe, editorPipe].sort());

  // Recent: both shared pipelines are listed, marked, and the owner-only words offer nothing for them.
  await gp.goto("/");
  await openPalette(gp);
  const dialog = gp.locator(".command-palette[open]");
  await expect(dialog.getByRole("option", { name: /Palette viewer pipe\s*Shared/ })).toBeVisible();
  await expect(dialog.getByRole("option", { name: /Palette editor pipe\s*Shared/ })).toBeVisible();

  // Search: both found by name, marked; the ungranted pipeline is never there.
  await dialog.getByLabel("Search commands").fill("palette");
  await expect(dialog.getByRole("option", { name: /Palette viewer pipe\s*Shared/ })).toBeVisible();
  await expect(dialog.getByRole("option", { name: /Palette editor pipe\s*Shared/ })).toBeVisible();
  await expect(dialog.getByRole("option", { name: /private/i })).toHaveCount(0);
  for (const word of ["rename", "delete", "share", "schedule"]) {
    await dialog.getByLabel("Search commands").fill(word);
    await expect(dialog.getByRole("option", { name: /Palette (viewer|editor) pipe/ })).toHaveCount(
      0,
    );
  }

  // Selecting a shared row opens the view the side list opens.
  await dialog.getByLabel("Search commands").fill("palette viewer");
  await dialog.getByRole("option", { name: /Palette viewer pipe\s*Shared/ }).click();
  await expect(gp).toHaveURL(new RegExp(`/pipelines/${viewerPipe}$`));

  // Revoke while the grantee sits ON the revoked pipeline's page: the next open (no reload) drops it everywhere.
  await revoke(page, viewerPipe, grantee.id);
  await openPalette(gp);
  await expect(dialog.getByRole("option", { name: /Palette editor pipe\s*Shared/ })).toBeVisible();
  await expect(dialog.getByRole("option", { name: /Palette viewer pipe/ })).toHaveCount(0);
  await dialog.getByLabel("Search commands").fill("palette viewer");
  await expect(dialog.getByRole("option", { name: /Palette viewer pipe/ })).toHaveCount(0);
  await expect.poll(() => storedPipelineIds(gp)).toEqual([editorPipe]);
  await closePalette(gp);

  // Revoke the second grant, then reopen from `/` reached without a reload.
  await revoke(page, editorPipe, grantee.id);
  await pushHome(gp);
  await openPalette(gp);
  await expect(dialog.getByLabel("Search commands")).toBeVisible();
  await expect(dialog.getByRole("option", { name: /Palette editor pipe/ })).toHaveCount(0);
  await dialog.getByLabel("Search commands").fill("palette editor");
  await expect(dialog.getByRole("option", { name: /Palette editor pipe/ })).toHaveCount(0);
  await expect.poll(() => storedPipelineIds(gp)).toEqual([]);
  await grantee.context.close();
});

// HEL-2118 -- split from the grantee test above: that test is already ~21 s on a CI runner, so on a slow leg its owner
// tail ran out the 30 s budget (the clock stopped inside `openPalette`, never a palette defect). Each test now has its
// own budget and registers only the users it needs.
test("the owner's own pipeline row in the palette carries no Shared marker", async ({
  page,
  request,
}) => {
  await page.setViewportSize({ width: 1280, height: 900 });
  // A UI login (it sets the signed-in hint the app's `/` needs to open the shell, which a bare API register does not).
  await registerAndLogin(page, request, { ...AUTH, label: "ownerrow", isolate: true });
  const source = await seedSource(page.request, "Palette source");
  await seedPipeline(page.request, "Palette private pipe", source);

  await page.goto("/");
  await openPalette(page);
  const od = page.locator(".command-palette[open]");
  await od.getByLabel("Search commands").fill("palette private");
  const own = od.getByRole("option", { name: /Palette private pipe/ });
  await expect(own).toBeVisible();
  await expect(own).not.toContainText("Shared");
});

for (const theme of ["light", "dark"] as const) {
  for (const viewport of [
    { width: 1280, height: 900 },
    { width: 390, height: 844 },
  ]) {
    test(`evidence: the Shared marker in the palette, ${theme} ${viewport.width}px`, async ({
      page,
      request,
      browser,
    }) => {
      await page.setViewportSize(viewport);
      // No `waitForShell`: the phone shell has no "Add dashboard" button to wait for.
      await registerAndLogin(page, request, {
        prefix: AUTH.prefix,
        displayName: AUTH.displayName,
        label: `shot${theme}${viewport.width}`,
        isolate: true,
      });
      const source = await seedSource(page.request, "Shot source");
      const shared = await seedPipeline(page.request, "Shot shared pipe", source);
      const grantee = await newGrantee(
        browser,
        `g${theme}${viewport.width}`,
        viewport.width,
        viewport.height,
      );
      await post(page.request, `/api/pipelines/${shared}/permissions`, {
        granteeId: grantee.id,
        role: "editor",
      });
      const gp = grantee.page;
      await gp.addInitScript((t) => window.localStorage.setItem("helio-theme", t), theme);
      await gp.goto("/pipelines");
      await gp.getByRole("main").getByRole("link", { name: "Shot shared pipe (Shared)" }).click();
      await expect(gp.getByRole("heading", { name: "Shot shared pipe" })).toBeVisible();
      await gp.goto("/");
      await openPalette(gp);
      const dialog = gp.locator(".command-palette[open]");
      const row = dialog.getByRole("option", { name: /Shot shared pipe\s*Shared/ });
      await expect(row).toBeVisible();
      await gp.screenshot({
        path: evidencePath("HEL-2094", `palette-recent-${theme}-${viewport.width}.png`),
      });
      await dialog.getByLabel("Search commands").fill("shot shared");
      await expect(row).toBeVisible();
      await gp.screenshot({
        path: evidencePath("HEL-2094", `palette-search-${theme}-${viewport.width}.png`),
      });
      await grantee.context.close();
    });
  }
}
