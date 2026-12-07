# HEL-2000: Give the SQL driver's direct callers their own rows-pool claim

## Description

origin_kind: followup
origin_ticket: HEL-1987

HEL-1987 gives every engine loader unit one up-front rows-pool claim. Callers that use the SQL driver directly, outside
an engine loader unit, still use `SourceRowsPool.shared` without a claim of their own. So the 10 s request deadline,
the up-front claim sizing (driver reserve plus 7.1 KiB per row) and the route-level busy refusal are not shown to
apply to them in the same way.

## Acceptance criteria

* List every direct caller of the SQL driver outside the engine loader units.
* Each takes a rows-pool claim under the same rules as a loader unit (claim while holding nothing, request deadline or
  background wait), or the residual is stated with a reason.
* A busy refusal on each such route answers `503` + `Retry-After` with the curated message, pinned by a spec that is
  red without the claim.

## Agent notes

* Code: `SqlConnectorDriver.scala`, `SqlPooledAccess.scala`, `SourceRowsPool`.
* HEL-1987 tasks.md 2.6 notes "The SQL driver's direct callers keep `SourceRowsPool.shared`."
* Triage (owner, 2026-12-06): standalone. ac_relevant=no, effort=small, overlap=none.

## Premise validation (orchestrator, 2026-12-07; verdict minor-staleness)

On main, `SqlConnectorDriver.runGuarded` already builds its own request-bound `RowsHold` on `SourceRowsPool.shared`
and claims `sqlClaimBytes` before the connection when no hold is passed, so each direct call does take a claim. Still
open: the pool is hard-coded (no seam, so no route spec can hold it full); each call starts its OWN 10 s budget, so a
request making several direct SQL reads does not share one request deadline; and no route spec pins the 503 (HEL-1987
tasks.md 2.6 lists SQL refresh/preview/infer specs as not written). Evidence:
`.concertino/runs/HEL-2000/evidence/premise-validation.md`.
