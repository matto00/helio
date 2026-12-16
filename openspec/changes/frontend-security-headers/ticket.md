# HEL-1859: Security headers on every frontend route (CSP, frame-ancestors, nosniff, Referrer-Policy)

## Description

Found in the Nov 24 pre-release security review. `frontend/firebase.json` sets `frame-ancestors 'none'` and `X-Frame-Options` only for `/connect/**`. Every app route (the `**` rewrite to `/app.html`), share pages included, can be framed (clickjacking). It has no CSP even though it renders LLM-generated and markdown content, and no `nosniff` or Referrer-Policy.

## Acceptance Criteria

- A global headers block on `**` sets a CSP with `frame-ancestors 'none'`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: strict-origin-when-cross-origin` (`no-referrer` on share pages) and a `Permissions-Policy`.
- A CSP with `script-src 'self'` plus a hash for the inline appearance script in `app.html` ships in Report-Only first. (Enforcing it is HEL-2167: owner ruling 2026-12-16. Do NOT enforce it here.)
- A CI check fails if the headers block is removed.

## Owner rulings (2026-12-16)

- Two steps: this ticket ships the content policy in Report-Only; framing, nosniff, Referrer-Policy and Permissions-Policy are enforced now.
- Image hosts: `any-https` (Helio's own files, `data:` and any https host).
- Violation reports are collected in Helio, by a small public backend endpoint that logs them. Log only: no table, no read endpoint, no outside service. One structured line per violation: directive, blocked origin, route pattern, disposition. The Cloud Logging query goes in docs/deployment.md.
- Privacy: never log a raw document, referrer or blocked URL; origin only for the blocked resource; route pattern only for the page; no script sample, IP address, user id or user agent. Each is proven by a test that puts a token in every field. privacy.html must stay true.
- Abuse: small body limit, report content types only, every value untrusted (length caps, no control characters in logs), 204 for anything ignored, a per-minute cap on logged lines per instance, and HEL-837's per-IP limiter once it is on main (never a second IP resolver).
- Reports must really arrive cross-origin, proven with a real browser against the production build. Say how the owner tells browser-extension noise apart.
