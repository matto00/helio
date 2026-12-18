import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import { registerAndLogin } from "./support/auth";
import { AUTH, ERROR_STATE, navigate, ROUTES } from "./support/hel1585-document-never-scrolls";

// HEL-1585 -- the document never scrolls on an authenticated desktop route. At 1440x900 and 1280x800, on every route
// behind sign-in, `document.documentElement.scrollHeight` must not exceed `innerHeight` (the shell bounds itself and
// only inner regions scroll). One user per viewport test, seeded over HTTP (a 32-pipeline list, a long and a short
// step list, a dashboard with Output panels), then a client-side tour of every route, with soft collection and one
// final assertion naming every offending route. See openspec/changes/document-never-scrolls-guard/design.md.

/** Every `path="..."` literal inside the ProtectedRoute block of AppRoutes.tsx. */
function protectedRoutePaths(): string[] {
  const src = readFileSync(resolve(__dirname, "../frontend/src/app/AppRoutes.tsx"), "utf8");
  const start = src.indexOf("<ProtectedRoute />");
  const end = src.indexOf('path="*"');
  expect(start, "AppRoutes.tsx: ProtectedRoute block start").toBeGreaterThan(-1);
  expect(end, "AppRoutes.tsx: fallback route").toBeGreaterThan(start);
  // HEL-2185: the two dashboard-view routes (`{dashboardViewRoutes}` inside that block) are declared in their own module.
  const dashboardSrc = readFileSync(
    resolve(__dirname, "../frontend/src/app/dashboardViewRoutes.tsx"),
    "utf8",
  );
  return [...(src.slice(start, end) + dashboardSrc).matchAll(/path="([^"]+)"/g)].map((m) => m[1]);
}

test.describe("HEL-1585 guard preconditions", () => {
  test("the route list covers every route inside ProtectedRoute", () => {
    const covered = new Set(ROUTES.map((r) => r.pattern));
    const found = protectedRoutePaths();
    expect(found.length, "AppRoutes.tsx path literals found").toBeGreaterThanOrEqual(15);
    expect(
      found.filter((p) => !covered.has(p)),
      "authenticated routes the guard's route list does not cover",
    ).toEqual([]);
  });

  test("the error-state selector matches a real rendered error state", async ({
    page,
    request,
  }) => {
    test.setTimeout(60_000);
    await page.setViewportSize({ width: 1440, height: 900 });
    await registerAndLogin(page, request, { ...AUTH, label: "errprobe" });
    await page.route("**/api/data-sources*", (route) =>
      route.fulfill({ status: 500, contentType: "application/json", body: "{}" }),
    );
    await navigate(page, "/sources");
    await expect(page.locator(ERROR_STATE).first()).toBeVisible();
  });
});
