## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed at HEAD `2283ab5028ca04e39bf1f2c5b8a7370a0d69c541` (main HEAD; the change dir is untracked).

### What I verified (with evidence)

- **D3a: `vite preview` inherits `server.proxy`, including `configure`.** In
  `frontend/node_modules/vite/dist/node/chunks/node.js:35170`, the preview config resolves
  `proxy: preview?.proxy ?? server.proxy`, which is the same object. `proxyMiddleware` (line 18837)
  calls `if (opts.configure) opts.configure(proxy, opts)` for each entry, in dev and in preview.
  CONFIRMED.
- **D3a: importing a `src` module from `vite.config.ts` works.** There is precedent:
  `vite.config.ts` already imports `./src/landing/planNumbersPlugin`, `./src/landing/shellRoutingPlugin`
  and `./src/pwaConfig`. `shellRoutingPlugin.ts` imports types from `vite` inside `src`.
  `frontend/tsconfig.json` includes both `src` and `vite.config.ts`, and `@types/node` is installed.
  `eslint.config.cjs` has no `no-restricted-imports` rule. Jest's `testMatch` covers `src/**/*.test.ts`,
  and `EventEmitter` fakes work under jsdom. CONFIRMED.
- **D3a: `proxyRes.complete` is the right signal.** It is true only after the terminating chunk is
  parsed. A run-events stream that ends normally (Pekko's `Chunked` completing on a terminal publish)
  closes with `complete === true`, so it is left alone. A reset, or a FIN with no last chunk, closes
  with `complete === false`. The round-1 skeptic's probe outputs in
  `.concertino/scratch/HEL-1643/skeptic/proxy-drop-probe{,-fixed}.out` show a hang before the hook
  and `aborted` at about 0.5 s after it, in both modes. A browser-initiated abort makes the hook
  destroy a `res` that is already closed, which is harmless.
- **Prior CR 1 is genuinely addressed.** The Context no longer claims truncation. It states the
  hang, and D3a picks the proxy hook and explains why it is not a watchdog. Tasks 1.3 and 1.4 now
  record the client-visible end/error/hang per path. D3(b) is rewritten, and task 3.2 has a real-Vite
  red/green probe on free ports. This is substantive, not a re-wording.
- **Prior CR 2 is genuinely addressed, and the mechanism is feasible.** `handleRunPipeline`
  (`usePipelineRunAndSaveActions.ts:74-87`) calls `setSseActive(true)` **before** dispatching
  `submitPipelineRun`, so the stream opens while the POST is pending. `submitPipelineRun.pending`
  (`pipelinesSlice.ts:277`) sets redux `runStatus="queued"`, and `SpineRunStatus` shows
  `sseStatus ?? runStatus`. A held POST therefore keeps the UI in flight, and a fulfilled partial
  body with one `running` event is shown as SSE `running`. On the pipeline editor nothing else opens
  run-events: the fanout's consumers are all under `features/panels` and `features/dashboards`, and
  `runToUpdate.ts` only mentions it in a comment. So "the first run-events request" is the hook's.
  The run POST is synchronous (`submitPipelineRun.fulfilled` sets `succeeded` with rows), so a
  stream subscribed before the POST is forwarded receives the real run's events. A placeholder
  `runId` sends the pre-reconnect reconcile to `run-history/<bad id>`, which returns 404 (the
  CLAUDE.md HEL-1939 contract), and the hook then reopens.
- **D4: run-history/:runId access and shape.** `PipelineRunHistoryRoutes.scala` uses
  `runService.record(pipelineId, runId, user)`, which has "the same shape and access rule" as the
  list. run-events uses `pipelineExistsShared` (owner, editor and viewer). The audiences match.
  `schemas/pipelines/pipeline-run-record.schema.json` carries `status`
  (`queued|running|succeeded|failed|dry_run`), `rowCount` and `errorLog`, which is everything the
  hook applies, and its terminal set (`succeeded|failed|dry_run`) matches the hook's
  `TERMINAL_STATUSES`.
- **D4: is 401/403/404 permanent?** run-events returns 404 only when `pipelineExistsShared` is false
  (deleted, or access revoked). 503 (registry null), Vite's 502, and 429 from the general limiter
  are not in the permanent set, so they retry with backoff. Correct.
- **D5: redux precedence (stale case).** Every page-initiated run resets redux `runStatus` to
  `queued` (`submitPipelineRun.pending`, `draftSaveRunPending`), so a terminal redux status always
  belongs to the run this page is watching. Preferring it over a stale SSE `running` is sound. But
  see CR 1: limiting this to `sseStale` leaves a hole.
- **D2 keepAlive / idle-timeout.** Unchanged since round 1, and confirmed there (Pekko default
  `server.idle-timeout = 60 s`, no `pekko.http` block in `application.conf`). The stream route at
  `PipelineRunStreamRoutes.scala` is a bare `Chunked.fromData(registry.subscribe(...))`. CONFIRMED.
- **File-length budget.** `usePipelineRunEvents.ts` is 214 lines, `SpineRunStatus.tsx` 94,
  `PipelineSpineLayout.tsx` 372, `MobilePipelineHeader.tsx` 207 and `pipelineRunFanout.ts` 367.
  The planned additions fit. `PipelineSpineLayout.tsx` gets one prop line, but task 6.2 watches it.

### Verdict: REFUTE

### Change Requests

1. **The D4 reconnect order recreates the frozen state AC 3 forbids (design.md D4 third bullet,
   pipeline-run-status-ui spec "Before each reconnect ...", D5).** D4 reads
   `run-history/:runId` **before** reopening the stream. run-events is live-only: `Source.actorRef`
   with no replay, as the design's own Non-Goals say. So a terminal publish that lands between the
   run-history read (which says `running`) and the moment the new subscription materializes is lost.
   The reconnect then returns a validated response, which clears `stale` (D4 fourth bullet), and the
   stream sits idle. With D2 it is kept open forever by heartbeats. `sseStatus` stays `running`.
   D5's redux override applies **only when `sseStale`**, and `SpineRunStatus` otherwise shows
   `sseStatus ?? runStatus`, so the chip reads `Running…` indefinitely with **no** reconnecting
   marker, even after the synchronous POST has resolved to `succeeded`. That is the frozen,
   non-stale state the ticket targets, and `sseActive` stays stuck too (the HEL-972 guard). The
   window is short, but it opens on exactly the path this change adds: a reconnect during a run that
   is finishing. Fix it with either or both of:
   - (a) **Subscribe, then reconcile.** Open the stream first, and after a validated response read
     `run-history/:runId`. If the run is terminal, apply it (with `onTerminal` once, deduped against a
     live terminal event on the same stream) and close. Any terminal published after the subscription
     arrives on the stream, and any earlier one is in the record.
   - (b) **Widen D5.** A terminal redux `runStatus` wins over a non-terminal `sseStatus` whether or
     not the stream is stale. That is sound because `pending` resets redux to `queued` for every
     page-initiated run, so a terminal redux status means the watched run is over. Note that (b)
     fixes the chip but not `onTerminal`/`sseActive`.

   Whichever you choose, update the spec text ("Before each reconnect ...") and the D5 requirement and
   scenario to match. Add a jest case that publishes the terminal event between the reconcile
   response and the stream open (the race), red against the current D4 order.
2. **D6's Playwright end assertion cannot tell a working reconnect from a broken one (D6 last
   bullet, task 5.3).** After the held POST is forwarded, redux becomes `succeeded`. Under D5 (and
   under CR 1(b)) the chip then shows the terminal label with no marker even if the reconnected
   stream never cleared `stale` and never delivered anything. "The real run's terminal event arrives
   on the reconnected live stream" is asserted in prose, not proven by the chip. Add an intermediate
   assertion **before** releasing the POST, after the second (real) run-events response has arrived:
   the chip reads `Running…` with **no** reconnecting marker, and its accessible name is
   `Run status: running`. That proves end to end that a reconnect clears the stale state. Redux is
   still `queued` at that point, so SSE is the only thing that can produce this. Then either find an
   observable that only the stream can produce for the terminal step, or reword the D6 claim to
   what the final assertion actually proves.

### Non-blocking notes

- D3a: converting `"/api": "http://localhost:..."` to an object form drops Vite's implicit
  `changeOrigin: true`, which the string form gets at node.js:18833-18836. The backend never reads
  `Host` (grep of `backend/src/main/scala` for Host extraction: no hits in the API layer), so this is
  harmless today. Still, keep `changeOrigin: true` explicitly so the proxy behaves the same apart from
  the hook. Consider applying the hook to `/health` as well, or say why not.
- Spec structure: the "Permanent refusal stops retrying" scenario is under the chip requirement, but
  it describes hook behaviour. Move it under the hook requirement.
- D3a proof (2): say where the committed probe script lives, and make sure it is inside lint/format
  scope or deliberately outside it. Use free ports. The round-1 probe used 7075/9982, which are this
  lane's ports.
- D4: after a drop with no observed `runId`, the hook reopens and stays subscribed until
  `active → false`. Since the POST fulfilled path never clears `sseActive`, that can be the rest of
  the page's life, holding one idle SSE connection with heartbeats. This is no worse than today's
  stuck `sseActive`, but it is a new open connection. Consider clearing `sseActive` when redux
  settles terminal and the hook is stale.
