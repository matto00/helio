## Context

`GET /api/pipelines/:id/run-events` (`PipelineRunStreamRoutes.scala`) completes with
`HttpEntity.Chunked.fromData(text/event-stream, registry.subscribe(id).map(toSseBytes))`. The source
(`PipelineRunRegistry.subscribe`, a pre-materialized `Source.actorRef`) emits bytes only when a run
publishes an event. There is no heartbeat. `backend/src/main/resources/application.conf` has no
`pekko.http` block, so Pekko HTTP defaults apply (server `idle-timeout` 60 s).

Vite 8.1.6 dev proxy (`frontend/vite.config.ts`: `"/api": http://localhost:${backendPort}`, no
timeout options) answers `502` itself, from its proxy error handler
(`node_modules/vite/dist/node/chunks/node.js:18844`: `if (!res.headersSent && !res.writableEnded)
res.writeHead(502)`), whenever the upstream request errors **before response headers were sent**
(ECONNREFUSED during a backend restart, ECONNRESET on a reused keep-alive socket).
**After headers are sent, an upstream drop is not propagated at all** (skeptic-design-1 probe,
3 runs, `.concertino/scratch/HEL-1643/skeptic/proxy-drop-probe*.{mjs,out}`): the bundled http-proxy
pipes `proxyRes` into `res` with no `close`/`aborted`/`error` handler on `proxyRes`, so when the
backend resets or FIN-closes mid-stream the browser-side response is never ended or destroyed —
the client's `reader.read()` simply hangs, with no end and no error. On the dev stack, therefore,
a mid-stream backend restart or a Pekko idle cut freezes every run-events consumer (the fanout's
`scheduleRetry` and any client reconnect never fire). A `configure` hook that destroys `res` when
`proxyRes` closes incomplete turns this into a client-visible abort in about 0.5 s (same probe).
`npm run e2e:prod-build` serves through `vite preview`, which inherits `server.proxy`, so it is not
a proxy-free comparison path; direct requests to `BACKEND_PORT` are.

Two clients read the stream:

- `pipelineRunFanout.ts` (panels): on a drop or a non-terminal end it already retries with bounded
  backoff (1 s, 2 s, 4 s, … cap 30 s, reset on a successful connect) and reconciles from
  `GET /api/pipelines/:id/runs/latest` on every (re)connect (HEL-1174). A backend restart therefore
  produces a burst of retries — each a Vite `502` while the backend is down — which matches "four
  502s" (1 s + 2 s + 4 s + 8 s ≈ an sbt restart window). This is a hypothesis until Task 1 measures it.
- `usePipelineRunEvents.ts` (pipeline editor run status): opens one stream while `active`. On a
  thrown read error it sets `connectionError`; on a clean end (`done` without a terminal event) it
  sets **nothing**. It never reconnects. `connectionError` has no reader in `frontend/src`
  (documented in `usePipelineEditorState.ts`, HEL-972). So any drop mid-run leaves the header on
  "Running…" forever and `sseActive` stuck true: the frozen state AC 3 forbids.

## Goals / Non-Goals

**Goals:** a measured verdict on where the 502s come from (proxy-only vs server-side), a fix for each
real defect red-first, developer documentation for the proxy-only part, and an editor run status that
recovers or visibly goes stale when the stream drops.

**Non-Goals:** a client liveness watchdog (no-bytes timer) — see D3a for why it is not chosen;
replaying missed events server-side (run-events stays ephemeral, HEL-1174 non-goal);
changing the fanout's retry policy (correct once a drop is observable — D3a makes it observable on the dev path; guarded, not changed); Cloud Run request
timeout tuning (prod is out of scope; the heartbeat does not change total request duration limits,
and both clients already reconnect on a clean end).

## Decisions

### D1 — Reproduce before any fix (Iron Law: systematic-debugging)

Task 1 is a probe, recorded in `repro-evidence.md` in this change directory and persisted as
evidence, before any implementation code. On the lane stack (`helio_hel1643`, `start-servers.sh`):

1. **Run:** open a stream through the proxy (`curl -N` with the session cookie, to `DEV_PORT`) and
   directly (`BACKEND_PORT`), trigger a real run, record events and the stream's end.
2. **Backend restart:** with streams open (and a browser page holding the fanout open), stop the
   backend by exact PID / `stop-servers.sh`, restart it; record each client-visible status and the
   Vite `http proxy error` log line, plus the backend log line (or its absence) for each `502`.
3. **Idle:** hold a stream with no run for > 60 s through both paths; record whether and when it
   ends, and how (clean chunked end vs reset), and the backend log line.

For scenarios 2 and 3, record the **client-visible outcome on each path** — end, error, or hang
(still open with no bytes for 30 s after the backend side closed) — next to the backend-side
event. The proxy-path hang is the red baseline for D3a; the direct-path cut at ~60 s is the red
baseline for D2.

Each scenario reports proxy-path vs direct-path behaviour, which is what separates proxy-only from
server-side. If none of the three produces a `502` or a drop, widen (concurrent streams on one
keep-alive agent, a fanout tab left open across a restart, `vite preview`) before concluding; if
still nothing, the orchestrator escalates with the evidence rather than closing.

### D2 — Server heartbeat, only if the idle probe shows the server cutting the stream

If D1.3 shows the stream ending at ~the idle-timeout on the **direct** path, it is a server-side drop:
merge the subscription with a keep-alive of an SSE comment frame (`ByteString(":\n\n")`) every
`RunEventsHeartbeat.Interval` = 15 s (well under the 60 s default idle-timeout, and under common
proxy idle defaults). Implementation: `byteSource.keepAlive(interval, () => heartbeatBytes)` on the
byte source (Pekko `keepAlive` injects only when upstream is idle, so it never delays real events
and stops when the stream completes on a terminal event). The interval is a constructor parameter
with the 15 s default so a test can use a short value. An SSE comment line is ignored by both
clients (they act only on `event:`/`data:`/blank lines) and by the spec (comments are ignored by
conforming parsers).

**Red-first test** (`PipelineRunStreamHeartbeatSpec`, real server binding on an ephemeral port, not
the route testkit, because idle-timeout is a server-connection setting): start a server whose
`pekko.http.server.idle-timeout` is short (e.g. 2 s), open the stream with an HTTP client, publish
nothing, and assert the stream is still open and has received at least one heartbeat after 3× the
idle-timeout; then publish a terminal event and assert it arrives and the stream completes. Red on
main (stream cut at ~2 s), green with the heartbeat. Mutation: removing `keepAlive`, or setting the
interval above the idle-timeout, turns it red.

If D1.3 shows the direct path survives idle (refuting the hypothesis), D2 is dropped and its spec
delta removed; the executor records that in `repro-evidence.md`.

### D3 — Document the dev-proxy behaviour

Document in `CONTRIBUTING.md` (local development) and in a comment beside `server.proxy` in
`frontend/vite.config.ts`, per what D1 measures: (a) Vite answers `502` itself when the backend is
unreachable before response headers (e.g. a restart while the run-status fanout retries with
backoff); such a `502` has no backend log line, is expected locally, and is not a server defect;
(b) without D3a, an upstream drop **after** headers leaves the browser's stream hanging (not
truncated, not errored); D3a's hook is why it now aborts.

### D3a — Make a mid-stream upstream drop observable on the dev/preview proxy

Chosen: a proxy `configure` hook on the `/api` and `/health` entries (`server.proxy`; `vite
preview` inherits it), each converted to object form with `changeOrigin: true` set explicitly
(the string form implies it; the object form does not):
on `proxyRes`, listen for `close`, and if `proxyRes.complete` is false, `res.destroy()`. The browser
then sees a network error on the read, which both the fanout (`scheduleRetry`) and D4's hook treat
as a drop. The hook is a small exported function (e.g. `frontend/src/devProxy/abortOnUpstreamDrop.ts`)
that `vite.config.ts` imports, so it is unit-testable.

Not chosen: a client liveness watchdog (treat no bytes for ~2.5× the heartbeat interval as a drop).
It only works when D2's heartbeat ships, would have to be duplicated in both clients, and guards a
half-open-connection case no measurement here shows in production (prod has no Vite proxy, and a
direct connection's reset/FIN reaches `fetch` as an end or error — D1 records the direct path to
confirm this). If D1 shows a direct-path hang, escalate rather than silently adding a watchdog.

**Proof:** (1) jest unit test of the hook with EventEmitter fakes: an incomplete `proxyRes` close
destroys `res`; a complete close does not (mutation: drop the `complete` check / the handler → red);
(2) a committed real-Vite before/after probe script at `frontend/scripts/dev-proxy-drop-probe.mjs`
(inside the root `eslint .` and Prettier scope — it must pass both; adapted from the skeptic's
`proxy-drop-probe*.mjs`; it binds OS-assigned free ports (`listen(0)`), never a lane's ports) run against main's config (hang, red)
and the fixed config (abort, green), with both outputs committed as `.txt` evidence.

### D4 — Editor hook reconnects and exposes a stale state (AC 3)

`usePipelineRunEvents`, while `active`:

- treats a clean end without a terminal event, a thrown read error, a fetch error, and a non-SSE /
  non-2xx response as a **drop**: sets `stale: true` (new field) and `connectionError`, keeps the
  last known `status`/`rowCount`, and schedules a reconnect using the fanout's exported
  `computeRetryDelayMs(attempt)` (shared, not duplicated); `attempt` resets on a validated SSE
  response;
- a `401`/`403`/`404` from run-events is **permanent**: set `stale` and `connectionError`, do not
  retry (pipeline deleted or access revoked);
- records the `runId` carried on received events (every publish site carries it). **Subscribe,
  then reconcile:** on each **reconnect**, the hook first opens the stream; once the response is
  validated as SSE it starts reading (so any terminal published after the subscription arrives on
  the stream) and, if a `runId` was observed, reads `GET /api/pipelines/:id/run-history/:runId`
  (HEL-1939, that exact run's record, `status`/`rowCount`/`errorLog`). If the record is terminal
  the hook applies it exactly like a live terminal event (`status`/`rowCount`/`errorLog`) and
  closes the stream; a non-terminal record, `404` or network error leaves the stream open.
  `onTerminal` fires **at most once per watched run**: a terminal from the record and one from the
  live stream for the same run are deduplicated (whichever arrives first wins; the other is
  ignored). Any terminal published before the subscription is in the record; any after it is on
  the stream — no gap. With no observed `runId` there is nothing to reconcile;
- a validated SSE response after a drop clears `stale` and `connectionError`;
- `active → false` and unmount cancel any pending reconnect timer and abort in-flight requests.

Retries are unbounded in count while `active` (capped delay 30 s), matching the fanout; they stop
on a terminal outcome, a permanent status, `active → false`, or unmount.

### D5 — Render the stale state

`SpineRunState` gains `sseStale: boolean`. When `sseStale` is true and the displayed status is
non-terminal (`queued`/`running`), `SpineRunStatus` appends a visible, accessible marker: the label
reads `Running… (reconnecting)` / `Queued… (reconnecting)` and `aria-label` becomes
`Run status: running, live updates reconnecting`. Independently of staleness, when the redux
run result (`runStatus`, from the synchronous run POST) is terminal and the SSE status is
non-terminal, the chip shows the redux status (no reconnecting marker). This is safe because every
page-initiated run resets redux to `queued` on `pending`, so a terminal redux status means the
watched run is over. Additionally, in `usePipelineRunStream`, when the redux run result settles
terminal while the hook is stale or still non-terminal, `sseActive` is cleared (closing the idle
reconnected stream instead of holding it for the rest of the page's life). Both the desktop spine (`PipelineSpineLayout.tsx`)
and the mobile header (`MobilePipelineHeader.tsx`) pass `sseData.stale`. No new class or token: the marker is text plus the accessible name on the existing `spine-header__run-status` chip, shown whenever the stream is stale and the displayed status is `queued`/`running` (including a stream that dropped before any event, `sseStatus` null).

### D6 — Proving AC 3

- Jest (new `usePipelineRunEvents.reconnect.test.ts`, red first; the existing 377-line test file is
  not grown): a stream that ends cleanly mid-run sets `stale` and reconnects after the backoff (fake
  timers), and the new stream clears `stale`; a reconnect whose `run-history/:runId` reports the
  watched run `succeeded` applies it, fires `onTerminal` once and closes the stream; **the race**:
  the terminal is published after the record read would have said `running` but after the new
  subscription is open — the hook still reaches `succeeded` (red against a reconcile-then-reopen
  order); record-terminal and stream-terminal for the same run fire `onTerminal` exactly once; a
  `404` on run-events stops retrying; `active → false` during a pending retry cancels it.
  Mutations: remove the reconnect scheduling; skip the reconcile; reconcile before subscribing;
  drop the dedup; retry on 404 — each turns a test red.
- Jest (`SpineRunStatus` test): stale + running → reconnecting label/name; running (stale or not)
  with a terminal redux `runStatus` → the redux status; non-stale non-terminal unchanged. Jest for
  `usePipelineRunStream`: redux terminal while the hook is stale clears `sseActive`.
- Fanout guard (labelled GUARD, already-correct behaviour): confirm which existing
  `pipelineRunFanout.test.ts` test covers a clean non-terminal end → `scheduleRetry`; if none, add
  one, and prove it failable by mutating the `else scheduleRetry(...)` branch.
- Playwright (one spec, `--workers` ≤ 2, lane DB exported in the same command): on the pipeline
  editor, intercept the run POST with `page.route` and **hold it** (do not forward yet) so the run is
  in flight from the UI's point of view; fulfil the **first** run-events request with a partial
  event-stream body — one `run-status` `running` event with a placeholder `runId`, then the body
  ends (a clean mid-run end with no terminal event); let every later run-events request
  `route.continue()` to the real backend. Assert the chip reads `Running… (reconnecting)` with the
  reconnecting accessible name. Wait until the second (real) run-events response has arrived, and
  assert — **before releasing the POST** — that the chip reads `Running…` with **no** reconnecting
  marker and accessible name `Run status: running`. Redux is still `queued` at that point, so only
  the reconnected stream can produce this: it proves end to end that a reconnect clears the stale
  state. Then forward the held POST and assert the chip settles on the terminal label. That final
  step proves only that the chip settles (redux alone can produce it); stream delivery of the
  terminal event, the record reconcile and the dedup are proven by the jest cases above, not by
  this spec. (`page.route` bypasses the Vite proxy; D3a has its own probe evidence.)

### D7 — Design-gate round 3 non-blocking notes, adopted

- **`sseActive` clear is edge-triggered** on redux `runStatus` *becoming* terminal (a transition, not
  a level), when the SSE status is non-terminal — `null` included (covers a dev dry run whose SSE
  terminal never arrives). It applies on the healthy path too whenever the synchronous POST settles
  before the SSE terminal. Consequence, accepted: `onTerminal` does not fire for that run. Safe
  because the page already refreshes Output previews and run history when the POST settles, and
  the run-scoped reset already ran on `pending`. Jest: a new run started after a D5-cleared run
  opens its stream and the leftover state does not immediately close it.
- **Reset on activation:** when `active` becomes true the hook resets `stale`, `connectionError`,
  the observed `runId` and the run-level fields, so a new run never shows a previous run's
  `Running… (reconnecting)`.
- **Order-sensitive race fake:** the jest fake models the server — a terminal event is delivered
  only to streams opened before the publish point, and the record reads `running` before that
  point and terminal after it — so a reconcile-first implementation fails it.
- **Different `runId` on the stream** (e.g. a scheduled run on the same pipeline): the hook adopts
  the newest observed `runId` as the watched run; record reconcile and dedup use it.

## Risks / Trade-offs

- Heartbeat adds ~4 bytes every 15 s per open subscription — negligible.
- Reconnect + `run-history/:runId` reconcile adds requests during an outage (bounded by backoff cap).
- `run-history/:runId` returns `404` for an inaccessible or unknown run: treated as "nothing to
  reconcile", then the stream reopens.

## Gate-Chain Implications Checklist

Not applicable: no `.husky/**` file or script `.husky/pre-commit` invokes is touched.
