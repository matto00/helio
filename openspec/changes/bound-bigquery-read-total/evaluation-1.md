## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed: `8988871f0942bbaa93b02b7444076f3bf01ecfcd` against base `b0e998b594f6868d9edc98e5ec956bab6333ff71` (resolved live from `origin/main`).

Summary: I found no defect in the production code. The FAIL is about proof: one task was reworded and ticked instead of done, one test does not check
what its title says, and four stated guards survive being removed. Every change request is a test change.

### Phase 1: Spec Review — FAIL

- All four acceptance criteria are met in code and by tests that fail on the old code (`evidence/red-run.txt`: 4 of 4 red, for the right reasons).
- Issue 1: task 3.5 was changed in the same commit that ticked it. It required `422` on preview, refresh and infer, `503` when busy, and `fetchError` on
  create. The text "`fetchError` on create is not re-tested here" was added, and only `SourceReadRefusal.connectorFailure` is asserted. No test drives
  the total limit through `SourceService`. The behaviour reads as correct (`SourceBigQueryOps` maps preview, refresh and infer; `CreateSourceEnvelope`
  forwards the text), but the delta spec states it as a SHALL. Preview uses `namedConnectorFailure`, not the function the test asserts, so the ticked
  note's "the one mapping every route uses" is also not accurate.
- Issue 2: task 3.6 and constraint C3 require that `rootClaim` equals the driver's claim. The test compares `rootClaim` with the helper only and never
  looks at the driver. See mutation `claim` below.
- Scope: no creep. The two busy-message changes are in the design and all copies were updated. No schema or API shape change.
- Constraints: C1, C3 (code), C4 and C5 hold. C2 ("every guard has a recorded mutation") does not, see Phase 2.

### Phase 2: Code Review — FAIL

**Gates, run by me** (`testSelected`, so executed and not replayed from the sbt cache; log timestamps confirm it):

| Shard                                       | Suites | Passed | Failed |
| ------------------------------------------- | ------ | ------ | ------ |
| domain                                      | 272    | 4794   | 0      |
| services: pipelines, sources, root specs    | 200    | 1617   | 0      |
| services: rest, plus eval/logging/spark/etc | 217    | 2359   | 0      |
| infrastructure                              | 162    | 1358   | 0      |
| api: pipelines and sources routes           | 140    | 1470   | 0      |
| api: other routes                           | 180    | 1473   | 0      |
| api: root, http, protocols                  | 84     | 966    | 0      |

1255 suites, 14,037 passed, 0 failed; the total equals the executor's five shards. `check:repo-integrity`, `format:check`, `check:spec-structure`,
`check:openspec`, `check:scala-quality` and `check:schemas` pass.

**Skipped hooks (CON-185):** disclosed in all three commits. The claim is true: root `eslint .` reports 24 errors in 9 files, all under the gitignored
`scripts/concertino/`.

**Accounting, read end to end:**

- Estimate, budget check and charge come before the row is built, per row, under the lock. The schema is counted before the same-hash check.
- Release holds on success, total limit, busy pool, later API error, oversize page, dense page and deadline. `RowsUnit.run` settles and closes on every
  completion, and `held.close()` and `reads.finish()` run in the step that answers.
- The estimator's branches mirror `BigQueryTypes.natural`. I found no input shape it prices below the built row.
- Ordinary multi-page reads keep rows, order, truncation and page count in both modes.

**The six recorded mutations** each fail a test for the intended reason. The files hold runner output only, so the mutated line is not on record.

**My own mutations** (BigQuery specs, 85 tests, each restored afterwards):

| Mutation                                                             | Result                |
| -------------------------------------------------------------------- | --------------------- |
| `ended` check removed in `send`                                      | red, 2 tests          |
| `reads.finish()` removed                                             | red, 8 tests          |
| `poll`: 2 s poll back to the whole remaining time                    | **survives, 85 pass** |
| `wait10`: 10 s cap on slot and pool waits removed                    | **survives, 85 pass** |
| `claim`: driver claims `maxRows` instead of `maxRows + 1`            | **survives, 85 pass** |
| `order`: charge before the budget check (busy beats the total limit) | **survives, 85 pass** |
| `closeadd`: `BigQueryHeldRows.close()` no longer refuses later adds  | **survives, 85 pass** |
| `keep` not inside `reads.extracting`                                 | **survives, 85 pass** |
| `held.hasSchema` short cut removed                                   | survives, harmless (`useSchema` is a no-op the second time) |

`closeadd` and `extracting` cover each other at the deadline, so one direct test of `BigQueryHeldRows` is enough for that pair.

**The `heldCreated` seam:** acceptable. It is a `private[connectors]` no-op, documented, in the style of the existing `tokenTransport` seam, and it is
what makes the "rows dropped at the deadline" test possible.

### Phase 3: UI Review — N/A

No file in the diff matches a UI trigger (the openspec files are in the change directory, not `openspec/specs/`). No servers were started.

### Overall: FAIL

### Change Requests

1. **Do task 3.5 as written.** In `backend/src/test/scala/com/helio/services/sources/BigQuerySourceServiceSpec.scala`, beside the existing "answer a 422 on
   preview and refresh, and a fetchError on create, for ... nine column names" test, add the same for the total limit, with a service on a driver with a
   small `readBudgetBytes`: `preview` gives `UnprocessableEntity` naming the source, `refresh` and `inferBigQuery` give `UnprocessableEntity` with
   `BigQueryTotalMessage`, and `createBigQuery` gives a `fetchError` equal to `BigQueryTotalMessage`. Add one busy case (a small injected `rowsPool`)
   giving `ServiceUnavailable`. Then restore the original wording of task 3.5 in `tasks.md`.
2. **Make the claim test observe the driver.** `BigQueryReadReleaseSpec`, "claim for the group exactly what the driver claims for itself": record
   `pools.rows.inUse` when the first request arrives (nothing is charged yet) for a `fetchInUnit` at the same cap, and compare it with
   `engine.rootClaim(source, None)`. It must fail when `BigQueryConnectorDriver.fetchInUnit` claims `maxRows`.
3. **Test the 10 s wait cap** (a SHALL in the delta spec). `BigQueryConnectorDriver.requestPools` can lose its `.min(...)` with every test green. Assert that
   with `defaultReadPools.acquireTimeout = 30.seconds` the wait the driver uses is `SourceRowsRequestWaitSeconds`, for example through a
   `private[connectors]` view of `requestPools`, so the test does not wait 10 s.
4. **Test the 2 s server-side poll** (design D5, connectors README). Assert `timeoutMs` is at most 2000 in the `jobs.query` body and in the
   `getQueryResults` query string of an incomplete answer.
5. **Add a small direct spec for `BigQueryHeldRows`:** (a) after `close()`, `add` and `useSchema` return `Left`, `size` is 0 and the account is not charged
   further; (b) when a row passes both the budget and the pool, the answer is `BigQueryTotalMessage`, not the busy message (design D3).
6. **Record the mutations for items 2 to 5** in `evidence/` as constraint C2 asks, and list in `measurements.md` or a short index the exact line changed for
   each mutation, including the existing six.

### Non-blocking Suggestions

- `BigQueryReadHeapSpec` asserts GC-based readings on every CI run. `DefaultReadHeapSpec` keeps such assertions behind `HELIO_MEASURE=1` "so a slow CI runner
  cannot block a merge". The readings were stable in all my runs, but the smallest shape has only 0.047 MB of margin and a negative reading would fail it.
  Gating the ratio assertions the same way is advised; the property test stays the CI guard.
- `connectors/README.md:80` links `openspec/changes/bound-bigquery-read-total/measurements.md`. That path moves when the change is archived, so update it in
  the archive commit.
- `BigQueryReader.send`: the `else` and its `{` are on separate lines; join them. `ScalarSlack` is also used as the minimum timestamp length; a named
  constant would be clearer.
- Process note: the executor's `shard4.log` shows 1087 s, over the 600 s limit the constraints set for one test run. Split the api shard next time (mine
  ran in 435 s, 504 s and 137 s).
