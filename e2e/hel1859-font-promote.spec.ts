import { expect, test } from "@playwright/test";

import { inlineScriptTexts } from "../scripts/lib/hosting-headers.cjs";

// HEL-1859 cycle 5: the font-stylesheet promotion script is one module (frontend/src/landing/fontPromotePlugin.ts) inserted
// into the four HTML entries by a Vite step. This runs against the dev server (untagged) and the production build
// (`@prod-build`): each page serves the inline script, and in a real browser its font stylesheet reaches media="all".
// The font host is answered by a route (no request leaves the machine).

const PAGES = [
  { path: "/", entry: "index" },
  { path: "/privacy", entry: "privacy" },
  { path: "/terms", entry: "terms" },
  { path: "/login", entry: "app" },
] as const;

for (const tag of [undefined, "@prod-build"] as const) {
  const suffix = tag ?? "@dev";
  test.describe(`font stylesheet promotion (${suffix})`, () => {
    for (const { path, entry } of PAGES) {
      test(
        `${entry}.html serves the inline script and the stylesheet reaches media=all (${suffix})`,
        tag ? { tag } : {},
        async ({ page, request }) => {
          const served = await (
            await request.get(path, { headers: { accept: "text/html" } })
          ).text();
          const scripts = inlineScriptTexts(served).filter((s) => s.includes('[media="print"]'));
          expect(scripts, `${path}: exactly one inline promotion script`).toHaveLength(1);
          expect(served.indexOf('media="print"')).toBeLessThan(served.indexOf(scripts[0]));

          await page.route("https://fonts.googleapis.com/**", (route) =>
            route.fulfill({ status: 200, contentType: "text/css", body: "/* fonts */" }),
          );
          await page.route("https://fonts.gstatic.com/**", (route) => route.abort());
          await page.goto(path);
          await expect(
            page.locator('link[rel="stylesheet"][href*="fonts.googleapis.com"]'),
          ).toHaveAttribute("media", "all");
        },
      );
    }
  });
}
