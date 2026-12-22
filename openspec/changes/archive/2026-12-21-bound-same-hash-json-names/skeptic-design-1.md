## Skeptic Report — design gate (round 1, skeptic-design-1.md)

Reviewed at `c3779558dd7fe3600fa52e060d63a01947b594fb` (change dir uncommitted). Probe source and output:
`.concertino/scratch/HEL-2212/SkepticProbe.scala.txt` and `skeptic-probe.txt` in the main checkout (one run each, `nice -n 19`; the probe file was
removed from the worktree afterwards).

### What I verified (with evidence)

- **Direction (D1, refuse).** Sound. Rows are immutable `Map`s rebuilt by every step; `leaves`, `jsRowToRow` and `fieldsOver` all hash the names.
- **Placement (D2).** All REST/SQL/BigQuery callers go through `detectMapPaths` (`SchemaInferenceEngine:151`, `EngineSourceLoadOps:43`,
  `SourceRefreshPreviewOps:109`) and turn its `Left` into a limit refusal. `HeaderSameHashPrefix` is already in `isLimitError`, so D7 keeps the curated text.
- **Names under map paths and in arrays are never hashed.** True: they leave as `compactPrint`, and the classifying sets become tree-bucketed.
- **D4 classification.** Identical if each name's rows are collected in row order (the coverage sum is floating point). Totals only grow, so visit order
  cannot change a refusal. The intersection claim holds: `TreeMap` key sets filter what is left.
- **Pre-refusal cost.** With `java.util` sets and an `Int` array I found no super-linear path left before the refusal.
- **D5 SQL.** `SqlReadLimitException` is curated on inference and preview (`SqlFailureMessage`) and on a run (`SqlConnectorDriver:304`).
- **D6.** Same results: Jackson objects are `LinkedHashMap`s and hold unique keys.
- **False refusal.** I found no realistic ordinary case.
- **Red-ability.** 1.1 fails today because nothing refuses. 1.2's look-up count fails today; see note 1.

### Verdict: REFUTE

The core mechanism is right. The path list is incomplete in two places I measured, and the artifacts disagree on what is counted.

### Change Requests

1. **CSV inference is missing from D5 and D8, and the hole outlives the run-time check.** D8 covers only "CSV source run". Create, URL create,
   refresh and infer use `SchemaInferenceEngine.fromCsvBytes`, which never reaches `CsvRowParser`. Measured: a CSV with 16,000 same-hash headers passes
   `CsvLimits.violation`, infers 16,000 fields in 36 ms, and is accepted. Those stored names are then hashed by analysis, for every step
   (`AnalyzeSchemaWarnings:158`, `ColumnSchemaInference:62`, `ReshapeSchemaInference`): one `toSet` of them took 345 ms, and it is quadratic, with up to
   300,000 columns allowed. So under this design such a file is accepted, its run is refused, and opening its pipeline is still slow. D8's "any later code
   that puts schema names in a set" is filed under Helio's own request bodies and does not disclose this.
   Required: decide and write down CSV create, URL create, refresh, infer and preview. Preferred: refuse there too. Those sites already call
   `CsvLimits.violation(bytes)` and already have a refusal route. Inference trims header names and the run loader does not, so say which form is checked
   at each place (the two can clash differently). Add a D8 row, a spec scenario, and tasks in 1.1, 2.3 and 3.2/3.3. If you decide not to cover it, say so
   plainly as an open path and correct the Goals.

2. **Names that pass the check are still quadratic in a Scala mutable set, and one read path does that once per row.** D5 already treats different hash
   codes sharing a bucket as an attack on `tooManySameHash`; the same names pass the new check. `RowColumnOrder.orderRow` calls `schemaNames.distinct`
   (a `mutable.HashSet`) for every row. Measured with 65,536 names, at most 2 per hash code, one 944 KB object: `detectMapPaths` 24 ms, inference 100 ms,
   but `distinct` 1,069 ms (plain names 1.4 ms) and `orderRow` 1,107 ms **for one row** (plain 20 ms). 32,768 names: 365 ms. The cost depends on the
   schema, not on the row, so one wide row beside many small ones multiplies it by the page size. It is on the Output rows read, history, insights and the public panel rows
   route. This contradicts the stated goal ("no reply ... can make reading its rows cost more than about its size") and D8's "Other steps: read rows that
   already passed".
   Required: add it to D8 and decide. Preferred: fix it here, since it is small: work out the distinct names and the set once per page, with a
   `java.util.LinkedHashSet`; add a red test and a mutation. Otherwise narrow the Goals and list it with these numbers as a reported finding. Either way,
   list the other name-keyed mutable collections (`JoinColumnNaming:37`, `LookupStep:92-93`, `AnalyzeSchemaWarnings:207`, `DraftPreviewSchema:23`,
   `FillNullStep:143`) with a verdict for each. I did not measure those.

3. **The artifacts disagree on which names count.** D2 and D3 append a hash for "every distinct name at every level", which includes a nested object
   that is itself only a parent (`Aa` in `{"Aa": {"x": 1}}`). The spec says the names counted are "the full dotted names the batch would produce", and a
   parent is never produced. Nine same-hash parents with different children are refused under D2 and must pass under the spec. Pick one. Either count a
   name only when some row holds a leaf there (non-object, map path or depth bound), or state in the spec that parents count. Add the matching boundary
   scenario to the spec and to 3.2.

4. **D2's double-count bound is wrong.** It says one name needs "at least eight dots" to be refused by itself. A name with d dots can be reached by
   2^d routes (each dot is either literal or a nesting step), so four dots give 16 routes, past the limit of 8. It is still pathological and may still be
   accepted, but correct the text so the accepted risk is the real one.

### Non-blocking notes

1. Task 1.2's counter should count fields visited by iteration (`iterator`, `foreach`, `keySet`) as well as `get`. A version that moves the row search
   from `get` to iteration would otherwise pass.
2. Say in D4 that rows are collected in row order.
3. State whether a SQL result with clashing labels and zero rows is refused. The spec reads as yes; "before the first row" reads either way.
4. `orderRow` also builds `schemaNames.toSet` per row, so ordinary wide schemas already pay rows x columns there. The per-page fix in item 2 removes that.
5. D9 is plausible from the code I read, but I did not verify each time limit. Task 1.3 must.
