## Why

Only `/connect/**` is protected from framing. Every other page can be framed, sends no `nosniff`, no Referrer-Policy header (except `/verify-email`) and no content policy, although the app renders user and model written markdown.

## What Changes

- `frontend/firebase.json`: a first `**` block with enforced `Content-Security-Policy: frame-ancestors 'none'`, `X-Frame-Options`, `X-Content-Type-Options`, `Referrer-Policy`, `Permissions-Policy`, plus `Content-Security-Policy-Report-Only` with the full policy. Later blocks set `Referrer-Policy: no-referrer` on every page whose link carries a token.
- The four HTML files lose their inline `onload` handlers (a hash cannot allow them); the font promotion moves to a hashed inline script.
- Token pages are declared in one list that drives the page's own referrer meta, the service-worker denylist and the tests.
- `vite preview` sends the headers `firebase.json` configures, so `@prod-build` e2e runs against the real header set.
- A CI check on the built output: required headers per route, and script hashes recomputed from the built HTML. The frontend deploy refuses to run if the API origin in the build is not the one in the policy.
- A public backend endpoint `POST /api/csp-reports` that writes one log line per violation.
- Docs: post-deploy curls, the log query, how to enforce later.

## Capabilities

### New Capabilities
- `frontend-security-headers`: the response headers every frontend route is served with, and the checks that keep them.
- `csp-violation-reports`: the public report endpoint, its privacy rules and limits.

### Modified Capabilities
- `pwa-installability`: the service worker leaves token pages to the network.

## Impact

`frontend/firebase.json`, the four HTML entries, `vite.config.ts`, `shellRoutingPlugin.ts`, `pwaConfig.ts`, `VerifyEmailPage.tsx`, `App`/`AppRoutes`; new scripts and their selftests; `ci.yml`, `cd-frontend.yml`; `ApiRoutesTree.scala` and one new route class; `docs/deployment.md`, `.claude/skills/helio-api-contract/SKILL.md` and `.claude/skills/helio-env-vars/SKILL.md` (the endpoint list and variable table moved there from `CLAUDE.md`), `schemas/`, maybe `privacy.html`. No migration. No new dependency.

## Non-goals

- Enforcing script-src, style-src, img-src, connect-src or default-src (HEL-2167).
- The backend API's own response headers. Embedding (HEL-593). An image proxy. Any deploy.
