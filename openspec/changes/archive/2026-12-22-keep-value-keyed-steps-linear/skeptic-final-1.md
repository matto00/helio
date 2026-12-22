## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `83da4bcfd92acb6773182fe4179c50c50532eb48` against the live base `8f571f2f19cf5dfc1eec15ca76f9208d272f84fc`
(`resolve-review-base.sh`, exit 0). The evidence directory below is
`E=/home/matt/Development/helio/.concertino/runs/HEL-2222/evidence/.concertino/scratch/HEL-2222/skeptic-final/`.

### What I verified (with evidence)

- **The diff.** It changes 9 step files, adds `ValueGroups.scala` (234 lines) and `ValueCanon.scala` (114), and adds the tests and openspec artifacts. Every
  backend file is under 400 lines, and none grew past it (largest: `WindowStep.scala`, 364, unchanged in length). It shares no file with the HEL-2215 worktree's
  `git diff --name-only origin/main...` (180 files, `comm -12` empty).
- **AC1 enumeration.** I grepped `domain/steps/*.scala` myself for `groupBy`/`toSet`/`distinct`/`mutable.*`/`HashMap`/`HashSet`/`toMap`/`diff`/`intersect`.
  Every value-keyed hit is one of the 11 sites in measurements.md 1.2. The other hits are keyed by column names, config strings or Int indices.
- **Steps suite at HEAD.** `testOnly com.helio.domain.steps.*`: 47 suites, 831 passed, 0 failed. The ValueKeyed* and ValueGroupsSpec suites actually ran.
- **The same-hash regression specs fail on the base.** I took the current spec, `ValueKeyedSites` and `SameHashNames` from HEAD and ran them on a detached
  worktree at the base: 15 of 15 step tests fail (for example aggregate 3309 ms against 13 ms, join 2661 against 22, one-bucket join 603 against 15), and both
  guards pass (`$E/base-run.txt`). The same spec at HEAD passes 18 of 18 (`$E/head-run.txt`). So the red no longer depends on the old quadratic `rightOf`
  harness.
- **Independent byte-identity check, using the real base code and no oracle copy.** `$E/SkepticDumpSpec.scala` ran every changed step on both trees and
  recorded a SHA-256 of each output: the compact JSON plus the class of every map and seq, row order included. It covered:
  - the 4 persona templates, as text and typed, over every key set (single columns, pairs and the empty set) and every pivot column;
  - 900 generated trials: mixed number types with equal values, -0.0, fractions, a crowded `##` mixing strings with the Int/Long/Double/BigDecimal of that
    hash, NaN, booleans, nulls, and up to 2,500 rows.

  Out of 110,996 cases, 110,885 are identical. The other 111 all have one cause (CR1 below) (`$E/dump-diff.txt`).
- **ValueGroups cost.** Hash codes go into `java.util.HashMap<Integer,_>`; colliding Integer bins treeify. A bucket is scanned linearly up to 8 keys, then
  indexed by `TreeMap<Canon>`. `inGroupByOrder` holds at most 2 stand-ins per `##`, and `inFirstSeenOrder` is linear. The `missed*` cache can't go stale (it is
  overwritten on every miss, and `add` always follows its own `find`). The only quadratic fallback is `COther`/`Product` canon ties, which no step's cell types
  produce. No quadratic path found.
- **Honesty of the D1 evidence.** `paired-4/5/6-output.txt` match the measurements.md table exactly: window 1000-group ratios 1.46/1.45/1.70, join/lookup
  1.15-1.70, fillnull 1.34-1.71. Owner ruling D1 is not questioned.
- **Red-first and mutations.** `red-run.txt` was committed in c742d7f7b before any implementation code. mutations.md lists 12 mutations, each with a saved run.

### Verdict: REFUTE

Two narrow defects. Both are cheap to fix, and both are exactly the kind of drift this change promised to exclude: AC4 / the spec's "same output", and the
completeness of the D3a exceptions.

### Change Requests

1. **`pivot`: on ordinary data the output row's map class changes, and that changes the column order downstream** (`PivotStep.scala:123`,
   `HashMap.from(...)`).
   - **When.** `index` is empty, which the spec allows ("empty = one group"), and the pivot column is null in every row of the group.
   - **What changes.** The value-columns map is now an empty `HashMap` where the base produced `EmptyMap`, so the output row is `HashMap()` instead of
     `EmptyMap`. The pivot's own JSON is the same (`{}`).
   - **Why it matters.** `InProcessPipelineEngine` passes rows straight to the next step (`:176`, `:222`), and any later `row + (col -> v)` (Window `:236`,
     Compute `:79`) now builds a HashMap (hash order) instead of Map1..Map4 (insertion order).
   - **Reproduced end-to-end with real steps.** Pivot (no index, all-null `category`) followed by 4 window columns: the base gives
     `{"zeta":1,"alpha":1,"mid":1,"beta":1}` and HEAD gives `{"alpha":1,"mid":1,"zeta":1,"beta":1}` (`$E/chain-base.txt`, `$E/chain-head.txt`,
     spec `$E/SkepticChainSpec.scala`). The 111 dump differences are all this case: profile-1 trials, `pivot * by v|k2` with the empty key set, `EmptyMap${}`
     against `HashMap{}`.
   - **Fix.** Produce the class the old `byPivotValue.map{..}.toMap` produced when there are no pivot groups (an empty `Map`, not `HashMap.empty`).
   - **Pin it.** Add a regression test, red on HEAD, that runs a downstream column-adding step after a no-index, all-null pivot. Also make the differential and
     fixture comparison (`ValueDiffGen.show`) print the class of each map, as my dump does: today it prints only entries, so it cannot see this.

2. **The D3a exceptions are incomplete: `count_distinct` over an H pair changed from 1 to 2, and that is not documented.**
   - **Old behaviour.** Today's `iterator...toSet` is an immutable `Set1`..`Set4` that compares with `==` and no hash, and in these cases also the `HashSet`
     built from it. It counts an equal pair with different `##` as one value.
   - **New behaviour.** `ValueGroups.counted` counts it as two.
   - **Real `AggregateStep` on both trees** (`$E/count-base.txt`, `$E/count-head.txt`): `BigDecimal("4E19")` + `4.0e19` gives base 1 / HEAD 2; with 3
     further values, base 4 / HEAD 5.
   - **Stand-alone probe** (old expression against compiled HEAD `ValueGroups`, `$E/src/Probe.scala`): `Long 9007199254740993` + `Double 9007199254740992.0`
     gives old 1 / new 2.
   - **What the text says now.** design.md D3a item 1 says "Grouping, counting ...: an `H` pair is two groups today and after". The spec's "SHALL still fall in
     separate groups (including ... equal numbers with different hash codes)" lists only join/lookup and the 2^60 triple as exceptions. The `ValueGroups.scala`
     class comment (lines 18-25) is the same.
   - **Fix.** Both values are chosen values (beyond 2^53, mixed types). Add this case as an exception in spec.md, design.md D3a and the `ValueGroups` comment,
     and pin it in `ValueKeyedNumberPairsSpec`. Alternatively, keep today's count, but the documented exception is the simpler fix.

### Non-blocking notes

- `ValueDiffGen`'s comment says it builds no H pair, and the differential's guard does not check that claim. A one-line generator guard (no `==` pair with two
  `##` in a trial) would make the exclusion executable.
- The D6 follow-up (`RowColumnOrder.orderRow` quadratic on a wide pivot row) is with the owner, and its numbers in measurements.md match its raw output file.
- Scratch worktrees used for the base comparison were removed (`git worktree list` shows none).
