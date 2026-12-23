## Skeptic Report — design gate (round 2, skeptic-design-2.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/same-hash-wide-rows/spec.md (untracked in the worktree), and
skeptic-design-1.md, against the live code at HEAD 3d483a317c88075cdbaf85956f30953c76f4b27e (= main). The Scala library was
read from scala-library-2.13.15-sources.jar, extracted into the lane scratch directory.

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` returned `READY ambient=/home/matt/Development/helio branch=bug/same-hash-wide-row-consumers/hel-2234`.
- **Site table S1..S7 matches the code.** I ran `git grep` for `anyToJsValue(v)|encodeValue(v)|VectorMap|positions.order|rowToJsMap`
  over `backend/src/main/scala/com/helio`. Every conversion hit is in S2/S3/S4: `JsonTextLength:41`, `PipelineRowJson:23,48`,
  `RunExecutorSuccessOps:46`, `RunSucceededWritesChain:91`, `PipelineRunPreview:202,289`, `PipelineRunQueries:75`,
  `PipelineRunBackfill:173`, `HistoryBaseline:88`, `DataSourceWriteBackOps:140`, `SampleRowJson:33`, `ComputeStep:73`.
  `InsightContextBuilder:187` is `.toMap` over `positions.order`, and `RowColumnOrder:26` is the `VectorMap`. The only other
  `VectorMap` row builders are `BigQueryTypes:138` and `RestRowShape:82`. Those are source rows, which refuse more than 8
  names per hash, so task 1.1 can rule them out of scope.
- **Round-1 CR1 (a proof for each site): addressed.** R1 (a run) and R2 (an Output GET) are route probes, and G1 is a
  source-scan guard over the S3/S4 files that is shown to fail by reverting one call site. P7 covers `SampleRowJson`. There is
  a fallback when the route control cannot fit. See CR3 for the precondition R1 does not yet meet.
- **Round-1 CR2 (the site list): addressed.** `SampleRowJson`, `InsightContextBuilder`, `ComputeStep`, `InsightInputsBuilder:59`
  and `PublicPanelRowsResolver:94` are now listed, and task 1.1 searches the whole named src folder.
- **Round-1 CR3 (D2 types): addressed.** `trait MapFactory[+CC[_, _]]` (Factory.scala:384) is covariant, so a
  `MapFactory[LinkedNameMap]` overrides `SeqMap.mapFactory`. The shape (`AbstractMap` + `SeqMap` + `MapOps` +
  `MapFactoryDefaults`) is `VectorMap`'s (VectorMap.scala:30-37) without `StrictOptimizedMapOps`, whose `concat` is a
  `result + elem` loop (immutable/Map.scala:157). `transform` is `map` (immutable/Map.scala:140), so it goes through the
  factory in one pass. Null semantics are pinned with `containsKey`. The `TreeMap` rejection now rests on the real trade-off.
- **Round-1 CR4 (D1's drop rule): addressed.** Dropping a path now needs 4k/8k/16k growth evidence. The unit probes use
  `fraction = 0.25`, and `belowHashedMap` takes that parameter (RequestCpu.scala:45). The median of the three printed
  `MEASURED` lines is reported.
- **Round-1 CR5 (mutations that can fail): partly addressed, and the revision added a broken example.**
  - (a) The D5 comma-count mutation works.
  - (b) Building D4/D6/S6 as a reversed `VectorMap` works, because the result is printed directly.
  - (c) The new D7 fixture does not work, as computed below (CR1).
  - The new S1 mutation also cannot fail on a fixture that has index fields (CR2).
- **The D7 fixture (1e16, 1.0, -1e16) is not sensitive to order under reversal.** Computed with `node -e`:
  `[1e16,1,-1e16] -> 0`, `[-1e16,1,1e16] -> 0`, `[1e16,-1e16,1] -> 1`, `[0.1,0.2,0.3] -> 0.6000000000000001`,
  `[0.3,0.2,0.1] -> 0.6`. The "reverse in-group row order" mutation therefore stays green with the fixture design.md names.
  Round 1's example (0.1, 0.2, 0.3) would have turned it red.
- **The S1 order mutation is masked by `indexMap ++`.**
  - `indexMap` is `indexFields.zip(keyValues).toMap` (PivotStep.scala:110), so it is a `Map1`..`Map4` for 1 to 4 index
    fields. `Map1`..`Map4` mix only `StrictOptimizedIterableOps` (immutable/Map.scala:259, 309, 524), so their `++` is
    `collection.MapOps.concat`. That is `mapFactory.from(View.Concat)` (collection/Map.scala:346), which rebuilds a `HashMap`
    in hash order.
  - With more than 4 index fields, `HashMap ++` is also hash order.
  - Only an empty index keeps the right-hand map's order, because `EmptyMap.concat` returns an `immutable.Map` suffix as it is
    (immutable/Map.scala:252-255).
  - So swapping `HashMap.from` for `VectorMap.from` stays green on every pivot fixture that has an index. So would a real
    defect that always builds `LinkedNameMap`.
- **`.toMap` and `Map.from` turn a `LinkedNameMap` back into a `HashMap`.** `immutable.Map.from` (immutable/Map.scala:210-222)
  passes through only `HashMap` and `Map1`..`Map4`. Every other map is rebuilt by the builder, which is quadratic on a crowded
  row. D2 says that `map`, `++`, the filter family and `transform` keep the type, which is true, but it does not mention this.
  Task 1.1's patterns cover `.toMap` only over `fields`/`positions.order`, not over an engine row downstream of pivot.
- **R1 is a write.** `RequestCpu.belowHashedMap` documents "`request` must be idempotent (a refusal, a GET)"
  (RequestCpu.scala:43-44), and every existing caller is a refusal or a GET. A pipeline run has two problems here:
  - It appends history on every iteration.
  - It is subject to the DB-backed per-user run rate limit (`PipelineRunGuardRepository.incrementRateIfUnderLimit`), so a later
    iteration can come back as a cheap rejection.

  The design does not say how R1 meets the helper's precondition.
- **The run path reaches `ofRow`.** `RunLimits.widestRowChars` maps `JsonTextLength.ofRow` (RunLimits.scala:59), and
  `MaxRowRenderChars` is 2,000,000 (RunLimits.scala:35). A 16,000-column pivot row of short names is well under that, so R1
  does not hit a row-width refusal.
- **`OutputSummaryReducer` is in scope as designed.** `columnStats` already uses a `java.util.HashMap`, and its output is
  capped at `MaxColumns` = 20 (OutputSummaryReducer.scala:20, 97). `groupAndAggregate:43` is the only quadratic part (S7).
- **The owner ruling is respected.** No task, decision or requirement adds a refusal or a limit. `MaxSameHashNames` is used
  only as a switch for which map class to build. No migration and no API or schema change are planned, which matches the
  ticket.
- **Other contradictions:**
  - D4 ("Every S2/S3/S4 site calls `JsObject(PipelineRowJson.rowToJsMap(row))`") and task 2.5 ("route every S2/S3/S4 conversion
    site through it") contradict D5 and task 2.6, under which `ofRow` builds nothing.
  - D8 says "design.md's measurements table states which proof covers which site", but task 3.3 puts it in measurements.md.

### Verdict: REFUTE

### Change Requests

1. **Fix D10's D7 fixture (design.md D10).** The fixture (1e16, 1.0, -1e16) sums to 0 both forwards and reversed, so the
   "reverse in-group row order" mutation stays green. Use a set that is sensitive to order under the stated mutation, for
   example one category with y values 0.1, 0.2, 0.3 in that row order. The sum is `0.6000000000000001` forwards and `0.6`
   reversed. Also add the expected values to the spec, so the test pins the exact double. Keep the category whose rows arrive
   out of sorted order, for the sort mutation.
2. **Give the S1 byte-identity and its mutation a fixture that can show order (design.md D9/D10, task 3.2).** With 1 to 4
   index fields, `indexMap ++ valueColumnsMap` rebuilds through `Map.from` into a `HashMap`. With more than 4 it is a
   `HashMap ++`. Either way the output is hash order whatever map class the value columns use, so `HashMap.from` to
   `VectorMap.from` stays green. Add an ordinary pivot with an EMPTY `index` and at least 5 value columns to D9's S1 fixture.
   `EmptyMap.concat` returns the value-column map as it is, so its class decides the order. State that D10's S1 mutation is
   judged on that fixture, and record which fixture went red in mutations.md.
3. **Make R1 meet `belowHashedMap`'s precondition (design.md D8).** The helper requires an idempotent request
   (RequestCpu.scala:43-44), and R1 is a non-dry pipeline run that appends history and counts against the per-user run rate
   limit. Specify the following:
   - Each iteration, the warm-up included, asserts inside the block that it got a full successful run, with rows written. A
     rate-limit or guard rejection then fails the probe instead of passing it on a cheap refusal.
   - The route test kit's run rate limit admits the warm-up plus 3 runs, or R1 uses its own user per probe.
   - The growing history between iterations is acknowledged. The helper takes the minimum, and the ordinary control is
     measured the same way.

   If this cannot be made sound, fall back as D8 already allows: use a service-level probe plus G1, and say so.
4. **Finish D2's contract, and the search, for the paths that rebuild the map type (design.md D2, task 1.1).**
   `immutable.Map.from` (and so `.toMap`) passes through only `HashMap` and `Map1`..`Map4` (immutable/Map.scala:210-222). It
   rebuilds a `LinkedNameMap` as a `HashMap`, which is quadratic on a crowded row. Say this in D2. Add `.toMap`,
   `Map.from(...)` and `Map(... : _*)` applied to an engine row or a row's fields to task 1.1's search patterns, along the
   run and read paths after pivot. Record each hit as in scope or out, with a reason.
5. **Remove the S2 contradiction and the location ambiguity.**
   - In D4 and task 2.5, say "S3/S4" (not "S2/S3/S4"): `ofRow` is D5's builds-nothing measure, not a `rowToJsMap` caller.
   - In D8, say the proof-to-site table lives in measurements.md, as task 3.3 has it.

### Non-blocking notes

- design.md cites `OutputSameHashRoutesSpec` as a `belowHashedMap` precedent. It exists, but it does not call
  `belowHashedMap`. The precedents that do are `StepSameHashRoutesSpec`, `DraftPreviewSameHashSpec`, `DraftSaveSameHashSpec`,
  `ProposalSameHashRoutesSpec` and `SourceSameHashRequestRoutesSpec`.
- P6: `InsightContextBuilder.rowJson` is private, so name the public entry point the probe goes through.
- D3 S6: the crowding check must run over the truncated names that the output keys are made from, as written. Two distinct
  long names can truncate to one key. `.toMap` (last value wins) and `LinkedNameMap` (last value wins, first position kept)
  agree on the value, so this only touches crowded rows.
