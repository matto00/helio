import { expect, type APIRequestContext, type Page } from "@playwright/test";

import { CSRF_HEADER, currentUserId, registerAndLogin, type Credentials } from "./auth";
import { setUserTierForTest } from "./historySeed";
import { evidencePath } from "./evidencePath";
import { setTheme, type Theme } from "./hel2034-spacing";

// HEL-514: shared helpers of the Google Sheets specs (hel514-google-sheets-*.spec.ts). Only the Google legs are stubbed in the browser:
// the consent url (the app's own landing, D12's real target) and the grant status. A screenshot per state lands under the gitignored
// e2e-evidence/HEL-514 (HEL514_SHOT=1 turns them on).
export const AUTH = { prefix: "hel514", displayName: "HEL-514", domain: "example.test" } as const;
export const CSRF = { [CSRF_HEADER]: "1" };
export const GOOGLE_CONSENT_URL = "https://accounts.google.com/o/oauth2/v2/auth?state=stub";
export const SHEET_URL = "https://docs.google.com/spreadsheets/d/1AbC_def-123/edit#gid=0";
export const VIEWPORTS = [
  { name: "desktop", size: { width: 1280, height: 800 } },
  { name: "phone", size: { width: 390, height: 844 } },
] as const;

/** HEL-2216 D9 set-up: Google Sheets is on for the OWNER tier only on the e2e backend (scripts/e2e-backend.sh). Registers and signs in as
 *  `registerAndLogin` does, then sets exactly this one new user to the owner tier; the next full page load (every spec's `page.goto`)
 *  fetches `/me` and the brand list with the owner tier. A lane needs the lane DATABASE_URL/DB_USER exported (see the header of
 *  hel2216-feature-flag-sheets-tile.spec.ts). Test set-up only: no expectation of any Sheets spec changes. */
export async function registerSheetsOwner(
  page: Page,
  request: APIRequestContext,
  options: Parameters<typeof registerAndLogin>[2],
): Promise<Credentials> {
  const credentials = await registerAndLogin(page, request, options);
  setUserTierForTest(await currentUserId(request), "owner");
  return credentials;
}

export async function shot(page: Page, name: string): Promise<void> {
  if (!process.env.HEL514_SHOT) return;
  await page.screenshot({ path: evidencePath("HEL-514", `${name}.png`) });
}

export async function horizontalOverflow(page: Page): Promise<number> {
  return page.evaluate(() => {
    const dialog = document.querySelector("dialog[open]");
    return Math.max(
      document.documentElement.scrollWidth - document.documentElement.clientWidth,
      dialog ? dialog.scrollWidth - dialog.clientWidth : 0,
    );
  });
}

export async function createSheetsConnector(request: APIRequestContext): Promise<string> {
  const res = await request.post("/api/connectors", {
    headers: CSRF,
    data: {
      name: "Google Sheets",
      kind: "rest_api",
      baseUrl: "https://sheets.googleapis.com/v4",
      config: { authType: "oauth2", oauthProvider: "google_sheets", brand: "google_sheets" },
      credential: "",
    },
  });
  expect(res.status()).toBe(201);
  return ((await res.json()) as { id: string }).id;
}

export async function openSheetsForm(page: Page, theme: Theme): Promise<void> {
  await page.goto("/sources");
  await setTheme(page, theme);
  await page.goto("/sources");
  await page.locator("#app-main-content").getByRole("button", { name: "Add source" }).click();
  await page.getByRole("dialog").waitFor();
  await page
    .getByRole("radiogroup", { name: "Source type" })
    .getByRole("radio", { name: "Google Sheets" })
    .click();
  await expect(page.getByLabel("Spreadsheet")).toBeVisible();
}

export async function fillSheetsForm(page: Page, name: string): Promise<void> {
  await page.locator("#source-name-brand").fill(name);
  await page.getByRole("combobox", { name: "Connector" }).click();
  await page.getByRole("option", { name: /Google Sheets/ }).click();
  await page.getByLabel("Spreadsheet").fill(SHEET_URL);
  await page.getByLabel("Tab").fill("Sheet1");
  await page.getByLabel("Range").fill("A1:D10");
}

// HEL-2233: the bound for ONE Google round trip (click, stubbed 302, a cold full-page load of the dev app at /home, the client
// navigation back to /sources, the reopened modal). Measured on CI (root-cause.md): the document-to-first-API gap of that load is
// 3.64-4.21 s (five CI traces) against 3.2-3.7 s for the same test's own page.goto, and the whole trip ends about 4.6-5.1 s after
// the click; locally it is ~2 s. 20 s is about 4x the slowest measured trip: it fits a slow runner and still fails fast on a trip that never lands. It is
// deliberately not the 120/180 s test timeout.
export const ROUND_TRIP_BOUND_MS = 20_000;

/**
 * Presses "Connect Google Sheets" and returns once the app is back on /sources with the Add source modal open again.
 *
 * The landing wait is ARMED BEFORE the click. The old `click(); waitForURL(/\/sources/)` raced: the click's navigation has not
 * committed yet, the page is still on /sources, so `waitForURL` resolved at once and the next assertion had only the default 5 s
 * to cover the whole cold load (HEL-2233). Armed first, the wait cannot miss a fast trip and cannot resolve on the old URL.
 */
export async function connectAndReturn(page: Page): Promise<void> {
  const landed = page.waitForURL(/\?googleSheets=connected/, {
    timeout: ROUND_TRIP_BOUND_MS,
    waitUntil: "commit",
  });
  // Promise.all observes both promises, so a click that throws never leaves `landed` as an unhandled rejection.
  await Promise.all([landed, page.getByRole("button", { name: "Connect Google Sheets" }).click()]);
  await page.waitForURL(/\/sources/, { timeout: ROUND_TRIP_BOUND_MS });
  await expect(page.getByRole("dialog")).toBeVisible({ timeout: ROUND_TRIP_BOUND_MS });
}

/** Stubs only the Google legs: status (follows `grant.on`), the consent url (the app's own landing) and nothing else. */
export async function stubGoogle(page: Page, grant: { on: boolean }): Promise<void> {
  await page.route("**/api/google-sheets/oauth", async (route) => {
    if (route.request().method() === "GET") {
      await route.fulfill({
        json: grant.on
          ? { connected: true, scopes: ["spreadsheets.readonly"] }
          : { connected: false },
      });
    } else {
      await route.continue();
    }
  });
  // The real start answer's shape (schemas/auth/google-oauth-start-response.schema.json). The browser then goes to Google; that
  // host is routed to the app's own landing, which is where the real callback redirects.
  await page.route("**/api/google-sheets/oauth/start", async (route) => {
    grant.on = true;
    await route.fulfill({ json: { authorizationUrl: GOOGLE_CONSENT_URL } });
  });
  await page.route("https://accounts.google.com/**", async (route) => {
    await route.fulfill({
      status: 302,
      headers: { location: new URL("/home?googleSheets=connected", page.url()).href },
    });
  });
}
