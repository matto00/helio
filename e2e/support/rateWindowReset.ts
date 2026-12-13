import type { Page } from "@playwright/test";
import { CSRF_HEADER } from "./auth";

// HEL-2093: start the next batch of requests in an empty per-user /api rate window (120 requests per 60 s) without sleeping
// through the 60 s one. The route (`POST /api/test-hooks/rate-limit/reset`) exists only on a backend started by
// `scripts/e2e-backend.sh start` / `lane-start` (HELIO_E2E_TEST_HOOKS=true, never on Cloud Run) and clears only the calling
// session user's own bucket of the general limiter: the source-fetch, draft-preview, product-events and insight-refresh
// limiters are not touched, so a spec that also spends one of those keeps whatever wait drains it.
//
// It goes through `page.request`, i.e. the page's own session, outside `page.route` interception and `page.on("request")`: the
// reset never shows up in a spec's request recorder or request-budget counter (`isolateLivePage`, `apiRequestCounter`).

export const RATE_WINDOW_RESET_PATH = "/api/test-hooks/rate-limit/reset";

/** The whole window plus margin: what the reset replaces, and the local fallback when the backend has no hook. */
export const RATE_WINDOW_WAIT_MS = 62_000;

export async function resetRateWindow(page: Page): Promise<void> {
  const res = await page.request.post(RATE_WINDOW_RESET_PATH, { headers: { [CSRF_HEADER]: "1" } });
  if (res.status() === 204) return;
  if (res.status() === 404 && !process.env.CI) {
    // A local lane whose backend was started by start-servers.sh has no hook: wait the window out, as the spec always did.
    await page.waitForTimeout(RATE_WINDOW_WAIT_MS);
    return;
  }
  throw new Error(
    res.status() === 404
      ? `${RATE_WINDOW_RESET_PATH} answered 404 under CI: the backend was not started with HELIO_E2E_TEST_HOOKS=true (scripts/e2e-backend.sh start)`
      : `${RATE_WINDOW_RESET_PATH} answered ${res.status()}: ${await res.text()}`,
  );
}
