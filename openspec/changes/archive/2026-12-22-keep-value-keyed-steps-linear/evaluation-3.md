## Evaluation Report — Cycle 3 (evaluation-3.md)

Reviewed HEAD `d5460381eb9c10c7d65ef4ef317b2869af19353d` against the live base `8f571f2f19cf5dfc1eec15ca76f9208d272f84fc`. The only commit new since
evaluation-2 is d5460381e. It answers the final-gate skeptic's REFUTE (`skeptic-final-1.md`, CR1 pivot empty-row map class, CR2 `count_distinct` over an `H`
pair). Owner rulings D6 = leave-reported and D1 = accept are given and are not findings.

### Phase 1: Spec Review — PASS

- **Skeptic CR2 is resolved.** `spec.md` adds an exception bullet: an equal pair with different hash codes MAY count as two in `count_distinct`. design.md
  D3a item 1 now excludes `count_distinct`, and a new item 4 states the case and why it is documented rather than restored (restoring it would need the
  every-key comparison that the change removes). The `ValueGroups.scala` class comment lists it, and `ValueKeyedNumberPairsSpec` pins both of the skeptic's
  examples:
  - `Long` 2^53+1 with `Double` 2^53: 2 now, and 1 through the oracle copy of today's code;
  - `BigDecimal("4E19")` with `4.0E19`: 2.

  Spec, design, comment and pin agree. The pin passes on the parent too, as a pin of current behaviour should; it is not a red test.
- **Skeptic CR1 restores the "byte-identical on ordinary data" promise (AC4).** `PivotStep` once again returns the empty `Map` when there is no pivot value.
  `mutations.md` row 13 and its note describe the fix accurately.
- workflow-state.md CONSTRAINTS: empty.

### Phase 2: Code Review — PASS

Fresh gates on this HEAD (lane DB `helio_hel2222`, `nice -n 19 sbt -J-Xmx3g`, `HELIO_TEST_JVM_XMX=2g`). Raw output is in
`/home/matt/Development/helio/.concertino/scratch/HEL-2222/eval3/`:
- `testOnly com.helio.domain.steps.* com.helio.domain.engine.*`: 145 suites, 2958 passed, 0 failed, 7 canceled (existing assumes) (`steps-engine.txt`). All
  five `Value*` specs ran in it (ValueGroupsSpec, ValueKeyedSameHashSpec, ValueKeyedNumberPairsSpec, ValueKeyedDifferentialSpec, ValueKeyedFixtureSpec).
- `check:scala-quality` and `check:openspec`: clean.

The red run fails on the parent, independently reproduced:
- **Setup.** I made a throwaway `git worktree add --detach` at `d5460381e^` (83da4bcfd), and checked out only HEAD's three changed test files
  (`ValueDiffGen.scala`, `ValueKeyedDifferentialSpec.scala`, `ValueKeyedNumberPairsSpec.scala`). I ran the differential, number-pair and fixture specs there,
  then removed the worktree; `git worktree list` shows none left. Output:
  `/home/matt/Development/helio/.concertino/scratch/HEL-2222/eval3-parent-red.txt`.
- **Result.** 24 passed, 2 failed, and both failures are the map class:
  - the new pin fails with `class scala.collection.immutable.HashMap was not equal to class scala.collection.immutable.Map$EmptyMap$`
    (`ValueKeyedDifferentialSpec.scala:82`);
  - "give today's rows, columns and order for any values" fails at profile 0 trial 168 with `"[HashMap]{}" was not equal to "[EmptyMap$]{}"`.

  These match the executor's `red-map-shape-run.txt`.
- **m13.** The parent's `PivotStep` is exactly the m13 mutant (`HashMap.from` with no empty-case branch), so the run above is also an independent
  confirmation that m13 is caught by the same two tests. The executor's own `mutation-runs/m13.txt` shows the same 2 failures (62 passed, 2 failed).

Same map-class difference in other changed steps? None found.
- **By reading.** Of the changed lines in the nine steps, only `PivotStep` builds a map from `ValueGroups` output:
  - Aggregate and GroupBy build `keyMap` with the unchanged `zip(...).toMap` over the same first-instance key, and `aggMap` is unchanged.
  - Join and Lookup build rows with the unchanged `leftRow ++ ...toMap` / `leftRow ++ nulls`.
  - Dedupe, window, fillnull and assert pass or update rows through unchanged code.
  - Group-row `Seq` classes follow the input (cycle 1), and `inGroupByOrder` is a `List` as `Map.map` produced.
- **By test.** `ValueDiffGen.show` now prints every map's and seq's class. The differential (8 profiles x 600 trials, every changed step) and the fixture spec
  (four persona templates, text and typed) use it, and both are green at HEAD. A class drift in any other step would now fail them.
- **Pivot's non-empty case** still returns a `HashMap`, as `Map.map` over the `groupBy` result did. The new comment states both cases.

Other checks:
- **File lengths:** `PivotStep.scala` 183 and `ValueGroups.scala` 236, both under 400.
- **Skipped hook:** d5460381e used `git commit -n`, and the commit body says so (CON-313). My runs above cover the content.

### Phase 3: UI Review — N/A

Backend only.

### Overall: PASS

### Non-blocking Suggestions

- The skeptic's note still stands: `ValueDiffGen`'s claim that it builds no `H` pair is not checked by a guard. A one-line guard (no `==` pair with two `##`
  within a trial's values) would make the oracle exclusion executable.
- The D6 follow-up (`RowColumnOrder.orderRow` on a wide pivot row) is still with the owner. It blocks Delivery only.
