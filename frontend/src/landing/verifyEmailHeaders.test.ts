// HEL-1715: the verification page must be delivered with `Referrer-Policy: no-referrer` by all three servers, since its
// URL fragment holds the single-use token and a navigation away from it must not carry the address on. Production is
// `firebase.json`; dev and `vite preview` are `shellRoutingPlugin`; the page's own `<meta name="referrer">` is the
// fourth layer (VerifyEmailPage.test.tsx). The e2e spec proves the real header and the absent Referer on the confirm POST.

import { readFileSync } from "fs";
import { resolve } from "path";
import type { IncomingMessage, ServerResponse } from "http";
import type { Connect, ViteDevServer } from "vite";

import { shellRoutingPlugin } from "./shellRoutingPlugin";

interface HeaderRule {
  source?: string;
  regex?: string;
  headers: { key: string; value: string }[];
}

describe("firebase.json", () => {
  const config = JSON.parse(readFileSync(resolve(__dirname, "../../firebase.json"), "utf8")) as {
    hosting: { headers: HeaderRule[] };
  };

  it("serves /verify-email with Referrer-Policy: no-referrer", () => {
    const rule = config.hosting.headers.find((r) => r.source === "/verify-email");
    expect(rule?.headers).toEqual([{ key: "Referrer-Policy", value: "no-referrer" }]);
  });

  it("does not loosen the policy for any other rule that can match the page", () => {
    const loosening = config.hosting.headers.filter((r) =>
      r.headers.some((h) => h.key === "Referrer-Policy" && h.value !== "no-referrer"),
    );
    expect(loosening).toEqual([]);
  });
});

describe("shellRoutingPlugin", () => {
  function run(url: string): Record<string, string> {
    const headers: Record<string, string> = {};
    let handler: Connect.NextHandleFunction | undefined;
    const server = {
      middlewares: { use: (fn: Connect.NextHandleFunction) => (handler = fn) },
    } as unknown as ViteDevServer;
    const plugin = shellRoutingPlugin();
    (plugin.configureServer as (s: ViteDevServer) => void)(server);
    const req = { method: "GET", url, headers: { accept: "text/html" } } as IncomingMessage;
    const res = {
      setHeader: (k: string, v: string) => (headers[k] = v),
    } as unknown as ServerResponse;
    handler?.(req, res, () => {});
    return headers;
  }

  it("sends Referrer-Policy: no-referrer for /verify-email, with or without a query", () => {
    expect(run("/verify-email")["Referrer-Policy"]).toBe("no-referrer");
    expect(run("/verify-email?x=1")["Referrer-Policy"]).toBe("no-referrer");
  });

  it("sends nothing for any other page", () => {
    expect(run("/home")).toEqual({});
    expect(run("/verify-emails")).toEqual({});
  });
});
