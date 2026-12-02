import { readFileSync } from "node:fs";
import path from "node:path";
import { expect, test, type APIRequestContext, type Page, type Request } from "@playwright/test";
import { CSRF_HEADER, registerUser } from "./support/auth";

// HEL-1010 -- the connector completion token reaches the backend only in a request body. HEL-1925 -- the token also
// never reaches ANY server in a URL path or query: the link helio-mcp mints carries it in the URL fragment, and the
// page strips it from the address bar once read. A pending Connector is minted through the authenticated API, then
// its completion link is opened in a fresh, logged-out browser context (the human on the other end of the handoff).
// EVERY request the page makes (all hosts, the document request included) is recorded; none may carry the token in
// its URL, and the backend-bound ones none in their Referer either.
//
// Playwright strips the fragment from `request.url()` (playwright-core network.js `stripFragmentFromUrl`), so this
// loop proves there is no token in any path or query; that the fragment itself is never transmitted is a browser
// guarantee, not something this spec can observe. The legacy `?token=` test is the documented residual: its
// document request necessarily carries the token (already-issued links), and only that request is excused, by
// identity. The throwaway user is recorded by registerUser and deleted by exact id in the run's global teardown.

const AUTH = { prefix: "hel1010", displayName: "HEL-1010" } as const;
const COMPLETE_PATH = "/connectors/complete";

// The seam fixture pins the minted format; the live token is swapped into it so this proof follows the mint format.
const seamFixture = JSON.parse(
  readFileSync(
    path.resolve(__dirname, "../shared-test-fixtures/connectors/completion-url.json"),
    "utf8",
  ),
) as { token: string; completionUrl: string };

function fragmentLinkFor(token: string): string {
  return seamFixture.completionUrl.replace(
    encodeURIComponent(seamFixture.token),
    encodeURIComponent(token),
  );
}

function isBackendBound(url: string): boolean {
  const { pathname } = new URL(url);
  return pathname.startsWith("/api/") || pathname === "/health";
}

function isCompletionDocument(req: Request): boolean {
  return req.resourceType() === "document" && new URL(req.url()).pathname === COMPLETE_PATH;
}

async function mintToken(request: APIRequestContext): Promise<string> {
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
  return token;
}

async function expectStripped(page: Page, token: string): Promise<void> {
  await expect(page).toHaveURL((url) => url.pathname === COMPLETE_PATH);
  await expect
    .poll(() => page.url(), { message: "address bar still carries the token" })
    .not.toContain(encodeURIComponent(token));
  await expect.poll(() => new URL(page.url()).search + new URL(page.url()).hash).toBe("");
}

async function completeForm(page: Page): Promise<void> {
  // The field rendered from the lookup (the guard is not vacuous: the lookup succeeded).
  await expect(page.getByLabel(/Bearer token value/i)).toBeVisible({ timeout: 20_000 });
  await page.getByLabel(/Bearer token value/i).fill("hel1010-test-credential");
  await page.getByRole("button", { name: "Submit credential" }).click();
  await expect(page.getByText(/Credential submitted/)).toBeVisible({ timeout: 20_000 });
}

test("a fragment completion link sends the token in no URL, only in request bodies", async ({
  page,
  request,
}) => {
  const token = await mintToken(request);
  const link = fragmentLinkFor(token);
  expect(link).toContain(`#token=${encodeURIComponent(token)}`);

  const seen: Request[] = [];
  page.on("request", (req) => seen.push(req));

  await page.goto(link);
  await completeForm(page);
  await expectStripped(page, token);

  // Positive control: the page's own document request was recorded, so the loop below is not vacuous.
  expect(seen.filter(isCompletionDocument).length).toBeGreaterThan(0);

  for (const req of seen) {
    expect(req.url(), `${req.method()} ${req.url()} URL`).not.toContain(token);
    expect(req.url(), `${req.method()} ${req.url()} URL (encoded)`).not.toContain(
      encodeURIComponent(token),
    );
    if (!isBackendBound(req.url())) continue;
    const headers = await req.allHeaders();
    expect(headers["referer"] ?? "", `${req.method()} ${req.url()} Referer`).not.toContain(token);
    // strict-origin: no page path or query ever travels as a Referer.
    const referer = headers["referer"];
    if (referer !== undefined) expect(new URL(referer).pathname).toBe("/");
  }

  // Positive controls: the lookup and the submit were both observed, as POSTs.
  const backend = seen.filter((r) => isBackendBound(r.url()));
  const lookups = backend.filter(
    (r) => new URL(r.url()).pathname === "/api/connectors/completion/lookup",
  );
  const submits = backend.filter((r) => new URL(r.url()).pathname === "/api/connectors/completion");
  // StrictMode may run the lookup effect twice in dev: at least one, every one a POST.
  expect(lookups.length).toBeGreaterThan(0);
  expect(new Set(lookups.map((r) => r.method()))).toEqual(new Set(["POST"]));
  expect(submits.map((r) => r.method())).toEqual(["POST"]);
  expect(lookups[0].postData()).toContain(token);
});

test("a fragment link opened in a tab already showing the completion page is read, not discarded", async ({
  page,
  request,
}) => {
  const token = await mintToken(request);

  await page.goto(COMPLETE_PATH);
  await expect(page.getByText(/open the original link again/i)).toBeVisible();
  await page.goto(fragmentLinkFor(token));

  await completeForm(page);
  await expectStripped(page, token);
});

test("a legacy ?token= link still completes and its URL is stripped", async ({ page, request }) => {
  const token = await mintToken(request);

  const seen: Request[] = [];
  page.on("request", (req) => seen.push(req));

  await page.goto(`${COMPLETE_PATH}?token=${encodeURIComponent(token)}`);
  await completeForm(page);
  await expectStripped(page, token);

  // The legacy document request necessarily carries the token (already-issued links); it is the only excused one.
  const documents = seen.filter(isCompletionDocument);
  expect(documents.length).toBeGreaterThan(0);
  for (const req of seen) {
    if (documents.includes(req)) continue;
    expect(req.url(), `${req.method()} ${req.url()} URL`).not.toContain(token);
    if (!isBackendBound(req.url())) continue;
    const headers = await req.allHeaders();
    expect(headers["referer"] ?? "", `${req.method()} ${req.url()} Referer`).not.toContain(token);
  }
});
