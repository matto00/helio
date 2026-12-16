import type { Connect, Plugin } from "vite";

import { acceptsHtml, shellHtmlFor } from "./shellRouting";

import { NO_REFERRER_PAGES } from "../hosting/noReferrerPages";

const NO_REFERRER_PATHS: readonly string[] = NO_REFERRER_PAGES;

/**
 * Rewrites page navigations to the right HTML entry ahead of Vite's own SPA fallback, which would
 * otherwise answer every non-file path with `index.html` (now the landing page).
 */
function rewriteToShell(): Connect.NextHandleFunction {
  return (req, res, next) => {
    if ((req.method === "GET" || req.method === "HEAD") && acceptsHtml(req.headers.accept)) {
      const url = new URL(req.url ?? "/", "http://localhost");
      // HEL-1715/HEL-1716: the token pages are delivered with no Referrer-Policy leak, as `firebase.json` does in production.
      if (NO_REFERRER_PATHS.includes(url.pathname)) res.setHeader("Referrer-Policy", "no-referrer");
      const shell = shellHtmlFor(url.pathname);
      if (shell !== null) req.url = `/${shell}${url.search}`;
    }
    next();
  };
}

export function shellRoutingPlugin(): Plugin {
  return {
    name: "helio-shell-routing",
    configureServer(server) {
      server.middlewares.use(rewriteToShell());
    },
    configurePreviewServer(server) {
      server.middlewares.use(rewriteToShell());
    },
  };
}
