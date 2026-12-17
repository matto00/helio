## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed commit: `f24d57fe8e5def00a54e8c19e0d10038339f1781`. Live review base: `a0e7e124df8e54560bcf19774605bf895de66bfa`; `origin/main` fetched, nothing newer than the branch has merged.

### What I verified (with evidence)

**Round 1 change requests: both met**

1. `frontend/index.html` is 421 lines (424 at the base, 431 in round 1). The font script is now one module that a Vite step inserts. `ci.yml` (1049 to 1053) was far over the limit before and is configuration. No source file was pushed past 400 lines.
2. The e2e header test now accepts five or more headers, so the guide is true there. Checked by running it enforced, see below.

**Acceptance criteria**

1. Global headers on `**`, `no-referrer` on the token pages: the served headers equal `firebase.json` on 12 paths of the production build.
2. Content policy in Report-Only, `script-src 'self'` plus four hashes: `check:hosting-headers` passes on a build I made. Enforcement is HEL-2167 (owner ruling).
3. The CI check fails when a header goes. My own mutations of the real config against the real build: each of the six headers removed, the whole block removed, the block moved last, the block narrowed to `/app.html`, and each of the four token blocks removed are all red. The baseline is green.

**Pages and flows (Chromium, production build, real backend)**

- `e2e/hel1859`: 15 of 15 pass, the signed-in walk and the service worker test included.
- Referer with a secret in the URL on the share page, `/auth/callback`, `/connectors/complete` and `/verify-email`: only the bare origin or a hashed asset URL is sent before the page mounts, nothing after. No leak.
- Framing `/`, `/home`, `/login`, `/connect/mcp`, `/privacy` and a share page: all refused.
- Clipboard write and read work, fullscreen stays enabled.
- Font script, build and dev: each of the four built pages holds it once, with no placeholder and no `onload` left. With the font host never answering, the four entries still paint in 28 to 136 ms. With an answer the stylesheet reaches `media="all"` on all four pages, on both servers.
- Dev server: the `hel1859`, `hel2161`, `hel1715` and `hel1010` specs pass, 49 of 49.
- Firefox and WebKit are not covered.

**Report endpoint (real bound backend)**

- 16,000 nested arrays, 1,000 nested objects, control characters, 200 KB, a wrong type: `204` in 25 ms or less. A stalled body: `204` after 5.0 s.
- Marker secrets in every report field, the query, Referer, cookie, user agent and the stalled request: none in the log. The one marker that appears is an illegal `Content-Type` value I sent by hand, which Pekko logs for every route on main too.
- A burst of 90 reports ended in one `csp_violation_budget_reached` line.
- The per-address limit is proven on the real route tree by `CspReportIpLimitApiTreeSpec`; a local backend has no known address, so it does not limit there.

**HEL-2167 guide.** I followed it: policy joined into the enforcing header, Report-Only removed, the `/connect/**` key dropped. All 15 e2e tests pass, and exactly the two jest files the guide names fail. `firebase.json` is restored. The statements about `REPORT_ONLY`, the `/home`-only read and the service worker match the code.

**Gates run by me:** 117 of 117 backend specs (CSP, log filter, per-address limits), 1859 of 1859 jest tests in the affected folders, lint, typecheck, format, e2e types, schemas, openspec, Scala quality, hosting-headers with selftest, landing-build. I did not repeat the full backend and jest suites.

**Design.** The only visible change is one list item in `privacy.html`. It matches its neighbours in light and dark, and what it says is true.

### Verdict: CONFIRM

### Non-blocking notes

- Which value wins when two live Firebase blocks set one key is still unproven. The page's own meta covers the gap and the post-deploy curl settles it, so the owner should run that curl.
- No gate defect: no conclusion here rests on file times.
