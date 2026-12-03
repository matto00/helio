## Why

HEL-1583's evaluator saw four `502`s on `GET /api/pipelines/:id/run-events` on a local stack and could not reproduce them. The route is a long-lived SSE stream (`HttpEntity.Chunked` over `PipelineRunRegistry.subscribe`) that sends **no bytes while no run is in flight** — no heartbeat — and the backend sets no `pekko.http` timeouts, so Pekko's default server `idle-timeout` (60 s) applies. The editor's run-status hook (`usePipelineRunEvents`) does not reconnect when the stream ends or drops, and its `connectionError` has no reader, so a dropped stream leaves the header frozen on "Running…". Whether the 502s are dev-proxy-only or a server-side drop is unproven; this change proves which, fixes what is real, and makes the editor status recover visibly.

## What Changes

- **Reproduce first** on the lane stack (run, backend restart, idle beyond 60 s), capturing backend and Vite proxy logs for each failure, plus a direct-to-backend (no proxy) comparison. Findings recorded in `repro-evidence.md` and persisted. Note: `npm run e2e:prod-build` serves through `vite preview`, which inherits `server.proxy`, so it is **not** a proxy-free path; direct requests to `BACKEND_PORT` are.
- **Server (conditional on the repro confirming the idle drop):** the run-events stream emits an SSE comment heartbeat (`:` line) at a fixed interval below the server idle-timeout, so an idle subscription is not cut. Red-first route test.
- **Dev proxy:** Vite 8's proxy does not propagate an upstream drop after headers — the browser's stream hangs with no end or error (skeptic-design-1 probe), freezing every run-events consumer on the dev stack. A `configure` hook on the `/api` proxy entry destroys the browser response when the upstream closes incomplete, so the drop becomes a client-visible error. Proven with a unit test and a real-Vite before/after probe.
- **Docs:** document the dev-proxy `502` (Vite answers `502` itself when the backend is unreachable before response headers, e.g. during a backend restart while a client retries) and the after-headers hang the hook fixes, in CONTRIBUTING.md and a `vite.config.ts` comment.
- **Client (AC 3):** `usePipelineRunEvents` reconnects with bounded backoff when the stream ends or drops before a terminal event, stops on a permanent `401`/`403`/`404`, reconciles the watched run from `GET /api/pipelines/:id/run-history/:runId` on reconnect, and exposes a `stale` flag; the run-status chip (desktop spine and mobile header) renders a visible "reconnecting" stale state instead of a frozen "Running…".

## Capabilities

### New Capabilities

(none)

### Modified Capabilities

- `pipeline-run-sse`: idle subscriptions receive a periodic keep-alive comment (only if the repro confirms the idle drop; otherwise this delta is removed).
- `pipeline-run-status-ui`: the run-events hook reconnects after a non-terminal drop and surfaces a stale state that the run-status chip renders.

## Impact

- Backend: `PipelineRunStreamRoutes.scala` (heartbeat), new/extended route spec.
- Frontend: `vite.config.ts` + a small `abortOnUpstreamDrop` proxy hook module, `usePipelineRunEvents.ts`, `SpineRunStatus.tsx`, the spine/mobile header wiring, their tests.
- Docs: `CONTRIBUTING.md`, `frontend/vite.config.ts` comment.
- No API shape change (an SSE comment line is ignored by every existing parser: both clients only act on `event:`/`data:` lines).
