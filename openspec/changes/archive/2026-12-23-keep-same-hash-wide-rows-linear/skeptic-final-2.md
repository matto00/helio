## Skeptic Report — final gate (round 2, skeptic-final-2.md)

Reviewed HEAD 5810bf8f57c0607e9dccfbe2093347da77ebdf91 against the base resolved live by `resolve-review-base.sh`: cb5ad311503ffcb6d87c70278e95d960a504fad0 (origin/main, exit 0).
My raw logs (persisted, `EV` = `/home/matt/Development/helio/.concertino/runs/HEL-2234/evidence/.concertino/scratch/HEL-2234/skeptic-final-2/`):
- `EV/run1.txt`: all 7 new or changed specs, normal affinity. 51 succeeded, 0 failed.
- `EV/taskset-run1.txt` and `EV/taskset-run2.txt`: WideRowRunSameHashSpec, WideRowConsumersSameHashSpec and RowColumnOrderSameHashSpec under `taskset -c 0-3`, with the other lanes running on the desktop. 17 succeeded, 0 failed, each run.
- `EV/lint.txt`: `npm run lint`.

### What I verified (with evidence)

**Round-1 change requests (skeptic-final-1) are addressed**
- `git diff 145760bdb..HEAD -- backend/` touches only test files: WideRowConsumersSameHashSpec, WideRowRunSameHashSpec, RequestCpu, plus one comment in WideRowByteIdentitySpec. No production change since round 1.
- CR2: P1, P2, P3, P5, P6 and P7 now warm up on `same.take(2000)`, the crowded branch, instead of `plain.take(2000)`.
- CR1, R2: warms up with a full-size same-hash run and read.
- CR1, control: has its own plain warm-up run and read.
- CR1, R1: warms up both a same-hash run and an ordinary run. R1 now asserts with `RequestCpu.excessBelowHashedMap`, at the unchanged default allowance of 0.8.
- The executor did what CR1 asked when the worst ratio stayed above 0.6. It recorded cycle 4's worst of 0.65 in measurements.md and did not widen the allowance. It then changed the measure instead, which is the lower-variance option measurements.md itself names.

**The new R1 measure is sound, robust, and can still go red**
- **What it measures.** I read the helper at `RequestCpu.scala` (+28 lines). It runs three triples, each in this order: the hashed-map baseline, the ordinary twin, then the same-hash request. It asserts that min(request) - min(twin) <= 0.8 x min(baseline).
  - The twin is `pivotPipeline(plain)`: the same CSV read, pivot and snapshot write over 16,000 ordinary values. Subtracting it removes only the run's fixed cost, so the quadratic part is what remains measured.
  - A failure of either `runSucceeds` is rethrown after the figures print, so a broken run cannot pass as cheap.
  - Every `MEASURED` triple is printed.
- **My runs.**

  | Run | R1 excess ratio |
  | -- | -- |
  | Normal affinity | 0.07 |
  | taskset 1 | 0.27 |
  | taskset 2 | -0.02 |

  - My taskset 1 figure of 0.27 is higher than any of the executor's five recorded runs, whose worst was 0.08 (so measurements.md's "worst green 0.08" is not the true worst). Its triples (`EV/taskset-run1.txt`) were noisy: the twin ran at 490, 540 and 320 ms, and the request at 460, 610 and 500 ms. That is load from the other lanes.
  - Even so, 0.27 is about 3x below the allowance. The old whole-run measure had 14% headroom at worst (0.69 against 0.8). This is a real gain in robustness, not a re-wording.
- **Can it go red.** `mut-excess-revert-pivot.txt` is whole runner output:
  - It contains `excess ratio 1.18 (850 - 190 = 660 ms, hashed map 560 ms)` and the R1 test `*** FAILED ***`.
  - `mut-excess-revert-schema.txt` shows 2.74, also FAILED.
  - The pivot revert at 1.18 is about 1.5x the allowance. Both the excess and the baseline scale with machine speed, so the separation should hold on CI.
  - The doc fix 5810bf8f5 (the two ratios had been swapped) now matches these raw lines.
- **R1's scope is unchanged.** It covers the run path as a whole. Each site is still covered on its own by P1-P7 and G1, and each of those has its own red mutation (`mut-revert-*`, `mut-warm-revert-insight`, `mut-revert-g1-site`). So R1's 0.8 allowance does not have to catch a single-site regression of about 1 baseline alone.
- **The other probes have wide margins in my three runs.**

  | Probe | Ratio (my runs) | Allowance |
  | -- | -- | -- |
  | P1 | 0.04-0.06 | 0.25 |
  | P2, P3, P7 | 0.00 | 0.25 |
  | P4 | 0.02-0.04 | 0.25 |
  | P5 | 0.06 | 0.25 |
  | P6 | 0.10-0.14 | 0.25 |
  | R2 | 0.11-0.13 | 0.5 |
  | Every ordinary control | 0.00-0.24 | 0.8 |

- **No fixed millisecond wall.** Every CPU assertion is a ratio against a hashed-map baseline measured in the same run, as in HEL-2248.

**Acceptance criteria, traced cold in the production diff (`git diff cb5ad3115...HEAD -- backend/src/main`, 16 files)**
- **AC1: each ticket path is linear.**
  - PivotStep uses `LinkedNameMap.from(index ++ valueColumns)` only when `SourceReadLimits.tooManySameHash(valueColumn names)` holds. Otherwise it keeps the same `HashMap.from` / `indexMap ++` as before.
  - `JsonTextLength.ofRow` is now a fold that builds nothing.
  - The six write conversions use `rowToJsMap` = `row.transform`. That is linear on a `HashMap`, on `Map1`..`Map4`, and on `LinkedNameMap` (whose factory builder is one pass).
  - `RowColumnOrder.orderWith` builds a `LinkedNameMap` with the same insertion order as the `VectorMap` it replaces.
  - `OutputSummaryReducer.groupAndAggregate` groups in a `java.util.HashMap` holding `ArrayBuffer`s, filled in row order.
  - Extra sites are fixed too: InsightContextBuilder, SampleRowJson, HistoryBaseline, DataSourceWriteBackOps:140, the nested-map case and `SchemaInferenceEngine.inferShallowFromJsObjects`.
  - The before and after medians of 3 at 16,000 names are in measurements.md. Red on main is in commit 9d923b9e6, which has tests only and comes before implementation commit 681d0cbc0.
- **AC2: ordinary output is byte-identical.**
  - `transform` keeps the order `map` gave on a `HashMap` and on `Map1`..`Map4`.
  - The `SchemaInferenceEngine` result is still sorted by key. Its `JsNull` and widen branches are unchanged apart from the map type, so the change preserves behaviour.
  - WideRowByteIdentitySpec passed in my `run1.txt`. The `mut-order-*` runs show each order mutation turning a byte-identity test red.
- **AC3: no refusal or limit.** I grepped the added production lines for `throw`, `refus`, `fail(`, `limit` and `require(`. The only hits are the two `tooManySameHash` uses (PivotStep and InsightContextBuilder), and each is a branch switch only.
- **Crowded-pivot field order.** The order changes only above 8 distinct same-hash value-column names (`tooManySameHash`). That exception is recorded as the MODIFIED delta in `specs/pipeline-value-keyed-steps/spec.md`, including the "A crowded pivot row" scenario. ValueKeyedDifferentialSpec is green in `run1.txt`.

**Hooks and the `-n` claim**
- `EV/lint.txt`: `npm run lint` exits 1. All 9 files with errors are under `scripts/concertino/`; I filtered for that path and 0 files remain. No JS or TS file is in the diff.
- `npm run check:scala-quality` and `npm run check:openspec` both exit 0.
- Every commit message in `cb5ad3115..HEAD` discloses `-n` and the reason: CON-313 is not synced.

**Scope list (measurements.md 1.1)** Each out-of-scope entry has a reason that holds: steps chained after pivot, the source side (sources refuse more than 8 names per hash), code that is not an engine row, or per-name lookups on the row type.

**UI:** there is no frontend file in the diff, so step 4 does not apply.

**CON-160 gate-defect check:** no report in this change discloses unsound evidence mtimes. Nothing here rests on mtime ordering: red-before-green rests on commit order (9d923b9e6 before 681d0cbc0).

### Verdict: CONFIRM

### Non-blocking notes
- **measurements.md, cycle 5.** It says the worst green R1 excess is 0.08. Under real desktop load I measured 0.27 (`EV/taskset-run1.txt`). That still leaves about 3x headroom. If CI ever flakes, the evaluator's suggestion is worth trying: alternate the twin/request order inside each triple. Do not tighten the allowance to 0.4 without more noisy-run data, because 0.27 against 0.4 is thin.
- **Untracked files.** `evaluation-4.md` and `evaluation-5.md` are untracked in the worktree. The orchestrator may want them committed next to the earlier reports.
- **Carried from round 1, for the PR body.** Name `DataSourceWriteBackOps:141` (`inferredByName ... .toMap`) as out of scope. Also note that `LinkedNameMap.updated` is O(n), so a later step that adds columns one at a time to a crowded row stays quadratic.
