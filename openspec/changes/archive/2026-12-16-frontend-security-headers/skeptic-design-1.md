## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD 5743ea1848e2ac52683f5492f1da7d14f9f601a8 (artifacts uncommitted).

### What I verified (with evidence)
- **D1**: the Firebase page (`fullconfig.html`) has the quoted sentence. `superstatic-headers.ts` collects all matching blocks and calls `res.setHeader` in order, so last wins. If live hosting were first-wins, `/verify-email`'s header would become `strict-origin-when-cross-origin`, which still sends only an origin cross-origin, and the page metas still apply. If it sent both values, the last valid Referrer-Policy wins and duplicate CSP/XFO values stay as strict. The design survives either way.
- **D5**: `workbox-routing/NavigationRoute.js` tests the denylist against `pathname + search`, and only for `navigate` requests. The precache has no entry that could answer a token page. Takeover options and the worker's shape do not change, so a later release can repair a mistake.
- **D8**: CSP3 (`web/csp3`): POST, `application/csp-report`, credentials `same-origin`, mode `no-cors`, response ignored. Fetch (`web/fetch`): a non-cors POST under `no-referrer` sends `Origin: null`. `ApiRoutesTree.scala` has `cors(...)` as the outermost directive inside `corsRejectionHandler`, which logs the origin and answers 403, so mounting outside it is right. `withTraceContext` is inside `cors`, so a client-sent trace header cannot reach the new line through MDC.
- **D9**: every logged value is an enumeration or a rebuilt origin, so no control character, path or query can reach the line. `LogstashEncoder` escapes. The volume is bounded. The only free value is a blocked host chosen by a forger; the owner ruled that the origin is logged.
- **D3**: I searched the source for eval, Function, workers, blob, EventSource, innerHTML, `createElement`, forms, env origins, CSS `url(data:)`, and `echarts`, `react-draggable`. One gap that matters (CR1) and one that would produce false reports (note 1).
- **D4**: I read `AppRoutes.tsx` and every reader of `location.search`/`hash`. No other page URL carries a secret beyond the four listed and `/connect/mcp`, which the design treats on purpose.

### Verdict: REFUTE

### Change Requests
1. **`form-action 'self'` is wrong for the MCP consent page, and no planned test would show it.**
   - `frontend/src/features/mcpConnect/services/mcpConnectService.ts` (`postDecision`) submits a real `<form>` to `https://mcp.helioapp.dev/oauth/callback`, for both Allow and Deny. Every connector consent violates `form-action 'self'`.
   - HEL-2167 is told to enforce by moving this value as it is, which would stop every MCP connection.
   - helio-mcp then answers `302` to the client's own redirect URI (`helio-mcp/src/oauth/routes.ts`), which may be any allowed https host or loopback http. Chromium is known to apply `form-action` to redirects of a form submission too, so adding only the MCP origin may not be enough (not measured by me).
   - Why it is missed: the D7 violation walk does not list `/connect/mcp`, and the CI production build sets no `VITE_MCP_ORIGIN`, so that page only shows "not configured".
   - Required:
     - (a) D3: choose a `form-action` that covers the MCP origin AND the redirect hop, or leave the directive out with the reason.
     - (b) D7/task 5.1: a browser test that submits the consent form with a build that has an MCP origin, with the MCP service stubbed (no request to production), including a 302 to a third origin, and expects no violation.
     - (c) D10: if `form-action` stays, the deploy check also requires the `VITE_MCP_ORIGIN` origin in it.
2. **The share-page scenario cannot be met by this design.** `specs/frontend-security-headers/spec.md` says "no request from the rendered page carries a `Referer`". D4 says that until React mounts the policy is the meta's `strict-origin`. `app.html` line 6 has that meta, before the fonts, scripts and icons, so those requests do carry `Referer: <origin>/`. Required: reword to what the design gives and a test can check, for example: no request carries a path or query in `Referer`, and requests made by the page after it mounts carry none. (Or change D4 so the literal sentence is true.)

### Non-blocking notes
1. D3 says to drop `'unsafe-inline'` from `style-src-elem` if the walk sees no inline `<style>`. `react-draggable/build/cjs/utils/domFns.js:175` creates one when a panel is dragged or resized, and the D7 walk has no drag. Keep `'unsafe-inline'`, or add a panel drag to the walk first.
2. The `prod-build` Playwright project sets `serviceWorkers: "block"` (`playwright.config.ts`). The worker tests of D5/D7 must opt in to `"allow"`, and assert that the worker controls the page, or they pass without a worker.
3. A worker's own report has the worker script as its document. Put `/sw.js` in the route patterns, or it reads as `other`.
4. React Router also matches `/dashboards/<id>/panels/` (trailing slash) and other letter case. An exact `source` does not, so those rely on the meta only. Consider a source that covers the trailing slash.
5. The suppressed-count line needs a timer, or it appears only when the next report arrives. Say which; the spec scenario reads as a promise.
6. The sanitizer must accept a bare extension scheme as well as a URL: browsers may strip extension URLs to the scheme.
7. Put the `cd-frontend.yml` check right after Build, before the artifact image is pushed, so a refused build leaves no release image.
8. Waiting for HEL-837 is sound: the per-instance line budget already bounds the logs.
