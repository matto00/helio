## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: 6533d43128c6b84812b0d6ff6d8da5a350f840a2 (commits f655bfc16, 6533d4312 over base 9fa99c58f, resolved live via resolve-review-base.sh).

### Phase 1: Spec Review — PASS
Issues: none.

- AC1 (fixed clock): `ApiRoutesCorsExposeRunGuardSpec.scala:26-31`: `PinnedWindowGuardRepo` overrides `incrementRateIfUnderLimit` and passes `2026-01-01T00:30:30Z` (30 s into a window) to the real implementation. The real SQL, `bucketStart` and `Retry-After` arithmetic still run. I confirmed the guard reads the time only at `PipelineRunExecutor.scala:154` (`guardClock.now()`). `bucketStart` and `retryAfterSeconds` both come from the `now` argument (`PipelineRunGuardRepository.scala:47-49`), so pinning the argument is enough.
- AC2 (assertion strength): `sent shouldBe 4` and `assertReadableRefusal(..., Some("Pipeline-run rate limit exceeded"))` are unchanged. The loop is unchanged.
- AC3 (boundary mutation): I re-applied the mutation myself (see Phase 2). The red and green results match the executor's committed evidence.
- Family: I checked the claims in `.concertino/runs/HEL-1993/evidence/family-check.md` against source and they hold:
  - Only `ApiRoutesCorsExposeRunGuardSpec` overrides `pipelineRunGuardRepoFor`. The fixture default is `null` (`TwoUserRlsApiFixture.scala:107`).
  - `InMemoryRateLimiter.tryAcquire` starts each window at the key's first request, not at a clock boundary (`InMemoryRateLimiter.scala:30-38`).
  - The login throttle in ServiceRefusals is already pinned (`ApiRoutesCorsExposeServiceRefusalsSpec.scala:25`).
- Scope: the only code change is the one test file. No production file, schema or frontend file is in the diff (`git diff --stat` shows `backend/` = only `ApiRoutesCorsExposeRunGuardSpec.scala`). No HEL-2004 or HEL-1864 files are touched.
- Tasks: all checked, and they match the implementation. `workflow-state.md` CONSTRAINTS is `[]`.

### Phase 2: Code Review — PASS
Issues: none blocking.

Gates I ran myself in WORKTREE_PATH (backend-only diff, so frontend gates do not apply):
- `testOnly com.helio.api.ApiRoutesCorsExpose*`: 5 suites, 14 tests, 14 succeeded, 0 failed.
- `testOnly com.helio.api.ApiRoutesCorsExposeRunGuardSpec` 3 more times in one sbt session: each run printed its own `Run completed in 4.4 / 4.9 / 4.7 s` and `Tests: succeeded 2, failed 0`. The tests executed and were not cached.
- Red mutation, re-applied by me: old unpinned shape (`new PipelineRunGuardRepository(ctx) with EvalSteppingWallClock`), with the stepping `now` at 00:00:59 for calls 1-2 and 00:01:01 from call 3. Result: `*** FAILED *** 6 was not equal to 4`. This is the CI signature.
- Green mutation, re-applied by me: `new PinnedWindowGuardRepo(ctx) with EvalSteppingWallClock`, the same stepping clock layered under the pin. Result: 2/2 green.
- After each mutation I restored the file with `git checkout --`. `git status --short` is empty, so no uncommitted change remains.
- `npm run check:scala-quality`: clean (selftest 105 passed). The spec file has no hard violations; the soft warnings are pre-existing ones on unrelated files.
- `npm run check:openspec`: clean. `npm run check:test-temp-dir-hygiene`: clean.
- I found no scalafmt configuration in the repo, so there is no format gate for Scala.

Code-quality checks:
- Imports: the only new import is `Future`, merged into the existing `scala.concurrent.{...}` import. No inline fully-qualified names.
- The comment at lines 23-25 explains why the pin exists, which is not derivable from the code. It meets the CONTRIBUTING.md "Comments" rule.
- The pin is a named `val` with its rationale (Retry-After 30). There are no magic numbers.
- There is no over-engineering. The pin stays inside the spec; no shared helper was added because no sibling needs one.
- The pin also applies to row 8. That is harmless: row 8 makes one guard call and asserts the concurrency cap, not the rate window.

### Phase 3: UI Review — N/A
None of the Phase 3 trigger paths changed: no `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file is in `git diff --name-only`. No servers were started.

### Overall: PASS

### Non-blocking Suggestions
- Repeat-run evidence: `.concertino/runs/HEL-1993/evidence/repeat-runs.md` is a summary only. The raw sbt output for the 30 runs is not persisted: design D4 says it would be saved under `.concertino/scratch/HEL-1993/`, but that directory held only `lane-constraints.md` before this review. My own four green executions and the red/green mutation pair back up the summary. The summary itself also states that 30 green runs alone prove nothing, which is correct; the mutation pair is the real proof.
- Evaluator process note: I piped my first (red-mutation) sbt run through `grep`, which departs from the lane rule of no shell redirect on sbt runs. Nothing was written into the change directory. I ran every later sbt invocation unpiped.
