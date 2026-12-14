## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: 1f70b5304157efa827f89df706fea2ade54462ff (base e850b6dd7, resolved live by resolve-review-base.sh).
Evidence root: /home/matt/Development/helio/.concertino/runs/HEL-2038/evidence/ (my artifacts under
`.concertino/scratch/HEL-2038/eval1/` inside it).

### Phase 1: Spec Review — FAIL

Passing:
- AC1 (confirm cause): task-1.1-cause-probe.txt shows Pekko's server-layer 503 at 20.0 s, plain text, no
  `Access-Control-*` headers, turn still running. I reproduced the same shape independently (below, at the scaled 2 s
  default): `status=503 elapsedMs=2017 headers=(Server, Date) body=The server was not able to produce a timely response`.
- AC2: converse-only `withRequestTimeout(270 s)` + `idle-timeout = 300 s`; a 4 s turn under a 2 s default returns 200.
- AC3 (same conversation): recovery polls `GET /:id`, one converse request, reply once; e2e covers composer, palette
  auto-send and the fixture 503 body.
- AC4: per-code copy plus the bare "Network Error" backstop.
- AC5: ConverseRequestTimeoutSpec (real socket) plus jest and e2e.
- Owner ruling: 270 s < 300 s, pinned by ConverseServerTimeoutConfigSpec. No `infra/`, workflow or deploy file in the diff.
- Constraints: C8 and C10 hold. Tier gate, beta cap (one charge, asserted `usageToday == 1`), web-search budget, hop
  budget and rate limit are untouched; the wrapper sits inside the route only. C11 holds: one fixture is read by the
  backend spec, jest `isCutOff` and the e2e. C9 holds: largest touched file is the slice at 391 lines.
- C7 (red first): red and green were committed together, which the letter of C7 forbids. But the red is genuine
  assertion-level red on unchanged behaviour. I re-ran the backend specs on a scratch copy of the reviewed commit with
  the two behavioural lines reverted (`withRequestTimeout` -> `pass`, idle-timeout line removed). That is
  base-equivalent behaviour on the compile seam. Result: exactly the same 3 failures as red-backend.txt, all
  assertions (`503 was not equal to 200`; `None was not equal to Some(fixture)`; `60000 ms was not greater than 270 s`).
  Persisted at `.../eval1/mut-backend.txt`. red-jest.txt and red-e2e.txt show assertion messages (Expected/Received,
  locator not found), not compile or import errors. I accept this as process-acceptable, not a finding.

Issue (spec-divergence):
- Spec `assistant-send-reliability` says "the conversation's composer SHALL show a working state and refuse a second
  send", and "A recovered reply SHALL only replace the open conversation's transcript if that conversation is still
  the one open". Design D6 says the composer treats "its conversation" as busy. The implementation breaks this. When the
  user switches to another conversation while one is waiting or recovering, the OTHER conversation's composer shows
  "Sending…", stays locked, and later shows the first conversation's error. See Change Request 1.

### Phase 2: Code Review — FAIL

Gates (fresh runs, in WORKTREE_PATH, all green):
- `npm run lint`: clean. `npm run format:check`: all files formatted. `npm run typecheck`: clean.
- `npm test` (root + frontend, 3 workers): 134 suites / 1377 tests and 1212 suites / 12288 tests passed, exit 0.
- `npm --prefix frontend run build`: OK.
- `check:schemas`: in sync. `check:openspec`: clean.
- sbt `nice -n 19 sbt -J-Xmx3g`, in two shards:
  - Shard 1 (`assistant.*`, `ApiRoutesCors*`, `routes.ask.*`, `*Ask*`): 90 passed. The green 503 arrived at 6017 ms
    with `Access-Control-Allow-Origin: http://localhost:5173`, `Access-Control-Expose-Headers: Retry-After`,
    `Access-Control-Allow-Credentials: true` and the fixture body.
  - Shard 2 (`services.ask.*`, `RefinementWiredHostGateSpec`, `InsightSeamSpec`, `ApiRoutes*Spec`, the other
    AskApiHarness users): 272 passed.
  - Full `testFull` was not run. The change touches only the converse route, the harness and config, and every spec
    that uses the changed harness or the CORS tree ran.
- CORS helper: checked against the pekko-http-cors 1.1.0 source (`CorsSettingsImpl.actualResponseHeaders` = allow-origin
  :: expose ++ credentials, no `Vary`). `CorsResponseHeaders` matches it, and the spec compares it against a real 200.

Issue:
- Behaviour defect, `frontend/src/features/assistant/ui/MessageComposer.tsx:113` (`const busy = sending || inFlight
  !== undefined`) together with `:140-177`. The composer is not keyed per conversation
  (`ActiveConversationPanel.tsx:283` renders `<MessageComposer conversationId={effectiveId} …/>`), so the local
  `sending` started for conversation A survives a switch to B. Two consequences:
  - B shows "Sending…" and stays disabled for the whole A request plus recovery. In production that is up to 270 s
    plus 300 s, where before this change it was at most about 20 s.
  - When A's recovery ends, `setError(...)` writes A's error into B's composer, e.g. "…when you reopen this
    conversation". On success, `setMessage("")` and `setPendingSend(null)` run against B's state.

  Proof:
  - Scratch jest probe (source: `.../eval1/EvalProbe.crossConversation.test.tsx.txt`, run against the reviewed
    commit) logged `PROBE after switch: disabled= true status= Sending…` and, after the window, `error= The
    assistant is taking longer than expected…` on conv-2 (`.../eval1/probe-jest.txt`).
  - Live app on the lane servers: converse forced to a network failure by an in-page XHR redirect, no model call.
    Conv A showed "The assistant is still working…", correctly. After switching to Conv B, B showed "Sending…" and
    its textarea was disabled (`.../eval1/convB-locked-while-A-recovers.png`).

  The existing test "is not locked by a different conversation's in-flight send" only covers slice state, so it
  misses this.

Other checks: DRY (extractConverseError moved, not copied), typing, error handling at boundaries, no dead code and no
over-engineering all PASS. Shared chat components stay generic: `converseRecovery.ts` is a self-contained module, and
the slice's `converseInFlight` map is reusable by HEL-721 streaming.

### Phase 3: UI Review — FAIL

- Happy/recovery path (`e2e/hel2038-converse-cutoff-recovery.spec.ts`, my run, 2 workers): 3 passed. The stubbed
  palette regression spec `hel1575-dashboard-tabs-warm-and-palette-palette`: 3 passed. `hel666` was not run because it
  makes a real converse call (C6).
- Working indicator present, `role="status"`, input and Send disabled during recovery. Checked at 1440, 768 and 375:
  no horizontal overflow, and the status wraps inside the composer.
- No app console errors. The only error was the `ERR_UNSAFE_PORT` my own XHR redirect produced.
- Fails "feature works from all relevant entry points / no misleading state": the cross-conversation lock and error
  leak from Phase 2 are observable in the running app (screenshot above).

### Overall: FAIL

### Change Requests
1. `frontend/src/features/assistant/ui/MessageComposer.tsx`: scope the composer's local send state to the
   conversation it was started for. Today one in-flight or recovering send locks every other conversation's composer
   for up to about 9.5 minutes and writes its error into whichever conversation is open. A fix shape that keeps
   HEL-711's self-created transition:
   - Record the target when a send starts (e.g. `sendingFor` = `conversationId`, or `null` for the create path).
   - Derive `busy = (sending && (sendingFor === conversationId || sendingFor === null)) || inFlight !== undefined`.
   - In the `catch`, `setError` only when the composer still shows the conversation the send was for. In the
     success path, clear `message`/`pendingSend` only under the same condition. Use a ref holding the current
     `conversationId`, since the closure value is stale.
   - The create path must keep working: `selfCreatedIdRef` flips `conversationId` from `null` to the new id
     mid-send, so treat the self-created id as the send's target.
   - Add a jest test, red first: render conv-1, cut off a send, `rerender` with conv-2, and assert that conv-2's
     textarea is enabled, no "Sending…" is shown, and after the 300 s window conv-2 has no `.inline-error`. My probe
     (`.../eval1/EvalProbe.crossConversation.test.tsx.txt`) is a ready starting point. Show the mutation (unscoped
     `sending`) red.

### Non-blocking Suggestions
- `schemas/assistant/converse-timeout-response.schema.json`: the spec says `message` is non-empty, so add
  `"minLength": 1`.
- `ConverseRequestTimeoutSpec` does not cover the spec's "none for an absent … origin" clause. A one-line case with
  `origin = None` asserting no `Access-Control-*` headers on the 503 would pin it.
- `converse.fulfilled` for a switched-away conversation leaves `pendingModel` untouched. That is harmless today (it is
  only set for a null conversation), but worth a comment.
