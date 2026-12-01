## Context

See proposal.md (Why). Current state, verified on main `6fa319d1a`:
- `ConnectorCompletionRoutes` serves `POST /api/connectors/completion` (`{token, credential}` body) and
  `GET /api/connectors/completion` reading `parameter("token")`. Both sit in `optionalAuthenticate` (rate limit +
  `requireCsrfHeader`, which only exempts GET).
- `ConnectorCompletionService.describePending` -> `resolveValidToken` (one hash lookup, in-memory checks, one
  `RefusalError`). This change does not touch the service.
- The web client (`connectorCompletionService.ts`) sends `params: { token }`; the page (`ConnectorCompletionPage.tsx`)
  is reached at `/connectors/complete?token=...`, a URL helio-mcp builds (`helioApi.ts` `completionUrl`). helio-mcp
  never calls the lookup.
- No referrer policy exists anywhere (`frontend/index.html`, `frontend/app.html`, `frontend/firebase.json`, Vite).
  `/connectors/complete` is served from `frontend/app.html` (dev `shellRoutingPlugin`, PWA `navigateFallback`, prod
  `frontend/firebase.json` `** -> /app.html`); `index.html` is only the static landing page. In dev the Vite proxy is same-origin, so the
  browser default `strict-origin-when-cross-origin` sends the full page URL (with token) as `Referer` to the backend;
  in prod frontend and backend are cross-site, so only the origin is sent -- today. A reverse proxy putting them on
  one origin (named in the ticket) flips that silently.
- `TopLevelErrorHandlers.topLevelExceptionHandler` logs `${req.uri}` on any unhandled exception.

## Goals / Non-Goals

Goals: no completion token in any backend-bound request URI or `Referer`; HEL-955 refusal/narrowness properties
unchanged and re-tested; mechanical, mutation-proven guards for both the log-sink and the URI/Referer property.
Non-goals: see proposal.md. Not redacting `TopLevelErrorHandlers` generally (HEL-1861) -- with no token in any URI,
that log line cannot carry one, and the guard below fails if that ever changes for this surface.

## Decisions

**D1 -- POST-shaped lookup at `POST /api/connectors/completion/lookup`, body `{token}`; GET removed.**
Chosen over a header (`GET` + `X-Completion-Token`) because: (1) D5 literally chose "body, not query string", and
the submit already works that way, so both operations share one carrying mechanism, one CSRF/rate-limit path and one
JSON protocol pattern; (2) request bodies are the one part of a request that access logs, Cloud Run request logs,
CDNs and default APM configs do not record, whereas header capture is a common APM/proxy option and a GET keyed by
a header is cacheable by an intermediary unless `Vary` is set right; (3) POST responses are not cached by default.
Cost: a read on a POST (no idempotency semantics needed; it mutates nothing) and the CSRF header is required, which
`httpClient` already sends. A separate path is needed because `POST /api/connectors/completion` is the submit.
The GET is removed outright (no fallback): a fallback would keep the URI channel open, which is the property under
test. Old cached bundles calling GET get a non-200 and show the existing "invalid or expired" state; tokens expire
in 60 minutes, so the window is tiny. Not a contract outside the web client (premise check), so no escalation.

**D2 -- `<meta name="referrer" content="strict-origin">` in `frontend/app.html`, immediately after `<meta charset>`**
(so it precedes every request-initiating element in the head). `app.html` is the SPA shell that serves
`/connectors/complete` in dev, PWA and prod; `index.html` (landing page) is left alone. The page's own URL is the other
way the token reaches the backend. Per-page insertion is too late (app-boot requests such as the session probe fire
before the route mounts), so the policy is shell-wide. `strict-origin` sends origin only (never path or query) to
every destination; nothing in backend, helio-mcp or the frontend reads `Referer` (grep, zero hits). It also stops
share tokens and OAuth query values leaking via `Referer`, consistent with HEL-1861, without doing HEL-1861's work.
A meta tag rather than a firebase.json header because it applies identically in dev, e2e and prod.

**D3 -- Request schema and seam.** `pending-connector-auth-shape-response.schema.json`'s description is updated to
name `POST /api/connectors/completion/lookup` with the token in the body. New
`schemas/sources/completion-lookup-request.schema.json` (`{token}`, required,
no extra properties). One shared fixture `shared-test-fixtures/connectors/completion-lookup-request.json` is (a)
asserted by the frontend jest test to equal what `getPendingConnectorAuthShape` sends (method, URL with no query, body)
and (b) posted by the backend spec to the real route and accepted. Response shape is unchanged
(`pending-connector-auth-shape-response.schema.json`).

**D4 -- Log-sink guard (backend), `CompletionTokenNoLogSinkSpec`.** Drives the REAL composed `ApiRoutes` tree (so
any future wrapping directive -- access log, request tracing -- is inside the test), with a logback `ListAppender`
attached to the ROOT logger, and the root AND every logger already in the `LoggerContext` forced to `ALL` for the spec
(each restored after), so a future `<logger level=...>` in logback.xml cannot cap the guard. Pekko's own logging
(including Pekko HTTP's `logRequest`/`logRequestResult`, the realistic future access log, default level Debug) goes
through the Pekko event bus, filtered by `pekko.loglevel = "INFO"` (`application.conf`) before slf4j; so the spec
overrides its test ActorSystem config with `pekko.loglevel = "DEBUG"` (Slf4jLogger kept). Delivery is asynchronous
(the Slf4jLogger is an actor): after the requests the spec emits a unique sentinel at DEBUG through the CLASSIC
event-bus adapter (`Logging(classicSystem, classOf[...])` / the testkit's classic `system.log`, NOT the typed
`ActorSystem[_].log`, which is a synchronous slf4j logger that bypasses the bus) and waits until the appender has
captured it -- only a bus-routed sentinel proves the bus has drained. Positive control: the appender captured the
sentinel and at least one other DEBUG event, so a broken capture cannot pass vacuously.
Two request groups, judged separately:
- **Body group** (legitimate shapes): lookup with a live, unknown, expired, consumed and superseded token; submit
  valid and refused; malformed lookup/submit bodies containing the token. Assertion: no captured event's formatted
  message, raw message, arguments, MDC values, or throwable chain (message + stack text) contains any body-group token.
- **Query probes**: their OWN distinct live tokens in the query string of GET and POST on both paths, plus a GET to
  the removed route. Judged only by "not honoured": never 200 with the auth shape, the probe's Connector is not
  completed, the removed GET is not 200 (falls through to `authenticate`, 401 anonymous). Not part of the log
  assertion (a URI the client never sends is not the property; including it would ban ordinary access logging).
Mutations that must turn it red (recorded, then reverted): M1 a `log.info` of the token in the route or service (red
on the log assertion); M2 re-reading `parameter("token")` on a completion route (red on "not honoured"); M3 Pekko
HTTP `logRequestResult` at its DEFAULT (Debug) level around `ApiRoutes` with a show-function rendering the strict
request entity (a body-capturing access log / APM) -- red on the log assertion, visible only because of the
`pekko.loglevel = "DEBUG"` override. Without the override the spec fails closed on the bus-routed DEBUG sentinel
(observed; stronger than a green), so the guard cannot pass vacuously if the override is ever dropped. GREEN control M3c: plain `logRequestResult` (URI + headers + entity size only, per pekko-http
`HttpEntity.Strict.toString`) stays green, AND under it the appender captured the probe requests' access-log lines,
proving Pekko-routed Debug events reach the appender.

**D4a -- No response echoes a body token, malformed JSON included.** Moving the token into a body opens a channel
the GET never had: Pekko's `MalformedRequestContentRejection` text carries spray-json's whole offending input line,
and `topLevelRejectionHandler` only re-wraps it, so a truncated `{"token":"<tok>"` would answer 400 with `<tok>`
(violates the living spec's "Rejections do not echo the presented token"; the submit has the same pre-existing
exposure). Fix: a completion-path-scoped `handleRejections` in `ConnectorCompletionRoutes`, on BOTH the lookup and
the submit path, mapping `MalformedRequestContentRejection` and any other entity/content rejection to a fixed `400`
`ErrorResponse` (a distinct fixed "malformed request" message; not the token-refusal body) that never interpolates
request content. `TopLevelErrorHandlers` is not changed globally (HEL-1861). D4's body group also asserts on RESPONSE
bodies: no response to any body-group request contains the token, with at least one truncated-JSON body and one
non-JSON body carrying the token on each path. Written red-first against the new route (if it is green on the
pre-fix route, record that and drop the handler). Mutation M6: remove the scoped handler -> red on the response
assertion.

**D5 -- URI/Referer guard (e2e), one spec.** Mint a pending Connector through the authenticated API as a test user,
open `/connectors/complete?token=<minted>` in a fresh (logged-out) context, record every request to `/api/` (and
`/health`) during load and a submit, and assert none has the token in `request.url()` or in its `referer` header (read via `await request.allHeaders()`),
and that the credential field rendered from the lookup. Mutations: M4 revert the client to `params: {token}` (red;
with the GET removed server-side the page fails before the URL check, so the URL assertion's failability is proven
by the same spec run on the base code, red on the URL line); M5 remove the app.html meta tag (red on `Referer` in the same-origin dev proxy). Cleanup by exact user id.

**D6 -- Living spec.** The D5 wording is restored in `openspec/specs/connectors/connector-completion-token/spec.md`
via the ADDED requirement in this change's delta; the archive is not edited.

## Risks / Trade-offs

- [A future dev puts the token back in a URL elsewhere (a new route)] -> D4's query-string probes cover only the
  existing completion paths; the e2e covers every request the page makes. Accepted.
- [`strict-origin` alters `Referer` for every outbound request] -> only path/query are dropped; origin still sent.
  No in-repo consumer. Third-party analytics would lose landing paths; none is wired today.
- [Log capture at ALL is noisy/slow] -> scoped to one spec, appender detached and level restored in `afterAll`.
- [Page URL still carries the token on the frontend host] -> non-goal; stated in the spec delta as backend-reaching
  only. Candidate for HEL-1861.

## Migration Plan

No DB migration (next free stays V151). Deploy order irrelevant within one release (frontend + backend ship together);
a stale tab during rollout degrades to the existing invalid-link message.

## Planner Notes

Self-approved: D1 (POST over header -- a technical choice the ticket leaves open, no external consumer), D2 (document
referrer policy; narrow, no consumer), new route path name, no fallback GET. UI unchanged visually; a visual check in
both themes still runs because app.html changes.
