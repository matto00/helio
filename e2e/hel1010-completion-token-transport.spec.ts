import { expect, test, type Request } from "@playwright/test";
import { CSRF_HEADER, registerUser } from "./support/auth";

// HEL-1010 -- the connector completion token reaches the backend only in a request body. A pending Connector is
// minted through the authenticated API, then its completion link is opened in a fresh, logged-out browser context
// (the human on the other end of the handoff). Every request the page makes to the backend (/api/*, /health) during
// load and submit is recorded; none may carry the token in its URL or in its Referer header (the page's own URL
// carries the token, so the Referer is the second way it could reach the backend). The throwaway user is recorded by
// registerUser and deleted by exact id in the run's global teardown.

const AUTH = { prefix: "hel1010", displayName: "HEL-1010" } as const;

function isBackendBound(url: string): boolean {
  const { pathname } = new URL(url);
  return pathname.startsWith("/api/") || pathname === "/health";
}

test("the completion page sends the token only in request bodies, never in a URL or Referer", async ({
  page,
  request,
}) => {
  await registerUser(request, AUTH);
  const minted = await request.post("/api/connectors/pending", {
    data: {
      name: `hel1010-${Date.now()}`,
      kind: "rest_api",
      baseUrl: "https://example.invalid",
      authType: "bearer",
    },
    headers: { [CSRF_HEADER]: "1" },
  });
  expect(minted.ok()).toBe(true);
  const { token } = (await minted.json()) as { token: string };
  expect(token.length).toBeGreaterThan(16);

  const seen: Request[] = [];
  page.on("request", (req) => {
    if (isBackendBound(req.url())) seen.push(req);
  });

  await page.goto(`/connectors/complete?token=${encodeURIComponent(token)}`);
  // The field rendered from the lookup (the guard is not vacuous: the lookup succeeded).
  await expect(page.getByLabel(/Bearer token value/i)).toBeVisible({ timeout: 20_000 });
  await page.getByLabel(/Bearer token value/i).fill("hel1010-test-credential");
  await page.getByRole("button", { name: "Submit credential" }).click();
  await expect(page.getByText(/Credential submitted/)).toBeVisible({ timeout: 20_000 });

  for (const req of seen) {
    const headers = await req.allHeaders();
    expect(req.url(), `${req.method()} ${new URL(req.url()).pathname} URL`).not.toContain(token);
    expect(
      headers["referer"] ?? "",
      `${req.method()} ${new URL(req.url()).pathname} Referer`,
    ).not.toContain(token);
    // strict-origin: no page path or query ever travels as a Referer.
    const referer = headers["referer"];
    if (referer !== undefined) expect(new URL(referer).pathname).toBe("/");
  }

  // Positive controls: the lookup and the submit were both observed, as POSTs.
  const lookups = seen.filter(
    (r) => new URL(r.url()).pathname === "/api/connectors/completion/lookup",
  );
  const submits = seen.filter((r) => new URL(r.url()).pathname === "/api/connectors/completion");
  // StrictMode may run the lookup effect twice in dev: at least one, every one a POST.
  expect(lookups.length).toBeGreaterThan(0);
  expect(new Set(lookups.map((r) => r.method()))).toEqual(new Set(["POST"]));
  expect(submits.map((r) => r.method())).toEqual(["POST"]);
  expect(lookups[0].postData()).toContain(token);
});
