## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `6fa319d1a156c54f13d9d91ba75dea43d2b28eba` (planning artifacts untracked in the change dir).

### What I verified (with evidence)

- **Spawn-cwd guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/completion-token-off-query-string/HEL-1010`.
- **Archived HEL-955 D5 / THREAT** (`openspec/changes/archive/2026-09-06-pending-connector-handoff/design.md`):
  D5 chose body "not the query string -- a query-string credential lands in access logs and `Referer` headers";
  the THREAT parenthetical concedes the CR4 GET puts the token in infra access logs. Read in full.
- **Premise (live tree)**: `backend/src/main/scala/com/helio/api/routes/sources/ConnectorCompletionRoutes.scala`
  serves `get { parameter("token") ... }` under `path("connectors" / "completion")`; mounted inside
  `optionalAuthenticate` under `requireCsrfHeader` + `rateLimit` (`ApiRoutes.scala` ~929-963). Client
  `frontend/src/features/connectors/services/connectorCompletionService.ts` sends `params: { token }`. Confirmed.
- **Consumers**: `grep connectors/completion|completion?token|describePending|getPendingConnectorAuthShape` over
  backend/src/test, frontend/src, e2e, helio-mcp/src -> only `ConnectorCompletionServiceSpec`,
  `PublicRouteOwnerIdLeakApiSpec` (lines 288-324, GET cases), `ConnectorCompletionPage.tsx(.test.tsx)` and the
  client service. docs/ and openspec/specs do not name the route. No external contract -> no escalation needed.
- **Round-1 CR1 (meta in app.html)**: RESOLVED. D2, task 3.2 and the Context bullet now name `frontend/app.html`
  "immediately after `<meta charset>`" and `frontend/firebase.json`. `frontend/app.html:4` is `<meta charset="UTF-8" />`,
  ahead of the HEL-1572 inline script -- placement precedes every request-initiating element.
- **Round-1 CR2 (Pekko verbosity + async drain)**: PARTLY resolved -- see CR1 below. The config half is right:
  `application.conf` sets `loggers = [Slf4jLogger]`, `logging-filter = Slf4jLoggingFilter`, `loglevel = "INFO"`;
  `logback.xml` has one `<root level="${LOG_LEVEL}">`, no named loggers; no `backend/src/test/resources/logback*`
  or `*.conf` exists, so the spec's own `testConfigSource` override + forcing logback levels is the only lever and
  is what D4 specifies. Sentinel drain and DEBUG positive control are now specified. But the M3 mutation semantics
  are internally contradictory (below).
- **Round-1 CR3 (response schema description)**: RESOLVED. D3 and task 2.3 update
  `schemas/sources/pending-connector-auth-shape-response.schema.json`'s description (currently "Response of GET
  /api/connectors/completion?token=...", line 5). `completion-request.schema.json` does not reference the GET.
- **Round-1 CR4 (spec title + residual)**: RESOLVED. Requirement retitled "A completion token reaches the backend
  only in request bodies" and states the page-URI residual. The living spec
  (`openspec/specs/connectors/connector-completion-token/spec.md`) contains no requirement naming the GET, so ADDED
  (not MODIFIED) is correct; the new requirement does not contradict "Rejections do not echo the presented token".
- **Round-1 non-blocking notes**: every-logger-at-ALL, DEBUG positive control, removed-GET-not-200 all adopted.
  The empty `## Standing Constraints` heading in tasks.md remains (still non-blocking).
- **What a Pekko HTTP access log actually records** (load-bearing for CR1): pekko-http-core 1.1.0
  (`backend/build.sbt:271`) `HttpEntity.Strict.toString` = `s"$productPrefix($contentType,${data.length} bytes total)"`
  (sources jar, `HttpEntity.scala:388-392`), and `Default`/`Chunked` likewise print no content. So
  `logRequestResult` at default level logs method + full URI + headers + entity SIZE only: a body-carried token
  never appears; a query-string token always does.
- **Existing URI logging**: only `TopLevelErrorHandlers.scala:45` (`log.error(... ${req.uri}, ex)`, exception path).
  No `logRequest`/`DebuggingDirectives` in main.
- **e2e feasibility**: `POST /api/connectors/pending` (authenticated, `ConnectorPendingRoutes`) mints a token for a
  test user, so D5's setup exists. M5 doubles as the positive control that Playwright actually observes `referer`.
- **Tasks vs ACs**: AC1 -> 2.2/3.1/3.2/4.1/4.4; AC2 -> 4.2; AC3 -> 4.1/4.4/4.5; AC4 -> spec delta/D6. Covered.

### Verdict: REFUTE

### Change Requests

1. **D4 / task 4.1 / 4.5: the M3 mutation and the query-string probes' log scope contradict each other; define
   them so M3 can be red for the reason the design claims.** D4 puts "the token in a query string on GET and POST of
   both paths" in the same request set as the legitimate calls, then asserts "no captured event ... contains the
   token", and then says M3 (`logRequestResult` at default Debug) alone "stays green: that is the property holding",
   and M3 is only red "combined with M2". Given the verified `logRequestResult` behaviour above, these cannot all
   hold:
   - If the query-string probes use the same token and are inside the no-log assertion, M3 ALONE goes red (the
     probes' own URIs are logged) -- contradicting the design -- and the guard would turn red the day anyone adds an
     ordinary access log, even though no real client sends the token in a URI. That bans access logging rather
     than guarding the property.
   - If the probes are outside the log assertion (or use another token), M3+M2 goes red only through the "query
     request returned 200" assertion that M2 alone already trips; the log assertion never sees M3, so the claim
     that M3 proves "the realistic future access log is inside the guard" is vacuous.
   A competent implementer can read this two ways and neither matches the stated mutation outcome. Required
   revision (or an equivalent that is unambiguous):
   (a) The query-string probes use their own token(s) and are judged only by "not honoured" (not 200 auth shape, no
       Connector completed, removed GET not 200); the no-log assertion is over the token(s) carried in bodies.
   (b) Replace M3 with a mutation that a log-sink guard should catch and that is red through the LOG assertion:
       `logRequestResult` at its default Debug level wrapped around the routes with a show-function that renders
       the strict request entity (a body-capturing access log / APM) -- red because the body token is logged at
       Debug, which is visible only because of the `pekko.loglevel = "DEBUG"` override (state that M3 at default
       level is expected to be green without the override, and record it).
   (c) Keep plain `logRequestResult` (URI-only) as a recorded GREEN control, and add to the positive control that
       under it the appender captured the probe request's access-log line (so Pekko-routed Debug events are proven
       to reach the appender, not just the sentinel).
   Update tasks 4.1/4.5 to match.

2. **D4: name which logger emits the drain sentinel.** "logs a unique sentinel through `system.log` at DEBUG" is
   ambiguous in this codebase: routes take a typed `ActorSystem[_]`, whose `.log` is a direct, synchronous slf4j
   `Logger` that bypasses the event bus, while the testkit's classic `system.log` is a `LoggingAdapter` through the
   bus and the async `Slf4jLogger` actor. Only the latter proves the bus has drained. Specify the classic
   event-bus adapter (e.g. the testkit's classic `system.log` or `Logging(system, classOf[...])`) and say why.

### Non-blocking notes

- D5: Chromium may expose `referer` via `request.headers()` only provisionally; prefer `await request.allHeaders()`
  for the assertion. M5 will reveal a capture gap either way, so this is a robustness note, not a defect.
- D4: under every-logger-at-ALL, Slick logs bound parameters at DEBUG (`slick.jdbc.JdbcBackend.parameter`). The
  service looks up by hash, so this should stay green, but if the guard is red on the green implementation that
  is a real finding to fix (or escalate), not a reason to narrow capture.
- tasks.md still has an empty `## Standing Constraints` heading.
