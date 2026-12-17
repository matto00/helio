import { readFileSync } from "node:fs";
import { resolve } from "node:path";

import type { Connect, Plugin } from "vite";

import { effectiveHeaders, type HeaderRule } from "../../../scripts/lib/hosting-headers.cjs";
import { acceptsHtml, shellHtmlFor } from "./shellRouting";

/** The production API origin baked into `firebase.json`'s policy; `vite preview` swaps it for the local backend. */
const PRODUCTION_API_ORIGIN = "https://api.helioapp.dev";

type Hosting = { headers: HeaderRule[] };

export interface ShellRoutingOptions {
  /** The local backend `vite preview` points the policy's API origin (and its violation reports) at. */
  backendPort?: number;
}

function readHosting(): Hosting {
  const text = readFileSync(resolve(__dirname, "../../firebase.json"), "utf8");
  return (JSON.parse(text) as { hosting: Hosting }).hosting;
}

function isHtmlNavigation(req: Connect.IncomingMessage): boolean {
  return (req.method === "GET" || req.method === "HEAD") && acceptsHtml(req.headers.accept);
}

/**
 * Rewrites page navigations to the right HTML entry ahead of Vite's own SPA fallback, which would
 * otherwise answer every non-file path with `index.html` (now the landing page).
 */
function rewriteToShell(): Connect.NextHandleFunction {
  return (req, _res, next) => {
    if (isHtmlNavigation(req)) {
      const url = new URL(req.url ?? "/", "http://localhost");
      const shell = shellHtmlFor(url.pathname);
      if (shell !== null) req.url = `/${shell}${url.search}`;
    }
    next();
  };
}

/**
 * Sends the response headers `firebase.json` configures (HEL-1859 D6), so a browser test against `vite preview` sees what
 * production sends. `all` (preview): every effective header, on every response. Otherwise (dev): only the Referrer-Policy of
 * a page navigation, because the dev client needs inline scripts and eval-like code a content policy would report.
 */
function sendHostingHeaders(
  hosting: Hosting,
  all: boolean,
  backendPort: number,
): Connect.NextHandleFunction {
  const localApi = `http://localhost:${backendPort}`;
  return (req, res, next) => {
    if (all || isHtmlNavigation(req)) {
      const path = new URL(req.url ?? "/", "http://localhost").pathname;
      for (const [key, value] of Object.entries(effectiveHeaders(hosting, path))) {
        if (all) res.setHeader(key, value.split(PRODUCTION_API_ORIGIN).join(localApi));
        else if (key === "referrer-policy") res.setHeader("Referrer-Policy", value);
      }
    }
    next();
  };
}

/** Headers first (they read the requested URL), then the shell rewrite. One middleware, so the order is not Vite's to decide. */
function chain(
  first: Connect.NextHandleFunction,
  second: Connect.NextHandleFunction,
): Connect.NextHandleFunction {
  return (req, res, next) => first(req, res, () => second(req, res, next));
}

export function shellRoutingPlugin(options: ShellRoutingOptions = {}): Plugin {
  const backendPort = options.backendPort ?? parseInt(process.env.BACKEND_PORT ?? "8080");
  return {
    name: "helio-shell-routing",
    configureServer(server) {
      server.middlewares.use(
        chain(sendHostingHeaders(readHosting(), false, backendPort), rewriteToShell()),
      );
    },
    configurePreviewServer(server) {
      server.middlewares.use(
        chain(sendHostingHeaders(readHosting(), true, backendPort), rewriteToShell()),
      );
    },
  };
}
