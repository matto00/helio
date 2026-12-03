## Standing Constraints

(none — no methodology constraint was promoted at the design gate)

## 1. Reproduce (probe before any fix)

- [x] 1.1 Lane stack on `helio_hel1643` via `start-servers.sh`; create a test user and a small pipeline
- [x] 1.2 Scenario run: stream through proxy (DEV_PORT) and direct (BACKEND_PORT) across a real run
- [x] 1.3 Scenario backend restart: streams + a browser fanout open; record each 502, Vite proxy log line, backend log line, and the client-visible outcome per path (end / error / hang)
- [x] 1.4 Scenario idle > 60 s on both paths; record end time, mode, and client-visible outcome per path (end / error / hang)
- [x] 1.5 Widen if any scenario is inconclusive (keep-alive socket reuse, `vite preview`)
- [x] 1.6 Write `repro-evidence.md` with the proxy-only vs server-side verdict per scenario; persist it; commit

## 2. Server heartbeat (only if 1.4 confirms the server idle cut; otherwise remove the pipeline-run-sse delta and record why)

- [x] 2.1 Red: `PipelineRunStreamHeartbeatSpec` (short idle-timeout real binding); commit red run as .txt
- [x] 2.2 Implement `keepAlive` heartbeat (interval parameter, 15 s default)
- [x] 2.3 Green + mutations (no keepAlive; interval > idle-timeout)

## 3. Dev proxy: make after-headers drops observable (D3a) + documentation (D3)

- [x] 3.1 Red: jest unit test for `abortOnUpstreamDrop` (EventEmitter fakes); commit red run as .txt
- [x] 3.2 Red: committed real-Vite probe script `frontend/scripts/dev-proxy-drop-probe.mjs` (listen(0) free ports, lint/format clean) run against main's proxy config → hang; commit output as .txt
- [x] 3.3 Implement the hook module and wire it into `server.proxy` `/api` and `/health` (object form, explicit `changeOrigin: true`)
- [x] 3.4 Green: unit test + probe → abort; mutations (no handler; no `complete` check); commit outputs
- [x] 3.5 CONTRIBUTING.md local-development note and `vite.config.ts` comment (502-before-headers, hang-after-headers fixed by the hook)

## 4. Editor hook reconnect + stale (AC 3)

- [x] 4.1 Red: new `usePipelineRunEvents.reconnect.test.ts` (the existing test file is 377 lines; do not grow it past ~400) drop/reconnect/subscribe-then-reconcile/terminal race/onTerminal dedup/permanent-404/cancel cases; commit red run as .txt
- [x] 4.2 Implement D4 + D7 (reset on activation, newest runId adopted) (reuse `computeRetryDelayMs`)
- [x] 4.3 Green + mutations
- [x] 4.4 Fanout guard test for clean non-terminal end (labelled GUARD), failable by mutation

## 5. Render stale state

- [x] 5.1 Red: `SpineRunStatus` stale tests (incl. redux-terminal-wins, stale or not) and `usePipelineRunStream` clears `sseActive` on redux terminal while stale
- [x] 5.2 Implement D5 (desktop spine + mobile header wiring)
- [x] 5.3 Playwright spec per D6: hold the run POST, fulfil the first run-events with a partial body, continue later ones; assert reconnecting, then (before releasing the POST) `Running…` with no marker after the real reconnect, then terminal after releasing

## 6. Verification

- [x] 6.1 Full gates (lint, typecheck, format, jest 3 workers, affected sbt specs in shards, new Playwright spec)
- [x] 6.2 Files under ~400 lines (no over-limit file grew: sessionModuleStateAllowlist 449, PipelineMobileLayout.test 485, analyze.test 407 are at or below their size on main)
