## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `fad8344a172878292777e418b4d4e7aa46fc6655` against the live-resolved base `807db0274ab337473a20aa95263d522463400944` (`resolve-review-base.sh`, exit 0). Backend-only change; no UI, so no servers were started.

### What I verified (with evidence)

**Diff ground truth** (`git diff 807db0274...HEAD`): three main files.
- New `SqlQueryGate.refusal` wraps `ReadOnlySqlGuard.check` in a `Try`. A refusal becomes `SqlQueryRefusedException`, a throw becomes the thrown exception, and an accepted query becomes `None`.
- `SqlConnectorDriver.runGuarded` calls the gate before `claimSource.newUnit()` / `claimAndOpen`. The old in-Future guard line was removed. `SqlDriverSendCheck`, the session-mode re-check, still runs after connect, and the code comments say so.
- `InProcessExecutionBackend.execute` computes `refusedSqlRoot` before `loadRoots`. On a refusal it closes the hold and fails with `IllegalArgumentException(<message>)` before any `preRead` and before `hold.claim(groupClaim)`.

**Every SQL read path traced to the gate before a claim.** I grepped `ReadOnlySqlGuard.check`, `claimAndOpen`, `newRunHold`, `.claim(` and every `SqlConnectorDriver.(execute|executePooled|inferSchema|inferSchemaPooled|fetch|fetchPooled)` caller in `backend/src/main/scala`:
- **Direct reads all go through `runGuarded`, so the gate runs first:**
  - `execute`, `fetch` and both `inferSchema` overloads go through `executeRaw`.
  - `executePooled`, `inferSchemaPooled` and `fetchPooled` go through `executePooledRaw`. That method sends non-postgres to `executeRaw` and postgres to `runGuarded`.
- **Service callers** all use those driver entry points:
  - refresh and preview: `SourceRefreshPreviewOps:39,81`
  - infer: `SourceInferTestOps:17`
  - the owned infer: `SourceService:253`
  - create and config-edit fetch: `CreateSourceEnvelope:61`
  - analyze-proposal: `PipelineProposalAnalyze:284`

  The request-config entry points also guard synchronously before any read (`SourceConfigValidation:30`, `SourceInferTestOps:14,58`, `ProposalStructureOps:80`, `PipelineProposalAnalyze:271`).
- **Sample.** `loadRowsWithStats` with a null hold creates an unclaimed own unit (`EngineSourceLoadOps:36`). From there the path is `loadInUnit`, then `case s: SqlSource`, then `fetchPooled(rowsHold = own)`, then `runGuarded`. The gate runs before that unit's `claimAndOpen`.
- **Secondaries (join/union/lookup).** `EngineTreeWalkOps:206` creates an unclaimed `newRunHold`, and `secondaryLoader` then takes the same `fetchPooled` → `runGuarded` path.
- **Run roots.** Real run, dry run and step/Output preview go through `PipelineRunExecutor:274` and `PipelineRunPreview:198,279`. Backfill (`PipelineRunBackfill`) reuses the same `backend.execute` prefix walk. All of these take the group claim in `InProcessExecutionBackend.loadRoots`, which is above the driver, and site 2 covers that claim. `preRead` is never reached for a refused run.
- **Not covered, and not needed.** `RowsUnit.run` (`EnginePreReadOps:85`, REST driver) handles only non-SQL kinds. `SqlConnectionProbe` takes no claim and already guards first.

**Accepted queries keep today's behaviour.** The `None` branch of `runGuarded` calls `claimedRead`, which is the old body unchanged apart from the removed guard line. On an accepted query that line could never refuse anything the earlier check passed, because both calls run the same pure function on the same input. Site 2 has no effect on accepted roots. Controls (d) and (i) pass: an accepted query on a full pool still waits out its budget and ends busy (a `SourceReadLimitException` with `busy=true` on the run path). The existing pool and busy specs in my run (`SourceRowsRunSpec`, `SourceRowsGroupAllotmentSpec`, and the 8 HEL-2000 cases in `SqlDirectClaimRoutesSpec`, which assert 503 + Retry-After) are green.

**Status mapping is unchanged.**
- **Driver.** The refusal `Left` has the same value as today's empty-pool result, through the same `SqlFailureMessage` and `fetchPooled` `Left(e)` branch. Parity case (e) pins this.
- **Run.** Today an empty pool gives `IllegalArgumentException(<guard msg>)` from `EngineSourceLoadOps:124`; the fix gives the same class and message. (h) asserts the class exactly.
- **Routes.** Refresh and preview of a refused stored query give the same `ServiceError` on a full pool as on an empty one. tasks.md records this as 502 BadGateway, which is pre-existing and not changed here. A full pool is no longer turned into the busy 503.
- **Busy refusals.** These still return 503 (the HEL-2000 cases are green).

**Fresh green run at HEAD (mine).** From `backend/`, I ran `nice -n 19 sbt -J-Xmx3g "testOnly ...SqlGuardBeforeClaimSpec ...SqlGuardBeforeRunClaimSpec ...SqlDirectClaimRoutesSpec ...SourceRowsRunSpec ...SourceRowsGroupAllotmentSpec ..."`. Result: `Tests: succeeded 36, failed 0`, `All tests passed.`

**Red-first is genuine (I reproduced it).**
- Commit `44a53185b` contains only specs and docs; no `backend/src/main` file is in it (`git show --stat`).
- Between that commit and HEAD the spec files did not change (`2fbb76464` and `fad8344a1` stats list no test files).
- I put the two modified main files back to their base versions (`git checkout 807db0274 -- SqlConnectorDriver.scala InProcessExecutionBackend.scala`) and re-ran the three new specs. The JUnit XML (timestamps 20:49:25–20:49:42) shows:
  - `SqlGuardBeforeClaimSpec`: 6 tests, 5 failures. (a), (b) and (f) got a busy `Left`. (c) got the busy refusal (`busy=true`). (e) failed on parity. Only control (d) passed.
  - `SqlGuardBeforeRunClaimSpec`: 3 tests, 1 failure. (g) took `4002.84 ms`, not under 2000; (h) and (i) passed.
  - `SqlDirectClaimRoutesSpec`: 10 tests, 2 failures. Both HEL-2122 cases got `ServiceUnavailable("Server busy ...")`; the 8 HEL-2000 cases passed.

  This matches `red-run.txt` case for case, including the correction recorded in tasks.md that (e) was red rather than green. I restored the files with `git checkout HEAD -- <the two files>`. `git status` is now clean apart from the untracked `evaluation-1.md` and this report.

**Mutations.** I did not apply M1–M4 myself, because the skeptic does not modify code. They are consistent with the code structure:
- M1 and M2 target `runGuarded`, which (a)–(c) and (f) exercise.
- M3 is the only thing standing between a null query and a thrown NPE, which (f) catches.
- M4 is justified because `hold.claim(groupClaim)` at `InProcessExecutionBackend:65` precedes any driver call. Without site 2, (g) therefore has to wait out the group budget whatever site 1 does.

The base revert above independently proves that the specs fail on the defect.

**Doc commit `fad8344a1`, committed with `-n`.** It touches only tasks.md (6 lines). I ran `npx prettier --check` on the change dir's markdown: all files pass. `node scripts/check-openspec-hygiene.mjs` exited 0 ("openspec/ is clean"). `node scripts/check-scala-quality.mjs` exited 0; it gives only soft-budget warnings, including the pre-existing one for `SqlConnectorDriver.scala`.

**File length.** `SqlConnectorDriver.scala` went from 389 to 397 lines (398 by the quality script's count). That is under the ~400 lane cap, but only just. `InProcessExecutionBackend.scala` is 98 lines; the new specs are 109 and 96 lines; `SqlDirectClaimRoutesSpec` is 133.

### Verdict: CONFIRM

All three acceptance criteria trace to code and to tests that fail on the base code:
- AC1 (guard before any claim, on every path): site 1 plus site 2, with the per-path trace above.
- AC2 (full pool, refused query, guard message, no claim): cases (a), (b), (c), (f) and (g), each asserting `pool.waiting == 0`, unchanged `inUse` and a prompt result.
- AC3 (accepted queries unchanged, pool and busy specs green): (d), (i) and the existing pool, busy and HEL-2000 specs.

### Non-blocking notes

- **Error precedence.** A SQL root that has both a refused query and a stored out-of-range `rowCap` now reports the guard refusal, not the `withRowCap` 422. In a multi-root run, a refused SQL root also stops the file/dataset roots from being pre-read. design.md D1 states and accepts both of these; no test pins the old order.
- **Room in `SqlConnectorDriver.scala`.** At 397 lines, the next change to this file will need to split it.
- **Test coverage of the sample and secondary routes.** Neither has its own route-level test. They are covered by (c) at the `fetchPooled`-on-an-unclaimed-hold seam, which is the exact call both make. The full-route behaviour rests on the code trace above.
