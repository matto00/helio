import { expect, test, type Page } from "@playwright/test";
import { registerAndLogin } from "./support/auth";

// HEL-1577 — a failed `GET /api/auth/me` on load (429, 5xx, network) must not sign the user out. Each test has its own
// user (HEL-2109: tests that share a user share the 120/min budget). Only a 401 reaches /login.

const ADD_DASHBOARD = { name: "Add dashboard" } as const;
const loginUrls: string[] = [];

async function signedInUser(
  page: Page,
  request: Parameters<typeof registerAndLogin>[1],
  label: string,
) {
  await registerAndLogin(page, request, { prefix: "hel1577", label, displayName: "HEL-1577" });
  await expect(page).toHaveURL(/\/home/);
  loginUrls.length = 0; // signing in visited /login itself; only visits after this point count
}

/** Fails the first `failures` session checks with `fail`, then lets the real backend answer. */
async function failSessionChecks(
  page: Page,
  failures: number,
  fail: (route: import("@playwright/test").Route) => Promise<void>,
): Promise<{ attempts: () => number }> {
  let attempts = 0;
  await page.route("**/api/auth/me", async (route) => {
    attempts += 1;
    if (attempts <= failures) await fail(route);
    else await route.continue();
  });
  return { attempts: () => attempts };
}

test.describe("HEL-1577 session check survives transient failures", () => {
  test.beforeEach(({ page }) => {
    loginUrls.length = 0;
    page.on("framenavigated", (frame) => {
      if (frame === page.mainFrame() && /\/login/.test(frame.url())) loginUrls.push(frame.url());
    });
  });

  test("429 with Retry-After, then 200: stays in the app and never visits /login", async ({
    page,
    request,
  }) => {
    await signedInUser(page, request, "429");
    const check = await failSessionChecks(page, 1, (route) =>
      route.fulfill({
        status: 429,
        headers: { "retry-after": "1", "content-type": "application/json" },
        body: JSON.stringify({ message: "Rate limit exceeded" }),
      }),
    );
    await page.goto("/dashboards");
    await expect(page.getByRole("button", ADD_DASHBOARD)).toBeVisible({ timeout: 20_000 });
    expect(check.attempts()).toBe(2);
    expect(loginUrls).toEqual([]);
  });

  test("503, then 200: stays in the app and never visits /login", async ({ page, request }) => {
    await signedInUser(page, request, "503");
    const check = await failSessionChecks(page, 2, (route) =>
      route.fulfill({ status: 503, body: "unavailable" }),
    );
    await page.goto("/dashboards");
    await expect(page.getByRole("button", ADD_DASHBOARD)).toBeVisible({ timeout: 20_000 });
    expect(check.attempts()).toBe(3);
    expect(loginUrls).toEqual([]);
  });

  test("a network failure, then 200: stays in the app and never visits /login", async ({
    page,
    request,
  }) => {
    await signedInUser(page, request, "net");
    await failSessionChecks(page, 1, (route) => route.abort("connectionreset"));
    await page.goto("/dashboards");
    await expect(page.getByRole("button", ADD_DASHBOARD)).toBeVisible({ timeout: 20_000 });
    expect(loginUrls).toEqual([]);
  });

  test("every attempt failing shows the error state with Retry, never the login form; Retry recovers", async ({
    page,
    request,
  }) => {
    test.setTimeout(90_000);
    await signedInUser(page, request, "all-fail");
    let failing = true;
    let attempts = 0;
    await page.route("**/api/auth/me", async (route) => {
      attempts += 1;
      if (failing) await route.fulfill({ status: 503, body: "unavailable" });
      else await route.continue();
    });
    await page.goto("/dashboards");
    await expect(page.getByText("Can't reach Helio")).toBeVisible({ timeout: 45_000 });
    expect(attempts).toBe(5);
    await expect(page).toHaveURL(/\/dashboards$/);
    await expect(page.locator("#email")).toHaveCount(0);
    expect(loginUrls).toEqual([]);

    failing = false;
    await page.getByRole("button", { name: "Retry" }).click();
    await expect(page.getByRole("button", ADD_DASHBOARD)).toBeVisible({ timeout: 15_000 });
    expect(loginUrls).toEqual([]);
  });

  test("a 401 goes to the login form at once", async ({ page, request }) => {
    await signedInUser(page, request, "401");
    const check = await failSessionChecks(page, 99, (route) =>
      route.fulfill({
        status: 401,
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ message: "Unauthorized" }),
      }),
    );
    await page.goto("/dashboards");
    await expect(page).toHaveURL(/\/login/);
    expect(check.attempts()).toBe(1);
  });
});
