## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: `bbd25d47ccd0b864480308f9146f367f9982568a` (branch `bug/capability-tokens-out-of-logs/HEL-1861`, only the untracked change dir added).

### What I verified (with evidence)

- **Only in-process URI log sink.** I grepped `backend/src/main/scala` for `req.uri`, `rawQueryString`, `extractUri`, `logRequest`, `DebuggingDirectives`, and for `log.*(` calls that interpolate a request, headers, URI or token. The only request-URI log is `api/http/TopLevelErrorHandlers.scala:47`. `corsRejectionHandler` (`:113`) logs `CorsRejection.cause.description`, which carries origin, method and header *names*, never a query. `OAuthRoutes.scala:170` logs a static message plus the exception. `exchangeCodeForTokenImpl` puts the code only in the form body, and its failure messages are `response.status` only. `logback.xml` is `%msg` or LogstashEncoder (MDC). Claim confirmed.
- **Handler placement.** `ApiRoutesTree.scala:86-91` is `handleRejections(corsRejectionHandler){ cors { handleExceptions(topLevelExceptionHandler){ handleRejections(...){ traceContext ... }}}}`. The public routes (inside `optionalAuthenticate`) and `/api/auth/google/callback` (inside `pathPrefix("auth")`) are both inside `handleExceptions`.
- **CORS admits a custom header.** `ApiRoutesServiceWiring.scala:310-312` overrides only origins and methods, and `application.conf` has no `cors` block. pekko-http-cors 1.1.0 (`build.sbt:301`) has `allowed-headers = "*"` in its `reference.conf`, which I read from the cached jar. Claim confirmed. The planned preflight test (4.2) is the right guard for it.
- **Server token sites.** `PublicDashboardRoutes.scala` has exactly 9 `"token".optional` reads, at lines 86, 113, 130, 149, 166, 187, 205, 227 and 246. Confirmed.
- **Frontend senders.** `publicDashboardService.ts` has 6 senders (lines 37, 61, 92, 117, 134, 152), plus `insightService.ts:118`, `outputHistoryService.ts:108` and `provenanceService.ts:51`. That is 9, one per server route. No `fetch()`, `EventSource` or templated `?token=` API URL exists outside these. The only other `?token=` string is the share *link* built in `DashboardShareDialog.tsx:50`, which stays page-URL by design. Every call goes through `httpClient`, which already sends the CSRF custom header, so preflight already happens today. No interceptor or cache keys on `params`. Enumeration is complete.
- **Guard (D4) can reach the handler in the real tree.**
  - The harness `OutputInsightApiHarness.startInsightApi` builds the real `ApiRoutes` with injectable `panelRepo`/`dashboardRepo`/`permissionRepo`. A throwing repo subclass can therefore force the top-level handler on a public route.
  - For the OAuth callback there is no injection seam: `OAuthStateRepository` is constructed inside `ApiRoutesCoreWiring.scala:223`. However, `validateCsrfState` returns a `Future` consumed by `onSuccess` (`OAuthRoutes.scala:129-131`), so a failed lookup does propagate to `topLevelExceptionHandler`. It is reachable in principle (see notes).
  - The vacuity check ("handler's line was actually captured") and the D1-revert mutation make it non-vacuous.
- **MODIFIED block.** I compared it with `openspec/specs/public-dashboards/spec.md:64-90`. The requirement text and all four existing scenarios are carried over, and three scenarios are added. Complete.
- **Precedence and fallback security.**
  - Header-first vs query-first: both are caller-supplied bearer values of equal standing, so precedence grants no privilege. "Empty header = absent" avoids an empty-string lookup.
  - The header is confined to the public routes.
  - No `Cache-Control`/`ETag`/`Vary` is emitted anywhere in the backend (grep), so moving the credential out of the URL creates no shared-cache conflation.
  - The query fallback is the status quo for embeds and old links, and is documented as a residual.
  - No security objection.
- **HEL-499 avoidance.** No task touches `AuthService.scala`, `AuthRoutes.scala`, `ServiceError.scala`, `ServiceResponse.scala` or auth schemas or fixtures. The guard can drive the callback without editing them.

### Verdict: REFUTE

The design is sound overall. Three gaps need fixing in the artifacts before execution: one live spec would be contradicted by shipped behaviour, one robustness hole in the new log path is unspecified, and one class of intentional test edits is unplanned.

### Change Requests

1. **Spec contradiction left in place: add a `metric-history-delta-ui` delta.**
   - `openspec/specs/metric-history-delta-ui/spec.md:159` (Scenario "Public delta") says the public panel's delta is "fetched from `/api/dashboards/:dashboardId/panels/:panelId/history?token=`".
   - After this change the viewer must never put the token in an API URL. That is the new public-dashboards scenario "The share viewer never puts the token in an API URL", so this live scenario becomes false.
   - proposal.md ("CLAUDE.md and specs that describe `?token=` ... are updated") promises it, but `specs/` carries only `public-dashboards`.
   - Add a MODIFIED delta for that requirement ("Public dashboards use the public history route"), copied in full with the scenario re-worded to the header.
   - Also add a matching task.
   - Also decide and record whether `openspec/specs/insight-render-store/spec.md:67` ("the same ... `?token=` parameter as the public history route") gets a delta. It is still true server-side, but now incomplete.
2. **The log-safe renderer (D1) must be specified as total.**
   - It runs *inside* `topLevelExceptionHandler`. If it throws (for example, decoding a raw query with an undecodable percent sequence such as `token=%zz...` through `uri.query()`), the exception escapes to Pekko's sealing default handler outside `cors`. That handler logs the new exception's message, which for an illegal-URI parse error can echo the raw query (the token), and it drops the CORS headers.
   - Add to D1 that rendering never throws: on any parse failure, mask the whole raw query (e.g. `?<mask>`).
   - Add a unit case for an undecodable or malformed query to task 1.1, asserting that no input substring appears in the output.
3. **Plan the intentional updates to existing tests that assert the query shape.**
   - About 10 jest files currently assert `params: { token }` or `token=` on these senders, among them:
     - `publicDashboardService.grantee.test.ts`, `.layout.test.ts`, `.outputMeta.test.ts`
     - `insightService.test.ts`, `outputHistoryService.test.ts`
     - `ProvenanceTrigger.comparedWith.test.tsx`
     - `PublicDashboardViewerPage.{history,provenance,filteredMetric,truncation,content,crossFilter}.test.tsx`
   - Task 4.6 leaves these to "all green", so they would be edited without being planned.
   - Add a task that lists them, rewrites their assertions to the header shape (header present, no `token` in `params`), and states that this is a contract change, not a fixture fix. Otherwise a reviewer reads the fixture churn as a symptom.

### Non-blocking notes

- **OAuth forced-exception path.** No repo injection reaches the callback's state lookup. A plausible real-tree trigger is a `state` (and for the public routes, a `token`) containing an encoded NUL (`%00`): PostgreSQL rejects 0x00 in text parameters, which would fail the `Future` and reach the top-level handler. Probe it before relying on it.
  - D4's escape hatch ("the executor names the closest real path") should not be used to substitute a test-only route for the callback. The handler is route-agnostic, but the guard should still show a callback-URI line captured and masked.
  - If `%00` does produce a 500, that is a separate (pre-existing) robustness finding worth a follow-up.
- **Header canaries.** The guard should also include header canaries in the forced-exception case, not only on success and 404. Today nothing logs headers, but a future `logRequest` would, and the header is now the main carrier.
- **D2 directive and the authenticated tree.** D2's directive should not be mounted where `optionalAuthenticate` is bypassed. Keep it inside `PublicDashboardRoutes` as planned.
- **CLAUDE.md.** CLAUDE.md lines 162 and 178 are the two `?token=` mentions. The panel-list line does not literally say `?token=`, so task 3.1's "panel list" item may be a no-op; record it either way.
