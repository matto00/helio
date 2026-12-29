import { expect, test } from "@playwright/test";

import { registerUser } from "./support/auth";
import { cells } from "./support/nightly";
import {
  AUTH,
  registerSheetsOwner,
  CSRF,
  GOOGLE_CONSENT_URL,
  SHEET_URL,
  VIEWPORTS,
  connectAndReturn,
  createSheetsConnector,
  fillSheetsForm,
  horizontalOverflow,
  openSheetsForm,
  shot,
  stubGoogle,
} from "./support/hel514Sheets";

// HEL-514: the Google round trip (values return, a failed read offers Reconnect, a good read closes), ownership of the saved record,
// disconnect against the real backend, and the API create with no grant.
// The round trip reads no colour: one theme per size.
for (const vp of VIEWPORTS) {
  test.describe(`HEL-514 Google Sheets source, ${vp.name}`, () => {
    test(
      "round trip: values return after Google, a failed read offers Reconnect, a good read closes",
      {
        tag: "@nightly",
      },
      async ({ page, request }) => {
        test.setTimeout(180_000);
        await registerSheetsOwner(page, request, {
          ...AUTH,
          label: `trip-${vp.name}`,
          isolate: true,
        });
        await page.setViewportSize(vp.size);
        await createSheetsConnector(request);
        const grant = { on: false };
        await stubGoogle(page, grant);
        let creates = 0;
        page.on("request", (req) => {
          if (req.method() === "POST" && new URL(req.url()).pathname === "/api/sources")
            creates += 1;
        });

        const desktop = vp.name === "desktop";
        // sweep: desktop and phone use different modal layouts
        for (const theme of cells<"light" | "dark">(
          [desktop ? "light" : "dark"],
          [desktop ? "dark" : "light"],
        )) {
          grant.on = false;
          creates = 0;
          const name = `Orders ${vp.name} ${theme}`;
          await openSheetsForm(page, theme);
          await fillSheetsForm(page, name);

          // Back from Google (the landing wait is armed before the click, HEL-2233): the Add source modal is open again with what
          // they typed, and the grant now reads connected.
          await connectAndReturn(page);
          await expect(page.getByLabel("Spreadsheet")).toHaveValue(SHEET_URL);
          await expect(page.getByLabel("Tab")).toHaveValue("Sheet1");
          await expect(page.getByLabel("Range")).toHaveValue("A1:D10");
          await expect(page.locator("#source-name-brand")).toHaveValue(name);
          await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
          await shot(page, `${vp.name}-${theme}-returned`);
          expect(await horizontalOverflow(page), `${theme} returned overflow`).toBeLessThanOrEqual(
            0,
          );

          // Real backend, no real grant: the source is created and the read fails with the server's own text.
          const created = page.waitForResponse(
            (r) => r.request().method() === "POST" && new URL(r.url()).pathname === "/api/sources",
          );
          await page.getByRole("button", { name: "Create source" }).click();
          const body = (await (await created).json()) as { fetchError?: string };
          expect(body.fetchError, "the real backend reports the unread sheet").toBeTruthy();
          await expect(
            page.getByText("Created, but the sheet could not be read yet:"),
          ).toBeVisible();
          await expect(page.getByText(body.fetchError as string)).toBeVisible();
          await expect(page.getByRole("button", { name: "Reconnect Google Sheets" })).toBeVisible();
          await expect(page.getByRole("button", { name: "Create source" })).toHaveCount(0);
          expect(creates, "Create is never offered a second time").toBe(1);
          await shot(page, `${vp.name}-${theme}-unread`);
          expect(await horizontalOverflow(page), `${theme} unread overflow`).toBeLessThanOrEqual(0);
          await page
            .getByRole("dialog")
            .getByRole("button", { name: "Close", exact: true })
            .last()
            .click();
          await expect(page.getByRole("dialog")).toHaveCount(0);

          // A good read (the create answer is the real one with the read failure removed): the toast, and the modal closes.
          await page.route("**/api/sources", async (route) => {
            if (route.request().method() !== "POST") return route.fallback();
            const real = await route.fetch();
            const json = (await real.json()) as { fetchError?: string };
            delete json.fetchError;
            return route.fulfill({ response: real, json });
          });
          await openSheetsForm(page, theme);
          await fillSheetsForm(page, `${name} ok`);
          await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
          await page.getByRole("button", { name: "Create source" }).click();
          await expect(
            page.getByLabel("Notifications").getByText(`Data source "${name} ok" created.`),
          ).toBeVisible();
          await expect(page.getByRole("dialog")).toHaveCount(0);
          await shot(page, `${vp.name}-${theme}-created`);
          await page.unroute("**/api/sources");
        }
      },
    );
  });
}

test.describe("HEL-514 Google Sheets source, ownership and API", () => {
  test("a record saved by one user is not shown to a second user on the same tab", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "owner-a" });
    await createSheetsConnector(request);
    await page.route("**/api/google-sheets/oauth/start", (route) =>
      route.fulfill({ json: { authorizationUrl: GOOGLE_CONSENT_URL } }),
    );
    await page.route("https://accounts.google.com/**", (route) =>
      route.fulfill({ contentType: "text/html", body: "<html><body>Google</body></html>" }),
    );
    await openSheetsForm(page, "light");
    await fillSheetsForm(page, "First user's sheet");
    await page.getByRole("button", { name: "Connect Google Sheets" }).click();
    await page.waitForURL(/accounts\.google\.com/);

    // The first user's record is in this tab's sessionStorage. Swap the browser session to a second user without the app seeing
    // a sign-out (a sign-out wipes the record, which is the other, separately tested, guard).
    await registerUser(page.request, { ...AUTH, label: "owner-b" });
    await page.goto("/home?googleSheets=connected");
    await expect(page.getByRole("heading", { name: /home/i }).first()).toBeVisible();
    await expect(page.getByRole("dialog")).toHaveCount(0);
    await expect(page.getByText("First user's sheet")).toHaveCount(0);
    const left = await page.evaluate(() =>
      window.sessionStorage.getItem("helio.googleSheets.return"),
    );
    expect(left, "the other user's record is dropped, not kept").toBeNull();
    await shot(page, "second-user-no-restore");
  });

  test("disconnect is a real 204 and the form returns to the connect state", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    await registerSheetsOwner(page, request, { ...AUTH, label: "disconnect", isolate: true });
    await createSheetsConnector(request);
    const grant = { on: true };
    await stubGoogle(page, grant);
    let status = 0;
    await page.route("**/api/google-sheets/oauth", async (route) => {
      if (route.request().method() !== "DELETE") return route.fallback();
      const real = await route.fetch();
      status = real.status();
      grant.on = false;
      return route.fulfill({ response: real });
    });
    await openSheetsForm(page, "dark");
    await expect(page.getByText("Google Sheets is connected.")).toBeVisible();
    await page.getByRole("button", { name: "Disconnect" }).click();
    await expect(page.getByText("Connect your Google account")).toBeVisible();
    await expect(page.getByRole("button", { name: "Connect Google Sheets" })).toBeFocused();
    expect(status).toBe(204);
    await shot(page, "disconnected");
  });

  test("API: a Sheets source created with no grant exists and carries the read failure", async ({
    page,
    request,
  }) => {
    await registerSheetsOwner(page, request, { ...AUTH, label: "api" });
    const connectorId = await createSheetsConnector(request);
    const res = await request.post("/api/sources", {
      headers: CSRF,
      data: {
        name: "API sheet",
        type: "rest_api",
        config: {
          connectorId,
          parameters: { spreadsheetId: "1AbC_def-123", tab: "Sheet1", range: "A1:D10" },
        },
      },
    });
    expect(res.status()).toBe(201);
    const body = (await res.json()) as { source: { id: string }; fetchError?: string };
    expect(body.source.id).toBeTruthy();
    expect(body.fetchError).toBeTruthy();
  });
});
