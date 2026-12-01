## Context

`InsightRenderService.refresh` (backend/src/main/scala/com/helio/services/insights/InsightRenderService.scala) resolves
access (`InsightAccess.resolve`), refuses a viewer with `Forbidden("Only the pipeline owner or an editor can refresh an
insight")`, then calls `startRender(..., requester = Some(user))`, which claims the Output in `inFlight` and starts
`renderGuarded` un-awaited. `refresh` returns `InsightRefreshAccepted(id, started)` from the claim alone.
`renderGuarded` (HEL-1882 D4) calls `pipelineRepo.currentWriteAccessInternal` and, when `!access.mayWrite`, returns
`RenderResult.Refused` with no row, charge or send. That refusal is invisible to the HTTP caller.

`OutputRoutes` (line ~186) answers `refresh` via `ServiceResponse.run`, so a `Left(ServiceError)` already maps to the
route's 403/404 and a failed future to the route's generic error. The web client (`useInsightRefresh.ts`) treats any
non-2xx as a failed refresh (`setFailed(true)`) and today, on the silent refusal, polls `GET /insight` until its
timeout waiting for an attempt that never comes. `useAskPin.ts` swallows refresh errors.

## Goals / Non-Goals

**Goals:** the HTTP answer reflects the render-start decision; the re-check keeps its position before any row, charge
or send; no new gap between the check and the render.

**Non-Goals:** recording refused attempts (option (a)); changing automatic renders; changing the response body shape,
the attempt statuses, or the `/insight` and `/insight/history` role shaping; any frontend change.

## Decisions

### D1. Option (b): await the render-start check, answer the route's existing 403/404

Self-approved, no escalation. The 403 and 404 are already the route's documented contract (CLAUDE.md, the refresh
schema description, the `Manual refresh` requirement): the answer is exactly what the same request gets had it arrived
a moment later, so no client sees a new status or body. The only requirement text that changes is HEL-1882's own
"The `202` response SHALL be unchanged", which the ticket explicitly offers to revisit (option (b)).

Alternatives: (a) a new attempt status (e.g. `refused`) would be visible on `/insight` and `/insight/history` and need
role-shaping rules: a product call, rejected for this overnight lane; and a row written for a user who has just lost
access records their activity on a pipeline they can no longer see. (b') `started: false` with 202: rejected, since
`started: false` already means "a render is in flight, watch `lastAttempt`", which would send the client polling for
an attempt that never comes (the very defect).

### D2. Shape of the change: the check gates the response, the render continues from it

Split the requester path so the check's result is available to `refresh` before it answers, and the authorised
render is started from inside that same continuation (no second check, no gap):

- Claim `inFlight` exactly as today (claim first, so a concurrent refresh still sees `started: false`).
- When claimed and a requester is present, run `currentWriteAccessInternal`; `refresh` maps on that future.
  - `mayWrite` -> start `renderAuthorised` (un-awaited, same `handOff` / `inFlight` release / observer plumbing as
    today) and answer `Right(InsightRefreshAccepted(id, started = true))`.
  - `Viewer` -> release `inFlight`, notify the observer with `RenderResult.Refused`, answer
    `Left(Forbidden("Only the pipeline owner or an editor can refresh an insight"))` (the admission viewer answer).
  - `NoAccess` / `PipelineGone` -> same release and observer, answer `Left(NotFound("Output not found"))` (the
    admission stranger answer).
- Not claimed (`started = false`): unchanged, `202 {started: false}` with no check (nothing is started, so nothing is
  claimed falsely; admission already ran).
- Automatic triggers (`requester = None`) are untouched: `startRender`/`renderGuarded` keep their current behaviour
  for them. Keep `RenderResult.Refused` and the render observer contract (the race harness awaits it).

The executor may restructure `startRender`/`renderGuarded` as it sees fit as long as these observable rules hold and
the observer fires exactly once per claimed render.

### D3. A failed re-check fails the request

If `currentWriteAccessInternal` itself fails (database error), release `inFlight`, notify the observer with
`RenderResult.Errored`, and fail the future so the route answers its existing generic error. Today that case logs and
answers 202 with no render: the same lie as the ticket's case.

### D4. Contract text

`schemas/outputs/output-insight-refresh-response.schema.json` description and the CLAUDE.md
`POST /api/outputs/:id/insight/refresh` entry: add that the 403/404 also apply when access is lost between admission
and the render start, and that a 202 `started: true` means the render passed that check. No schema structure changes,
so no seam test (the ticket's AC asks for one only if the response shape changes for the client).

### D5. Tests (red first, HEL-1882 harness)

Extend `InsightRefreshGrantRecheckSpec`: the four race cases (manual/pin x revoked/downgraded) assert the `refresh`
result is `Left(NotFound("Output not found"))` for revoked and `Left(Forbidden(<viewer message>))` for downgraded, plus
the existing no-send / no-row / no-charge / observer `Refused`. Red on main: they get `Right(... started = true)`.
Add: an in-flight claim released after a refusal (a following refresh by the owner starts a render); a route-level
case through `OutputRoutes` answering 404/403 under the race if the harness can reach the route cheaply; a failed
re-check answering an error, not 202. Existing GUARDS stay green. Mutations: (1) answer from the claim again (ignore
the check) -> red; (2) map Viewer to NotFound -> red; (3) skip `inFlight` release on refusal -> red; (4) in the refused
branch answer `Left` but still start `renderAuthorised` -> red on the no-send / no-row / no-charge assertions.
On a refusal, release `inFlight` and fire the observer BEFORE the `refresh` future completes, so the in-flight-release
test is deterministic: a second refresh by the owner, issued after the first returns, answers `started = true`.

## Risks / Trade-offs

- [The response now waits for one indexed database read] -> it is the same read the render already did; never the
  model. Accepted.
- [Race remains between the check and later writes of an admitted render] -> unchanged from HEL-1882 by design: the
  render-start check is the authority, as for every other HEL-1882 site.

- [The `started = false` path skips the re-check] -> a requester who just lost access gets `202 {started: false}`
  while another render is in flight. Truthful (a render is in flight, admission ran); accepted.

## Planner Notes

- Main is 790fe00d6 (HEL-1898 merged, V150 on main); no migration in this change.
- Sibling lanes HEL-1898 (merged) and HEL-1899 (frontend RestApiForm) touch none of these files.
