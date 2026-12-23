## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD 145760bdb0dd5977134e4e4de4099448360fc886 against the base resolved live, cb5ad311503ffcb6d87c70278e95d960a504fad0 (origin/main).
My raw logs (persisted):
- `EV/run1.txt`: 7 specs, normal affinity
- `EV/taskset4-run{1,2,3}.txt`: R1/R2 spec plus the unit-probe spec, pinned to 4 CPUs with `taskset -c 0-3` to approximate a 4-vCPU CI runner

where `EV` = `/home/matt/Development/helio/.concertino/runs/HEL-2234/evidence/.concertino/scratch/HEL-2234/skeptic-final/`.

### What I verified (with evidence)

**The production change is correct and does what the ticket asks**
- I read every production hunk of `git diff cb5ad3115...HEAD -- backend/src/main`. That is 16 files, including the new `LinkedNameMap`.
- **AC1, linear at 16,000 same-hash names.** Each ticket path traces to a change:
  - PivotStep: uses `LinkedNameMap` only when the value-column names are crowded.
  - `JsonTextLength.ofRow`: a fold that builds nothing.
  - The six write conversions: now go through `rowToJsMap`, which is `row.transform`.
  - `RowColumnOrder.orderWith`: builds a `LinkedNameMap` instead of a `VectorMap`.
  - `OutputSummaryReducer.groupAndAggregate`: groups in a `java.util.HashMap` that holds `ArrayBuffer`s.
  - Extra sites (InsightContextBuilder, SampleRowJson, HistoryBaseline, DataSourceWriteBackOps:140, the nested map, SchemaInferenceEngine) get the same treatment.
- **Red on main is real.** It is committed in 9d923b9e6, which contains only tests and openspec files, before the implementation commit 681d0cbc0. In `red-run-unit.txt` (17 failed) and `red-run-routes.txt` (2 failed), every probe is over its allowance at ratios 1.00 to 7.88, and every ordinary control is at 0.00 to 0.25.
- **Green now.** My own `run1.txt` passed all 51 tests across the 7 specs (lane DB helio_hel2234). Every probe was under its allowance.
- **AC2, byte-identity on ordinary data.**
  - `transform` on `HashMap` and on `Map1`..`Map4` keeps the order that `row.map` gave.
  - I searched domain, steps, services and persistence/sources: no engine row is a `SortedMap`, `ListMap` or `VectorMap`. `jsRowToRow` ends in `.toMap`. So the design's caveat about `transform` on a `SortedMap` has no live trigger.
  - `WideRowByteIdentitySpec` compares against verbatim copies of the old code using `compactPrint` text and `toSeq`, at widths 1, 4, 5 and 40. The pivot case includes an empty-index fixture.
  - The 7 order mutations each turn red: see the `mut-order-*.txt` files, whose failing test names I checked.
- **AC3, no refusal or limit.** Grepping the added production lines for `throw`, `refus`, `fail(` and `limit` finds only `SourceReadLimits.tooManySameHash` used as a branch switch (PivotStep, InsightContextBuilder). Nothing is refused.
- **Crowded-pivot exception.**
  - It applies only when `tooManySameHash` holds for the value-column names. That function counts distinct names, with a threshold of more than 8.
  - It is recorded in the MODIFIED delta `specs/pipeline-value-keyed-steps/spec.md`.
  - `ValueKeyedDifferentialSpec` checks crowded rows by Map equality, the `LinkedNameMap` class and the key sequence `(index ++ names).distinct`. Every other row is still checked by exact text. A guard checks that at least one crowded row is generated.
  - The budget is still charged once per name, in the same order.
- **SchemaInferenceEngine.inferShallowFromJsObjects preserves behaviour.** By reading the code:
  - The `JsNull` branch still inserts or keeps the existing accumulator, and the other branch widens the same way.
  - The result is still sorted by key, so the order of the map cannot show.
  - `mut-revert-schema.txt` shows R1 red (3.07) when this file is reverted, so it really is on the run path.
- **R1/R2 at service level.** This is the design's allowed fallback, and the reason is stated in the spec and in design.md. Each timed call asserts success, `rowCount 1` and that the run was not blocked, inside the timed block.
- **Per-site guard G1 (C2).** `RowConversionSitesGuardSpec` names a count per file. `mut-revert-g1-site.txt` shows only the reverted site's case going red.
- **Mutations.** Each revert turns exactly its own probe red: I checked the failing test names in the 9 `mut-revert-*.txt` files.
- **Hooks and the `-n` claim.**
  - `npm run lint` fails with 34 errors, all in 9 files under `scripts/concertino/`. No JS or TS file is in the diff.
  - `check:scala-quality`, `check:openspec`, `check:spec-structure` and `format:check` all exit 0.
  - Every commit message discloses `-n`.
- **The scope cut is honest.** Every path the ticket names is covered. Each out-of-scope hit in measurements.md 1.1 has a reason. All but one are steps chained after pivot, the source side (sources refuse more than 8 per hash), or code that is not an engine row. The exception is in the non-blocking notes.

**The CPU probes: the timing risk is real for R1**

`belowHashedMap` asserts on the minimum of three timed runs. R1 warms up with a pipeline of plain names, so its warm-up never takes the crowded branch. That branch is the `LinkedNameMap` / tree-bin `compareTo` path in PivotStep, ofRow, rowToJsMap and SchemaInference.

My R1 per-run CPU (same-hash run, ms), against the baseline minimum:

| Log | Run 1 | Run 2 | Run 3 | Min / baseline | Ratio |
| -- | -- | -- | -- | -- | -- |
| run1 | 1190 | 600 | 350 | 350 / 600 | 0.58 |
| taskset4-run1 | 810 | 430 | 260 | 260 / 470 | 0.55 |
| taskset4-run2 | 940 | 490 | 330 | 330 / 480 | **0.69** |
| taskset4-run3 | 900 | 460 | 270 | 270 / 550 | 0.49 |

The allowance is 0.8, so the worst case left only 14% headroom. Two things make this a CI risk:
- The cost is still falling steeply at run 3, so the minimum always comes from the last, barely warmed run. Run 2 alone would have been red in taskset4-run2 (490 against 0.8 × 480 = 384).
- The JIT's compiler threads count as process CPU, and they finish later in wall time on a 4-vCPU CI runner with two test groups running at once. That pushes CPU into runs 2 and 3 in exactly the direction that fails.

For comparison, the evaluator observed 0.47–0.57 and its control at up to 0.53. The HEL-2248 route probes this follows sit at 0.07–0.24, because their warm-up exercises the same code. This test ships on main for every later PR, and HEL-2248 exists because a CPU assertion flaked on CI. A predictable flake here is a defect to fix before merge, not a note.

P6 and P1 show the same pattern at lower stakes:
- P6: run 1 was 180–250 ms against an allowance of about 120–130 ms, then 120 and 50.
- P1: run 1 was 140–160 ms against about 125 ms, then 50–70 and 20–30.

Both currently depend on runs 2 and 3 for the same reason (no crowded warm-up). The worst P6 ratio seen anywhere is 0.19 against 0.25.

There is no UI change, so step 4 does not apply: no frontend file is in the diff.

### Verdict: REFUTE

This is one narrow, test-only round. The production change is sound and I would ship it as is.

### Change Requests

1. **`backend/src/test/scala/com/helio/services/pipelines/WideRowRunSameHashSpec.scala`, R1 (lines 43-49) and R2 (lines 51-58): warm up the crowded branch before timing.**
   - Before `belowHashedMap`, run one full warm-up on a same-hash pipeline (a separate `pivotPipeline(same)` run, plus a `readSucceeds` on it for R2). Keep the existing plain warm-up if you like.
   - Give the ordinary-values control (lines 60-64) its own plain warm-up run. Today it relies on the earlier tests in the file having run first.
   - Do not change any allowance.
   - Acceptance:
     - Record 5 consecutive runs of the spec, saved whole by `> file 2>&1`, at least 3 of them under `taskset -c 0-3`.
     - Put the per-run and worst ratios for R1, R2 and the control in measurements.md.
     - Re-run one revert mutation with the new warm-up (`mut-revert-schema` or `mut-revert-pivot` against `WideRowRunSameHashSpec`) and show R1 still red. This proves the warm-up masks nothing.
   - If the worst R1 ratio is still above about 0.6 after this change, say so in measurements.md and raise it. Do not widen the allowance.
2. **`backend/src/test/scala/com/helio/domain/engine/WideRowConsumersSameHashSpec.scala`, P1 (line 35), P2, P3, P5, P6 (line 92) and P7: warm up with crowded inputs at the warm-up size.**
   - For example, `PivotStep(longRows(same.take(2000)), config)` and `insightPack(same.take(2000))`, instead of or in addition to `plain.take(2000)`. At 2,000 names this costs a few tens of ms even on main's quadratic code.
   - The first timed run then no longer carries the crowded branch's JIT.
   - Acceptance: one green run of the spec saved whole, plus `mut-revert-pivot` and `mut-revert-insight` re-run red with the new warm-ups.

### Non-blocking notes

- **`DataSourceWriteBackOps.scala:141`.** `inferredByName = ....toMap` still builds one immutable `HashMap` of up to 16,000 same-hash names when a crowded pivot is written back to a source. That costs about one baseline, and it is in a file this PR already touches.
  - It is listed out of scope in measurements.md 1.1 and is not one of the ticket's named paths, so this is acceptable.
  - The PR body should name it, as evaluation-3 also asks. A `java.util.HashMap` there would be a one-line fix if the executor wants to fold it into the round above.
- **Insight byte-identity test (`WideRowByteIdentitySpec`, lines 56-63).** The assertion `data.fields.toSeq shouldBe data.fields.toSeq.toMap.toSeq` cannot catch a reorder at widths 1 and 4, because `Map1`..`Map4` keep any insertion order. Only widths 5 and 40 make it bite, which `mut-order-insight.txt` confirms.
  - The ordinary-path code there (`cells.toMap`) is unchanged, so the risk is low.
  - A stronger version would compare against `positions.order(row.fields)...toMap` computed from the old code.
- **`LinkedNameMap.updated` is O(n).** A later step that adds columns one at a time to a crowded row stays quadratic. This is documented as out of scope (row type); the PR should name it.
- **Gate-defect check (CON-160).** No report in this change discloses unsound evidence mtimes, and nothing here rests on mtime ordering. Red-before-green is shown by commit order (9d923b9e6 before 681d0cbc0), not by file times.
