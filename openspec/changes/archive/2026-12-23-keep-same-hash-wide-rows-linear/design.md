## Context

The engine row is `Map[String, Any]` (`PipelineRowJson.Row`). Scala's immutable `HashMap` keeps keys with one hash code in a
collision node searched linearly, so inserting n such keys costs n^2/2 comparisons; `VectorMap` (a `HashMap` index) and
`mutable.HashMap` (inside `Vector.groupBy`) share the weakness. `java.util.HashMap`/`LinkedHashMap` treeify a crowded bin
(at capacity >= 64) ordered by `String.compareTo`, so they cost up to a logarithm (why `DistinctNames`, `ColumnPositions`
and `ValueGroups` use them, HEL-2212/HEL-2222). Sites, re-found by reading main 3d483a317 (ticket lines still hold) and by
skeptic-design-1's wider read of `backend/src/main/scala/com/helio`:

| # | Path | Code today | Structure |
| -- | -- | -- | -- |
| S1 | pivot row build | `PivotStep:125` `HashMap.from(...)`, then `:152` `indexMap ++ valueColumnsMap` (`Map1 ++` rebuilds via `Map.from`) | `HashMap`, twice |
| S2 | row-size measure | `JsonTextLength.ofRow`: `JsObject(row.map { anyToJsValue })` | `row.map` -> `HashMap` |
| S3 | write conversions | `RunExecutorSuccessOps:46`, `RunSucceededWritesChain:91`, `PipelineRunPreview:202,289`, `PipelineRunQueries:75`, `PipelineRunBackfill:173` | same |
| S4 | same conversion, not in the ticket | `alerts/HistoryBaseline:88`, `persistence/sources/DataSourceWriteBackOps:140`, `PipelineRowJson:23` (`rowToJsMap`, called by `ComputeStep:73`) and `:48` (nested map), `sources/SampleRowJson.encode:33` (draft preview, via `DraftPreviewCells:60` <- `DraftPreviewService:241`) | same |
| S5 | read ordering | `RowColumnOrder.orderWith` `JsObject(VectorMap(positions.order(row.fields): _*))`; callers `orderRow`, `order` (`OutputRowReads`, `OutputHistoryService`, `InsightInputsBuilder:59`, `PublicPanelRowsResolver:94`) | `VectorMap` |
| S6 | insight row | `InsightContextBuilder:187` `JsObject(positions.order(row.fields).map {...}.toMap)` | `HashMap` |
| S7 | summary grouping | `OutputSummaryReducer.groupAndAggregate:43` `rows.groupBy(r => jsString(...))` | `mutable.HashMap` |

Task 1.1 repeats the wide search (patterns: `JsObject(` over `.map`, `.toMap` over `fields`/`positions.order`, `VectorMap`,
`groupBy`/`HashMap.from` keyed by names or cell text, and `.toMap`, `Map.from`, `Map(...: _*)` applied to an engine row in
the code that runs after a step) and records every hit as in scope (a row above) or out with a reason.

## Goals / Non-Goals

**Goals:** every path above linear (up to a log) at 16,000 same-hash names, proven red on main first and green after, with
HEL-2248's same-run ratio; ordinary-data output byte-identical (field order within a row, and row order).

**Non-Goals:** any refusal or limit (owner D6 ruling); changing the row type; other steps that rebuild a row after pivot
(each such hit from task 1.1 is listed out of scope with a reason); migrations (none).

## Decisions

**D1 Measure first, on main.** Before any production edit, add the D8 probes and run them on unchanged code, 16,000
same-hash names against ordinary names. Report the MEDIAN of the three printed `MEASURED` request lines (the helper asserts
on the minimum). A path may be declared "not quadratic on main" and dropped ONLY with growth evidence: 4,000/8,000/16,000,
median of 3, as HEL-2222 measured; a single ratio under the allowance is not enough. The red run's raw output is committed
as `.txt` before implementation code (C12).

**D2 `domain/engine/LinkedNameMap[K, +V]`: an insertion-ordered immutable map that builds in one pass.** Extends
`immutable.AbstractMap[K, V]` with `SeqMap[K, V]`, `MapOps[K, V, LinkedNameMap, LinkedNameMap[K, V]]` and
`MapFactoryDefaults`; holds a `java.util.LinkedHashMap[K, V @uncheckedVariance]` in a private `val`, filled only by its
builder and never mutated after `result()`. The companion is a `MapFactory[LinkedNameMap]`; `mapFactory` returns it, so
`map`, `concat`/`++`, `filter`-family and `transform` stay `LinkedNameMap` in one pass. Semantics: iteration is insertion
order; a later duplicate key overwrites the value and keeps the first position (as `VectorMap`); `get`/`contains` use
`containsKey`, so a present `null` cell gives `Some(null)`/true and an absent key `None`/false; `updated`/`removed` copy
(O(n) per call, documented). Equality and `hashCode` come from `collection.Map` (content-based). Keys must be `Comparable`
for the treeified bin (only `String` keys are used). Alternative considered: a `TreeMap` with `ColumnPositions`' total
order (schema position, then code-point order), as HEL-2221 used `TreeMap`s for crowded maps (`StepCodecUtil:177`,
`RequestNameLimits:51`); rejected because a later `row.map` through the `Map` static type goes through `Map`'s factory and
rebuilds a `HashMap` (quadratic again), and pivot rows have no position order. Changing the row type is out of scope.
Limit: `immutable.Map.from` (and so `.toMap`, `Map(...: _*)`) keeps only `Map1`..`Map4`/`HashMap`/`ListMap`-style
built-ins as they are (immutable/Map.scala:210-222) and rebuilds any other map, a `LinkedNameMap` included, as a
`HashMap`: such a call on a crowded row is quadratic again. Task 1.1's search lists every such call reached by a row after
a step; each is in scope or out with a reason, and the PR names the out-of-scope ones.

**D3 Crowded-only switch, shared: `domain/engine/SameHashCrowding.crowded(names): Boolean`.** One pass counting `##` per
name in a `java.util.HashMap[Integer, Integer]`; true when any code holds more than `SourceReadLimits.MaxSameHashNames` (8).
Used where today's map order is hash order and must stay byte-identical on ordinary data:
- S1 `PivotStep`: compute each pivot group's `colName` and value once, charging `budget.chargeValue(colName)` exactly once
  per name in today's order; if not crowded run today's code verbatim (`HashMap.from`, then `indexMap ++ valueColumnsMap`);
  if crowded, build one `LinkedNameMap` of `indexMap` then the value columns (value columns win on a clash, as `++` does).
- S6 `InsightContextBuilder.rowJson`: if the truncated names are crowded build a `LinkedNameMap` of the ordered pairs, else
  today's `.toMap`.
Not a refusal: same values and names; only the map class and the crowded row's field order (no ordinary counterpart) differ.

**D4 One value conversion: `PipelineRowJson.rowToJsMap(row) = row.transform((_, v) => anyToJsValue(v))`.** Every S3/S4
site (S2 is D5, it builds nothing) calls `JsObject(PipelineRowJson.rowToJsMap(row))`; `SampleRowJson.encode` uses `row.transform((_, v) => encodeValue(v))`.
`HashMap.transform` (`BitmapIndexedMapNode`/`HashCollisionMapNode.transform`) and `Map1`..`Map4.transform` rewrite values in
place: one pass, same iteration order `row.map` produced (CHAMP position depends only on the hash; a collision node keeps
its order). On a `LinkedNameMap`, D2's linear `transform`. Caveat: on a `SortedMap` row `transform` keeps sorted order where
`row.map` printed hash order; no engine row is a `SortedMap` today (skeptic-design-1 checked `jsRowToRow`/`parseStaticRows`).

**D5 `JsonTextLength.ofRow` builds nothing.** Sums `{`, `}`, `n - 1` commas and, per entry, `string(k) + 1 + of(anyToJsValue(v))`
over `row` directly. Size does not depend on order, so the result equals today's for every row.

**D6 `RowColumnOrder.orderWith` builds a `LinkedNameMap` from `positions.order(row.fields)`.** Same insertion order as the
`VectorMap` it replaces, so `compactPrint` is identical for every row; every `orderRow`/`order` caller in S5 gains it.

**D7 Summary grouping in `java.util`.** `groupAndAggregate` fills a `java.util.HashMap[String, ArrayBuffer[JsObject]]` in
row order, then sorts keys exactly as today. Groups hold rows in input order, as `groupBy` did.

S6's crowding check runs on the TRUNCATED names (`trunc(k)`), the keys the map is actually built from.

**D8 Proofs, per site.** Unit probes call `RequestCpu.belowHashedMap(label, names, fraction = 0.25)(work)` (after the fix
these paths should be far below 0.1; 0.25 gives red and mutation runs a wide margin): P1 one `PivotStep.apply` over 16,000
rows with same-hash pivot values (S1); P2 `ofRow` (S2); P3 `rowToJsMap` on a crowded `HashMap` built in setup (D4 helper);
P4 `orderRow` (S5); P5 `groupAndAggregate` (S7); P6 `InsightContextBuilder` row (S6); P7 `SampleRowJson.encode` (S4).
P6 goes through a public entry point of `InsightContextBuilder` (the one that calls the private `rowJson`), not `rowJson`
itself. Route probes (HEL-2248 precedent: `StepSameHashRoutesSpec`/`DraftPreviewSameHashSpec` use `belowHashedMap`):
R1 one pipeline run of a pivot over 16,000 same-hash values (S1, S2 via the run's size check, `RunExecutorSuccessOps`,
`RunSucceededWritesChain`), and R2 the Output rows GET of that Output (`OutputRowReads` + S5; a GET is idempotent).
`belowHashedMap` requires an idempotent request (RequestCpu.scala:43-44) and a run is not one: R1 is admissible only if
(a) each timed run asserts, inside the timed block, that it fully succeeded (status, run outcome, rows written), so a
rejection or a short-circuit can never pass as cheap, and (b) the executor confirms from the code that the per-user run
rate limit and any dedupe/auto-run guard admit the four runs (warm-up + 3) in one test. Otherwise R1 becomes a
service-level probe of the same run path (executor success ops + writes chain called directly, each call asserting
success), said so explicitly. Each route probe's fraction is chosen from its ordinary-names control in the same file
(ordinary cost well under the allowance; recorded in measurements.md); if the ordinary control cannot fit under 0.8, that
probe is replaced by a service-level probe and the guard below, said so explicitly.
As built (cycle 5): R1, a whole run, asserts the EXCESS of the same-hash run over the same run over ordinary values (`RequestCpu.excessBelowHashedMap`, min minus min, at most 0.8 of the hashed-map baseline), because the run's fixed cost (CSV read, snapshot write) is not the quadratic part; R2 and the unit probes keep `belowHashedMap`.
G1 source-scan guard: a test reads each S3/S4 file named in this table and fails if it contains a
`.map { case (k, v) => k -> ...anyToJsValue(v) }` / `encodeValue(v) }` rebuild (or lacks the `rowToJsMap`/`transform`
call). measurements.md holds the table of which proof covers which site (task 3.3).

**D9 Byte-identity tests on ordinary data.** Each changed path is compared with the previous implementation copied verbatim
into the test as `reference`, asserting equal `compactPrint` text and equal row sequence on ordinary rows of 1, 4, 5 and 40
columns and multi-row pivots. A pivot with index fields rebuilds its row through `indexMap ++ valueColumnsMap` (hash order
whatever the value-column map class), so the pivot fixtures include one with an EMPTY index and at least 5 value columns,
where the value-column map's own order reaches the output; the S1 order mutation is judged on that fixture.

**D10 Mutations that can fail (mutations.md, raw runs committed).** Probes: revert each site once to main's code; P/R
probes go red, and reverting one S3/S4 call site turns G1 red. Order: for D4/D6/S6 build the result as a `VectorMap` of the
reversed pairs (changes print order) -> byte-identity red; for S1 replace the ordinary-path `HashMap.from` with
`VectorMap.from` -> red on the empty-index fixture. D5: drop the comma count -> the `ofRow == compactPrint.length` test red
(order mutations cannot apply, `ofRow` is order-independent). D7: one group's y values are 0.1, 0.2, 0.3 in that row order
(sum 0.6000000000000001 forwards, 0.6 reversed; the executor re-checks this in the test itself with an assertion that the
two orders differ), and a mutation reversing in-group row order -> red; a mutation sorting categories differently -> red.

## Risks / Trade-offs

- `LinkedNameMap.updated` is O(n); a later step adding many columns one at a time to a crowded row stays quadratic. Out of
  scope (row type); noted in the PR.
- An ordinary Output read builds a `java.util.LinkedHashMap` per row instead of a `VectorMap`; the ordinary-names control
  numbers in measurements.md make a constant-factor change visible.
- File sizes: every touched file is under 340 lines; the new class stays under ~150 lines; tests split per path.

## Planner Notes

- Executor, D3: no new counter. `SourceReadLimits.tooManySameHash` already counts DISTINCT names per hash code (a `TreeSet` per code, stops at the ninth) with the threshold
  `MaxSameHashNames`, so duplicate names (two pivot values printing one column name, or two names truncated to one key) never switch an ordinary row to `LinkedNameMap`.
  `domain/engine/SameHashCrowding` was therefore not created (task 2.2 is satisfied by the reuse).
- Executor: R1 and R2 are service-level probes (`WideRowRunSameHashSpec`), the design's fallback: the earlier reason (a per-user run rate limit) was wrong: the default is 10 runs per window and admits four, and the HTTP layer writes `RunResultResponse` rows as they are. The real reason is that a route run adds API source seeding and the HTTP encode of 16,000 columns to a measurement of the code after the step; the static payload caps for 16,000 rows were not checked. The 270 ms against 150 ms (ordinary control) gap is the tree-bin `compareTo` cost. R1's allowance is 0.8 (its ordinary control costs 0.26 of the baseline), R2's 0.5.
- Executor: R1 stayed red after the fix (3.49) and a sampling profile found `SchemaInferenceEngine.inferShallowFromJsObjects` (a Scala `Map` of accumulators) on the run path; it was brought into scope (skeptic note 3), not hidden by a larger allowance.
- Self-approved: S4/S6 extra sites (same defect, found by search); D3's threshold reuses `MaxSameHashNames`.
- CPU probes run under `nice -n 19 sbt -J-Xmx3g`, one spec at a time, `HELIO_TEST_JVM_XMX=2g`, lane DB for route specs.
