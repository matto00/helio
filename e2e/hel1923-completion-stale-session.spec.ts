import { expect, test, type Browser } from "@playwright/test";
import { CSRF_HEADER, registerUser } from "./support/auth";

// HEL-1923 -- a completion link opened in a browser that holds a stale `helio_session` cookie must still reach the
// completion form: the completion token alone authorizes the handoff, and the global 401 interceptor must never get a
// 401 from the completion lookup to redirect on. A pending Connector is minted through an authenticated API context;
// the link is opened in a FRESH browser context carrying a cookie that was never a session. The same stale cookie on
// a protected SPA route still ends on /login (the session check elsewhere is not weakened). The throwaway user is
// recorded by registerUser and deleted by exact id in the run's global teardown.

const AUTH = { prefix: "hel1923", displayName: "HEL-1923" } as const;

async function staleContext(browser: Browser, baseURL: string) {
  const context = await browser.newContext({ baseURL });
  await context.addCookies([
    { name: "helio_session", value: `stale-hel1923-${Date.now()}`, url: baseURL, httpOnly: true },
  ]);
  return context;
}

test("a completion link opened with a stale session cookie reaches the form and submits", async ({
  browser,
  request,
  baseURL,
}) => {
  await registerUser(request, AUTH);
  const minted = await request.post("/api/connectors/pending", {
    data: {
      name: `hel1923-${Date.now()}`,
      kind: "rest_api",
      baseUrl: "https://example.invalid",
      authType: "bearer",
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(minted.ok()).toBe(true);
  const { token } = (await minted.json()) as { token: string };

  const context = await staleContext(browser, baseURL!);
  try {
    const page = await context.newPage();
    await page.goto(`/connectors/complete?token=${encodeURIComponent(token)}`);
    await expect(page.getByLabel(/Bearer token value/i)).toBeVisible({ timeout: 20_000 });
    expect(new URL(page.url()).pathname).toBe("/connectors/complete");
    await page.getByLabel(/Bearer token value/i).fill("hel1923-test-credential");
    await page.getByRole("button", { name: "Submit credential" }).click();
    await expect(page.getByText(/Credential submitted/)).toBeVisible({ timeout: 20_000 });
    expect(new URL(page.url()).pathname).not.toBe("/login");
  } finally {
    await context.close();
  }
});

test("the same stale cookie on a protected SPA route still ends on /login (regression)", async ({
  browser,
  baseURL,
}) => {
  const context = await staleContext(browser, baseURL!);
  try {
    const page = await context.newPage();
    await page.goto("/home");
    await expect(page).toHaveURL(/\/login/, { timeout: 20_000 });
  } finally {
    await context.close();
  }
});
