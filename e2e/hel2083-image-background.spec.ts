import { expect, test } from "@playwright/test";
import { currentUserId, registerUser } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { loginThenIsolate } from "./support/isolateLivePage";
import { solidPng, uploadSolidImage } from "./support/hel2083-image";
import {
  NONE,
  THEME_BASE,
  loginFor,
  meanColor,
  MAX_DELTA,
  openBoard,
  seedBoard,
} from "./support/hel2029-backgrounds";

// HEL-2083 -- the image dashboard background end to end: the owner uploads, picks Cover then Contain and it survives a
// reload; a share-token viewer and an anonymous viewer of a public dashboard see it painted through the public
// `/api/uploads/image/:id` route (the `contain` letterbox is the theme base); an editor grantee sees the owner-only copy.

test.setTimeout(180_000);

const CSRF = { "X-Helio-Requested-With": "1" };

test("owner uploads, chooses cover then contain, reload keeps it; share and public viewers paint it", async ({
  page,
  request,
  browser,
  playwright,
  baseURL,
}) => {
  await loginFor(page, request, "image-owner");
  const board = await seedBoard(request, NONE, "image-owner");
  await openBoard(page, "light", 1280, board.dashboardId);
  const shell = page.locator(".app-shell");

  await page.getByRole("button", { name: "Customize dashboard appearance" }).click();
  await page.getByRole("radio", { name: "Image" }).click();
  await page.getByLabel("Upload background image").setInputFiles({
    name: "bg.png",
    mimeType: "image/png",
    buffer: solidPng([200, 40, 40]),
  });
  await expect(page.getByAltText("Background preview")).toBeVisible();
  await page.getByRole("radio", { name: "Contain" }).click();
  await page.getByRole("radio", { name: "Cover" }).click();
  await page.getByRole("button", { name: "Save dashboard style" }).click();
  await expect(page.getByRole("button", { name: "Save dashboard style" })).toHaveCount(0);
  await page.reload();
  await expect(shell).toHaveAttribute("data-dashboard-canvas", "image");
  await expect(shell).toHaveAttribute("data-dashboard-scrim", "");

  const stored = (await (await request.get("/api/dashboards")).json()) as {
    items: {
      id: string;
      appearance: { canvas?: { kind: string; uploadId: string; fit: string } };
    }[];
  };
  const canvas = stored.items.find((d) => d.id === board.dashboardId)?.appearance.canvas;
  expect(canvas?.kind).toBe("image");
  expect(canvas?.fit).toBe("cover");
  const uploadId = canvas?.uploadId ?? "";
  expect(uploadId).toMatch(/^[0-9a-f-]{36}$/);
  const content = shell.locator(".app-content");
  expect(await content.evaluate((el) => getComputedStyle(el).backgroundImage)).toContain(
    `/api/uploads/image/${uploadId}`,
  );
  expect(await content.evaluate((el) => getComputedStyle(el).backgroundSize)).toBe("cover");

  // Contain through the editor, then reload.
  await page.getByRole("button", { name: "Customize dashboard appearance" }).click();
  await page.getByRole("radio", { name: "Contain" }).click();
  await page.getByRole("button", { name: "Save dashboard style" }).click();
  await expect(page.getByRole("button", { name: "Save dashboard style" })).toHaveCount(0);
  await page.reload();
  await expect(shell).toHaveAttribute("data-dashboard-canvas", "image");
  expect(
    await shell.locator(".app-content").evaluate((el) => getComputedStyle(el).backgroundSize),
  ).toBe("contain");
  await page.screenshot({ path: evidencePath("HEL-2083", "owner-contain-1280-light.png") });

  // Share-token viewer and an anonymous viewer of a public dashboard.
  const share = await request.post(`/api/dashboards/${board.dashboardId}/share-tokens`, {
    data: {},
    headers: CSRF,
  });
  expect(share.status()).toBe(201);
  const { token } = (await share.json()) as { token: string };
  const grant = await request.post(`/api/dashboards/${board.dashboardId}/permissions`, {
    data: { role: "viewer" },
    headers: CSRF,
  });
  expect(grant.status()).toBe(201);

  // The viewer page itself needs a share token (an anonymous browser load is the denied page); the anonymous caller of a
  // public dashboard is the API's: it gets exactly kind/uploadId/fit and the public upload route serves the bytes.
  const anonymous = await playwright.request.newContext({ baseURL });
  const anonymousList = await anonymous.get(`/api/dashboards/${board.dashboardId}/panels`);
  expect(anonymousList.status()).toBe(200);
  const anonymousCanvas = (
    (await anonymousList.json()) as { dashboardBackground: { canvas: Record<string, unknown> } }
  ).dashboardBackground.canvas;
  expect(Object.keys(anonymousCanvas).sort()).toEqual(["fit", "kind", "uploadId"]);
  expect(anonymousCanvas.uploadId).toBe(uploadId);
  expect((await anonymous.get(`/api/uploads/image/${uploadId}`)).status()).toBe(200);
  await anonymous.dispose();

  for (const [name, url] of [
    ["share-token", `/dashboards/${board.dashboardId}/panels?token=${token}`],
  ] as const) {
    const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
    const viewer = await context.newPage();
    await viewer.addInitScript(() => window.localStorage.setItem("helio-theme", "light"));
    await viewer.goto(url);
    const host = viewer.locator(".public-dashboard-canvas");
    await expect(host, name).toHaveAttribute("data-dashboard-canvas", "image", { timeout: 30_000 });
    await expect(host).toHaveAttribute("data-dashboard-scrim", "");
    const paint = await host.evaluate((el) => getComputedStyle(el, "::before").backgroundImage);
    expect(paint, `${name} paints through the public upload route`).toContain(
      `/api/uploads/image/${uploadId}`,
    );
    const served = await viewer.request.get(`/api/uploads/image/${uploadId}`);
    expect(served.status()).toBe(200);
    // `contain`: the square image leaves the theme base at the viewport's left edge (not the user's canvas style).
    await viewer.waitForTimeout(800);
    const letterbox = await meanColor(viewer, { x: 2, y: 450, width: 6, height: 6 });
    expect(
      MAX_DELTA(letterbox, THEME_BASE.light),
      `${name} letterbox is the theme base`,
    ).toBeLessThanOrEqual(3);
    await viewer.screenshot({
      path: evidencePath("HEL-2083", `share-${name}-contain-1280-light.png`),
    });
    await context.close();
  }
});

test("an editor grantee sees the owner-only copy and no upload control", async ({
  page,
  request,
  browser,
  playwright,
  baseURL,
}) => {
  await loginFor(page, request, "image-editor-owner");
  const board = await seedBoard(request, NONE, "image-editor-owner");
  const uploadId = await uploadSolidImage(request, [30, 90, 200]);
  const patched = await request.patch(`/api/dashboards/${board.dashboardId}`, {
    data: { appearance: { ...NONE, canvas: { kind: "image", uploadId, fit: "cover" } } },
    headers: CSRF,
  });
  expect(patched.status(), await patched.text()).toBe(200);

  const editorRequest = await playwright.request.newContext({ baseURL });
  const credentials = await registerUser(editorRequest, {
    prefix: "hel2083",
    label: "image-editor",
    displayName: "HEL2083",
  });
  const editorId = await currentUserId(editorRequest);
  const grant = await request.post(`/api/dashboards/${board.dashboardId}/permissions`, {
    data: { granteeId: editorId, role: "editor" },
    headers: CSRF,
  });
  expect(grant.status(), await grant.text()).toBe(201);

  const context = await browser.newContext({ viewport: { width: 1280, height: 900 } });
  const editorPage = await context.newPage();
  await loginThenIsolate(editorPage, credentials);
  await editorPage.goto(`/dashboards/${board.dashboardId}`);
  await expect(editorPage.locator(".app-shell")).toHaveAttribute("data-dashboard-canvas", "image", {
    timeout: 30_000,
  });
  await editorPage.getByRole("button", { name: "Customize dashboard appearance" }).click();
  await editorPage.getByRole("radio", { name: "Image" }).click();
  await expect(
    editorPage.getByText("Only the dashboard owner can change the background image."),
  ).toBeVisible();
  await expect(editorPage.getByLabel("Upload background image")).toHaveCount(0);
  await editorPage.screenshot({ path: evidencePath("HEL-2083", "editor-grantee-copy.png") });
  await context.close();
  await editorRequest.dispose();
});
