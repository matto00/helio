// HEL-1859 D9: the route patterns a CSP report may name. The backend list is compared with the same fixture
// (CspRoutePatternsSpec), so a new route cannot silently be logged as `other`.
import { readFileSync } from "fs";
import { resolve } from "path";

const STATIC_PAGES = ["/", "/privacy", "/terms", "/sw.js"];

describe("shared-test-fixtures/csp-reports/route-patterns.json", () => {
  const fixture = JSON.parse(
    readFileSync(
      resolve(__dirname, "../../../shared-test-fixtures/csp-reports/route-patterns.json"),
      "utf8",
    ),
  ) as { patterns: string[] };
  const routes = readFileSync(resolve(__dirname, "../app/AppRoutes.tsx"), "utf8");
  const routerPaths = [...routes.matchAll(/<Route\s+path="([^"]+)"/g)]
    .map((m) => m[1])
    .filter((p) => p !== "*");

  it("lists every router path and every static page, and nothing else", () => {
    expect([...fixture.patterns].sort()).toEqual(
      [...new Set([...routerPaths, ...STATIC_PAGES])].sort(),
    );
  });
});
