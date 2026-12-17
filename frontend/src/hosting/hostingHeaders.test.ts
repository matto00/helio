// HEL-1859: the EFFECTIVE response headers of every route type under `firebase.json` (D1: every matching block applies,
// the last value for one key wins), the token page list (D4) and the service-worker denylist built from it (D5).
// The matcher under test is `scripts/lib/hosting-headers.cjs`, the same one the CI check and the preview server use.

import { readFileSync } from "fs";
import { resolve } from "path";

import { effectiveHeaders, headerRuleMatches } from "../../../scripts/lib/hosting-headers.cjs";
import { navigateFallbackDenylist } from "../pwaConfig";
import { TOKEN_PAGES } from "./tokenPages";

interface HeaderRule {
  source?: string;
  regex?: string;
  headers: { key: string; value: string }[];
}

const hosting = (
  JSON.parse(readFileSync(resolve(__dirname, "../../firebase.json"), "utf8")) as {
    hosting: { headers: HeaderRule[] };
  }
).hosting;

const ROUTE_TYPES = [
  "/",
  "/home",
  "/dashboards/abc",
  "/privacy",
  "/terms",
  "/connect/mcp",
  "/login",
  "/assets/index-abc.js",
  "/sw.js",
];
const TOKEN_PATHS = TOKEN_PAGES.map((p) => new URL(p.sampleUrl, "https://helioapp.dev").pathname);

describe("firebase.json effective headers", () => {
  it.each(ROUTE_TYPES.concat(TOKEN_PATHS))("%s carries the five enforced headers", (path) => {
    const h = effectiveHeaders(hosting, path);
    expect(h["content-security-policy"]).toBe("frame-ancestors 'none'");
    expect(h["x-frame-options"]).toBe("DENY");
    expect(h["x-content-type-options"]).toBe("nosniff");
    expect(h["referrer-policy"]).toBeDefined();
    expect(h["permissions-policy"]).toBeDefined();
    expect(h["content-security-policy-report-only"]).toBeDefined();
  });

  it.each(ROUTE_TYPES)("%s sends strict-origin-when-cross-origin", (path) => {
    expect(effectiveHeaders(hosting, path)["referrer-policy"]).toBe(
      "strict-origin-when-cross-origin",
    );
  });

  it.each(TOKEN_PAGES.map((p) => [p.name, p.sampleUrl] as const))(
    "the %s page (%s) sends no-referrer, with or without a trailing slash",
    (_name, sampleUrl) => {
      const path = new URL(sampleUrl, "https://helioapp.dev").pathname;
      expect(effectiveHeaders(hosting, path)["referrer-policy"]).toBe("no-referrer");
      expect(effectiveHeaders(hosting, `${path}/`)["referrer-policy"]).toBe("no-referrer");
    },
  );

  it("names a token page that has no hosting block, and a block that has no token page", () => {
    const blocks = hosting.headers.filter((r) =>
      r.headers.some((h) => h.key === "Referrer-Policy" && h.value === "no-referrer"),
    );
    for (const page of TOKEN_PAGES) {
      const path = new URL(page.sampleUrl, "https://helioapp.dev").pathname;
      expect(blocks.some((b) => headerRuleMatches(b, path))).toBe(true);
    }
    for (const block of blocks) {
      const owner = TOKEN_PAGES.find((p) =>
        headerRuleMatches(block, new URL(p.sampleUrl, "https://helioapp.dev").pathname),
      );
      expect(owner).toBeDefined();
    }
  });

  it("leaves the cache rules in place", () => {
    expect(effectiveHeaders(hosting, "/home")["cache-control"]).toBe("no-cache");
    expect(effectiveHeaders(hosting, "/assets/x.js")["cache-control"]).toContain("immutable");
  });

  it("does not restrict the clipboard or fullscreen", () => {
    const policy = effectiveHeaders(hosting, "/home")["permissions-policy"];
    expect(policy).not.toMatch(/clipboard|fullscreen/);
  });

  it("keeps /connect/** exactly as strong as the global block", () => {
    const global = effectiveHeaders(hosting, "/home");
    const connect = effectiveHeaders(hosting, "/connect/mcp");
    for (const key of ["content-security-policy", "x-frame-options", "x-content-type-options"])
      expect(connect[key]).toBe(global[key]);
  });
});

describe("the Report-Only policy (D3)", () => {
  const policy = effectiveHeaders(hosting, "/home")["content-security-policy-report-only"];
  const directive = (name: string) =>
    policy
      .split(";")
      .map((d) => d.trim())
      .find((d) => d.startsWith(`${name} `));

  it("has script-src of self and hashes only", () => {
    const scriptSrc = directive("script-src") ?? "";
    expect(scriptSrc).toMatch(/^script-src 'self'( 'sha256-[A-Za-z0-9+/]+=*')+$/);
  });

  it("never allows unsafe script sources", () => {
    expect(directive("script-src")).not.toMatch(/unsafe-/);
  });

  it("leaves form-action out (the consent form is redirected to client-chosen hosts)", () => {
    expect(policy).not.toContain("form-action");
  });

  it("allows images from Helio, data: and any https host", () => {
    expect(directive("img-src")).toBe("img-src 'self' data: https:");
  });

  it("names the API origin in connect-src and reports to it", () => {
    expect(directive("connect-src")).toContain("https://api.helioapp.dev");
    expect(directive("report-uri")).toBe("report-uri https://api.helioapp.dev/api/csp-reports");
  });

  it("is not also enforced", () => {
    expect(effectiveHeaders(hosting, "/home")["content-security-policy"]).not.toContain(
      "script-src",
    );
  });
});

describe("the token page list drives the service-worker denylist (D5)", () => {
  const denied = (path: string) => navigateFallbackDenylist.some((p) => p.test(path));

  it.each(TOKEN_PAGES.map((p) => [p.name, p.sampleUrl] as const))(
    "denies the %s page (%s), with a query or a trailing slash",
    (_name, sampleUrl) => {
      const path = new URL(sampleUrl, "https://helioapp.dev").pathname;
      expect(denied(path)).toBe(true);
      expect(denied(`${path}/`)).toBe(true);
      expect(denied(`${path}?x=1`)).toBe(true);
      expect(denied(sampleUrl.replace(/#.*/, ""))).toBe(true);
    },
  );

  it.each([
    "/dashboards/abc",
    "/dashboards",
    "/home",
    "/connectors",
    "/verify-emails",
    "/reset-passwords",
    "/reset-password/extra",
  ])("still answers %s with the app shell", (path) => {
    expect(denied(path)).toBe(false);
  });

  it("lists every token page route in the router", () => {
    const routes = readFileSync(resolve(__dirname, "../app/AppRoutes.tsx"), "utf8");
    for (const page of TOKEN_PAGES) expect(routes).toContain(`path="${page.routePath}"`);
  });
});
