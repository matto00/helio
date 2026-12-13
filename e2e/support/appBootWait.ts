import type { Page } from "@playwright/test";

// HEL-2111 -- the app's own boot signal for a cold or warm navigation, in the HEL-1850 pattern. The app shell sets no
// `data-theme`; only `ThemeProvider`'s effect does, in the same first React commit whose mount effect issues
// `GET /api/auth/me`. So "that request was issued" means the first commit happened and the theme is set, whatever the
// host load. Waiting on it replaces a fixed 5 s `data-theme` window that spent its budget on app boot.

/** Upper bound for the app to boot after a navigation; a genuine stall still fails, naming the late stage. */
export const APP_BOOT_TIMEOUT_MS = 30_000;

/** `page.goto(url)` (default `waitUntil: "load"`) that then waits for the app's first commit to have issued
 *  `GET /api/auth/me`. The wait is registered BEFORE `goto` because the request can be issued as `goto` resolves. */
export async function gotoAndAwaitAppBoot(page: Page, url: string): Promise<void> {
  const booted = page.waitForRequest(
    (request) => request.method() === "GET" && new URL(request.url()).pathname === "/api/auth/me",
    { timeout: APP_BOOT_TIMEOUT_MS },
  );
  // A rejection before `booted` is awaited (a failed `goto`) must not surface as an unhandled rejection.
  booted.catch(() => undefined);
  await page.goto(url);
  try {
    await booted;
  } catch {
    throw new Error(
      `the app never issued GET /api/auth/me within ${APP_BOOT_TIMEOUT_MS} ms of navigating to ${url} (app boot is late)`,
    );
  }
}
