## Context

- `PipelineRunGuardRepository.incrementRateIfUnderLimit(userId, limit, windowSeconds, now)` buckets `now` with
  `bucketStart` = `(epochSeconds / windowSeconds) * windowSeconds` (epoch-aligned). The 429's `Retry-After` is
  `windowStart + windowSeconds - now` (always >= 1 s).
- Production already has a clock seam: `PipelineRunService(guardClock: Clock = SystemClock)` (HEL-1374), passed to the
  repository by `PipelineRunExecutor` as `guardClock.now()`. Service-level specs pin it (`PipelineRunGuardIntegrationSupport.PinnedGuardClock`).
- `ApiRoutesPipelineWiring` builds `PipelineRunService` without `guardClock`, and `TwoUserRlsApiFixture` builds the full
  `ApiRoutes` tree, so an API-level spec cannot reach `guardClock`. It CAN supply the repository:
  `TwoUserRlsApiFixture.pipelineRunGuardRepoFor(ctx)` is an overridable hook that row 7's spec already overrides.
- `TwoUserRlsApiFixture` starts a fresh embedded Postgres per spec instance, so a pinned window row cannot leak across runs
  (users `userA`/`userB` are fixed UUIDs, but the database is new each time).
- `InMemoryRateLimiter` (the general `/api`, source-fetch, product-events and insight-refresh limiters) anchors each
  window at the key's first request, not at a clock boundary.

## Goals / Non-Goals

**Goals:** row 7 independent of wall-clock time; same assertion strength; a mutation proof of boundary independence;
the family checked.

**Non-Goals:** see proposal.md Non-goals. No production code change.

## Decisions

**D1. Pin the clock at the repository the spec already supplies (test-only).** Row 7's `pipelineRunGuardRepoFor` returns
a `PipelineRunGuardRepository` subclass whose `incrementRateIfUnderLimit` delegates to the real implementation (real SQL,
real `bucketStart`, real `Retry-After` arithmetic) with `now` replaced by a fixed instant. Everything above the repository
(the `ApiRoutes` tree, CORS, `PipelineRunExecutor`'s guard call) is the production path.
- Pin choice: an instant 30 s into a window (e.g. `2026-01-01T00:30:30Z`), so `Retry-After` is 30 (> 0, readable) and the
  pin is visibly mid-window, not on an edge. The pin is a `val` in the spec (or a small shared test helper if a sibling
  spec needs it too).
- Alternative rejected: a defaulted `guardClock: Clock = SystemClock` parameter threaded through `ApiRoutes` and
  `ApiRoutesPipelineWiring` into `PipelineRunService`. It is behaviour-neutral but it changes two production files for a
  test need, while D1 reaches the same seam (the `now` the repository receives) with no production diff. If the executor's
  probe finds D1 cannot work (e.g. the method turns out final or the guard reads time elsewhere), fall back to this
  defaulted seam, say so in the PR, and change nothing else in production.
- Alternative rejected: sleeping until the window has enough time left. It still reads the wall clock and adds up to
  tens of seconds to the suite.

**D2. Boundary mutation proof.** Make the crossing deterministic instead of waiting for it: a test-only "wall clock" whose
instant is in one window for the first two requests and in the next window from the third onward (e.g. `..:00:59` then
`..:01:01`) is fed to the repository as the `now` production would pass.
- Old shape (repository uses the `now` it is given, i.e. today's behaviour) under the stepping clock: red, the 429 arrives
  at request 6 (`6 was not equal to 4`) — the same signature as the CI failure.
- New shape (repository uses the pin) under the same stepping clock: green, 429 at request 4.
- Recorded as runs of the real spec with the mutation applied temporarily (the red run committed as `.txt` before the fix,
  per C12). Whether the mutation also stays in the suite as a permanent guard row is the executor's call; if kept, it is
  labelled a guard, failable by reverting the pin.

**D3. Family check (`ApiRoutesCorsExpose*`).** For each sibling spec, decide whether any assertion depends on a
clock-aligned window: row 8 (concurrency cap: a count of non-terminal runs, fixed `Retry-After`), rows 1/2/5/6
(`InMemoryRateLimiter`, first-request-anchored 60 s window: exposed only if a loop takes >= 60 s), DraftPreview,
ServiceRefusals, SourceBusy. Fix only those that can be shown red at a boundary with a mutation like D2; list the rest
with the reason in the PR body.

**D4. Repetition evidence.** The full spec file runs >= 30 times sequentially under `nice -n 19 sbt -J-Xmx3g` with zero
failures, each run confirmed to have executed the tests (sbt 2 caches `test`; use the repo's non-caching form). Saved
under the main checkout's `.concertino/scratch/HEL-1993/` and summarised in `.concertino/runs/HEL-1993/evidence/`.

## Risks / Trade-offs

- [The override bypasses the production `now` source] → it only bypasses time; the SQL, bucketing and Retry-After math
  are the real code, and the clock seam itself is already covered by `PipelineRunGuardIntegrationSpec`.
- [A pinned past instant could be swept by `cleanupOldWindows`] → the scheduler tick does not run in this fixture; the
  executor confirms.
- [30 sequential sbt runs are slow] → batch several repetitions per sbt invocation, each shard under the 600 s tool timeout.

## Planner Notes

- Self-approved: D1 over a production seam (test-only preferred by the driver brief); pin at 30 s into a window.
- The guard's epoch-aligned windowing is intended (HEL-505 design.md Decision 2), so this is a test defect, not a product
  defect; no escalation.
