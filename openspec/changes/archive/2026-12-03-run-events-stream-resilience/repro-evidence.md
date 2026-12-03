# HEL-1643 reproduction evidence

Lane stack: dev `7075` (Vite 8.1.6, listens on `::1` only), backend `9982` (Pekko, no `pekko.http` config so the
default server `idle-timeout` is 60 s), DB `helio_hel1643`. Probe: `evidence/repro-probe.mjs.txt` (raw `node:http`
clients, labelled PROXY = through `localhost:7075`, DIRECT = `127.0.0.1:9982`). Raw outputs are the sibling `.txt` files.

## Scenario 1 — a real run (`evidence/run-scenario.txt`)
DIRECT stream received `queued`, `running`, `node-progress`, `succeeded` and then ended CLEANLY after the terminal
event. (The PROXY client in this run shows `ECONNREFUSED` — a probe bug: it dialled `127.0.0.1`, Vite listens on `::1`;
fixed to `localhost` for scenarios 2 and 3.) Takeaway: the stream completes on a terminal event, so every later
subscription is idle until the next run.

## Scenario 3 — idle, no run (`evidence/idle-scenario.txt`)
- DIRECT: 200 `text/event-stream`, chunked, zero bytes, then **`ECONNRESET` at 60.2 s** (client sees `aborted`, `complete=false`).
- PROXY: **no response headers until 60.2 s, then `502 text/plain`**. Vite/http-proxy only flushes headers with the first
  body byte, so an idle stream through the proxy has `headersSent=false` when the upstream resets, and Vite's error
  handler answers `502` itself. No backend log line: the backend does not log idle-timeout closes.

Verdict: **server-side**, not proxy-only. Pekko's 60 s idle-timeout cuts an idle subscription (a reset, not a clean end);
through the dev proxy that appears as a `502`. This is the red baseline for D2 (heartbeat) → Task 2 is confirmed.

## Scenario 2 — backend restart (`evidence/restart-scenario.txt`, SIGTERM to the exact backend PID, then `start-servers.sh`)
- DIRECT: `ECONNRESET` at the kill. PROXY (idle, no headers yet): `502`.
- A fanout-like retrying client (1 s, 2 s, 4 s, 8 s, 16 s backoff) through the proxy got **five consecutive `502`s** while the
  backend was down (8.0, 9.0, 11.0, 15.0, 23.0 s) — the "four 502s" of the ticket. Each is Vite's own answer (ECONNREFUSED
  before headers): no backend log line exists for them. After the backend was back the next retry opened a stream that
  (idle) sent no headers, as in scenario 3.
- Verdict: these `502`s are dev-proxy behaviour during a restart (expected locally), the trigger being either a restart or the
  server idle cut above.

## After-headers drop (the proxy hang) — real Vite config, fake upstream
A run's stream ends at its terminal event and a real run lasts milliseconds, so a mid-stream backend death with headers already
sent cannot be produced on the real backend with a static source (a REST source against a loopback tarpit was tried: source
creation needs a `columns` declaration and an egress guard sits in front of loopback; not pursued). Reproduced instead with
`frontend/scripts/dev-proxy-drop-probe.mjs`, which loads the REAL `frontend/vite.config.ts` proxy table against an upstream that
writes one SSE event then destroys / FINs the socket (`evidence/proxy-drop-probe-main-{destroy,end-socket}.txt`):
**both modes HANG** — client gets the chunk, then no end, no error, no abort in 6 s. This is the red baseline for D3a.
(Exit code from this run is the probe's own: hang = 1; the table above shows `tee`'s status.)

## Direct path with headers sent
Not separately produced for the same reason; the direct idle case (scenario 3) is an `ECONNRESET` surfaced to the client as
an abort — no direct-path hang was observed, so no escalation is needed.

## Verdicts
| Scenario | Proxy path | Direct path | Source |
|---|---|---|---|
| idle > 60 s | `502` at 60.2 s | `ECONNRESET` at 60.2 s | server idle-timeout (real) |
| backend restart | `502` ×5 (Vite, ECONNREFUSED) | reset at kill | dev proxy during restart |
| drop after headers | HANG (no end/error) | n/a (reset/abort expected) | dev proxy, no close handler |

Consequence for the design: D2 (heartbeat) is required. Note that the first heartbeat is also what flushes headers through
the proxy, so a proxied idle subscription's response arrives up to one heartbeat interval after the request.
