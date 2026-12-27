// HEL-2283: reconnect from a Twitch source's page, and disconnect in Settings while `twitchSource` is off, against the real backend.
//
// Twitch is never called, and these are the rules that keep it so:
//   - the grant is a row inserted for the test's own user with `access_credential_id` NULL (a real DELETE then has no token to revoke
//     with), a placeholder refresh credential for "connected" and none for "reconnect needed", validated "just now" so the background
//     check does not claim it;
//   - the source is inserted too, because a create reads Twitch;
//   - Preview is pressed over a usable grant only with the preview route stubbed;
//   - `POST /api/twitch/oauth/start` is stubbed (the e2e backend answers it 503) and the consent page is fulfilled in the browser.
// Flag off is a free-tier user (the e2e backend turns `twitchSource` on for the owner tier only). Each test has its own user. In a lane,
// start the backend with `scripts/e2e-backend.sh lane-start` and export the lane DATABASE_URL and DB_USER.

import { randomUUID } from "node:crypto";

import { expect, test, type APIRequestContext, type Locator, type Page } from "@playwright/test";

import { currentUserId, registerAndLogin } from "./support/auth";
import { psql } from "./support/db.cjs";
import { evidencePath } from "./support/evidencePath";
import { setUserTierForTest } from "./support/historySeed";
import { setTheme, type Theme } from "./support/hel2034-spacing";
import { horizontalOverflow, registerSheetsOwner } from "./support/hel514Sheets";
import { bisectHitExtent } from "./support/touchTargetProbe";

const AUTH = { prefix: "hel2283", displayName: "HEL-2283", domain: "example.test" } as const;
const DESKTOP = { width: 1280, height: 800 } as const;
const PHONE = { width: 390, height: 844 } as const;
const CONSENT_URL = "https://id.twitch.tv/oauth2/authorize?state=stub";

const OFF_TEXT =
  "Twitch is turned off for your account, so this source can't be read. The source and its saved data are kept.";
const REVOKED_TEXT =
  "Twitch access for streamer_one was revoked or expired, so this source can't be read. Reconnect Twitch to read it again.";

/** Runs `sql` as the user (the RLS session setting), refusing a database that does not hold them. */
function asUser(userId: string, sql: string): string[] {
  return psql(`BEGIN;\nSET LOCAL app.current_user_id = '${userId}';\n${sql}\nCOMMIT;`, {
    label: "hel2283",
    anchorUserId: userId,
  });
}

const placeholderCredential = (userId: string, id: string) =>
  `INSERT INTO connector_credentials (id, user_id, name, key_id, wrapped_data_key, nonce_dek, ciphertext, nonce_value)
     VALUES ('${id}', '${userId}', 'twitch:refresh', 'placeholder', '\\x00', '\\x00', '\\x00', '\\x00');`;

function seedGrant(userId: string, state: "connected" | "reconnect", twitchId = "1001") {
  const login = twitchId === "1001" ? "streamer_one" : "streamer_two";
  const credential = state === "connected" ? randomUUID() : null;
  asUser(
    userId,
    `${credential ? placeholderCredential(userId, credential) : ""}
     INSERT INTO twitch_grants (user_id, twitch_user_id, login, scopes, refresh_credential_id, access_credential_id,
                                access_expires_at, last_validated_at, validation_attempted_at)
     VALUES ('${userId}', '${twitchId}', '${login}', 'moderator:read:followers', ${credential ? `'${credential}'` : "NULL"}, NULL,
             now() + interval '4 hours', now(), now());`,
  );
}

function restoreGrant(userId: string) {
  const credential = randomUUID();
  asUser(
    userId,
    `${placeholderCredential(userId, credential)}
     UPDATE twitch_grants SET refresh_credential_id = '${credential}', updated_at = now() WHERE user_id = '${userId}';`,
  );
}

function seedSource(userId: string): string {
  const id = randomUUID();
  const config = JSON.stringify({
    dataset: "current_stream",
    broadcasterId: "1001",
    channel: "streamer_one",
  });
  const schema = JSON.stringify([{ name: "title", type: "string", nullable: true }]);
  asUser(
    userId,
    `INSERT INTO data_sources (id, name, source_type, config, inferred_schema, owner_id, created_at, updated_at)
     VALUES ('${id}', 'My stream', 'twitch', '${config}', '${schema}', '${userId}', now(), now());`,
  );
  return id;
}

const grantRows = (userId: string) =>
  asUser(
    userId,
    `SELECT (SELECT count(*) FROM twitch_grants WHERE user_id = '${userId}')
       || ':' || (SELECT count(*) FROM connector_credentials WHERE user_id = '${userId}');`,
  ).filter((line) => /^\d+:\d+$/.test(line));

async function user(page: Page, request: APIRequestContext, flag: "on" | "off", label: string) {
  if (flag === "on") await registerSheetsOwner(page, request, { ...AUTH, label });
  else await registerAndLogin(page, request, { ...AUTH, label });
  return currentUserId(request);
}

/** Stubs start and the consent page, which lands where the real callback redirects. `onConsent` changes the grant row first. */
async function stubConsent(page: Page, status: string, onConsent: () => void = () => {}) {
  await page.route("**/api/twitch/oauth/start", (route) =>
    route.fulfill({ json: { authorizationUrl: CONSENT_URL } }),
  );
  await page.route("https://id.twitch.tv/**", (route) => {
    onConsent();
    return route.fulfill({
      status: 302,
      headers: { location: new URL(`/home?twitch=${status}`, page.url()).href },
    });
  });
}

/** Keyboard only: Tab until `target` has focus. */
async function tabTo(page: Page, target: Locator) {
  await expect(target).toBeVisible();
  for (let i = 0; i < 80; i += 1) {
    if (await target.evaluate((el) => el === document.activeElement)) return;
    await page.keyboard.press("Tab");
  }
  throw new Error("tabTo: the control is not reachable with Tab");
}

async function openSource(page: Page, id: string, theme: Theme) {
  await setTheme(page, theme);
  await page.goto(`/sources/${id}`);
  await expect(page.getByRole("heading", { name: "My stream", exact: true })).toBeVisible();
}

async function shot(page: Page, name: string) {
  expect(await horizontalOverflow(page)).toBe(0);
  if (process.env.HEL2283_SHOT) {
    await page.screenshot({ path: evidencePath("HEL-2283", `${name}.png`), fullPage: true });
  }
}

/** `neighbour` still answers a tap on its own edge nearest `control`, in the column the control sits in. */
async function stillHittable(control: Locator, neighbour: Locator, edge: "top" | "bottom") {
  const box = (await control.boundingBox())!;
  return neighbour.evaluate(
    (el, { x, edge }) => {
      const rect = el.getBoundingClientRect();
      // 1px inside: the expander may abut the edge exactly, and a half pixel rounds onto it.
      const at = document.elementFromPoint(x, edge === "top" ? rect.top + 1 : rect.bottom - 1);
      return at !== null && el.contains(at);
    },
    { x: box.x + box.width / 2, edge },
  );
}

/** DESIGN.md §3: the control is hit over 44px (less the probe's step) and its expander covers neither neighbour. */
async function expectTouchTarget(
  page: Page,
  control: Locator,
  { above, below }: { above?: Locator; below?: Locator } = {},
) {
  await control.evaluate((el) => el.scrollIntoView({ block: "center" }));
  await bisectHitExtent(page, control, "y");
  await bisectHitExtent(page, control, "x");
  if (above) expect(await stillHittable(control, above, "bottom")).toBe(true);
  if (below) expect(await stillHittable(control, below, "top")).toBe(true);
}

const toast = (page: Page, message: string) => page.getByLabel("Notifications").getByText(message);

const connectedAccounts = (page: Page) => page.getByRole("region", { name: "Connected accounts" });

test.describe("HEL-2283 Twitch reconnect and disconnect", () => {
  for (const theme of ["light", "dark"] as const) {
    for (const viewport of [DESKTOP, PHONE]) {
      const size = `${theme}-${viewport.width}`;

      test(`reconnect from the source's page and back, ${size}`, async ({ page, request }) => {
        test.setTimeout(120_000);
        await page.setViewportSize(viewport);
        const userId = await user(page, request, "on", `back-${size}`);
        seedGrant(userId, "reconnect");
        const id = seedSource(userId);
        await stubConsent(page, "connected", () => restoreGrant(userId));
        await page.route(`**/api/sources/${id}/preview*`, (route) =>
          route.fulfill({ json: { rows: [{ title: "Speedrun night" }] } }),
        );
        await openSource(page, id, theme);

        await expect(page.getByText(REVOKED_TEXT)).toBeVisible();
        const reconnect = page.getByRole("button", { name: "Reconnect Twitch" });
        await tabTo(page, reconnect);
        await shot(page, `source-reconnect-${size}`);
        if (viewport === PHONE) {
          await expectTouchTarget(page, reconnect, {
            above: page.getByText(REVOKED_TEXT),
            below: page.getByRole("region", { name: "Inferred schema" }),
          });
        }
        await page.keyboard.press("Enter");

        await expect(toast(page, "Twitch connected. Preview My stream to check it.")).toBeVisible({
          timeout: 20_000,
        });
        await expect(page).toHaveURL(new RegExp(`/sources/${id}$`));
        await expect(page.getByText(REVOKED_TEXT)).toHaveCount(0);
        await expect(reconnect).toHaveCount(0);
        await page.getByRole("button", { name: "Preview", exact: true }).click();
        await expect(page.getByRole("cell", { name: "Speedrun night" })).toBeVisible();
        await shot(page, `source-returned-${size}`);
      });

      test(`another account is connected, ${size}`, async ({ page, request }) => {
        test.setTimeout(120_000);
        await page.setViewportSize(viewport);
        const userId = await user(page, request, "on", `other-${size}`);
        seedGrant(userId, "connected", "2002");
        const id = seedSource(userId);
        await openSource(page, id, theme);
        await expect(
          page.getByText("This source reads the Twitch channel streamer_one, but streamer_two"),
        ).toBeVisible();
        await expect(page.getByRole("button", { name: "Reconnect Twitch" })).toBeVisible();
        await expect(page.getByRole("button", { name: "Disconnect" })).toHaveCount(0);
        await shot(page, `source-other-account-${size}`);
      });

      test(`flag off: the source's page, then disconnect in Settings, ${size}`, async ({
        page,
        request,
      }) => {
        test.setTimeout(120_000);
        await page.setViewportSize(viewport);
        const userId = await user(page, request, "off", `off-${size}`);
        seedGrant(userId, "connected");
        const id = seedSource(userId);
        await openSource(page, id, theme);

        await expect(page.getByText(OFF_TEXT)).toBeVisible();
        await expect(page.getByText("Your Twitch account streamer_one is still")).toBeVisible();
        await expect(page.getByRole("button", { name: /connect twitch/i })).toHaveCount(0);
        await shot(page, `source-off-${size}`);
        await page.locator("#app-main-content").getByRole("link", { name: "Settings" }).click();

        await expect(page).toHaveURL(/\/settings#connected-accounts$/);
        const section = connectedAccounts(page);
        await expect(section.getByText("Connected as streamer_one.")).toBeVisible();
        await expect(section).toBeInViewport();
        await expect(section.getByText("Your Twitch sources stay")).toBeVisible();
        await expect(
          section.getByText("you can't connect again until it is back on"),
        ).toBeVisible();
        const disconnect = section.getByRole("button", { name: "Disconnect", exact: true });
        await tabTo(page, disconnect);
        await section.scrollIntoViewIfNeeded();
        await shot(page, `settings-off-${size}`);
        if (viewport === PHONE) {
          await expectTouchTarget(page, disconnect, {
            above: section.getByText("you can't connect again until it is back on"),
          });
        }

        await page.keyboard.press("Enter");
        const confirm = section.getByRole("button", { name: "Confirm disconnect Twitch" });
        await expect(confirm).toBeFocused();
        await shot(page, `settings-confirm-${size}`);
        await tabTo(page, section.getByRole("button", { name: "Cancel disconnect Twitch" }));
        await page.keyboard.press("Enter");
        await expect(disconnect).toBeFocused();
        expect(grantRows(userId)).toEqual(["1:1"]);
        await page.keyboard.press("Enter");
        await expect(confirm).toBeFocused();
        await page.keyboard.press("Enter");

        await expect(section.getByText("Twitch is disconnected.")).toBeFocused();
        await shot(page, `settings-disconnected-${size}`);
        expect(grantRows(userId)).toEqual(["0:0"]);
        const status = await request.get("/api/twitch/oauth");
        expect(await status.json()).toEqual({ connected: false, reconnectNeeded: false });
      });
    }

    test(`Settings and the source's page with a revoked grant, ${theme}`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      const userId = await user(page, request, "on", `revoked-${theme}`);
      seedGrant(userId, "reconnect");
      const id = seedSource(userId);
      await setTheme(page, theme);
      for (const viewport of [DESKTOP, PHONE]) {
        await page.setViewportSize(viewport);
        await page.goto("/settings#connected-accounts");
        const section = connectedAccounts(page);
        await expect(
          section.getByText("Access for streamer_one was revoked or expired."),
        ).toBeVisible();
        await expect(
          section.getByText("You can reconnect on the page of a Twitch source, or in Add source."),
        ).toBeVisible();
        await expect(section).toBeInViewport();
        await shot(page, `settings-revoked-${theme}-${viewport.width}`);
      }
      // `twitchSource` is on for owners only, so this turns it off; the next full page load reads it.
      setUserTierForTest(userId, "beta");
      for (const viewport of [DESKTOP, PHONE]) {
        await page.setViewportSize(viewport);
        await openSource(page, id, theme);
        await expect(page.getByText(OFF_TEXT)).toBeVisible();
        await expect(
          page.getByText("Helio still has your Twitch account streamer_one on record."),
        ).toBeVisible();
        await expect(page.getByRole("button", { name: /connect twitch/i })).toHaveCount(0);
        await shot(page, `source-off-revoked-${theme}-${viewport.width}`);
      }
    });
  }

  test("both Retry buttons reach the touch floor at 390px", async ({ page, request }) => {
    test.setTimeout(120_000);
    await page.setViewportSize(PHONE);
    const userId = await user(page, request, "on", "retry");
    const id = seedSource(userId);
    await page.route("**/api/twitch/oauth", (route) => route.fulfill({ status: 500, json: {} }));
    await openSource(page, id, "light");
    await expectTouchTarget(page, page.getByRole("button", { name: "Retry" }), {
      above: page.getByText("Could not check your Twitch connection."),
      below: page.getByRole("region", { name: "Inferred schema" }),
    });
    await page.goto("/settings#connected-accounts");
    const section = connectedAccounts(page);
    await expectTouchTarget(page, section.getByRole("button", { name: "Retry" }), {
      above: section.getByText("Could not check your Twitch connection."),
    });
  });

  test("declined at Twitch: back on the source's page, and able to try again", async ({
    page,
    request,
  }) => {
    test.setTimeout(120_000);
    const userId = await user(page, request, "on", "declined");
    seedGrant(userId, "reconnect");
    const id = seedSource(userId);
    await stubConsent(page, "access_denied");
    await openSource(page, id, "light");
    await page.getByRole("button", { name: "Reconnect Twitch" }).click();
    await expect(toast(page, "Twitch was not connected: access was declined.")).toBeVisible({
      timeout: 20_000,
    });
    await expect(page).toHaveURL(new RegExp(`/sources/${id}$`));
    await expect(page.getByRole("button", { name: "Reconnect Twitch" })).toBeEnabled();
  });

  for (const flag of ["on", "off"] as const) {
    test(`never connected, flag ${flag}: no Connected accounts section`, async ({
      page,
      request,
    }) => {
      test.setTimeout(120_000);
      await user(page, request, flag, `never-${flag}`);
      const answered = page.waitForResponse((res) => res.url().endsWith("/api/twitch/oauth"));
      await page.goto("/settings");
      expect((await answered).status()).toBe(200);
      await expect(page.getByRole("heading", { name: "Personal access tokens" })).toBeVisible();
      await expect(connectedAccounts(page)).toHaveCount(0);
      await expect(page.getByRole("heading", { name: "Connected accounts" })).toHaveCount(0);
    });
  }
});
