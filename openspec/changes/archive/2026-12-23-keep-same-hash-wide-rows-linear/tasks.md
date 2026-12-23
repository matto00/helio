## Standing Constraints

Lane rules (not carryover ids): the lane constraints file `.concertino/scratch/HEL-2234/lane-constraints.md` (main
checkout) binds every role; red first, raw red output committed as .txt before implementation code, no fixed-millisecond
CPU walls; owner ruling: no refusal or limit for same-hash names anywhere.

- [C1] A path is dropped as not quadratic on main only with 4k/8k/16k growth evidence; unit probes use fraction 0.25
- [C2] Every conversion site has its own proof (route probe or source-scan guard G1), not only the helper

## 1. Measure on main (before any production edit)

- [x] 1.1 Wide search of `backend/src/main/scala/com/helio` with design.md's patterns; record every hit in measurements.md as in scope (S1..S7) or out with a reason
- [x] 1.2 Write the D8 probes P1..P7, R1, R2 and guard G1, each with an ordinary-names control, 16,000 same-hash names from `SameHashNames`
- [x] 1.3 Run them on the unchanged code; commit the raw red output as `red-run-unit.txt` and `red-run-routes.txt`; table the median of 3 per path (same-hash vs ordinary) in measurements.md
- [x] 1.4 A path not red on main is dropped only with 4,000/8,000/16,000 growth evidence (median of 3), recorded in measurements.md (every path was red; nothing dropped)

## 2. Backend

- [x] 2.1 Add `domain/engine/LinkedNameMap[K, +V]` with its `MapFactory` (design D2)
- [x] 2.2 Crowding check: reused `SourceReadLimits.tooManySameHash` (distinct names per hash code, threshold 8) instead of a new `SameHashCrowding` (skeptic note 1; recorded in design.md Planner Notes)
- [x] 2.3 `PivotStep`: names/values computed once, budget charged once per name in today's order, crowded path only uses `LinkedNameMap` (D3)
- [x] 2.4 `InsightContextBuilder.rowJson`: crowded path uses `LinkedNameMap` (D3)
- [x] 2.5 `PipelineRowJson.rowToJsMap` via `transform`; route every S3/S4 conversion site through it; `SampleRowJson.encode` via `transform` (D4)
- [x] 2.6 `JsonTextLength.ofRow` without building a JSON object (D5)
- [x] 2.7 `RowColumnOrder.orderWith` builds a `LinkedNameMap` (D6)
- [x] 2.8 `OutputSummaryReducer.groupAndAggregate` groups in a `java.util.HashMap` (D7)
- [x] 2.9 (added) `SchemaInferenceEngine.inferShallowFromJsObjects` accumulates in a `java.util.HashMap`: found on R1's path by profiling after 2.1-2.8

## 3. Tests

- [x] 3.1 `LinkedNameMapSpec`: insertion order, overwrite keeps position, present null cell `Some(null)`/contains, absent key `None`, updated/removed/transform/map/concat/filter stay `LinkedNameMap`, equality with `HashMap`/`VectorMap`
- [x] 3.2 Byte-identity specs per path against an inline copy of the previous code (D9): 1, 4, 5, 40 columns, multi-row pivots and an empty-index pivot of >= 5 value columns; compactPrint text and row order; plus a crowded pivot row EQUAL to the old one with an index-field clash (value column wins) (`WideRowByteIdentitySpec`)
- [x] 3.3 Re-run P1..P7, R1, R2, G1 green; after-numbers (median of 3) next to the before-numbers, and which proof covers which site
- [x] 3.4 D10 mutations, each run's raw output committed, summarised in mutations.md
- [x] 3.5 Run the existing specs of every touched file and the existing *SameHash* specs in shards under the timeout (321 + 138 + 375 + 612 tests, 0 failed)
- [x] 3.5b (cycle 2) Add every `domain/steps` spec that exercises `PivotStep` (`ValueKeyedDifferentialSpec` included) to the run set, and run the whole backend suite in 6 shards (`HELIO_TEST_SHARD_INDEX`/`COUNT`)
- [x] 3.6 Merge origin/main before the final gate (merged cb5ad3115, HEL-564, no conflicts); re-run 3.3 and 3.5; confirm no touched or new file passes ~400 lines
- [x] 3.7 (cycle 2) `pipeline-value-keyed-steps` MODIFIED delta for the crowded-pivot exception; `ValueKeyedDifferentialSpec` pivot case narrowed with a non-vacuity guard (crowdedness from the value-column names, value-column order asserted); S6 order mutation run
