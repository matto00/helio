import { expect, test } from "@playwright/test";

import { registerAndLogin } from "./support/auth";
import {
  AUTH,
  SHEET_URL,
  VIEWPORTS,
  createSheetsConnector,
  fillSheetsForm,
  horizontalOverflow,
  openSheetsForm,
  shot,
  stubGoogle,
} from "./support/hel514Sheets";

// HEL-514: what the Sheets form does after the return from Google while the connector list is slow or failed: Create waits, Retry, and
// focus that is only put back when it was lost.
for (const vp of VIEWPORTS) {
  test.describe(`HEL-514 Google Sheets source, ${vp.name}`, () => {
    test("after the return, Create waits for a slow connector list instead of claiming no connector (probe-confirmed defect)", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerAndLogin(page, request, { ...AUTH, label: `slow-${vp.name}` });
      await page.setViewportSize(vp.size);
      await createSheetsConnector(request);
      await stubGoogle(page, { on: false });
      let creates = 0;
      page.on("request", (req) => {
        if (req.method() === "POST" && new URL(req.url()).pathname === "/api/sources") creates += 1;
      });
      await openSheetsForm(page, "light");
      await fillSheetsForm(page, "Slow list");
      // Hold the connector list from the moment Connect is pressed until released: the page loads fresh on the return.
      let release: () => void = () => {};
      const gate = new Promise<void>((r) => (release = r));
      await page.route("**/api/connectors", async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        await gate;
        return route.fallback();
      });
      await page.getByRole("button", { name: "Connect Google Sheets" }).click();
      await page.waitForURL(/\/sources/);
      await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
      await expect(page.getByText("Loading your selected connector…")).toBeVisible();
      await expect(page.getByRole("button", { name: "Create source" })).toBeDisabled();
      await page.getByLabel("Range").press("Enter");
      await expect(page.getByText("A Connector is required.")).toHaveCount(0);
      expect(creates, "nothing is sent while the list loads").toBe(0);
      await shot(page, `${vp.name}-connector-loading`);
      release();
      await expect(page.getByRole("button", { name: "Create source" })).toBeEnabled();
      await page.getByRole("button", { name: "Create source" }).click();
      await expect(page.getByText(/Created, but the sheet could not be read yet/)).toBeVisible();
      expect(creates).toBe(1);
    });

    test("after the return, a failed connector list shows the failure with Retry, and Retry restores the connector", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerAndLogin(page, request, { ...AUTH, label: `fail-${vp.name}` });
      await page.setViewportSize(vp.size);
      await createSheetsConnector(request);
      await stubGoogle(page, { on: false });
      let creates = 0;
      page.on("request", (req) => {
        if (req.method() === "POST" && new URL(req.url()).pathname === "/api/sources") creates += 1;
      });
      await openSheetsForm(page, "light");
      await fillSheetsForm(page, "Failed list");
      let listUp = false;
      let listGets = 0;
      await page.route("**/api/connectors", async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        listGets += 1;
        if (listUp) return route.fallback();
        return route.fulfill({ status: 500, json: { error: "down" } });
      });
      await page.getByRole("button", { name: "Connect Google Sheets" }).click();
      await page.waitForURL(/\/sources/);
      const dialog = page.getByRole("dialog");
      await expect(
        dialog.getByRole("alert").filter({ hasText: "Your connectors could not be loaded." }),
      ).toBeVisible();
      await expect(dialog.getByText(/Connector exists yet/)).toHaveCount(0);
      await shot(page, `${vp.name}-list-failed`);
      expect(await horizontalOverflow(page), "list-failed overflow").toBeLessThanOrEqual(0);

      // Retry while the list is still down: the failure stays and Retry is usable again (keyboard).
      const gets = listGets;
      await dialog.getByRole("button", { name: "Retry" }).focus();
      await page.keyboard.press("Enter");
      await expect.poll(() => listGets).toBe(gets + 1);
      await expect(dialog.getByRole("button", { name: "Retry" })).toBeEnabled();
      await expect(dialog.getByRole("button", { name: "Retry" })).toBeFocused();
      expect(creates).toBe(0);

      // Retry once the list is back: the restored connector resolves, focus lands on the picker, Create sends one request.
      listUp = true;
      await page.keyboard.press("Enter");
      await expect(dialog.getByRole("combobox", { name: "Connector" })).toContainText(
        "Google Sheets",
      );
      await expect(dialog.getByRole("combobox", { name: "Connector" })).toBeFocused();
      await expect(dialog.getByRole("button", { name: "Create source" })).toBeEnabled();
      await dialog.getByRole("button", { name: "Create source" }).click();
      await expect(page.getByText(/Created, but the sheet could not be read yet/)).toBeVisible();
      expect(creates).toBe(1);
    });

    test("failed list, user typing elsewhere during Retry keeps focus; after Retry the connector message goes with the pick and Create works", async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await registerAndLogin(page, request, { ...AUTH, label: `typing-${vp.name}` });
      await page.setViewportSize(vp.size);
      await createSheetsConnector(request);
      await stubGoogle(page, { on: false });
      let creates = 0;
      page.on("request", (req) => {
        if (req.method() === "POST" && new URL(req.url()).pathname === "/api/sources") creates += 1;
      });
      await openSheetsForm(page, "light");
      // No connector chosen before Connect: the return restores none.
      await page.locator("#source-name-brand").fill("Typing");
      await page.getByLabel("Spreadsheet").fill(SHEET_URL);
      await page.getByLabel("Tab").fill("Sheet1");
      await page.getByLabel("Range").fill("A1:D10");
      let mode: "down" | "hold" | "up" = "down";
      let release: () => void = () => {};
      const gate = new Promise<void>((r) => (release = r));
      await page.route("**/api/connectors", async (route) => {
        if (route.request().method() !== "GET") return route.fallback();
        if (mode === "down") return route.fulfill({ status: 500, json: { error: "down" } });
        if (mode === "hold") await gate;
        return route.fallback();
      });
      await page.getByRole("button", { name: "Connect Google Sheets" }).click();
      await page.waitForURL(/\/sources/);
      const dialog = page.getByRole("dialog");
      await dialog.getByRole("button", { name: "Create source" }).click();
      await expect(dialog.getByText("A Connector is required.")).toBeVisible();
      mode = "hold";
      await dialog.getByRole("button", { name: "Retry" }).focus();
      await page.keyboard.press("Enter");
      await expect(dialog.getByRole("button", { name: "Retrying…" })).toBeVisible();
      // The user moves to Tab and types while the list is on its way: focus must stay there.
      await page.getByLabel("Tab").focus();
      await page.keyboard.type("9");
      release();
      await expect(dialog.getByRole("combobox", { name: "Connector" })).toBeVisible();
      await page.keyboard.type("8");
      await expect(page.getByLabel("Tab")).toHaveValue("Sheet198");
      await expect(page.getByLabel("Tab")).toBeFocused();
      // The message is about a connector that is still not chosen, so it stays until one is picked, then goes.
      await expect(dialog.getByText("A Connector is required.")).toBeVisible();
      await page.getByLabel("Tab").fill("Sheet1");
      await dialog.getByRole("combobox", { name: "Connector" }).click();
      await page.getByRole("option", { name: /Google Sheets/ }).click();
      await expect(dialog.getByText("A Connector is required.")).toHaveCount(0);
      await dialog.getByRole("button", { name: "Create source" }).click();
      await expect(page.getByText(/Created, but the sheet could not be read yet/)).toBeVisible();
      expect(creates).toBe(1);
    });
  });
}
