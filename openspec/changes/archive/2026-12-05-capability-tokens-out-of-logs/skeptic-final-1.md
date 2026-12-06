## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD: `6c9b84f24385113f97e45db9b9108d6aa0692860`. Base resolved live with `resolve-review-base.sh`: `c1856b5ec2382f82a6acc1617187ae6149f568d5` (origin/main). I reviewed `git diff c1856b5ec...HEAD`: 40 files. Production code changed in 13 of them: 5 backend main files, 1 shared fixture and 7 frontend source files.

### What I verified (with evidence)

**AC1: error logs record the path only, or redact token parameters. Met.**
- `TopLevelErrorHandlers.scala:47-48` now logs `LogSafeUri.render(req.method.value, req.uri)`.
- `LogSafeUri.scala` keeps the method, the path and the parameter names. It replaces every query value with `<redacted>`. A malformed query becomes a single `?<redacted>`. The render is wrapped in a `try`, so it never throws.
- The premise said this was the only sink that writes a URI to the logs. I checked that myself: `grep -rn "req.uri|request.uri|logRequest|DebuggingDirectives"` in `backend/src/main` finds no other route-level URI log. The only `request.uri` hits are outbound REST connector code.
- `OAuthRoutes` logs only a fixed message plus the exception.
- I saw the live log output from my own run of `CapabilityTokenNoLogSinkSpec`. A sample line: `Unhandled exception evaluating GET /api/dashboards/<id>/panels/<p>/rows?token=<redacted>&limit=<redacted>`.

**AC2: the share page sends the token in a header, and the query is kept only as a fallback. Met.**
- Server side: `ShareTokenDirective.scala` reads the `X-Share-Token` header first. An empty or whitespace header counts as absent, and the `token` query is the fallback.
- All 9 public routes in `PublicDashboardRoutes.scala` use the directive: panels, rows, filter-capabilities, distinct-values, output-meta, history, insight, form-schema and provenance. No other main file references it, so the spec's "no other route consults the header" holds.
- CORS: `corsSettings` sets only origins and methods. Allowed headers keep the pekko-cors default, and `ShareTokenHeaderRoutesSpec` "should admit the header in a CORS preflight from an allowed origin" passes. That matters because prod is cross-site: Firebase Hosting to Cloud Run.
- Client side: every public sender uses `shareTokenHeaders(token)`. That covers `publicDashboardService.ts` (6 calls), `outputHistoryService.ts`, `insightService.ts` and `provenanceService.ts`.
- `grep "token=" / "{ token }" / "params.token"` across `frontend/src` (non-test files) finds no remaining query sender.
- The page URL keeps `?token=`. The e2e spec asserts `page.url()` still contains it.

**AC3: a guard test fails on a logged token-shaped value. Met, and failable.**
- `CapabilityTokenNoLogSinkSpec` drives the real `ApiRoutes` tree with a root logback appender and every logger at ALL.
- It forces 7 unhandled exceptions: share token in the query and in the header across panels, rows, history and insight, plus the OAuth callback. It also sends completion tokens in a query (405) and in a body.
- It asserts a handler line for each forced path, using an exact path match, and a DEBUG sentinel shows the capture works.
- It then scans every event for the canaries and for any unmasked `token|code|state=` value.
- Failability: `mutation-runs.txt` records M1 (raw `req.uri`, red), M3, M4 and M5. evaluation-3 reproduced M5 independently. I did not re-run a mutation myself. The guard code I read makes M1 red by construction, because the share-token canary sits in the query of a forced request whose raw URI would be logged.
- The Slick carve-out (OAuth `state` only, `slick.*` events below INFO only) is narrow, stated in the spec delta, and listed in `residuals.md`.

**Gates I re-ran myself, fresh, at HEAD:**
- sbt (`nice -n 19 sbt -J-Xmx3g`):
  - `LogSafeUriSpec` and `ShareTokenHeaderRoutesSpec`: 12 of 12 pass, `All tests passed`.
  - `CapabilityTokenNoLogSinkSpec` and `PublicDashboardRoutesSpec`: 10 of 10 pass, `All tests passed`.
  - My first two combined runs printed too much DEBUG output for my filters to show the summary. I re-ran in two smaller groups and read the summaries.
- jest (3 workers) on the affected services, including `shareTokenHeader.test.ts`: 19 suites and 111 tests pass.
- `npm run typecheck` is clean. eslint `--max-warnings=0` on the changed directories and the e2e spec is clean. Prettier `--check` on every changed ts, tsx, json and md file passes.
- Playwright (2 workers, lane DB, servers from `start-servers.sh`, `assert-phase` PASS): 12 of 12 pass.
  - `hel1861-share-token-header`: every `/api/` URL is free of `token=`, and every dashboard call carries the header.
  - Also green: `hel1587-public-viewer-layout`, `hel1780-shared-dashboard-panel-features` (grantee path, no token) and `hel1675-shared-hover`.
- Servers were stopped with `stop-servers.sh` (`STOPPED ports=7293,10200`).

**UI / design.** The change has no visual effect, only a different transport.
- I looked at the share viewer screenshot from my own e2e run. It shows the anonymous viewer rendering the Orders table correctly in dark mode, with the expected chrome.
- Persisted at `/home/matt/Development/helio/.concertino/runs/HEL-1861/evidence/e2e-evidence/HEL-1861/share-viewer-header.png`.
- I see no design-standard question to judge.

**Spec deltas.**
- `capability-token-log-redaction` (ADDED) matches the code.
- `public-dashboards`, `insight-render-store` and `metric-history-delta-ui` are MODIFIED requirements; I read the full public-dashboards delta. For insight-render-store, I confirmed its `panelId` text already exists on main.

**Constraints.**
- Off-limits files: none of `AuthService.scala`, `AuthRoutes.scala`, `ServiceError.scala`, `ServiceResponse.scala` or the auth error schemas appears in the diff.
- File length: `PublicDashboardRoutes.scala` went from 269 to 265 lines. The largest new file is the 206-line guard spec. Nothing is over 400.
- CLAUDE.md: the two public-route lines are updated to describe the header-first, query-fallback behaviour.

**Gate-defect check.** None of the evaluator reports rests on mtime-ordering evidence, so there is nothing of that kind to flag.

### Verdict: CONFIRM

### Non-blocking notes
- The e2e spec uses a table Output, so the header on the history, insight, provenance and form-schema senders is proven only by jest (`shareTokenHeader.test.ts`, with the M2 mutation recorded). The server side of those routes is covered by `ShareTokenHeaderRoutesSpec` "every public sub-route". This is acceptable.
- The residuals are documented honestly in `residuals.md` for the PR:
  - `?token=` in the page URL can reach hosting logs.
  - Clients still using the query fallback put the token in API URLs that platform logs may record.
  - Socket-level, proxy and CDN logging is outside the guard's reach.
  - Slick DEBUG tracing prints the OAuth `state`.
- `evaluation-3.md` is untracked in the worktree. It is a bookkeeping item for the orchestrator, not a code defect.
