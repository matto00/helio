## Standing Constraints

- [C1] The content policy ships in Report-Only. Do not enforce script-src, style-src, img-src, connect-src or default-src (HEL-2167).
- [C2] No log output may contain a raw URL, path, query, fragment, referrer, script sample, IP, user id or user agent from a report.
- [C3] Do not write any client-address resolver. The per-IP policy uses HEL-837's `ClientIpRateLimiter`, added only once it is on main.

## 1. Red first

- [x] 1.1 Tests for D4-D6 effective headers, D5 denylist, D9 sanitizer/route, and the check's selftest written and run RED; raw runner output committed as `.txt`

## 2. Headers and HTML

- [x] 2.1 `scripts/lib/hosting-headers.cjs` (was `.mjs`: ts-jest is CJS) (matcher moved from `check-landing-build.mjs`, `effectiveHeaders`)
- [x] 2.2 `firebase.json`: global block first, token-page blocks after it, `/connect/**` unchanged
- [x] 2.3 Replace the inline `onload` in the four HTML files with a hashed inline script; confirm fonts still load without blocking first paint
- [x] 2.4 `tokenPages.ts`, the shared referrer hook (from `VerifyEmailPage`), used on all four token pages; rewrite `verifyEmailHeaders.test.ts` as the effective-header test
- [x] 2.5 `pwaConfig.ts` denylist from the list
- [x] 2.6 Vite plugin: preview sends all configured headers (API origin swapped to the local backend), dev only Referrer-Policy

## 3. Checks

- [x] 3.1 `check-hosting-headers.mjs` + selftest with one mutation per header, whole block, hash drift, forbidden source; npm scripts; `ci.yml`
- [x] 3.2 `cd-frontend.yml` origin check before the deploy (no value printed), covered by the selftest

## 4. Report endpoint

- [x] 4.1 `CspReportSanitizer`, `CspReportLogger`, `CspReportRoutes`, mounted outside `cors` (D8); file sizes under 400 lines, `ApiRoutesTree.scala` included
- [x] 4.2 Specs: token in every field (body, URL, cookie, headers) against ALL captured log output; control characters; each ignored case; `Origin: null`, no Origin, foreign Origin; cookie without CSRF header; oversized and slow bodies; budget and budget-reached line with a fake clock; JSON encoder fields
- [x] 4.3 `shared-test-fixtures/csp-reports/` route patterns and real browser samples; both-sided seam tests; schema file
- [x] 4.4 Per-IP policy through HEL-837's limiter (`csp_report`, `CSP_REPORT_IP_LIMIT`, default 20 per 60 s), with a test on the real tree (`CspReportIpLimitApiTreeSpec`; red-evidence-3.txt, mutation-evidence.txt)

## 5. Production-build browser tests

- [x] 5.1 Header spec, violation walk, failable proof, worker test (D5, D7)
- [x] 5.2 Real-browser cross-origin delivery from a normal and a `no-referrer` page, asserted on the backend log line or an equivalent observable (D8)

## 6. Docs

- [x] 6.1 `docs/deployment.md` (curls, log query, extension noise, backend first), the endpoint list in `.claude/skills/helio-api-contract/SKILL.md` (and `CSP_REPORT_IP_LIMIT` in `.claude/skills/helio-env-vars/SKILL.md`), `frontend` README/e2e README if they describe preview, `privacy.html` sentence if needed
- [x] 6.2 Correct D3 in `design.md` with what the browser walk measured

## 7. Gates

- [x] 7.1 lint, typecheck, format, jest, full backend suites touched, `check:*`, prod-build e2e
