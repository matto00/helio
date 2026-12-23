## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed: ticket.md, proposal.md, design.md, tasks.md, specs/same-hash-wide-rows/spec.md (untracked in the worktree), against
the live code at HEAD 3d483a317c88075cdbaf85956f30953c76f4b27e (= main). Scala library checked against the actual
scala-library-2.13.15-sources.jar (build.sbt: `scalaVersion := "2.13.15"`).

### What I verified (with evidence)

- **Spawn guard**: `assert-cwd.sh` -> `READY ambient=/home/matt/Development/helio branch=bug/same-hash-wide-row-consumers/hel-2234`.
- **Ticket sites exist as described** (read, not by line): `PivotStep.scala:125` `HashMap.from(...)` then `:152`
  `indexMap ++ valueColumnsMap`; `JsonTextLength.scala:41` `chars(JsObject(row.map {...}))`; `RunExecutorSuccessOps:46`,
  `RunSucceededWritesChain:91`, `PipelineRunPreview:202,289`, `PipelineRunQueries:75`, `PipelineRunBackfill:173` all
  `JsObject(rowMap.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) })`; `RowColumnOrder.scala:26`
  `JsObject(VectorMap[String, JsValue](positions.order(row.fields): _*))`; `OutputSummaryReducer.scala:43` `rows.groupBy(...)`
  then `groups(k)` lookups on the immutable result. The design table matches.
- **(a) D4 transform claim — TRUE for the row types the engine produces.** `HashMap.transform` (HashMap.scala:377) ->
  `BitmapIndexedMapNode.transform` (:1174, clones content in place, same dataMap/nodeMap) and `HashCollisionMapNode.transform`
  (:1969, one pass over `content` in order). `Map1..Map4.transform` (Map.scala:284/377/485/610) keep key order. `row.map` on a
  HashMap rebuilds through a builder in the source's iteration order; CHAMP is canonical and a collision node appends in
  insertion order, so the result iterates identically. Caveat: for a `SortedMap` row, `row.map` through the `Map` static type
  goes through `mapFactory` (= `Map`, hash order) while `transform` keeps the `TreeMap` (sorted order), so order would change.
  I found no engine row that is a `TreeMap` (`StepCodecUtil:177` and `RequestNameLimits:51` build TreeMaps for config/header
  maps, not rows; `jsRowToRow`/`parseStaticRows` end in `.toMap`), so this is a documentation point, not a defect.
- **(b) D2 `LinkedNameMap`** — sound in principle, but as written it is type-incoherent (CR3). Checked: `immutable.Map.mapFactory:
  MapFactory[Map]` (Map.scala:30), `SeqMap.mapFactory: MapFactory[SeqMap]` (SeqMap.scala:40); `collection.MapOps.concat` goes
  through `mapFactory.from` (collection/Map.scala:346), so a map that does not mix `immutable.StrictOptimizedMapOps` (whose
  `concat` is a `result + elem` loop, immutable/Map.scala:157) gets a one-pass `++` from the factory alone.
  `MapFactoryDefaults` routes `fromSpecific`/`newSpecificBuilder`/`empty` through `mapFactory`, so the filter family follows.
- **(c) D3** keeps an ordinary pivot byte-identical only because the non-crowded branch is today's code verbatim — fine as
  designed. Red margin on main is wide: main's pivot pays `HashMap.from` (~1 baseline) plus `Map1 ++ HashMap` (Map1 has no
  `StrictOptimizedMapOps`, so `collection.MapOps.concat` -> `Map.from` rebuilds 16,001 entries, ~1 more baseline). After the
  fix the step is ValueGroups (linear since HEL-2222) + string building + one java LinkedHashMap fill with a treeified bin,
  so passing at 0.8 of one hashed map is very plausible.
- **Thin red margins elsewhere**: HEL-2222 measurements.md "D6 follow-up" table: row build 457.3 ms, `ofRow` 507.3, write
  conversion 500.1 at 16,000; the baseline in `RequestCpu.belowHashedMap` is exactly one `HashMap.from` of the names. So on main
  `ofRow` and the conversion sit at roughly 1.1x the baseline, against an allowance of 0.8 (CR4).
- **(d) Site list — incomplete.** `git grep`-equivalent reads of `backend/src/main/scala/com/helio` (named src folder):
  - `services/sources/SampleRowJson.scala:33` `JsObject(row.map { case (k, v) => k -> encodeValue(v) })`, called by
    `draftpreview/DraftPreviewCells.scala:60`, called by `DraftPreviewService.scala:241` for every step's shown rows — the draft
    preview of a pivot step encodes the wide row through a `row.map` (same quadratic rebuild). Not in the design table.
  - `domain/insights/InsightContextBuilder.scala:187` `JsObject(positions.order(row.fields).map {...}.toMap)` — a `Vector.toMap`
    over a stored Output row's fields: an immutable `HashMap` of every column name. Not in the design table.
  - `domain/steps/ComputeStep.scala:73` calls `PipelineRowJson.rowToJsMap` — D4 changes its behaviour class (linear for crowded
    rows) but the design does not list it as a caller.
  - `RowColumnOrder.order` is also called by `insights/InsightInputsBuilder.scala:59` and
    `api/routes/dashboards/PublicPanelRowsResolver.scala:94`; D6 fixes them for free but they are not listed.
  - task 1.1's search is scoped to "the named files", which by construction cannot find any of the above.
- **(e) D8/D9 failability.** D8 says each probe is shown failable by "revert that one site". The conversion probe measures
  `rowToJsMap` itself, so reverting one of the six call sites back to `row.map` leaves that probe green (CR1). D9's
  "reverse or sort field order turns each byte-identity spec red" cannot hold for D5 (`ofRow` is order-independent by
  construction) and is only meaningful for D4 if the mutation produces a non-hash-ordered map (a reversed insertion into a
  `HashMap` prints identically) (CR5). D7: in-group row order only shows in the output through floating-point sum order, so an
  in-group reorder mutation will stay green unless the fixture's values make the sum order-sensitive (CR5).
- **Owner ruling respected**: no task, decision or requirement adds a refusal/limit; D3's `MaxSameHashNames` is used only as a
  switch, not a refusal. Spec scenario "No refusal" covers it. No migration, no API/schema change — consistent with the ticket.

### Verdict: REFUTE

### Change Requests

1. **Prove every conversion site, not only the helper (design D8, tasks 1.2/3.4).** As written, the conversion probe times
   `PipelineRowJson.rowToJsMap`; reverting any one of `RunExecutorSuccessOps:46`, `RunSucceededWritesChain:91`,
   `PipelineRunPreview:202/289`, `PipelineRunQueries:75`, `PipelineRunBackfill:173`, `HistoryBaseline:88`,
   `DataSourceWriteBackOps:140`, `PipelineRowJson:48` leaves it green, so D8's "each probe failable by reverting that one
   site" is false for nine sites and the AC "each path above ... measured before and after" is not evidenced per path.
   Add (a) at least one route-level `RequestCpu.belowHashedMap` probe through a real pipeline run of a pivot over 16,000
   same-hash values (covers PivotStep + `ofRow`/`widestRowChars` + RunExecutorSuccessOps + RunSucceededWritesChain + the
   summary) and one through the Output rows GET (OutputRowReads + orderRow), following the existing route-level precedent
   (`DraftPreviewSameHashSpec`, `StepSameHashRoutesSpec`); and (b) for the sites no route probe reaches, a guard that fails
   when a site bypasses the helper (e.g. a source-scan test over the named `src/main/scala` files for the
   `.map { case (k, v) => k -> PipelineRowJson.anyToJsValue(v) }` shape), with a recorded mutation showing it go red. State in
   design.md which site is covered by which proof.
2. **Complete the site list (design table, proposal Impact, tasks 1.1/2.3).** Widen task 1.1's search to
   `backend/src/main/scala/com/helio` (a named src folder) for row-to-JSON rebuilds (`row.map`/`r.map` into `JsObject`,
   `.toMap` over `fields` or `positions.order`, `VectorMap`, `groupBy` on names), and decide each hit explicitly: at least
   `SampleRowJson.encode` (via `DraftPreviewService:241`, the draft preview of a pivot step) and
   `InsightContextBuilder.scala:187` (`.toMap` over a stored row) — either in scope with a probe, or out with a stated reason
   and its main-branch measurement. List `ComputeStep:73` as a `rowToJsMap` caller, and `InsightInputsBuilder:59` /
   `PublicPanelRowsResolver:94` as `RowColumnOrder.order` callers fixed by D6. The new capability text ("code that writes ...
   a pipeline row stays linear") otherwise claims more than the change delivers.
3. **Make D2 type-correct and pin its null semantics.** `immutable.AbstractMap[String, V]` with a `MapFactory` companion
   cannot compile as described: `MapFactory[CC[_, _]]` builds `CC[K, V]` for any `K`, and the `mapFactory` override must
   return a `MapFactory[SeqMap]`-compatible factory. Specify `LinkedNameMap[K, +V]` (backing `java.util.LinkedHashMap[K, V
   @uncheckedVariance]` in a `val`, never mutated after the builder's `result()`), or drop the `MapFactory`/`mapFactory`
   claim and say what `row.map` then returns. Also specify that `get`/`contains` use `containsKey` (rows hold `null` cells, and
   `LinkedHashMap.get` returns `null` for both an absent key and a null value): add "a present null cell: `get` is `Some(null)`,
   `contains` true; an absent key: `None`" to task 3.1. Correct the rejection of a positional `TreeMap` (D2 says it "needs a
   total order over unknown keys"; `ColumnPositions.order` already is one: schema position first, then code-point order) —
   keep `LinkedNameMap` if preferred, but on the real trade-off (a later `.map` through the `Map` type stays linear), and
   note HEL-2221's precedent of a `TreeMap` for crowded maps (`StepCodecUtil:177`, `RequestNameLimits:51`).
4. **Fix D1's drop rule (and widen the margin).** "ratio <= 0.8 => not quadratic on main, dropped" can drop a genuinely
   quadratic path: HEL-2222's own table puts `ofRow` (507 ms) and the conversion (500 ms) at ~1.1x one `HashMap` of the
   names (457 ms), so a single noisy run near 0.8 would remove a quadratic path from the change. A path may be declared "not
   quadratic on main" only with growth evidence (4,000/8,000/16,000, median of 3, as HEL-2222 measured). Strongly recommended:
   pass an explicit lower `fraction` (e.g. 0.25) to `belowHashedMap` for these consumer probes — after the fix they should be
   far below 0.1, and the red and mutation runs then have a wide margin instead of ~1.1 vs 0.8. Record the medians from the
   three printed `MEASURED` lines (the helper asserts on the minimum; the AC asks for the median).
5. **Make D9's mutations able to fail.** (a) D5 `ofRow` is order-independent: replace "reverse/sort -> red" for it with a
   mutation the equality-to-`compactPrint.length` test can catch (e.g. drop the comma count), and say so. (b) For D4/D6 name
   the order mutation concretely as one that changes print order (e.g. `VectorMap` of the reversed or sorted pairs), since a
   `HashMap` rebuilt in reverse prints identically and proves nothing. (c) For D7, use group values whose float sum depends
   on order (e.g. 0.1, 0.2, 0.3 within one category: `(0.1+0.2)+0.3 != (0.3+0.2)+0.1`), plus a category whose rows arrive
   out of sorted order, so an in-group reorder or a lost sort turns the test red. Record each in mutations.md.

### Non-blocking notes

- D3: to count hashes before building, compute each `colName` once and charge `budget.chargeValue` exactly once per name in
  today's order (a precount loop that also charges, or a second string build, changes budget accounting or cost).
- D4: add one line that `transform` keeps a `SortedMap` row sorted where `row.map` would not; no such row exists today.
- D2/Risks: an ordinary Output read now builds one `java.util.LinkedHashMap` per row instead of a `VectorMap`; worth one
  ordinary-names control number in measurements.md so a constant-factor regression on the common path is visible.
- tasks.md "## Standing Constraints" is an empty heading; fill it (C1/C12/C13 etc.) or remove it.
- `java.util.HashMap`/`LinkedHashMap` treeify a bin only at capacity >= 64; harmless at 16,000 but say "up to a log" rather
  than "a logarithm per key" for small maps.
