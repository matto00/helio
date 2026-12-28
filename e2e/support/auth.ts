import { expect, type APIRequestContext, type Page } from "@playwright/test";
import { signInWithCookie } from "./cookieSignIn";
import { isolateLivePage, uiLogin } from "./isolateLivePage";
import { recordRegisteredUser } from "./userCleanup";

// HEL-1330 — the one shared "register a throwaway user, then (optionally) log in through the UI"
// helper. It replaces the ~32 near-identical local `registerAndLogin` copies the e2e specs grew;
// each call site passes exactly the flags its former local copy had, so behaviour is preserved.

export const CSRF_HEADER = "X-Helio-Requested-With";
export const TEST_PASSWORD = "correcthorsebattery1";

export interface Credentials {
  email: string;
  password: string;
}

export interface RegisterUserOptions {
  /** Email prefix, e.g. `hel1003` -> `hel1003-<label>-<ts>-<rand>@example.test`. */
  prefix: string;
  /** Optional label spliced into the email and appended to `displayName`. */
  label?: string;
  /** Display name; `label` is appended (space-separated) when given. */
  displayName: string;
  /** Email domain. Defaults to `example.test`; some specs have always used `example.com`. */
  domain?: string;
  /** Log `[HEL-1300 e2e] throwaway user: <email>` (default true). Pass false where the caller logs. */
  logEmail?: boolean;
  /** HEL-1715: leave the user's email unverified (default false: every registered user is marked verified, so the
   *  verify-your-email banner does not sit in the shell of an unrelated spec). */
  unverified?: boolean;
}

export interface RegisterAndLoginOptions extends RegisterUserOptions {
  /** After login, open the dashboard view (`/dashboards`, HEL-1578: sign-in now lands on Home) and wait for the
   *  authenticated shell's "Add dashboard" button (default false). */
  waitForShell?: boolean;
  /** After login (and after the shell wait), idle the page on about:blank (default false). */
  isolate?: boolean;
  /** HEL-2300: sign in through the form even where `isolate` / `waitForShell` would use the cookie (default
   *  false). For a test whose subject is signing in or out, or that needs what the form leaves behind. */
  form?: boolean;
}

/**
 * `prefix-<label>-<ts>-<rand>@domain`; with no label exactly `prefix-<ts>-<rand>@domain`
 * (no doubled dash), the shape the label-less specs always used.
 */
export function uniqueEmail(prefix: string, label?: string, domain = "example.test"): string {
  const labelPart = label === undefined ? "" : `${label}-`;
  return `${prefix}-${labelPart}${Date.now()}-${Math.floor(Math.random() * 100000)}@${domain}`;
}

/** Registers a fresh user over the API (asserts 201); the session cookie lands on `request`. */
export async function registerUser(
  request: APIRequestContext,
  options: RegisterUserOptions,
): Promise<Credentials> {
  const { prefix, label, displayName, domain, logEmail = true, unverified = false } = options;
  const email = uniqueEmail(prefix, label, domain);
  if (logEmail) console.log(`[HEL-1300 e2e] throwaway user: ${email}`);
  const password = TEST_PASSWORD;
  const res = await request.post("/api/auth/register", {
    data: {
      email,
      password,
      displayName: label === undefined ? displayName : `${displayName} ${label}`,
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(res.status()).toBe(201);
  // HEL-1301: record the created user so the run's global teardown deletes exactly it.
  await recordRegisteredUser(res, { unverified });
  return { email, password };
}

/** The id of the user the session cookie on `request` belongs to (`GET /api/auth/me`, asserts 200). */
export async function currentUserId(request: APIRequestContext): Promise<string> {
  const me = await request.get("/api/auth/me");
  expect(me.status()).toBe(200);
  return ((await me.json()) as { id: string }).id;
}

/**
 * Register -> sign in -> (`waitForShell`) open `/dashboards`, wait for "Add dashboard" -> (`isolate`) idle on
 * about:blank. The order is fixed: isolate-then-wait is impossible (blank page). Pass `isolate`
 * before any API seeding that must not race a live app page (HEL-1289 / HEL-1300).
 *
 * HEL-2300: with `isolate` or `waitForShell` (and no `form`) the sign-in is by cookie, since the test opens its
 * own page next. With neither, the test may use the page the form leaves open (`/home`), so the form stays.
 */
export async function registerAndLogin(
  page: Page,
  request: APIRequestContext,
  options: RegisterAndLoginOptions,
): Promise<Credentials> {
  const { waitForShell = false, isolate = false, form = false, ...registerOptions } = options;
  const credentials = await registerUser(request, registerOptions);
  const byCookie = !form && (isolate || waitForShell);
  if (byCookie) await signInWithCookie(page, credentials);
  else await uiLogin(page, credentials);
  if (waitForShell) {
    await page.goto("/dashboards");
    await expect(page.getByRole("button", { name: "Add dashboard" })).toBeVisible();
  }
  // The cookie sign-in leaves the page on about:blank; only a loaded app page needs isolating.
  if (isolate && (waitForShell || !byCookie)) await isolateLivePage(page);
  return credentials;
}
