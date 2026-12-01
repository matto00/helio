## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 0af16f0df8d12d7b71afa03f38d7b243b323407a against base 790fe00d66e92e196b963a2f8d52114c40564de3, which was resolved live with `resolve-review-base.sh` (exit 0).

### What I verified (with evidence)

- **Spawn-cwd guard:** `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/refused-insight-refresh-response/HEL-1897`.
- **Diff scope:** `git diff BASE...HEAD --stat` touches these files:
  - `InsightRenderService.scala`
  - `InsightRefreshGrantRecheckSpec.scala`
  - `ExistenceNotLeakedRoutesSpec.scala` (comment only)
  - `CLAUDE.md` (one endpoint line)
  - `schemas/outputs/output-insight-refresh-response.schema.json` (description only)
  - the change directory

  There is no frontend diff, no migration and no structural schema change.
- **AC: the answer reflects the render-start check.** `refresh` now `flatMap`s into `startRequested` (InsightRenderService.scala:110-141). That method:
  1. claims `inFlight`;
  2. awaits `currentWriteAccessInternal`;
  3. on `mayWrite`, calls `launch` and answers `Right(started = true)`;
  4. on `Viewer`, answers `Left(ViewerRefusal)`;
  5. on any other refusal, answers `Left(NotFound("Output not found"))`;
  6. on a failed check, fails the future.

  In every refused or failed branch, `abandon` removes the claim and fires the observer inside the `transform` callback, before the returned future completes. This matches design D1-D3 and the spec delta.
- **AC: the re-check still precedes any attempt row, quota charge or model call.** `launch` → `renderAuthorised` is reached only from the `acc.mayWrite` branch, after the check resolves. `renderAuthorised` is unchanged and is the only place rows, charges and sends happen. The refused and failed branches never call `launch`. The race tests confirm `model.sends == 0`, no rows and an owner counter of 0.
- **AC: automatic triggers are unchanged.** `startRender` is now called only from lines 99 (on_run) and 189 (tick). Both passed `requester = None` before this change, so they took `renderGuarded`'s `None` branch, which went straight to `renderAuthorised`. They now go `launch` → `renderAuthorised`, with the same `handedOff`, `inFlight` release, recover and observer plumbing. The GUARD "automatic (run-triggered) render acts for no user and still renders" is green.
- **AC: role shaping of `/insight` and `/insight/history` is untouched.** There is no diff to `OutputInsightReadService` or the read routes. `OutputInsightReadServiceShapeSpec` and `OutputInsightRoleAndRefreshRoutesSpec` are green (below).
- **AC: the red run is genuinely pre-fix.** In `evidence/red-run.txt`, 6/10 tests fail with `Right(InsightRefreshAccepted(..., true)) was not equal to Left(...)`. Its stack trace shows `InsightRenderService.renderGuarded(InsightRenderService.scala:198)` and `startRender$2`. `renderGuarded` exists only in the pre-fix code; the diff deletes it. The run is therefore authentically against main's implementation.
- **AC: mutations m1-m4 are red** (committed outputs read):
  - m1 (answer from the claim): 5 failed.
  - m2 (Viewer mapped to NotFound): 2 failed, both downgraded cases.
  - m3 (skip the release): 1 failed, the in-flight release test.
  - m4 (Left, but still launch): 4 failed, in both cycle files.

  Each failure is in the case the mutation targets.
- **Gates re-run by me** on lane DB `helio_hel1897`, with `sbt -J-Xmx3g` and `nice -n 19`. The run covered `InsightRefreshGrantRecheckSpec`, `InsightRenderServiceSpec`, `OutputInsightReadServiceShapeSpec`, `OutputInsightRoleAndRefreshRoutesSpec`, `ExistenceNotLeakedRoutesSpec` and `InsightSeamSpec`. Result: "Total number of tests run: 126 … succeeded 126, failed 0", 6 suites completed, 0 aborted. Output is in `/home/matt/Development/helio/.concertino/scratch/HEL-1897/skeptic-final-tests.txt`.
- **ExistenceNotLeakedRoutesSpec:** green. The `InsightRenderService.scala -> 1` Forbidden count holds, because both admission and the render start use the one `ViewerRefusal` value.
- **Contract text:** the schema description and the CLAUDE.md entry both say that the 403/404 also apply when access is lost between admission and the render start, and that `started: true` means the render passed the check. This is accurate to the code.
- **Client impact / UI:** `useInsightRefresh.ts` already routes any non-2xx to `setFailed(true)` (its catch block at lines 55-57). The response body shape is unchanged. The behaviour is backend-only and the UI cannot drive the race, so I ran no UI check and started no servers.

### Verdict: CONFIRM

### Non-blocking notes

- The test "answer an error, not 202, when the render-start check itself fails (… claim released)" does not prove "claim released". `inFlight` is per instance (InsightRenderService.scala:82), and the follow-up owner refresh runs on a fresh `service(model)`. Deleting `inFlight.remove` from `abandon`'s Failure path would leave the test green. The code does release the claim (`abandon`, line 123), and the refusal-path release is proven by m3. A failing-once repository would make the test name honest.
- Lane constraint C12 says to commit the red run before the implementation. `red-run.txt` landed in the second commit (0af16f0df), after the fix commit (8d7d1fd43). Its content is still demonstrably pre-fix (the `renderGuarded` stack frame), so this is an ordering slip, not fabricated evidence.
- Design D5's optional route-level race case through `OutputRoutes` was not added. The design made it conditional ("if the harness can reach the route cheaply"), and `ServiceResponse.run` already maps `Left` to the route's 403/404.
- `start` (the attempt timestamp) is now taken after the access check rather than at claim time. This is a negligible shift.
