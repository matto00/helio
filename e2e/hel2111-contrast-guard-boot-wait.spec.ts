import { expect, test } from "@playwright/test";
import { gotoAndAwaitAppBoot } from "./support/appBootWait";

// HEL-2111 -- forced-slow-boot guard for the contrast guard's boot wait. The app shell is served with its entry
// module imported 7 s AFTER `load`, so `goto` (waitUntil "load") resolves long before React commits and
// ThemeProvider's effect sets `html[data-theme]` (nothing else does). A plain `goto` followed by the default 5 s
// `toHaveAttribute` therefore times out; waiting on the app's own boot signal does not. A delayed module request or a
// busy main thread would delay `load` itself and `goto` would absorb it, so the delay is injected after `load`.
const BOOT_DELAY_MS = 7_000;
const ENTRY_TAG = '<script type="module" src="/src/main.tsx"></script>';

test("the app boots 7 s after load: the guard's boot wait outlasts the default 5 s window", async ({
  page,
}) => {
  // Above the helper's 30 s boot bound's practical reach on a slow host (7 s delay + boot), so a genuinely late boot
  // surfaces the helper's own message rather than the test timeout.
  test.setTimeout(45_000);
  await page.route(
    (url) => url.pathname === "/dashboards",
    async (route) => {
      if (route.request().resourceType() !== "document") return route.continue();
      const response = await route.fetch();
      const body = await response.text();
      expect(body, "the dev shell keeps its entry tag verbatim").toContain(ENTRY_TAG);
      await route.fulfill({
        response,
        body: body.replace(
          ENTRY_TAG,
          `<script type="module">addEventListener("load", () => setTimeout(() => import("/src/main.tsx"), ${BOOT_DELAY_MS}));</script>`,
        ),
      });
    },
  );
  await page.addInitScript(() => window.localStorage.setItem("helio-theme", "dark"));

  await gotoAndAwaitAppBoot(page, "/dashboards");
  await expect(page.locator("html")).toHaveAttribute("data-theme", "dark");
});
