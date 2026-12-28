// HEL-2257: the Twitch tile and form against the real backend. The e2e backend (scripts/e2e-backend.sh) turns `twitchSource` on for the owner
// tier only, with placeholder TWITCH_* values. Twitch is never called: no test completes a consent or loads a consent page. Each test has its
// own throwaway user (recorded for the run's teardown). In a lane, start the backend with `scripts/e2e-backend.sh lane-start`.

import { expect, test, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER, registerAndLogin } from "./support/auth";
import { evidencePath } from "./support/evidencePath";
import { setTheme } from "./support/hel2034-spacing";
import { horizontalOverflow, registerSheetsOwner } from "./support/hel514Sheets";

const AUTH = { prefix: "hel2257", displayName: "HEL-2257", domain: "example.test" } as const;
const CSRF = { [CSRF_HEADER]: "1" };
const DESKTOP = { width: 1440, height: 900 } as const;
const PHONE = { width: 390, height: 844 } as const;

async function openAddSource(page: Page) {
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  const dialog = page.getByRole("dialog");
  await expect(dialog.getByRole("radiogroup", { name: "Source type" })).toBeVisible();
  return dialog;
}

async function registerOwner(page: Page, request: APIRequestContext, label: string) {
  await registerSheetsOwner(page, request, { ...AUTH, label });
}

test.describe("HEL-2257 Twitch source", () => {
  test("flag off: no tile, connecting refused, and the status says nothing is connected", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerAndLogin(page, request, { ...AUTH, label: "off", isolate: true });
    const dialog = await openAddSource(page);
    await expect(dialog.getByRole("radio", { name: "REST API" })).toBeVisible();
    await expect(dialog.getByRole("radio", { name: "Twitch" })).toHaveCount(0);
    const status = await request.get("/api/twitch/oauth");
    expect(status.status()).toBe(200);
    expect(await status.json()).toEqual({ connected: false, reconnectNeeded: false });
    const start = await request.post("/api/twitch/oauth/start", { headers: CSRF });
    expect(start.status()).toBe(403);
    expect(((await start.json()) as { code?: string }).code).toBe("FEATURE_OFF");
  });

  for (const theme of ["light", "dark"] as const) {
    for (const viewport of [DESKTOP, PHONE]) {
      test(`the form before connecting, ${theme} ${viewport.width}px`, async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await page.setViewportSize(viewport);
        await registerOwner(page, request, `form-${theme}-${viewport.width}`);
        await setTheme(page, theme);
        const dialog = await openAddSource(page);
        await dialog.getByRole("radio", { name: "Twitch" }).click();
        await expect(dialog.getByRole("button", { name: "Connect Twitch" })).toBeVisible();
        await expect(dialog.getByRole("button", { name: "Create source" })).toBeDisabled();
        await dialog.getByRole("combobox", { name: "Data" }).click();
        await page.getByRole("option", { name: "Recent followers" }).click();
        const note = dialog.getByTestId("twitch-privacy-note");
        await expect(note).toContainText("other people's names");
        await note.scrollIntoViewIfNeeded();
        await expect(note).toBeInViewport();
        expect(await horizontalOverflow(page)).toBe(0);
        if (process.env.HEL2257_SHOT) {
          await page.screenshot({
            path: evidencePath("HEL-2257", `form-${theme}-${viewport.width}.png`),
          });
        }
      });
    }
  }

  test("an owner without a grant: status, start and a create that stores nothing", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerOwner(page, request, "api");
    const status = await request.get("/api/twitch/oauth");
    expect(await status.json()).toEqual({ connected: false, reconnectNeeded: false });

    // The e2e backend runs with HELIO_APP_URL blank, so Connect is the curated "not configured".
    const start = await request.post("/api/twitch/oauth/start", { headers: CSRF });
    expect(start.status()).toBe(503);

    const create = await request.post("/api/sources", {
      headers: CSRF,
      data: { name: "tw", type: "twitch", config: { dataset: "current_stream" } },
    });
    expect(create.status()).toBe(400);
    expect(((await create.json()) as { message?: string }).message).toContain(
      "Twitch is not connected",
    );
  });
});
