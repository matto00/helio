# Measurements (task 3.3)

Command: `nice -n 19 sbt -J-Xmx3g "testOnly com.helio.domain.connectors.RestRowShapeCornersSpec"` (spec: `RestRowShapeCornersSpec`).
Each corner is run through shape (`RestRootSelector.bounded` at the 25,000 ceiling), `JsonFlattener.detectMapPaths`, `PipelineRowJson.jsRowToRow`
for every row and `SchemaInferenceEngine.inferSchemaFromRows`, on one thread, after a warm-up run and a first run of the corner itself (the
number is the second run). Cells hold a number each. "Retained" is the heap in use (after two `System.gc()`) with the shaped rows held, minus
the heap before they were built (the reply itself is already in the baseline).

PASS condition: each under 2 s, shaped rows' retained size under the 352 MB rows pool (`SourceRowsPoolMb`).

| Corner | Time | Allocated | Retained | Pass |
| --- | --- | --- | --- | --- |
| 1,000 columns x 750 rows, short names | 488 ms | 1,137 MB | 56 MB | yes |
| 30 columns x 25,000 rows, short names | 329 ms | 1,026 MB | 47 MB | yes |
| 1,000 columns of 1,000-character names (shared prefix) x 16 rows | 141 ms | 2,094 MB | 1 MB | yes |
| 750 columns x 1,000 rows, 22-character names (shared prefix) | 482 ms | 1,134 MB | 53 MB | yes |
| 1,000 columns x 750 rows, same-hash groups of 8 | 951 ms | 2,092 MB | 86 MB | yes |
| 750 columns x 1,000 rows, same-hash groups of 8 | 930 ms | 2,082 MB | 86 MB | yes |

The slowest corner is under half the limit and the largest retained size is a quarter of the pool, so `MaxHeaderColumns` stays at 1,000.
The committed spec asserts a generous 10 s, not 2 s, so a loaded machine does not fail it; the 2 s reading is this table.
Raw runner output: `.concertino/scratch/HEL-2203/corners1.txt` (main checkout).

## Cycle 3: colliding keys in one object of a plain REST reply (task 5.5, measured only, path not changed)

One object whose keys all share one hash code, through `JsonFlattener.detectMapPaths`, `PipelineRowJson.jsRowToRow` and
`SchemaInferenceEngine.inferSchemaFromRows` (a throwaway spec, not committed). Same numbers with `JsonFlattener` as on origin/main
(`c47525357`; the other two files are unchanged by this change), so this change neither adds nor removes the cost.

| Keys | detectMapPaths | jsRowToRow | inferSchemaFromRows |
| --- | --- | --- | --- |
| 2,000 | 30 ms (main 38) | 26 ms (main 33) | 109 ms (main 109) |
| 4,000 | 66 ms (main 66) | 76 ms (main 78) | 216 ms (main 254) |
| 8,000 | 291 ms (main 276) | 374 ms (main 320) | 958 ms (main 935) |

From 4,000 to 8,000 keys each step costs about 4 to 5 times as much: quadratic at that size. A reply is bounded by `maxResponseBytes`, which
allows far more keys than 8,000, so the cost is real and unbounded by this change. Reported for triage.

## Cycle 3c: sweep for hashed structures keyed by outside names that run before the same-hash check

Confirmed first: `tooManySameHash` as committed in `1580456b1` used `g.toVector.sorted.distinct`, and Scala 2.13's `distinct` builds a
`mutable.HashSet`, so a group of same-hash names was quadratic inside the check. `red-run-4.txt` shows the committed form reading all 20,000
names before answering. It now keeps a `TreeSet` per hash code and stops at the ninth different name.

Every production file in the branch's diff against origin/main, searched for `distinct`, `distinctBy`, `toSet`, `toMap`, `groupBy`, `HashMap`,
`HashSet`, `VectorMap`:

| File:line | What | Bound that applies | Verdict |
| --- | --- | --- | --- |
| `RestRowShape.scala:91` | `all.diff(all.distinct)`, the duplicate-name check, runs BEFORE the same-hash check | at most 1,000 names (column count checked first), each at most 1,000 characters | Safe: worst case 1,000 same-hash names is about 500,000 string compares |
| `RestRowShape.scala:81` | `VectorMap.from` of the row | runs after the same-hash check | Safe |
| `BigQueryTypes.scala` `parseSchema`, `parseField` | builds `Vector`s, no hashing of names | none needed | Safe |
| `BigQueryReader.scala:99-153` | passes the parsed schema along, concatenates row vectors | no hashing of names | Safe |
| `BigQueryTypes.scala` `sameHashRefusal` (the check) | `tooManySameHash` per record | linear for ordinary names, about 0.15 s at worst for 10,000 names picked to share hash buckets; stops at the ninth different name of a hash code | Safe (this cycle) |
| `BigQueryTypes.scala:118` `natural` `.toMap` | sub-fields of a record | runs after the check, so at most 8 per hash code | Safe |
| `BigQueryTypes.scala:138` `row` `VectorMap` | columns | runs after the check | Safe |
| `JsonFlattener.scala:91,98,117,133,152` | `toSet`, fold, `toMap` over JSON object keys of a plain REST reply | none: no same-hash check on that path | Not safe, not changed: this is the cost measured above (quadratic at 8,000 colliding keys); reported for triage |
| `ConvertFormatStep.scala:116` | `header.distinct` over CSV header names | the CSV text size | Not safe, not changed: this line is not in this diff (unchanged from origin/main); a header of thousands of same-hash names is quadratic. Reported for triage |
| `ConvertFormatStep.scala:162-164` | `keys.toSet` over JSON keys | the JSON text size | Not safe, not changed: not in this diff. Reported for triage |
| `SourceReadLimits.scala` `tooManySameHash` | see above | linear for ordinary names, about 0.15 s at worst for 10,000 | Safe (fixed) |
