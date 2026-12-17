// HEL-1715 / HEL-1859: the dev server and `vite preview` send the headers `firebase.json` configures (the page's own
// `<meta name="referrer">` is another layer, see useNoReferrer). Dev sends only the Referrer-Policy (the dev client
// needs inline scripts); preview sends every configured header, with the API origin swapped for the local backend.
// The effective production values per route are asserted in src/hosting/hostingHeaders.test.ts.

import type { IncomingMessage, ServerResponse } from "http";
import type { Connect, PreviewServer, ViteDevServer } from "vite";

import { shellRoutingPlugin } from "./shellRoutingPlugin";

function run(url: string, mode: "dev" | "preview"): Record<string, string> {
  const headers: Record<string, string> = {};
  let handler: Connect.NextHandleFunction | undefined;
  const server = {
    middlewares: { use: (fn: Connect.NextHandleFunction) => (handler = fn) },
  } as unknown as ViteDevServer & PreviewServer;
  const plugin = shellRoutingPlugin({ backendPort: 10198 });
  if (mode === "dev") (plugin.configureServer as (s: ViteDevServer) => void)(server);
  else (plugin.configurePreviewServer as (s: PreviewServer) => void)(server);
  const req = { method: "GET", url, headers: { accept: "text/html" } } as IncomingMessage;
  const res = {
    setHeader: (k: string, v: string) => (headers[k.toLowerCase()] = v),
  } as unknown as ServerResponse;
  handler?.(req, res, () => {});
  return headers;
}

describe("shellRoutingPlugin headers", () => {
  it("dev: no-referrer on a token page, with or without a query", () => {
    expect(run("/verify-email", "dev")["referrer-policy"]).toBe("no-referrer");
    expect(run("/verify-email?x=1", "dev")["referrer-policy"]).toBe("no-referrer");
    expect(run("/reset-password", "dev")["referrer-policy"]).toBe("no-referrer");
    expect(run("/reset-password?x=1", "dev")["referrer-policy"]).toBe("no-referrer");
    expect(run("/dashboards/abc/panels?token=t", "dev")["referrer-policy"]).toBe("no-referrer");
  });

  it("dev: the global Referrer-Policy on every other page, and nothing else", () => {
    expect(run("/home", "dev")).toEqual({ "referrer-policy": "strict-origin-when-cross-origin" });
    expect(run("/reset-passwords", "dev")).toEqual({
      "referrer-policy": "strict-origin-when-cross-origin",
    });
    expect(run("/verify-emails", "dev")).toEqual({
      "referrer-policy": "strict-origin-when-cross-origin",
    });
  });

  it("preview: every configured header, reports aimed at the local backend", () => {
    const h = run("/home", "preview");
    expect(h["content-security-policy"]).toBe("frame-ancestors 'none'");
    expect(h["x-frame-options"]).toBe("DENY");
    expect(h["x-content-type-options"]).toBe("nosniff");
    expect(h["permissions-policy"]).toBeDefined();
    const ro = h["content-security-policy-report-only"];
    expect(ro).toContain("report-uri http://localhost:10198/api/csp-reports");
    expect(ro).toContain("http://localhost:10198");
    expect(ro).not.toContain("https://api.helioapp.dev");
  });

  it("preview: a token page gets no-referrer", () => {
    expect(run("/connectors/complete?token=t", "preview")["referrer-policy"]).toBe("no-referrer");
  });
});
