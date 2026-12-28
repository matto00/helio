import { expect, test } from "@playwright/test";

import { THEMES } from "./support/hel2034-spacing";
import {
  AUTH,
  registerSheetsOwner,
  SHEET_URL,
  VIEWPORTS,
  createSheetsConnector,
  fillSheetsForm,
  horizontalOverflow,
  openSheetsForm,
  shot,
  stubGoogle,
} from "./support/hel514Sheets";

// HEL-514: the Google Sheets form at desktop and phone width, both themes: no grant and the real 503, and the keyboard-only create.
for (const vp of VIEWPORTS) {
  test.describe(`HEL-514 Google Sheets source, ${vp.name}`, () => {
    test("no grant: Create is disabled; Connect against the real backend says it is not available yet", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerSheetsOwner(page, request, {
        ...AUTH,
        label: `nogrant-${vp.name}`,
        isolate: true,
      });
      await page.setViewportSize(vp.size);
      await createSheetsConnector(request);
      for (const theme of THEMES) {
        await openSheetsForm(page, theme);
        await expect(page.getByText("Connect your Google account")).toBeVisible();
        await expect(page.getByRole("button", { name: "Create source" })).toBeDisabled();
        await shot(page, `${vp.name}-${theme}-no-grant`);
        expect(await horizontalOverflow(page), `${theme} no-grant overflow`).toBeLessThanOrEqual(0);
        await page.getByRole("button", { name: "Connect Google Sheets" }).click();
        await expect(page.getByText("Google Sheets is not available yet.")).toBeVisible();
        // The pressed button is gone: focus moved into the grant panel, not to <body>.
        await expect(page.locator(".google-sheets-grant")).toBeFocused();
        await shot(page, `${vp.name}-${theme}-unavailable`);
        expect(await horizontalOverflow(page), `${theme} 503 overflow`).toBeLessThanOrEqual(0);
        await page.keyboard.press("Escape");
      }
    });

    test("keyboard only: the name error clears, Enter submits once, focus lands in the unread state", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerSheetsOwner(page, request, {
        ...AUTH,
        label: `keys-${vp.name}`,
        isolate: true,
      });
      await page.setViewportSize(vp.size);
      await createSheetsConnector(request);
      await stubGoogle(page, { on: true });
      let creates = 0;
      page.on("request", (req) => {
        if (req.method() === "POST" && new URL(req.url()).pathname === "/api/sources") creates += 1;
      });
      await openSheetsForm(page, "light");
      await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
      // Everything but the name.
      await page.getByRole("combobox", { name: "Connector" }).click();
      await page.getByRole("option", { name: /Google Sheets/ }).click();
      await page.getByLabel("Spreadsheet").fill(SHEET_URL);
      await page.getByLabel("Tab").fill("Sheet1");
      await page.getByLabel("Range").fill("A1:D10");

      await page.getByLabel("Range").press("Enter");
      await expect(page.getByText("Name is required.")).toBeVisible();
      expect(creates, "Enter with no name sends nothing").toBe(0);
      await expect(page.locator("#source-name-brand")).toBeFocused();
      await page.keyboard.type("Keys sheet");
      await expect(page.getByText("Name is required.")).toHaveCount(0);
      await shot(page, `${vp.name}-name-error-cleared`);

      // Enter in the name field submits, once, even if pressed twice quickly.
      await page.keyboard.press("Enter");
      await page.keyboard.press("Enter");
      await expect(page.getByText(/Created, but the sheet could not be read yet/)).toBeVisible();
      expect(creates, "Enter creates exactly one source").toBe(1);
      await expect(page.getByRole("alert").filter({ hasText: "Created, but" })).toBeVisible();
      await expect(page.getByRole("group", { name: "Source created, not yet read" })).toBeFocused();
      await shot(page, `${vp.name}-unread-focused`);
    });

    test("a create still running when the user picks another tile is said where they are, and the modal and their typing stay", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerSheetsOwner(page, request, {
        ...AUTH,
        label: `detached-${vp.name}`,
        isolate: true,
      });
      await page.setViewportSize(vp.size);
      await createSheetsConnector(request);
      await stubGoogle(page, { on: true });
      let release: () => void = () => {};
      const gate = new Promise<void>((r) => (release = r));
      await page.route("**/api/sources", async (route) => {
        if (route.request().method() !== "POST") return route.fallback();
        await gate;
        return route.fallback();
      });
      await openSheetsForm(page, "light");
      await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
      await fillSheetsForm(page, "Detached sheet");
      await page.getByRole("button", { name: "Create source" }).click();
      await expect(page.getByRole("button", { name: "Creating…" })).toBeVisible();
      // Another tile, and typing there, while the create is running.
      const dialog = page.getByRole("dialog");
      await dialog
        .getByRole("radiogroup", { name: "Source type" })
        .getByRole("radio", { name: "Text/Markdown" })
        .click();
      await dialog.getByLabel("Source name").fill("Notes I am typing");
      release();
      // The real backend has no grant, so the source is created and the read fails: the server's text is said as a toast.
      const toast = page.getByLabel("Notifications");
      await expect(
        toast.getByText(/Created "Detached sheet", but the sheet could not be read yet:/),
      ).toBeVisible();
      await expect(dialog).toBeVisible();
      await expect(dialog.getByLabel("Source name")).toHaveValue("Notes I am typing");
      await shot(page, `${vp.name}-detached-result`);
    });
  });
}
