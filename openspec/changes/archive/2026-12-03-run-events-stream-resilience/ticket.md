# HEL-1643: Intermittent 502s on GET /api/pipelines/:id/run-events seen during HEL-1583 evaluation

## Description

Seen by HEL-1583's evaluator (cycle 3, 2026-10-16) on a local dev server: four 502 responses on `GET /api/pipelines/<id>/run-events`. It couldn't reproduce them, and they come from existing code, not HEL-1583's diff.

A 502 from the local stack most likely means the Vite dev proxy lost the backend connection on a long-lived streamed response, which run-events appears to be (an SSE run-status stream). That would be harmless locally. But if the route can drop or error under normal use, live run status in the UI silently goes stale.

## Acceptance criteria (triage)

1. Reproduce: hold a run-events stream open across a run, a backend restart and an idle timeout. Check the backend log for the matching request.
2. Determine whether it's dev-proxy-only (then document it and close) or a real server-side failure (then fix it, with a test).
3. Check the client reconnects, and shows a stale state rather than a frozen one, when the stream drops.

## Evidence

HEL-1583 `evaluation-3.md` (`.concertino/runs/HEL-1583/evidence/`) — not present in this checkout (premise validation: UNVERIFIABLE).

## Driver brief (claims to verify, not facts)

- Re-derive route, transport, idle/keep-alive behaviour and client reconnect logic from main HEAD.
- Reproduce on the lane stack (lane DB `helio_hel1643`); widen beyond the literal repro, incl. a non-Vite path.
- Dev-proxy-only → document (CONTRIBUTING.md or vite.config comment) and fix proxy config if cheap; server-side → fix red-first. Either way prove AC 3 with a stream-drop test (guard test if already correct).
- If irreproducible after a genuinely widened attempt, escalate with evidence.
