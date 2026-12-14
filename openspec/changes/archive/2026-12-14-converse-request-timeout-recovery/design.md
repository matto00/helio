## Context

- `backend/src/main/resources/application.conf` has no `pekko.http.server` block; pekko-http-core 1.1.0 defaults are
  `request-timeout = 20 s`, `idle-timeout = 60 s`. Its reference.conf: a request-timeout longer than idle-timeout is
  cut by the idle timeout "without a response". No route calls `withRequestTimeout`.
- `AssistantConversationRoutes.scala` converse: tier gate -> key validation -> `service.get` -> replay check (same key
  as `lastIdempotencyKey` returns the stored detail) -> beta cap check -> `converseFlow` (model tool loop, then
  `appendTurn` with the key, then re-fetch). Turns and `lastIdempotencyKey` are written only at the END of the turn.
- CORS: `pekko-http-cors` 1.1.0, `ApiRoutesServiceWiring.corsSettings` (`HttpOriginMatcher` of allowed origins,
  `allowCredentials` default yes, exposed `Retry-After`), applied by `cors(...)` in `ApiRoutesTree.routes`. Pekko's
  request-timeout response is produced by the server layer, outside that directive: the unproven hypothesis for the
  bare "Network Error" (task 1.1 proves or refutes it).
- HEL-1997 kept the 20 s default and fitted REST pool waits under it. Not applicable: here the model loop itself is the
  long part (12 round trips, 60 s per-call read timeout in `HttpClaudeTransport`).
- Client: `converse` thunk (`assistantConversationsSlice.ts`, 379 lines) reconciles ONCE on rejection (HEL-698).
  `extractConverseError` turns a no-response axios error into `{message: "Network Error"}`, which
  `composerErrorMessage` (`MessageComposer.tsx:26`) shows. Two send paths: `MessageComposer.handleSubmit` (local
  `sending` state) and the palette auto-send in `ChatPage.tsx:80-91` (no sending state at all). `converse.fulfilled`
  replaces `activeConversation.data` without checking which conversation it is for.
- Owner ruling: per-route timeout under 300 s (Cloud Run default), client recovery, no infra/deploy change.

## Goals / Non-Goals

**Goals:** prove the cause; a turn up to the converse timeout returns 200; a cut-off is CORS-readable; the client
recovers a cut-off turn without refresh, without a second converse request, without duplicates, on BOTH send paths;
clear error copy, never a bare "Network Error".

**Non-Goals:** streaming (HEL-721); turns over 300 s; any change under `infra/` or deploy workflows; any change to tier
gating, beta limit, model weights, web-search budget, rate limiting or hop budget.

## Decisions

D1. Converse-only timeout 270 s, 30 s under Cloud Run's 300 s so our CORS-carrying 503 reaches the browser rather than
Cloud Run's 504. `withRequestTimeout(timeout, handler)` wraps only the converse `post`. Seam: a
`converseRequestTimeout: FiniteDuration = 270.seconds` parameter on `ApiRoutes`, threaded through `ApiRoutesTree` into
`AssistantConversationRoutes` (production callers pass nothing); `corsSettings` is passed the same way. Rejected: a
global `request-timeout` raise (every route could then hold a connection 270 s).

D2. Unconditional idle-timeout raise: `pekko.http.server.idle-timeout = 300 s` in `application.conf`, with a comment
naming HEL-2038 and the reference.conf rule. A config test loads the real `application.conf` and asserts
idle-timeout > the production converse timeout and converse timeout < 300 s (mutation: revert the raise -> red).

D3. Timeout response, a named type `ConverseTimeoutResponse(code: String, message: String)` with a spray-json format:
`503 {"code":"CONVERSE_TIMEOUT","message":"The assistant is still working on this reply. It will appear here when it
is ready."}`. Contract: `schemas/assistant/converse-timeout-response.schema.json` and the fixture
`shared-test-fixtures/converse-timeout/response.json`; the backend real-socket spec asserts the actual body equals the
fixture, and the jest `isCutOff` test reads the same fixture. CORS headers come from one helper next to
`corsSettings` (e.g. `CorsResponseHeaders.forRequest(settings, request)`): for an `Origin` that `allowedOrigins`
matches, the same CORS headers `cors()` puts on an ordinary (non-preflight) response for that origin:
`Access-Control-Allow-Origin: <origin>`, `Access-Control-Allow-Credentials: true`, `Access-Control-Expose-Headers:
Retry-After`, plus `Vary: Origin` exactly when `cors()` emits it. No/unknown `Origin` -> none (same as the tree).
"Same" is checkable: the spec compares the CORS header set of a 200 converse and of the timeout 503 for one origin.

D4. The running turn is not cancelled: `converseFlow` continues and appends with the key. No new charge (the cap was
checked once before the loop); polling uses `GET /:id`, which never charges.

D5. Client recovery module `frontend/src/features/assistant/state/converseRecovery.ts` (keeps the slice < 400 lines):
- `isCutOff(err)`: axios error with no `response`, or 504, or 503 whose body `code === "CONVERSE_TIMEOUT"`.
- `awaitSavedTurn(id, key, opts)`: polls `getConversation` every 3 s for at most 300 s after the cut-off, with
  injectable `now`/`sleep`. Stops on: key match (resolve detail); a session-epoch change (`getSessionEpoch`, as in
  `startConversationWithMessage.ts`; abandon silently, nothing dispatched); a 401/403/404 poll status (stop, error);
  window end. Network-level poll failures are retried until the window ends.
- The `converse` thunk: rejection with a key -> immediate reconcile (unchanged); miss + `isCutOff` -> dispatch
  `converseRecoveryStarted(id)`, await the poll; match -> fulfil with the detail; otherwise reject with a coded payload.

D6. Slice-level in-flight state so both send paths show it: `converseInFlight: Record<string, "sending" |
"recovering">`, set on `converse.pending` (`meta.arg.id`), switched to `"recovering"` by `converseRecoveryStarted`,
deleted on `fulfilled`/`rejected`. `MessageComposer` treats its conversation as busy when its local `sending` (which
also covers the create step) OR `converseInFlight[conversationId]` is set: input and Send disabled, status "Sending…"
or, when recovering, "The assistant is still working…". So the palette auto-send gets the indicator and the lock.
`converse.fulfilled` replaces `activeConversation.data` (and clears `pendingModel`, sets `lastTurnOutcome`) ONLY when
`activeConversation.data?.id === meta.arg.id`; a switched-away user keeps their panel.

D7. Error codes and copy. The thunk's rejection payloads carry client codes; `composerErrorMessage` switches on them:
- `CONVERSE_RECOVERY_EXPIRED` (window ended): "The assistant is taking longer than expected. If it finishes, the reply
  will appear when you reopen this conversation."
- `CONVERSE_UNREACHABLE` (every poll failed at network level, or a 401/403/404 poll): "We couldn't reach Helio to check
  on this reply. Check your connection, then reopen this conversation."
- Existing TIER/limit codes keep their copy; other server errors keep their server message.
- Backstop: a payload whose message is the literal axios "Network Error" (or empty) with no code maps to "Something
  went wrong sending this message. Try again." This only fires for a non-cut-off path, so no same-key re-send happens
  while a turn is known to be running. The copy never suggests re-sending after a cut-off: a same-key re-send while
  the turn still runs misses the replay check and is charged again (that race is HEL-721's).

D8. Red-first tests (route-level `ScalatestRouteTest` does not enforce request timeouts, so it cannot be the proof):
- Backend real-socket spec (new file, e.g. `ConverseRequestTimeoutSpec`): `ApiRoutes` with a fake `ClaudeTransport`
  that delays on the scheduler (no `Thread.sleep` on the dispatcher, no real model call), bound with
  `Http().newServerAt` on an ephemeral port under a test `ActorSystem` config (`request-timeout = 2 s`,
  `idle-timeout = 30 s`). (a) ~4 s turn, converse timeout 6 s -> 200 with the reply (red on main); (b) ~8 s turn,
  converse timeout 6 s, allowed `Origin` -> 503 body == fixture, CORS headers equal those of a 200 converse (red on
  main: Pekko text body, no CORS), then the turn lands once with the key and the beta counter moved once;
  (c) `POST /api/dashboards/:id/ask` (or the nearest route on the tree driven by the same slow fake transport) still
  ends at the 2 s default; (d) the D2 config test.
- Task 1.1 cause probe: the same harness with the real default config (20 s) and a 25 s fake turn; record status,
  headers and body as evidence (AC1) under `.concertino/runs/HEL-2038/evidence/`.
- Jest: `converseRecovery` (match on 3rd poll; window end; epoch change; 401 stop; fixture-based `isCutOff`); thunk +
  slice (one converse call on recovery; `fulfilled` for a switched-away id leaves the active panel; `converseInFlight`
  keyed per id); composer (recovering text, lock from slice state, every code's copy, backstop).
- Playwright `e2e/hel2038-converse-cutoff-recovery.spec.ts` (stubs only; the e2e backend has no model key): composer
  path with converse aborted (no response) and `GET /:id` returning the saved detail on the 3rd poll -> working
  indicator, then the reply once, no error, exactly one converse request; the same through the palette auto-send path;
  one case where converse answers the fixture 503 body.

## Risks / Trade-offs

- A turn longer than 300 s still loses its live response; the window may end first -> clear error; reopening shows it.
- After the 503 the turn runs on an instance with no in-flight request; prod CPU throttling is off (HEL-1245), but a
  scale-in could still kill it (the turn is then lost, as today).
- Matching on `lastIdempotencyKey` alone: another tab sending in the same conversation before the cut-off turn lands
  overwrites the key, so the poll never matches and shows the expired copy (pre-existing HEL-698 limit, amplified).
- A same-key retry after the window while a >300 s turn still runs is charged again: HEL-721 territory.
- Connections held up to 270 s per in-flight converse: bounded by the existing per-user rate limit and beta cap; the
  idle-timeout raise applies to all connections (Cloud Run fronts them; documented in the conf comment).

## Planner Notes

- Self-approved: 270 s (under the owner's 300 s ceiling), the idle-timeout raise (application config, not infra/deploy,
  and required by D2), the new module, the slice in-flight map, error copy, the new schema + fixture.
- Red-first (Iron Law + driver constraint C12) overrides the "tests at the end" ordering rule: task group 1 writes and
  commits the red runs before any implementation; group 4 holds the green-only checks and mutations.
- Design round 1 REFUTE items 1-6 addressed in D2, D3, D7, D5/D6, D6 and D1/D3/D8 respectively.
- Design round 2 CONFIRMed; its non-blocking notes are adopted as refinements:
  (1) a behaviour-free compile seam (the `converseRequestTimeout`/`corsSettings` parameters, an empty
  `converseRecovery.ts` export surface) may land before the red commit so every red run fails on an ASSERTION, never
  on compilation or import; (2) `converse.fulfilled` also applies when `selectedConversationId === meta.arg.id`
  (first load not landed yet); (3) `awaitSavedTurn` stops after 5 consecutive network-level poll failures with
  `CONVERSE_UNREACHABLE`; (4) on a session change the thunk rejects with code `SESSION_CHANGED`, which every caller
  ignores (no error text, no dispatch); (5) D8(c) uses `POST /api/dashboards/:id/ask` (the executor may substitute
  another real tree route driven by the same fake transport only if it states why); (6) the config test reads the
  270 s value from the named production constant (`AssistantConversationRoutes.DefaultConverseRequestTimeout`).
