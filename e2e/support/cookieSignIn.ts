import type { APIResponse, Page } from "@playwright/test";

// HEL-2300 -- sign a test user in without opening the form: the page's own cookie jar takes the answer of the
// real `POST /api/auth/login`. The session, its attributes and the "Signed in" audit row are the server's own;
// nothing is copied or typed by hand. It differs from the form (`uiLogin`) in that no app page is loaded, so
// nothing is written to browser storage (no `helio.signedIn` marker) and the page is left on `about:blank`.
// Tests about signing in, signing out or sessions keep the form.

const SESSION_COOKIE = "helio_session";
// Not imported from `./auth`: that module imports this one.
const CSRF_HEADER = "X-Helio-Requested-With";

/** The session cookie value the response set. Compared in memory only: never log it or put it in a message. */
function sessionValueSetBy(response: APIResponse): string | undefined {
  for (const { name, value } of response.headersArray()) {
    if (name.toLowerCase() !== "set-cookie") continue;
    const match = new RegExp(`^${SESSION_COOKIE}=([^;]+)`).exec(value.trim());
    if (match) return match[1];
  }
  return undefined;
}

/**
 * Signs `page`'s browser context in as `credentials` and leaves the page on `about:blank`. Throws (never
 * naming a cookie value) unless the API answers 200 for that user and the context's cookie jar holds the
 * session cookie that answer set.
 */
export async function signInWithCookie(
  page: Page,
  credentials: { email: string; password: string },
): Promise<void> {
  if (page.url() !== "about:blank") await page.goto("about:blank");
  // `page.context().request` shares the page's cookie jar, so the server's own Set-Cookie lands there.
  const response = await page.context().request.post("/api/auth/login", {
    data: { email: credentials.email, password: credentials.password },
    headers: { [CSRF_HEADER]: "1" },
  });
  if (response.status() !== 200) {
    throw new Error(
      `signInWithCookie: POST /api/auth/login answered ${response.status()}, not 200`,
    );
  }
  const body = (await response.json()) as { user?: { email?: string } };
  if (body.user?.email?.toLowerCase() !== credentials.email.toLowerCase()) {
    throw new Error(
      "signInWithCookie: the sign-in answered for a different user than the one asked",
    );
  }
  const issued = sessionValueSetBy(response);
  if (issued === undefined) {
    throw new Error(`signInWithCookie: the 200 answer set no ${SESSION_COOKIE} cookie`);
  }
  const jar = await page.context().cookies(response.url());
  if (!jar.some((cookie) => cookie.name === SESSION_COOKIE && cookie.value === issued)) {
    throw new Error(
      `signInWithCookie: the page's cookie jar did not take the ${SESSION_COOKIE} cookie`,
    );
  }
}
