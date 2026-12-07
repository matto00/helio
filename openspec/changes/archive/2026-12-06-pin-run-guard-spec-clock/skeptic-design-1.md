## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed tree: HEAD 9fa99c58fb727a45733f4a2f60170ff8b9df3b12 (change dir untracked, planning artifacts only).

### What I verified (with evidence)

- **Window is epoch-aligned.** `PipelineRunGuardRepository.scala:32-36` `bucketStart` = `(epochSeconds / windowSeconds) * windowSeconds`;
  `:49` Retry-After = `max(0, windowStart + windowSeconds - now)`. Design's Context is accurate. A pin at `..:30:30Z` gives
  Retry-After 30, which satisfies `CorsExposeAssertions.scala:28` (`> 0`).
- **`incrementRateIfUnderLimit` is overridable and takes `now` from `guardClock`.** Class is a plain non-final `class`
  (`:23`), method is public non-final with a defaulted `now` (`:47`); Scala 2.13.15 (`build.sbt:4`) lets a subclass override
  it (the override inherits the default). Single call site: `PipelineRunExecutor.scala:154` passes `guardClock.now()`.
  No other time read on the guard path (grep of `src/main` for `incrementRateIfUnderLimit|guardClock`).
- **`ApiRoutes` does not thread `guardClock`.** `ApiRoutesPipelineWiring.scala:199-226` constructs `PipelineRunService`
  without it (default `SystemClock`, `PipelineRunService.scala:107`); no `guardClock` anywhere under `com/helio/api`.
- **Hook exists and row 7's spec already overrides it.** `TwoUserRlsApiFixture.scala:107` (default `null`), wired at `:175`;
  `ApiRoutesCorsExposeRunGuardSpec.scala:23` overrides it with a real repository.
- **Fresh embedded Postgres per spec instance.** `TwoUserRlsApiFixture.scala:124-127` starts it in `beforeAll`, `:191-192`
  closes it in `afterAll`; Flyway migrates fresh. No scheduler is built by `ApiRoutes` (only `Main` hands instances to
  `PipelineSchedulerService`), so `cleanupOldWindows` (`PipelineSchedulerService.scala:131`) cannot sweep a pinned past
  window. V109 has no CHECK on `window_start`, so a 2026-01-01 pin is accepted.
- **D2 arithmetic.** Budget 3 (`RunGuardSpec:31`). Calls 1-2 in window W1 (count 2), calls 3-5 admitted in W2, call 6
  refused → `sent == 6` → `6 was not equal to 4`, matching the CI signature in ticket.md. Loop cap `sent < 8` (`:44`) lets
  it reach 6. Exactly one guard call per dry-run request (single call site above).
- **D1 vs defaulted production seam.** D1 reaches exactly the value the flake depends on (the `now` argument) with real
  SQL, bucketing and Retry-After math, and keeps the full `ApiRoutes`/CORS/executor path. Sound, and consistent with the
  driver brief's test-only preference. The fallback (defaulted `guardClock` through `ApiRoutes`) is named with a clear trigger.
- **Family claims.** `InMemoryRateLimiter.scala:30-38` anchors each window at the key's first request (not clock-aligned),
  matching D3. Only `ApiRoutesCorsExposeRunGuardSpec` among the five `ApiRoutesCorsExpose*` specs wires a
  `PipelineRunGuardRepository`. Row 8 (userB) makes one guard call, so it is not boundary-sensitive; it will also go
  through the pinned repo harmlessly.
- **AC coverage.** AC1 → D1/task 3.1; AC2 → assertion unchanged (3.1); AC3 → D2/tasks 2.1, 3.2; driver brief 30-run →
  D4/5.1; family check → D3/4.1. No placeholders, no contradictions between proposal/design/tasks, no contract change needed
  (test-only; `skip_specs: true` is consistent).

### Verdict: CONFIRM

### Non-blocking notes

- D2's "new shape green under the same stepping clock" is near-tautological: the pin discards whatever `now` arrives, so
  it proves the spec is insensitive to the production `now`, nothing more. That is exactly what AC3 asks; the PR should
  describe it that way rather than as a stronger property. Implement it by layering the stepping substitution beneath the
  pin (stepping wrapper replaces the incoming `now`, pin wrapper above it), so the mutation sits at the same seam in both runs.
- If a permanent guard row is kept, label it a guard and show it red by reverting the pin (per the design), and keep it
  on a different user than rows 7/8 so counts cannot interact.
- 3.2/2.1 evidence should quote the actual assertion text from the sbt output, not paraphrase it.
