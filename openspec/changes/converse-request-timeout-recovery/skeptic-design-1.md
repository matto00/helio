## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD f19c0e8d6991c2d814dd2b2889137fc1ae9bba3d (change dir untracked, planning artifacts only).

### What I verified (with evidence)

- **Owner ruling is respected.** D1 uses 270 s, under 300 s. Nothing under `infra/` or the deploy workflows is touched. `application.conf` is app config. (ticket.md, design.md D1/D2, tasks C8)
- **Base timeouts.** `backend/src/main/resources/application.conf` has no `pekko.http.server` block. Its only `pekko` keys are loggers. No `withRequestTimeout` exists in `backend/src`.
- **D2, settled from ground truth (pekko-http-core 1.1.0 `reference.conf`, extracted from the coursier jar).**
  - Defaults are `idle-timeout = 60 s` and `request-timeout = 20 s`.
  - The `request-timeout` comment reads: "Make sure this timeout is smaller than the idle-timeout, otherwise, the idle-timeout will kick in first and reset the TCP connection without a response."
  - The timeout runs from "the *end* of the request".
  - So with 270 s against the default 60 s idle timeout, every turn longer than 60 s would still end as a bare "Network Error". The raise is required, not conditional.
- **CORS seam.** `ApiRoutesServiceWiring.corsSettings` (line 317) is a `CorsSettings` built from an `HttpOriginMatcher`. pekko-http-cors 1.1.0 (`javap`) exposes everything D3 needs:
  - `allowedOrigins().matches(HttpOrigin)`
  - `allowCredentials()`, which defaults to `yes` in its `reference.conf`
  - `exposedHeaders()`, currently `Retry-After`
  - A handler built from these settings can mirror the tree's origin rule. The handler is `HttpRequest => HttpResponse`, so it can read `Origin`.
  - The Pekko server-layer timeout response is outside `cors(...)` (see `ApiRoutesTree.routes` lines 88-91), so the "no CORS on timeout" hypothesis is plausible. Task 1.1 is still needed to prove it.
- **Real-socket test feasibility.** `ApiRoutesCoreWiring.transportFor` already takes an injected `claudeTransportFactory`, and many specs build `ApiRoutes` with a fake transport. Binding with `Http().newServerAt` (as `HttpServer.start` does) under a custom `ActorSystem` config is feasible.
- **Duplicate turns and a second beta charge on the recovery path.**
  - `checkConverseCap` runs only in the converse route, after the replay check.
  - Polling uses `GET /:id`, which only passes the tier guard and never charges.
  - No second converse is sent, and the append is keyed.
  - So the recovery path itself cannot double-charge or double-append. This is sound.
- **Client.** `httpClient` (axios.create) sets no timeout, so the browser will wait 270 s. The `converse` thunk (`assistantConversationsSlice.ts` 172-197) reconciles once. `extractConverseError` turns a no-response axios error into `{message: "Network Error"}`. `composerErrorMessage` (`MessageComposer.tsx:26`) only sees that payload.
- **Send paths.**
  - `MessageComposer.handleSubmit` holds local `sending` state.
  - `ChatPage.tsx:83-91` (the palette auto-send hand-off) dispatches `startConversationWithMessage` with no composer `sending` state at all.
  - `converse.fulfilled` (slice 352-363) replaces `activeConversation.data` wholesale and never checks `action.meta.arg.id`.
- **Contract.** `ErrorResponse` is `case class ErrorResponse(message: String)` (`ResourceProtocol.scala:9`). `schemas/assistant/` has request and conversation schemas but no converse error-body schema. The plan adds a new client-consumed wire shape (`code: "CONVERSE_TIMEOUT"`) with no schema or seam.
- **Follow-on tickets.**
  - HEL-721 (SSE converse) and HEL-2039, 2041 and 2043 (scroll position, tool-call display, in-conversation proposals) do not overlap with `converseRecovery.ts`.
  - Keeping recovery in its own module is the right shape for HEL-721 to replace.
  - One hazard: a global `converseRecovering` boolean (see CR4c).

### Verdict: REFUTE

### Change Requests

1. **D2 and task 2.3: make the idle-timeout raise unconditional.**
   - Pekko's own `reference.conf` says a request-timeout longer than idle-timeout is cut by an idle TCP reset with no response.
   - The default idle-timeout is 60 s and D1 is 270 s, so the raise is required.
   - Rewrite D2 and task 2.3 as "set `pekko.http.server.idle-timeout` > 270 s (e.g. 300 s) with a HEL-2038 comment".
   - Keep task 2.4's config test (it already asserts this unconditionally, which contradicts D2's "only if needed").
   - Name the mutation: revert the raise and show the config test red.
2. **Add the missing contract update for the new 503 body.**
   - `ErrorResponse` carries only `message`, so D3 needs a named response type (or an explicit reuse of the `code`/`message` shape) with a JSON format.
   - Add `schemas/assistant/converse-timeout-response.schema.json`.
   - Add a shared fixture, e.g. `shared-test-fixtures/converse-timeout/`. The backend real-socket spec asserts the actual 503 body equals the fixture. The jest `isCutOff` test reads the same fixture rather than a hand-typed `{code: "CONVERSE_TIMEOUT"}`.
   - Without this, client and server can each pass while disagreeing on the wire. The Playwright stub (an abort) never exercises the 503 JSON path at all.
3. **D7 cannot be implemented as written.**
   - `composerErrorMessage` receives a `ConverseErrorPayload` (`{code?, message}`), and a no-response failure reaches it as `{message: "Network Error"}`. It cannot tell "no response" apart from anything else.
   - Specify that the thunk (`converseRecovery.ts`) sets client-side codes on its rejection payloads, e.g. `CONVERSE_RECOVERY_EXPIRED` and `CONVERSE_NO_RESPONSE`, and that `composerErrorMessage` switches on them.
   - State which case shows which copy. Under D5 a no-response is a cut-off and is always polled, so it is unclear when the "lost the connection" copy would ever show rather than the "took too long" copy.
   - Add a backstop so the literal axios message "Network Error" can never reach the UI. The AC and the spec scenario both require "never bare Network Error".
   - Be careful with "or send it again": a same-key re-send while the turn is still running is charged a second time. Either drop that suggestion or say why it is safe.
4. **Recovery lifecycle safety (the window grows from about 20 s to about 570 s: a 270 s response wait plus a 300 s poll).**
   - (a) `converse.fulfilled` must replace `activeConversation.data` only when `action.meta.arg.id` is still the active conversation. Otherwise a user who switched conversations during recovery gets A's transcript in B's panel. The sidebar item may still update.
   - (b) `awaitSavedTurn` must stop on:
     - a session-epoch change (the HEL-1634 `getSessionEpoch`/`dispatchIfSameSession` pattern already used in `startConversationWithMessage.ts`);
     - non-retryable poll statuses (401, 403, 404).
   - Why (b) matters: a 401 on the poll `GET` fires the global interceptor (`httpClient.ts` `setupAuthInterceptor`: `clearAuth` plus `navigate("/login")`). "Retry until the window ends" would repeat that every 3 s for 5 minutes, and could apply the old user's conversation into a new session.
   - (c) `converseRecovering` must be keyed by conversation id (or cleared on switch), not one global boolean. Otherwise "still working" shows in another conversation's composer.
   - Add jest cases for each of (a), (b) and (c).
5. **D6's premise is false for the palette auto-send path.**
   - `ChatPage.tsx:83-91` dispatches `startConversationWithMessage` while the composer is not `sending`. That path shows no working indicator, and the composer stays enabled for the whole wait and recovery window.
   - The AC "the chat keeps showing that the assistant is working" applies to every send.
   - Either make the working and recovering indicator (and the send lock) derive from slice-level in-flight state for the active conversation, so both entry points get it, or explicitly scope the auto-send path out with a stated reason and a follow-up.
   - Add a test for the chosen behaviour.
6. **Make the test seam unambiguous (D1, D8 and task 2.1).**
   - D1 and task 2.1 make the timeout a constructor parameter of `AssistantConversationRoutes`, but D8 binds "the real route tree".
   - State how a shrunk timeout reaches the tree, e.g. threaded through `ApiRoutes`/`ApiRoutesTree` with the 270 s production default.
   - State how `corsSettings` reaches `AssistantConversationRoutes`.
   - Name the non-converse slow route used for D8(c), e.g. `POST /api/dashboards/:id/ask` on the same slow fake transport.
   - Also state the expected `Vary: Origin` and `Access-Control-Expose-Headers` behaviour on the timeout response relative to what `cors()` emits on a normal response, so the "same CORS headers" spec clause has a checkable meaning.

### Non-blocking notes

- After the 503, the turn keeps running on an instance with no in-flight request. Prod has CPU throttling off (HEL-1245), so it keeps CPU, but a scale-in could still kill it. Worth one sentence in Risks.
- Matching on `lastIdempotencyKey` alone fails if another tab or device sends in the same conversation before the cut-off turn lands. The key is overwritten, so the poll never matches and shows a false "took too long". This is a pre-existing HEL-698 limitation that the longer window amplifies. State it in Risks.
- A same-key retry sent after the window ends, while a turn longer than 300 s is still running, misses the replay check and is charged again. This is HEL-721 territory. Say so.
