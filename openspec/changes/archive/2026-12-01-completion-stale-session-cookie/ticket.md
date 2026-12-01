# HEL-1923: Connector completion handoff breaks when the browser has a stale session cookie

## Description

origin_kind: followup
origin_ticket: HEL-1010

When a browser holds a stale `helio_session` cookie, the connector completion lookup
(`POST /api/connectors/completion/lookup`) answers `401`. The web client then redirects to `/login`, which breaks
the out-of-band connector handoff: the user never reaches the completion form. This predates HEL-1010; its
evaluator and final skeptic both reproduced it.

## Acceptance criteria

- A completion link opened with a stale session cookie still reaches the completion form (or a clear, recoverable
  step), without a dead-end redirect.
- Whatever authenticates the lookup stays the completion token; no weakening of the session check elsewhere (an
  expired/invalid cookie on any other route still behaves exactly as today, proven by a regression test).
- A test reproduces the stale-cookie case red on main (committed as `.txt`).

## Agent notes

- Evidence: `openspec/changes/archive/2026-12-01-completion-token-off-query-string/` (evaluation-1.md ~l.128,
  skeptic-final-1.md ~l.56) and `.concertino/runs/HEL-1010/evidence/`.
- Owner chose to file this as standalone (2026-12-01).
- Driver brief: find WHERE the 401 originates (backend auth directive vs client 401 interceptor) and choose the
  narrowest fix; escalate if the fix needs a product call (clearing the cookie, a sign-in prompt).
