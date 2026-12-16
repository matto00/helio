// HEL-1716: every page whose URL fragment holds a single-use token is delivered with `Referrer-Policy: no-referrer` in
// all four places: `firebase.json` (production), the dev/preview shell plugin, the service-worker navigate denylist (a
// precache answer would carry no header) and the page's own `<meta name="referrer">` (each page's test). This list is
// the one place that names the pages, and each failure below names the page and the place that is missing.

import { readFileSync } from "fs";
import { resolve } from "path";
import type { IncomingMessage, ServerResponse } from "http";
import type { Connect, ViteDevServer } from "vite";

import { shellRoutingPlugin } from "../landing/shellRoutingPlugin";
import { navigateFallbackDenylist } from "../pwaConfig";
import { NO_REFERRER_PAGES } from "./noReferrerPages";

describe("NO_REFERRER_PAGES", () => {
  it("lists exactly the verification and reset pages", () => {
    expect([...NO_REFERRER_PAGES].sort()).toEqual(["/reset-password", "/verify-email"]);
  });
});

describe.each([...NO_REFERRER_PAGES])("%s", (page) => {
  it("has its own firebase.json rule with exactly Referrer-Policy: no-referrer", () => {
    const config = JSON.parse(readFileSync(resolve(__dirname, "../../firebase.json"), "utf8")) as {
      hosting: { headers: { source?: string; headers: { key: string; value: string }[] }[] };
    };
    const rule = config.hosting.headers.find((r) => r.source === page);
    expect(rule?.headers).toEqual([{ key: "Referrer-Policy", value: "no-referrer" }]);
  });

  it("is sent no-referrer by the dev and preview shell, with or without a query", () => {
    const run = (url: string): Record<string, string> => {
      const headers: Record<string, string> = {};
      let handler: Connect.NextHandleFunction | undefined;
      const server = {
        middlewares: { use: (fn: Connect.NextHandleFunction) => (handler = fn) },
      } as unknown as ViteDevServer;
      (shellRoutingPlugin().configureServer as (s: ViteDevServer) => void)(server);
      const req = { method: "GET", url, headers: { accept: "text/html" } } as IncomingMessage;
      const res = {
        setHeader: (k: string, v: string) => (headers[k] = v),
      } as unknown as ServerResponse;
      handler?.(req, res, () => {});
      return headers;
    };
    expect(run(page)["Referrer-Policy"]).toBe("no-referrer");
    expect(run(`${page}?x=1`)["Referrer-Policy"]).toBe("no-referrer");
    expect(run(`${page}s`)).toEqual({});
  });

  it("is always fetched from the network, never answered by the service worker", () => {
    const denied = (path: string) => navigateFallbackDenylist.some((p) => p.test(path));
    expect(denied(page)).toBe(true);
    expect(denied(`${page}?x=1`)).toBe(true);
    expect(denied(`${page}s`)).toBe(false);
    expect(denied(`${page}/extra`)).toBe(false);
  });
});
