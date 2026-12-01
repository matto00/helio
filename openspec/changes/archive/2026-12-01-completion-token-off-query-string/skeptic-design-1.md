## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `6fa319d1a156c54f13d9d91ba75dea43d2b28eba` (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/completion-token-off-query-string/HEL-1010`.
- **Archived HEL-955 D5 / THREAT** (`openspec/changes/archive/2026-09-06-pending-connector-handoff/design.md:104-111, 206-220`):
  D5 says "body, not the query string -- a query-string credential lands in access logs and `Referer` headers"; the
  THREAT note concedes the CR4 GET puts the token in infra access logs, so "no logging" became application-layer only.
- **Premise (live tree)**: `ConnectorCompletionRoutes.scala` serves `get { parameter("token") ... }` beside the POST
  submit; mounted inside `optionalAuthenticate` under `requireCsrfHeader` + `rateLimit` (`ApiRoutes.scala:929-963`).
  Client `connectorCompletionService.ts` sends `params: { token }`. Confirmed.
- **D1 (POST body vs header)**: I agree with POST `/api/connectors/completion/lookup`. It is the literal D5 mechanism,
  shares the submit's CSRF/rate-limit/protocol path, and bodies are the one request part that access logs, Cloud Run
  request logs and default APM do not record. Separate path is needed (`path("connectors"/"completion")` is the submit;
  `path` matches the full remainder, so `/completion/lookup` does not collide). `httpClient` sends the CSRF header
  (`frontend/src/services/csrfHeader.ts`). Removing the GET without fallback is correct: a fallback keeps the channel open.
- **External contracts**: helio-mcp only builds the page URL (`helio-mcp/src/helioApi.ts:504`); no call to the lookup.
  `grep "connectors/completion"` over *.md/*.json/*.ts/*.tsx/*.scala/*.yaml (excluding archive and this change):
  hits only in the web client, the route file, `PublicRouteOwnerIdLeakApiSpec`, and two schema descriptions. CLAUDE.md
  and docs/ do not name the route. No contract outside the web client changes -> no escalation warranted.
- **D2 target document -- WRONG FILE.** `frontend/index.html` is the static landing page (its body is the marketing
  page; `vite.config.ts:75-82`: "`index.html` is the static landing page served at `/`, `app.html` is the SPA shell
  every other path falls back to"). `/connectors/complete` is served from `frontend/app.html`: prod via
  `frontend/firebase.json` rewrite `"source": "**" -> "/app.html"`, PWA via `pwaConfig.ts:46` `navigateFallback =
  "/app.html"`, dev via `shellRoutingPlugin()` (`frontend/src/landing/shellRouting.ts`). A meta tag in index.html
  never applies to the completion page. Also: `firebase.json` is at `frontend/firebase.json` (design Context says
  "firebase.json" as if root; minor).
- **D2 safety**: `grep -rn "referrer\|Referer"` over backend/src/main, helio-mcp/src, frontend/src, frontend/*.html:
  only `rel="noopener noreferrer"` link attributes; nothing reads `Referer`. Origin header (CORS) is unaffected by
  referrer policy. `strict-origin` is safe and in scope (ticket names "a referrer-policy change" as an erosion vector;
  in dev the Vite proxy is same-origin so the full page URL with token reaches the backend as `Referer` today).
- **D4 feasibility over the real `ApiRoutes`**: `PublicRouteOwnerIdLeakApiSpec` already drives the real composed
  `ApiRoutes` via `HelioRouteTest` (a `ScalatestRouteTest`), and `ListAppender` has precedent in ~10 backend specs.
  `backend/src/main/resources/logback.xml` has a single `<root level="${LOG_LEVEL}">`, no additivity=false loggers.
  So a root ListAppender at ALL is feasible. **But** the service/route/error-handler loggers are slf4j
  (`TopLevelErrorHandlers.scala:23`, `ApiRoutes.scala:246`), while Pekko's own logging -- including Pekko HTTP's
  `logRequest`/`logRequestResult` directives, the realistic "future access log" -- goes through the Pekko event bus,
  which `application.conf:4` filters at `loglevel = "INFO"` BEFORE it reaches slf4j/logback. `logRequest`'s default
  level is DebugLevel. `RouteTest.testConfig` falls back to `ConfigFactory.load()`, so the spec's ActorSystem inherits
  INFO. Forcing logback root to ALL therefore does NOT give "full log verbosity" for Pekko-adapter logging, and the
  Slf4jLogger delivers asynchronously (an actor), so an assertion taken immediately after `check` can miss events.
  As designed, a future debug-level request-logging directive would be invisible to the guard -- exactly the silent
  erosion the ticket exists to prevent -- and M3 may fail to go red depending on how the executor writes it.
- **D4 mutation design otherwise**: M1 (log.info of token) -> red on log assertion; M2 (re-read `parameter("token")`)
  -> red on the "query request did not return 200 / did not complete" assertion; together they cover "log sink OR
  request URI". Sound, subject to the Pekko level fix.
- **D5 e2e mutation design**: M4 (revert to `params`) red on URL; M5 (remove meta) red on `Referer` in same-origin dev
  -- M5 also serves as the positive control that `referer` is actually captured by Playwright's request headers.
  Sound, but only once the meta is in app.html: with it in index.html the e2e is red from the start and M5 is
  meaningless.
- **Living-spec delta**: the ADDED requirement restores and strengthens D5 (body only, never URI/`Referer`, no log
  event at any level). Faithful in substance. The title "A completion token travels only in request bodies"
  over-claims: the token by construction travels in the page URI `/connectors/complete?token=` to the frontend host
  (the design's own non-goal and Risks bullet), and the delta never states that residual.
- **Tasks vs ACs**: AC1 -> 2.2/3.1/3.2/4.1/4.4; AC2 -> 4.2; AC3 -> 4.1/4.4/4.5; AC4 -> spec delta / D6. All covered.
  Gap: `schemas/sources/pending-connector-auth-shape-response.schema.json` description reads "Response of GET
  /api/connectors/completion?token=..." and is not in any task, though the driver requires schemas kept in step.

### Verdict: REFUTE

### Change Requests

1. **D2 / task 3.2 / proposal Impact: put the referrer meta in `frontend/app.html`, not `frontend/index.html`.**
   index.html is the landing page; the completion page is served from app.html in dev (`shellRoutingPlugin`), PWA
   (`navigateFallback`) and prod (`frontend/firebase.json` rewrite). Specify placement immediately after
   `<meta charset>` so it precedes every request-initiating element in the head. Optionally add it to index.html too
   for consistency, but app.html is the one that matters. Correct the Context bullet ("index.html, firebase.json,
   Vite") to name app.html and `frontend/firebase.json`. Update the D2 rationale ("the app document") accordingly.
2. **D4: make "full verbosity" true for Pekko-adapter logging, and specify async delivery.** The spec must override
   `testConfigSource` (or equivalent) to set `pekko.loglevel = "DEBUG"` (keeping the Slf4jLogger) in addition to
   forcing logback root to ALL, and must wait for the Pekko log actor to drain before asserting (e.g. a sentinel
   debug event logged through `system.log` after the requests, awaited in the appender). M3 must be written as
   Pekko HTTP's `logRequestResult`/`logRequest` at its DEFAULT (Debug) level wrapped around the routes, combined
   with M2, so the mutation proves the realistic future access log is inside the guard. Record in design.md that
   M3 at default level goes red only because of this config.
3. **Tasks 2.3 (or a new task): update `schemas/sources/pending-connector-auth-shape-response.schema.json`'s
   description** to name `POST /api/connectors/completion/lookup` with the token in the body (it currently documents
   the query-string GET this change removes). Also update `schemas/sources/completion-request.schema.json` only if its
   text references the GET (it does not today; leave it).
4. **Spec delta: scope the requirement title and state the residual.** Retitle to e.g. "A completion token reaches
   the backend only in request bodies", and add one sentence that the human-facing page URL
   (`/connectors/complete?token=`) still carries the token to the frontend host by construction and is out of scope
   here (HEL-1861 candidate), so the living spec does not over-claim relative to the design's own non-goal.

### Non-blocking notes

- D4: rather than only the root logger level, consider setting every existing logger in the `LoggerContext` to ALL
  (and restoring), so a future `<logger name=... level="INFO">` in logback.xml cannot silently cap the guard.
- D4: assert a positive control that the appender captured at least one DEBUG-level event from the request path
  (e.g. a Pekko debug line), otherwise "no event contains the token" can pass vacuously if capture is broken.
- tasks.md has an empty `## Standing Constraints` heading; either fill it (lane constraints C2/C12/C14) or drop it.
- D1 stale-bundle note: a GET to the removed route now falls through to the `authenticate` branch (401 anonymous);
  the page then shows its invalid-link state. Fine, but the e2e/backend spec could pin that it is not 200.
