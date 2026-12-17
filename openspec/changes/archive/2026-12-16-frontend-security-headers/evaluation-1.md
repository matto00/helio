## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `ebfa585ccef270b8138be5b4fb6e9a517880267b`, base `5743ea184` (origin/main, nothing newer).

### Phase 1: Spec Review — FAIL
- The report endpoint does not meet "Ignored input logs nothing", "Logging is bounded" or "a token in the request's URL appears in no log output" when the body is not fully read (Change Request 1).
- `privacy.html` is not fully true (Change Request 2).
- Task 4.4 (per-IP) is open on purpose, HEL-837 is not on main. Not counted.
- Everything else matches the ticket, the owner rulings and the design. The content policy is Report-Only. No scope creep. The executor's two deviations (`.cjs` library, measured Origin) are recorded in `design.md`.

### Phase 2: Code Review — FAIL

Gates, all run by me:

| Gate | Result |
|---|---|
| lint, format:check, typecheck, e2e types, build | pass |
| `npm test` | root 1377 and frontend 12827 tests pass |
| `sbt testFull`, all 10 of 10 shards | 13,241 pass, 0 fail, 16 cancelled (existing env-gated measurements) |
| landing-build and hosting-headers checks, with selftests | pass |
| schemas, openspec, scala-quality and 13 more `check:*` | pass |
| `npm run e2e:prod-build` | 14 of 14 |
| dev e2e: hel1715, hel1562, hel1587, hel1861, hel2040 | 67 of 67 |

Issues: Change Requests 1 and 3.

Selftest: I printed the errors of every mutation. Each fails for its own reason only (removing one header reports that header and nothing else).

Live probe of the real backend, 39 request shapes, LOG_FORMAT json and plain, a token in every field, URL, cookie and header:
- No report content leaks. Malformed, 8,000-deep nested, huge-number, control-character, wrong-type, missing-type and non-UTF-8 bodies all answer 204. The logged values are right.
- Not 204: GET, PUT, HEAD 401; trailing slash and extra segment 403; foreign preflight 403; illegal URI 400; too long URI 414; too long header 431. None is something a browser's `report-uri` POST sends. This does not matter.
- Pekko's `Illegal header: ...` and `Illegal request-target: ...` WARN lines print the raw value of a hand-made illegal Origin, Referer, Content-Type, Expect or URI. They happen on every route before routing, and exist on main. A browser does not send such values. Not a defect of this change.
- Flood of 8,000 valid reports in 1.9 s: exactly 60 `csp_violation` lines and 1 budget line. RSS 583 MB to 692 MB, most of it normal JVM heap growth; 600 stalled bodies added about 2 MB, and a normal report was still answered at once.
- Flood with unread bodies: see Change Request 1.

### Phase 3: UI Review — PASS
- Real browser, LOG_FORMAT=json, page on 7291, backend on 10198, with the token in the URL: from `/home`, the share page, `/verify-email`, `/auth/callback` and `/connectors/complete`, an inline script, an `http:` image and an unlisted fetch each ended as one `csp_violation` line. 15 violations gave 15 lines, each with the right directive, blocked origin, route pattern, `report` and `page`. No token in any line. The report carried no cookie. Its Referer was the bare origin on `/home` and absent on the token pages.
- Walk gaps, driven by me on a build with a cross-origin API base and an MCP origin, as in production:
  - Google avatar (`https://lh3.googleusercontent.com`): no violation.
  - `/connect/mcp`: pending fetch, token creation and the form POST to the MCP origin: no violation.
  - Uploaded dashboard background: the only violation is `img-src http://localhost:10198`, caused by the local API being `http:`. The production API is https, which `img-src https:` covers.
  - No gap hides a real violation. The built bundle contains no `eval` or `new Function`.
- Service worker: the built `sw.js` has the four new denylist patterns and nothing else changed. A worker-controlled page goes to the network for a token page and to the shell for `/settings`. `skipWaiting` and precache are unchanged, so a later fix reaches users.

### Overall: FAIL

### Change Requests

1. **A report whose body is not fully read writes one unbudgeted WARN per request, with the full URL and query.** `backend/src/main/scala/com/helio/api/routes/security/CspReportRoutes.scala:31-41`.
   - Answering 204 before the body has been read makes Pekko log: `Sending an 2xx 'early' response before end of request for http://localhost:10198/api/csp-reports?t=SECRETTOK9f3a received...`
   - Measured: 4,000 requests with `Content-Length: 90000` and no body wrote **4,000 WARN lines in 0.7 s, all 4,000 with the URL token**. The same line appears for a chunked oversized body, a large or chunked wrong-type body, and every body that times out at 5 s (600 stalled bodies, 600 lines).
   - This breaks the owner ruling (per-minute cap on logged lines; nothing logged for ignored input), constraint C2 (no raw URL or query in a log), and the class comment "logs nothing". The route-test kit cannot see it, because the line comes from the HTTP server layer.
   - `/health` with an unread body already does the same on main, so the line can be suppressed for the whole server.
   - Fix: keep the 204 answers and stop this line reaching the log. For example a logback filter or turbo filter that drops exactly Pekko's `Sending an 2xx 'early' response` message, in both appenders. Reading and discarding a bounded amount first helps only small bodies; the 5 s time-out still answers early. (Pekko did not log it for an early 401, so a non-2xx answer would also be silent, but that departs from the 204 ruling.)
   - Add a spec against a really bound server (`Http().newServerAt(...).bind`, root log capture): declared-oversized with no body, chunked oversized, wrong type chunked, and timed-out, each with a token in the query. Expect 204 and no log line at all. Show it red first.

2. **`frontend/privacy.html:155-160` is not fully true.**
   - "when it blocks something": in Report-Only nothing is blocked.
   - "Our log line holds nothing else ... no ... browser details": the line also records whether the report looks like it came from a browser extension, and which kind of extension scheme (`chrome-extension`, `moz-extension`), which is a browser detail.
   - Suggested text: "Security reports from your browser: when something on a Helio page breaks our security rules, your browser may tell us which rule applied, the website the item came from, the kind of Helio page, and whether a browser extension seems to be the cause. Our log line for the report holds no page address, referrer, script text, or account details."

3. **The "token in every field" sanitizer test passes only because of letter case.** `backend/src/test/scala/com/helio/services/security/CspReportSanitizerSpec.scala:42-61`. The blocked host is `host-SECRET-TOKEN-9f3a.example`. It is logged lower-cased, so `should not include Token` cannot see it. Logging the origin is allowed by the ruling, so the code is right and the proof is wrong. Use a token-free host in that case, assert the exact `blocked` value, and compare case-insensitively here and in `CspReportRoutesSpec`.

### Non-blocking Suggestions
- `docs/deployment.md`: "only gets `404`s for its early reports". A backend without the route is more likely to answer 401 or 403 (I got 403 for an unknown sub-path with no CSRF header). "is refused" is safer.
- `check-hosting-headers.mjs` checks `script-src`, `img-src`, `connect-src` and `report-uri`, but not `default-src`, `object-src`, `base-uri` or `frame-src`. Loosening those passes CI. Worth adding before HEL-2167.
- `OAuthCallbackPage.tsx:1-4`: the new import splits the React and router imports.
- Follow-up candidate, MINOR, exists on main: Pekko logs raw illegal header values and URIs on every route (`pekko.http.server.parsing.illegal-header-warnings`, `error-logging-verbosity`).
- The docs' curls and log query match the Cloud Run format: `jsonPayload.message` and `jsonPayload.csp*` are top-level fields in the JSON line I captured, and the resource filter has the form already used in that file.
