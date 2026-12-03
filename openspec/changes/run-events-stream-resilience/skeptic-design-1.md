## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at HEAD `2283ab5028ca04e39bf1f2c5b8a7370a0d69c541` (main HEAD; change dir untracked).

### What I verified (with evidence)

- **Route and transport.** `PipelineRunStreamRoutes.scala` completes with
  `HttpEntity.Chunked.fromData(text/event-stream, registry.subscribe(id).map(RunStatusEvent.toSseBytes))`.
  There is no heartbeat. `PipelineRunRegistry.subscribe` is a pre-materialized `Source.actorRef`
  (buffer 8, dropHead). It completes on a terminal publish and does not replay earlier events. The design's context is accurate.
- **Pekko server timeouts.** `backend/src/main/resources/application.conf` has no `pekko.http`
  block. The only `idle-timeout`/`withIdleTimeout` hits are outbound client pools (Resend, Claude,
  pinned pool). `HttpServer.start` is a bare `newServerAt(host, port).bind(routes)`. The
  `pekko-http-core_2.13-1.1.0.jar` `reference.conf` (extracted to the scratch dir) has `server.idle-timeout = 60 s`
  (line 35) and `request-timeout = 20 s` (line 51). Its comment at line 43-44 says the idle-timeout
  "will kick in first and reset the TCP connection". `request-timeout` does not apply, because the
  `HttpResponse` is produced as soon as the access check finishes. So an idle chunked stream is cut
  at about 60 s. The D2 hypothesis is sound, and keeping it conditional on the probe is correct.
- **`keepAlive` operator.** `FlowOps.keepAlive(maxIdle, injectedElem)` injects only when upstream is
  idle and completes with upstream. It is the correct operator, and applying it to `byteSource` is
  the correct place. A 15 s interval is well under 60 s.
- **Vite 8 proxy 502.** Vite is `8.1.6`. In `node_modules/vite/dist/node/chunks/node.js:18844`,
  `proxy.on("error")` calls `writeHead(502)` only `if (!res.headersSent && !res.writableEnded)`. So
  the "502 only before headers" claim is CONFIRMED.
- **The "truncates the chunked body" claim is REFUTED (stable across 3 runs).** The design's Context
  and D3 say that after headers are sent, an upstream drop "truncates the chunked body instead".
  The http-proxy code in that chunk (`proxyReq.on("response")` → `proxyRes.pipe(res)`, ~line 18230)
  has **no `proxyRes` `error`/`aborted`/`close` handler**. `proxyReq`'s error handler does not fire
  once the response has started. So the downstream `res` is never ended or destroyed. I probed it with
  `.concertino/scratch/HEL-1643/skeptic/proxy-drop-probe.mjs`. The probe runs a real Vite 8.1.6 dev
  server (`createServer`, `server.proxy` `/api` → an upstream on port 9982). The upstream writes SSE
  headers and one event, then after 500 ms either destroys its socket (an RST-like cut) or ends it (a FIN
  with no last chunk). Output (`proxy-drop-probe.out`):
  ```
  status 200
  chunk "event: run-status\ndata: {}\n\n"
  destroy: CLIENT STILL HANGING (no end, no error) after 6000 ms
  status 200
  chunk "event: run-status\ndata: {}\n\n"
  end-socket: CLIENT STILL HANGING (no end, no error) after 6000 ms
  destroy: CLIENT STILL HANGING (no end, no error) after 6000 ms   (re-run)
  ```
  So on the dev proxy path, a mid-stream backend restart or a Pekko idle-timeout cut does **not**
  reach the browser as an end or an error. The fetch reader just hangs. Neither D4's reconnect nor
  the fanout's existing `scheduleRetry` can ever fire. The header stays frozen on "Running…" in
  exactly the environment where the 502s were seen.
- **A cheap proxy fix exists (probe, not a prescription).** I used the same probe with the proxy
  entry set to
  `{ target, configure: (p) => p.on("proxyRes", (pr, _q, res) => pr.on("close", () => { if (!pr.complete) res.destroy(); })) }`
  (`proxy-drop-probe-fixed.mjs`). Output (`proxy-drop-probe-fixed.out`):
  ```
  destroy: client 'aborted' after 516 ms
  end-socket: client 'aborted' after 511 ms
  ```
- **Client hook.** `usePipelineRunEvents.ts` (214 lines) works as the design says. It has no
  reconnect, sets nothing on a clean `done`, and sets `connectionError` on a throw.
  `usePipelineEditorState.ts:99-110` confirms that `connectionError` has no reader.
- **D4 reconcile soundness.** Every `RunStatusEvent` publish site (`PipelineRunExecutor` 247/248/260,
  `PipelineRunTerminalWrites` 127/184/214/247, `PipelineRunSucceededWrites` 359,
  `OrphanedRunReaper` 36) carries `runId`. So "observed a runId" is the same as "received any
  event". `runs/latest` → `LatestRunResponse{id,status,completedAt?,rowCount?,errorLog?}`, newest
  by `startedAt` and any status, dry runs included. It returns 404 when there are no runs or no
  access. The run POST is **synchronous**: `submitPipelineRun.fulfilled` sets redux
  `runStatus="succeeded"`, and `SpineRunStatus` shows `sseStatus ?? runStatus`. So when no event
  was observed, the display already falls back to redux, and the baseline race (the POST inserting the
  row before the baseline read) only affects whether `onTerminal`/`sseActive` clears. That is the
  existing HEL-972 class, which D4 neither fixes nor worsens. The reconcile logic is sound enough.
  See the notes for a simpler alternative.
- **Wiring targets exist.** `SpineRunState` is in `SpineRunStatus.tsx`. It is built in
  `PipelineSpineLayout.tsx:139` and `MobilePipelineHeader.tsx:178`. `computeRetryDelayMs` is
  exported from `pipelineRunFanout.ts:101`. The existing hook test file is 377 lines, so a new test
  file is the right choice.
- **Spec deltas.** Both target capabilities exist in `openspec/specs/`. The ADDED requirements do not
  contradict the existing ones.

### Verdict: REFUTE

### Change Requests

1. **Correct the post-header drop premise, and plan for the hang it actually causes (design.md
   Context paragraph 2 and D3, proposal "Docs" bullet).** Vite 8.1.6's proxy does not truncate the
   body when the upstream drops after headers. The browser's stream hangs with no end and no error
   (probe evidence above). Because of that, D4 as written cannot satisfy AC 3 on the dev path, which
   is where the symptom was seen. Its drop detection relies only on `done` or a thrown read, and
   neither happens. The fanout's "already correct — guarded, not changed" claim is also only true
   when the drop is observable. The design must:
   - add a decision that makes a mid-stream upstream drop observable to the client on the proxy
     path. The cheapest option is a `configure` hook on the `/api` proxy entry in
     `frontend/vite.config.ts` that destroys `res` when `proxyRes` closes incomplete (probed above).
     A client liveness watchdog is another option: treat no bytes for more than about 2.5× the
     heartbeat interval as a drop. It covers half-open connections generally, but it only works if
     D2's heartbeat ships, so the two must then be coupled and no longer independent. Pick one, or
     both, and say why;
   - add to Task 1 (1.3/1.4) an explicit measurement of the client-visible outcome on the proxy path
     (end, error or hang) next to the direct path, so the chosen fix is red-first against a recorded
     hang;
   - rewrite the D3 documentation text so it no longer states that an after-headers drop truncates
     the body.
2. **Make the AC 3 Playwright proof concrete and feasible (D6 last bullet, task 5.3).** "`page.route`
   aborting the run-events response mid-run" cannot be done. `route.abort()` fails the request
   before any response, and `route.fulfill()` sends a complete body, so neither cuts a live stream
   mid-run. State the actual mechanism. For example, the first run-events request is fulfilled with a
   partial SSE body (a `running` event carrying the real or a stubbed `runId`) that then ends with no
   terminal event, which is a clean mid-run end. Later requests continue to the real backend. The test
   then asserts `Running… (reconnecting)` followed by the terminal label reached through the
   `runs/latest` reconcile. Also say how the run is kept in flight, or how the synchronous run POST is
   handled, so the stale label is actually observable before the POST resolves and redux takes over.
   If CR 1 is fixed through the proxy, add a recorded before/after probe of the proxy fix (like the
   one above) as its red/green evidence. A Playwright `page.route` test never exercises the Vite proxy.

### Non-blocking notes

- Consider reconciling the observed run with `GET /api/pipelines/:id/run-history/:runId` (HEL-1939,
  `PipelineRunHistoryRoutes.scala`), which returns that exact run's record, instead of `runs/latest` plus
  a first-connect baseline. Since every event carries `runId`, the baseline rule only matters when no
  event was seen, and then the display already falls back to the redux POST result. Looking the run up
  by id also handles a newer run superseding the watched one during the outage, and saves the extra
  baseline request on every run click.
- D4 retries forever (30 s cap) on a permanent `404` from `run-events`, for example a pipeline deleted
  or access revoked while `active`. The fanout does the same, so there is precedent. Consider
  stopping on 401/403/404.
- D5: once the POST has resolved, redux `runStatus` is terminal while a stale `sseStatus` of `running`
  still wins in `SpineRunStatus`. It would be worth deciding whether `sseStale && runStatus is terminal`
  should prefer the redux status.
