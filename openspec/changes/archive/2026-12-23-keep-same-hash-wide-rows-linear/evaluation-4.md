## Evaluation Report — Cycle 3 follow-up (evaluation-4.md)

Reviewed HEAD 29eb747d1cf0392ecf5858f1ca9ad5fce490213d against the live-resolved base cb5ad311503ffcb6d87c70278e95d960a504fad0 (origin/main).
Two commits are new since evaluation-3: 04c011c4e and 29eb747d1. Neither touches production code:
`git diff 145760bdb..HEAD -- backend/src/main backend/project backend/build.sbt` is empty. My logs are in the main checkout under
`.concertino/scratch/HEL-2234/eval1/`, in files named `c4-*`.

Fresh runs by this evaluator:

- **`WideRowRunSameHashSpec`, 3 separate runs (`c4-run1..3.log`).** 3 of 3 passed, each with 3 tests and 0 failed. R1's excess ratios were
  0.05, 0.02 and 0.02 against an allowance of 0.8. R2 was 0.10, 0.09 and 0.11 against 0.5. The R1 control was 0.30, 0.25 and 0.21 against 0.8.
- **`WideRowConsumersSameHashSpec` + `WideRowByteIdentitySpec` + `RowColumnOrderSameHashSpec` (`c4-units.log`).** 20 tests, 0 failed.
  The probe ratios were P1 0.06, P2 0.00, P3 0.00, P4 0.02, P5 0.04, P6 0.12 and P7 0.00, all against an allowance of 0.25. The project-path
  lines in every run name this worktree.
- **Hooks.** check:openspec, check:scala-quality, check:test-temp-dir-hygiene and format:check all exit 0. Both commit messages say they
  were committed with `-n`, for the same reason as before (lint errors only in the gitignored generated `scripts/concertino/` files).

### Phase 1: Spec Review — FAIL

Issues:

1. **`measurements.md` swaps the two excess-mutation results**, at line 97 and again at lines 109-110. It says
   "`mut-excess-revert-schema.txt` excess ratio 1.18 (850 - 190 = 660 ms), `mut-excess-revert-pivot.txt` excess ratio 2.74 (1800 - 240 = 1560 ms)"
   and "the schema revert, the smallest regression, measures 1.18". The raw files say the opposite:
   - `mut-excess-revert-schema.txt`: `excess ratio 2.74 (request 1800 ms - ordinary twin 240 ms = 1560 ms ...)`.
   - `mut-excess-revert-pivot.txt`: `excess ratio 1.18 (request 850 ms - ordinary twin 190 ms = 660 ms ...)`.

   The files' own names are the ones to trust, because their figures match the earlier, independently named runs:
   - `mut-warm-revert-schema.txt`: R1 at 2080-2450 ms.
   - `mut-warm-revert-pivot.txt`: R1 at 1030-1380 ms, and P1 also fails in that run, which only a pivot revert causes.
   - `mut-revert-schema.txt` (cycle 1): 1750-2620 ms.

   So the smallest regression R1 is shown to catch is the **pivot** revert, at 1.18. The schema revert measures 2.74. The orchestrator's
   brief repeated the swapped mapping, so I am correcting it here rather than confirming it. The size of the margin stands: the smallest red
   mutation is still 1.18 against 0.8. Only the attribution is wrong.
2. **`mutations.md` was not updated for the cycle-4 and cycle-5 mutation runs.** These are `mut-warm-revert-{schema,pivot,insight}.txt` and
   `mut-excess-revert-{schema,pivot}.txt`. They appear only in `measurements.md`, but task 3.4 says mutations are "summarised in
   mutations.md", and `mutations.md` still lists R1 as `belowHashedMap` with `mut-revert-schema.txt` as its red run.

Everything else from evaluations 1-3 still holds: the ticket's ACs, the owner ruling, constraints C1 and C2, and the specs. design.md
records the as-built R1 method at line 101.

### Phase 2: Code Review — PASS

Issues: none blocking.

**`RequestCpu.excessBelowHashedMap` is sound** (`RequestCpu.scala`, about lines 64-90; the file is 100 lines).
- **It cannot pass by failing cheaply.** Both `twin` and `request` are `runSucceeds(...)`. Inside the timed block, that asserts `Right`,
  `rowCount 1` and `blocked false`, and it `fail`s on `Left`. `excessBelowHashedMap` captures a failure from either the twin or the request,
  prints the figures, and rethrows the failure before the ratio check. So a refused or short-circuited run can never pass as cheap, and the
  same holds for a failed twin.
- **It cannot pass by making the twin slower.** Slowing only the ordinary path would shrink the measured excess. But the separate ordinary
  control is still asserted with `belowHashedMap` at 0.8 of the baseline, and it measures 0.21-0.38, so the twin cannot grow without bound.
  And a slowdown that hits both paths cancels in the subtraction and leaves the same-hash excess in view.
- **Ordinary-path regressions are no more hidden than before.** The excess method deliberately ignores ordinary-path cost. Ordinary-path
  cost is bounded by the R1 control, as before, and ordinary-path correctness by the byte-identity and differential specs.
- **One real loosening.** R1 used to bound the whole run at 0.8 of the baseline. With an ordinary cost of about 0.26, that effectively
  allowed about 0.54 of excess. It now allows 0.8 of excess. `SchemaInferenceEngine.inferShallowFromJsObjects` has no unit probe; only R1
  covers it. A partial regression there of roughly 0.55-0.8 of the baseline would now pass R1. The full revert measures 2.74, so it is
  caught. This is not blocking, because the skeptic asked that no allowance change; see the suggestions.
- **Order inside each triple.** Each triple runs baseline, then twin, then request. In my runs the twin cost 220-240 ms, against 120-170 ms
  for the standalone control. That is consistent with the twin absorbing GC from the baseline map built just before it. The bias makes the
  twin look slower, so it lowers the measured excess by about 0.1-0.15 of the baseline. That is well inside the gap between the 0.8
  allowance and the smallest red mutation, 1.18. Noted as a suggestion.

**Warm-ups (04c011c4e).** P1, P2, P3, P5, P6 and P7 now warm up on `same.take(2000)`. R2 warms up with a same-hash run and read. The control
has its own plain warm-up. No allowance changed. The re-run mutations go red with the new warm-ups (`mut-warm-revert-insight.txt` P6,
`mut-warm-revert-pivot.txt` P1 and R1, `mut-warm-revert-schema.txt` R1), so the warm-ups mask nothing.

**The evidence files are runner output.** All 10 green runs (`warm-run-*`, `excess-run-*`) and all 5 mutation runs are whole sbt output.
Each has the banner, the project-path lines naming this worktree, `MEASURED` triples and the ScalaTest or sbt totals. Their mtimes are in
run order (11:01-11:11), but nothing here depends on mtime: the attribution in Phase 1 issue 1 rests on the measured figures.

**Some of these runs show no compile line.** For example, `mut-excess-revert-pivot.txt` and `excess-run-1.txt`. That is consistent with
sbt 2's disk cache ("cache 93%, 27 disk cache hits"): the same set of reverted or restored sources had been compiled earlier in the cycle. I
inferred this from the cache-hit lines and did not re-check it.

**Sizes.** `RequestCpu.scala` is 100 lines and `WideRowRunSameHashSpec.scala` is 66.

### Phase 3: UI Review — N/A

This round changes only tests and openspec files.

### Overall: FAIL

### Change Requests

1. In `openspec/changes/keep-same-hash-wide-rows-linear/measurements.md`, fix the swap at line 97 so that `mut-excess-revert-pivot.txt` reads
   excess ratio 1.18 (850 - 190 = 660 ms) and `mut-excess-revert-schema.txt` reads excess ratio 2.74 (1800 - 240 = 1560 ms). Fix lines 109-110
   to say "the pivot revert, the smallest regression, measures 1.18". Correct the same mapping wherever the executor reported it: the hand-back
   to the orchestrator, and the PR body if one has been drafted.
2. In `mutations.md`, add rows for the five cycle-4 and cycle-5 runs (`mut-warm-revert-{schema,pivot,insight}.txt` and
   `mut-excess-revert-{schema,pivot}.txt`), each with its figures, and state that R1 now asserts through `excessBelowHashedMap`.

Both are documentation-only, with no code and no new runs.

### Critical Path (final cycle)

- The only thing between this head and a pass is the correction of the two evidence documents above. That is one narrow,
  no-behaviour-change round, which the driver's small-extra-round rule covers.
- The production code has not changed since evaluation-1 apart from the merge, and it has been green on every run since cycle 2.
- **Recommendation for the human:** approve the one doc-fix round. Then gate the head with a quick re-check that measurements.md and
  mutations.md match the raw files. No new test run is needed for that.

### Non-blocking Suggestions

- The smallest red mutation is 1.18 and the worst green run is 0.08. Tightening R1's excess allowance to about 0.4 would restore the
  sensitivity the old whole-run bound had, and it would cover `SchemaInferenceEngine`, which has no unit probe. That is a new skeptic-visible
  allowance change, so only make it if the skeptic agrees.
- Alternate the order within each triple (request before twin on even runs), or build the baseline after the pair, so GC from the baseline
  map is not charged to the twin alone.
- Carried from earlier cycles: name `DataSourceWriteBackOps:141` as out of scope in the PR.
