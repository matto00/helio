## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed HEAD: `2fbb7646433f5403dda1b1f6b1dbfbab5ad07208` (diff base `807db0274`, resolved live with `resolve-review-base.sh`).
Commits: `44a53185b` (red specs + red-run.txt, no `src/main` change) then `2fbb76464` (fix).

### Phase 1: Spec Review — PASS

- AC1 (guard runs before any rows-pool claim): met at both claim sites. Site 1: `SqlConnectorDriver.runGuarded` calls `SqlQueryGate.refusal` before `newUnit()`/`claimAndOpen`. Site 2: `InProcessExecutionBackend.execute` computes `refusedSqlRoot` before the pre-reads and the group claim. Every driver read path (execute/executeRaw, executePooled, inferSchema*, fetch, fetchPooled) goes through `runGuarded`, so refresh, preview, infer, create/config-edit fetch, analyze-proposal, sample and secondaries are covered. Runs, dry runs, previews and backfill are covered through `InProcessExecutionBackend`.
- AC2 (a test fills the pool, sends a refused query, asserts the guard message and that no claim was taken, red on current code): met, and I reproduced the red myself (see Phase 2).
- AC3 (accepted queries keep today's claim behaviour, existing pool and busy specs stay green): met. Controls (d) and (i) pass, and the regression shard is green.
- Driver note (HEL-1964 status mapping unchanged): pinned by the full-pool vs empty-pool `ServiceError` equality on refresh and preview, and by the empty-pool parity case (h). Case (h) was green on the pre-fix code, so the site-2 failure (`IllegalArgumentException`, guard message verbatim) matches the old loader's failure exactly.
- No scope creep. The only out-of-plan change is splitting `runGuarded` into `runGuarded` + `claimedRead`, which keeps the same behaviour.
- Single guard call site for the stored-query read path (D1): `SqlQueryGate.refusal` is the only `ReadOnlySqlGuard.check` call there. The remaining calls are the request-config validators and the probe, which are out of scope and unchanged.
- Constraints C1-C7: honoured in the diff. C7: `SqlConnectorDriver.scala` is 397 lines by `wc -l` (398 by the quality script), under the ~400 cap. `InProcessExecutionBackend.scala` is 98 lines, `SqlQueryGate.scala` 24, and the new specs are 109 and 96 lines.

### Phase 2: Code Review — PASS

Gates (my own fresh runs, in WORKTREE_PATH, `nice -n 19 sbt -J-Xmx3g`):
- New specs at HEAD: `SqlGuardBeforeClaimSpec`, `SqlGuardBeforeRunClaimSpec` and `SqlDirectClaimRoutesSpec` ran 19 tests, 19 passed.
- Red reproduced independently: I put `SqlConnectorDriver.scala` and `InProcessExecutionBackend.scala` back to base `807db0274`, which is exactly the red commit's main code because `44a53185b` touches no `src/main`, and ran the same three specs. JUnit XML at 20:41: SqlGuardBeforeClaimSpec 6 tests / 5 failures ((a), (b), (c), (f) and (e), all with a busy Left or a busy refusal). SqlGuardBeforeRunClaimSpec 3 / 1 ((g): `4002.6 was not less than 2000.0`). SqlDirectClaimRoutesSpec 10 / 2 (refresh and preview: `Left(ServiceUnavailable("Server busy ..."))`). This matches `red-run.txt` line for line.
- Mutation M4, re-run by me: driver fix in place, site-2 pre-check removed (`InProcessExecutionBackend.scala` at base). Only (g) went red (`4002.63 was not less than 2000.0`), and the other 8 cases stayed green. This matches `mutations.md`. I reverted with `git checkout HEAD -- <file>`, and `git status` is clean.
- Regression shard: `ReadOnlySqlGuard*`, `SourceRows*` (connectors and engine), `SqlReadOnlyTxnSpec`, `SqlConnector*`, `SqlRowReaderSpec`, `SourceReadLimitClassificationSpec`, `SourceReadRefusalSpec`, `SourceRowsRefusalSpec`, `SourceRowsSampleBusySpec`, `SqlDirectClaim*` and `InProcessPipelineEngineConnectorsSpec`. 36 suites, 742 passed, 0 failed, 8 canceled. All 8 cancellations are env-gated heap/fairness measurement specs (`HELIO_ROWS_HEAP_EVIDENCE_PATH` unset), which is expected.
- `npm run check:scala-quality`: exit 0. `SqlConnectorDriver.scala` was already over the soft budget before this change and gets only the existing warning. Prettier on the change dir: clean.
- A full `sbt testFull` was not run. Under the lane constraints (shards under the 600 s timeout) I used the targeted shards above instead.

Review:
- Correctness: `SqlQueryGate.refusal` wraps the guard in `Try`, so a null query becomes `Left(e)` and maps to "SQL execution failed" as it did before. Removing the in-Future guard is safe: same pure function, same input. `SqlDriverSendCheck` stays after connect. In `loadRoots`, the `.transform` attaches only to the `else` expression, so the explicit `hold.close()` in the refused branch is needed. `RowsHold.close` is idempotent in any case (`SourceRowsPool.scala:182-192`).
- Tests are meaningful: structural observables (`waiting == 0`, `inUse` unchanged, `heldBytes == 0`), exact messages, an explicit exception class for (g), and parity and control cases. The mutations show each site is load-bearing.
- No dead code, no FQNs, no over-engineering. The comments carry the "why" with a HEL prefix, as CONTRIBUTING.md allows.
- Executor-reported constraint slips (one `sed -i`, some output redirects): no effect on the result. I reviewed the full diff and every hunk is intended. The red evidence and a mutation were reproduced from scratch by my own runs, not from the executor's captured output.
- Evaluator's own slip, disclosed: my M4 mutation run piped sbt output through `grep` (lane constraint C2: no pipes on test runs). The pipe only filtered the display. Pass/fail came from the same sbt summary line ("Tests: succeeded 8, failed 1"), so the evidence is not affected.

### Phase 3: UI Review — N/A

Backend-only change. No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or `openspec/specs/**` file changed (the spec delta lives under `openspec/changes/`).

### Overall: PASS

### Change Requests

(none)

### Non-blocking Suggestions

- `tasks.md` 1.1 and 1.4 say "Record in this file what was found" and "Record the observed status here", but no findings are recorded. Add the observed refresh/preview `ServiceError` for a guard-refused stored query (both pool states) and the seam notes, so the tasks match their wording.
- `design.md` D3 says (e) passes on current code. It was red, as `red-run.txt` explains (the same defect). Reword D3 to match the red evidence.
- `InProcessExecutionBackend.scala:62-63`: `refusedSqlRoot.isDefined` followed by `.get` would read better as a `match` / `fold`.
