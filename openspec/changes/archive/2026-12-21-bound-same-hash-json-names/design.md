## Context

See ticket.md and measurements.md. A pipeline row is a Scala `Map[String, Any]`, and every step reads and rebuilds it. Scala's hashed maps keep names with one hash code in a plain list, so n such names cost n² comparisons on every build. `JsonFlattener.detectMapPaths` is the only way to flatten a batch (HEL-2205): the engine's REST, SQL and BigQuery loads, schema inference, and preview all call it first, and its refusal is a `Left` that each caller already turns into the read-limit answer.

## Goals / Non-Goals

Goals: building rows, inferring a schema and previewing cost about the size of the reply, file, query result or dataset (times a logarithm), whatever its names are; nothing that runs once per ROW over the column names is worse than that; refusals use the existing routes; ordinary reads unchanged. Non-goals: proposal.md, and names written in a config or request body (D8).

## Decisions

**D1. Refuse; do not try to read such names.** Making `detectMapPaths`, `leaves` and inference linear is possible (ordered maps). It would not help: the row that comes out is a hashed map that every later step rebuilds, so a run would still be quadratic. Changing the row type everywhere is a different ticket. Refusal is also what header rows and BigQuery do (HEL-2203). The limit is the existing `MaxSameHashNames`: at most 8 different names per hash code.
- What it refuses by accident: nothing found in practice. The densest ordinary set tried, every 3-character name of letters and digits (238,328 columns), reaches 9; 100,000 random short names reach 4 (measurements.md).

**D2. Where, and what is counted.** In `detectMapPaths`, over the whole batch. The names counted are the full dotted names of the columns the batch produces, because those are the keys of a row and of a schema. A name is counted when some row holds a leaf there: a value that is not an object, a path classified as a map, or anything at the last level. A name that is only the parent of nested fields is not a column and does not count. The classifying pass already meets every distinct name at every level once per batch (not once per row), so it covers:
- one object, the union across rows (8 per row, thousands in all), nested objects, and names that clash only once the parent's name is in front;
- the last level, whose names are leaves;
- not what is under a path classified as a map, or inside an array: those become one JSON text and are never a map's keys.
A name reached by two routes (a literal `a.b` beside `a` → `b`) can count once per route, as in HEL-2205's totals. A name with d dots has up to 2^d routes, so nine routes to one name need at least four dots, and a batch that spells the same column nine different ways through literal dots and nesting. Such a batch is refused; it is not a shape any real reply has, and today it silently keeps one of the nine values. Accepted. A literal dotted key classified as a map hides the nested fields of the same name, which are still counted; also accepted.

**D3. How it is counted.** The pass appends one `Int` per counted name to a growable array, sorts the array at the end, and looks for a run of nine equal numbers. No outside name goes into the check's own hash table, and sorting integers has no bad input a sender can use. A nested name's hash code is worked out from the parent's hash and the characters of the key (`h * 31 + c`, what `String.hashCode` does), following the code's rule that a field under an empty top-level key gets no leading dot; no name is built. The memory is 4 bytes per distinct name.
- Before the count is known, the pass must not itself build a Scala hashed set. Today it builds three: the keys of a level, the union of a candidate's keys, and the set of map paths. They become `java.util` hash collections, which turn a crowded bucket into a tree ordered by the string itself, so one lookup costs a logarithm whatever the names are (measured: 3 ms for 16,000 same-hash names against 504 ms). The result becomes the returned `Set[String]` only after the check has passed.
- Order of refusals: HEL-2205's length limits stop the pass as they do now; the hash check comes after classifying and before the walk pass, which looks names up in the finished set.

**D4. Classifying takes time in step with the batch.** Today, for each distinct name of a level, every row is searched for it: rows × names. Replace this with one pass over the level's rows that collects, per name, the rows whose value is an object. Rows are collected in row order, because the map rule's coverage is a floating-point sum. Same map rule, same recursion, same totals; only the order in which names are visited changes, and nothing depends on it. The intersection of key sets is already bounded by the keys: each step scans what is left, never more than the previous row's keys. This is a fix, not a limit: such replies are ordinary (data keyed by id), and they now load (and run: D8b).

**D5. Column names that become a row's keys before flattening.** These paths hash the names while building rows, so a check in `detectMapPaths` is too late or never reached. Each gets `tooManySameHash` once, before the first row:
- SQL (`SqlRowReader.loop`): the result's column labels, before the first `next()`, so a result with no rows is refused too; thrown as `SqlReadLimitException`, the read's own refusal, which aborts the connection and is already curated on every route.
- CSV: the header, checked in `CsvLimits.violation`, which every CSV consumer already calls first: upload create, URL create, infer, refresh (upload and URL), preview, and the engine's load. So a file is refused when it is added, and no schema with such names is stored (analysis would hash the stored names again for every step: one `toSet` of 16,000 took 345 ms, design gate round 1). Inference trims header names and the run loader does not, so both forms of the names are checked, each on its own. The header is decoded only after the size checks pass. The two URL paths answer the fixed `CsvLimits.message` today and must answer `violation`'s own text. The services answer 413 as for every CSV limit; the engine fails with `SourceReadLimitException` naming the source, as for the other limits here (its message for the size limits does not change). `CsvObjectRows` does not call `violation` (its caps are parameters), so it calls the same header check itself.
- Dataset (`EnginePreReadOps.parsePre`): the declared columns, same exception.
`tooManySameHash` itself changes its outer map to `java.util.HashMap`: today 16,384 different hash codes chosen to share a bucket make it 60 times slower than ordinary names, and a CSV header can hold 300,000. One line; its answer is unchanged.

**D6. ConvertFormat reads in step with the cell; it does not refuse.** Its output is text, not a row of those names, and Jackson's own objects are `LinkedHashMap`s (tree buckets), so the only slow parts are ours. The duplicate-header check uses a `java.util.HashSet`. The key-set comparison becomes "same number of keys, and has every key of the first object", asked of the Jackson object. Same results and same errors, in the same order.

**D7. Message.** A flattening refusal starts with the existing `HeaderSameHashPrefix`, so `isLimitError` already matches it: "Too many column names share one hash code (more than 8 of them); set the root selector to a part of the response without these names". SQL, CSV and dataset use the existing `HeaderSameHashMessage` ("rename some columns"). Neither holds a name. `SourceReadLimits` gains one constant (HEL-2211 may be editing that file).

**D8. Paths checked.**

| Path | Where names become keys | Covered by |
| -- | -- | -- |
| REST run, inference, refresh, infer, proposal analysis, preview | `detectMapPaths` | D2-D4 |
| REST header rows | `RestRowShape` | HEL-2203 |
| SQL run, inference, preview | `SqlRowReader` | D5 |
| BigQuery | `sameHashRefusal`, before rows | HEL-2203 |
| BigQuery and SQL JSON columns | stay text in one cell; never parsed | not affected |
| Object formats JSON, NDJSON, Parquet | parsed objects are ordered maps; names are hashed only by whoever flattens them, through `detectMapPaths` | D2 (no connector calls this layer yet) |
| CSV create, URL create, infer, refresh, preview, run | `CsvLimits.violation`, before inference or the loader | D5 |
| Object format CSV | `CsvObjectRows` | D5 |
| Dataset run | `parseStaticRows` | D5 |
| Output rows, history, insight and public panel reads | `RowColumnOrder`, per row | D8a |
| Draft preview columns | `DraftPreviewSchema`, per row | D8a |
| Text, PDF, image | fixed column names | not affected |
| Webhook source | does not exist | - |
| ConvertFormat step | D6 | D6 |
| AnalyzeWithAi step | the reply's keys go into a set; the reply is bounded by the model's output limit (a few thousand tokens) and must match at most 20-odd declared names | not affected (verify the bound in task 1.3) |
| Other steps | read rows that already passed; `pivot` makes names from values | values: see below |
| Parsing (spray-json 1.3.6, Jackson) | ordered map; tree buckets | not affected: 8 MB of such names parses in 0.2 s (Jackson: a one-off first-parse warm-up of about 0.5 s, not growing with the names; measurements.md, "Jackson, corrected") |

**D8a. Work done per row over the column names.** Design gate round 1 found that names which pass the new check (at most 8 per hash code, but thousands of different hash codes in one bucket) still make a Scala MUTABLE hashed set slow: 65,536 names took 1.1 s in `RowColumnOrder.orderRow`, for each row of a page. Scala's immutable maps are not affected (they use all 32 bits). One small helper, `DistinctNames.of(names)`, gives the names once each in first-seen order through a `java.util.LinkedHashSet`. Every mutable collection keyed by column names (`distinct`, `groupBy`, `diff` and `mutable.*` searched over the main sources), by call site:

| Call site | What it is given | Decision |
| -- | -- | -- |
| `RowColumnOrder.orderRow`, `columns` (Output rows, history, insight, public rows) | the schema's names, again for every row | Fixed: a name-to-position `java.util.HashMap` once per page, and each row orders its own fields by position, so a row costs its own size and not the schema's. Same order, byte for byte |
| `DraftPreviewSchema.of` | every row's names | Fixed: `java.util.LinkedHashMap` |
| `JoinColumnNaming.resolveWithKey` from `JoinStep` | every right-hand ROW's names (`rightRows.flatMap(_.keys)`), 22 to 36 s for a 5 MB source | Fixed: the helper |
| the same from join analysis (`MultiInputSchemaInference`, `AnalyzeSchemaWarnings`) | the schema's names, once per join step and call | Fixed with it, and `AnalyzeSchemaWarnings`' own `distinct` beside it |
| `DataSourceWriteBackOps.newDatasetSourceAction` | every row's names, inside a transaction holding locks, 22 s for 5 rows | Fixed: the helper |
| `ColumnClassifier.classify` (first run) | a CSV's header, once | Fixed: `java.util.HashSet` (one word) |
| `RestRowShape.names` | header names, once, at most 1,000 | Not changed: bounded |
| `LookupStep`, lookup analysis, `StepSchemaInference`, `FillNullStep`, `AnalyzeWithAiConfig`, `DatasetSchemaMigration`, `FormPanel` | names written in a step's, dataset's or form's own config, not read from a source | Not changed: the request-body finding below |
| `WorkspaceContextJoinHints` | at most 40 names per Output | Not changed: bounded |

**D8b. The same row search elsewhere on the run and read paths.** Design gate round 3 searched for it, with ordinary names:
- `OutputSummaryReducer.columnStats` reads every row for every name, once per Output on every successful run (`RunSucceededWritesChain`, `HistoryBaseline`): 14.9 s for the 4,000 x 20 batch. Without this, D4 would only move the cost. Fixed: one pass over the rows, in order, keeping per name the count, sum, minimum, maximum and whether every non-blank cell is a number; then the names are sorted. The sum adds in row order from 0.0 and minimum and maximum use the same `Double` ordering as today, so the JSON is the same.
- `InsightContextBuilder.rowJson` searches the column list for every field of a row (one row of 32,000 columns: 2.2 s, up to 50 rows). Fixed: the head's name-to-position map is built once (the one `RowColumnOrder` uses, or the same shape if the layers must not depend on each other), and a row orders its own fields by it.

After this, no mutable hashed collection is left that is given names from a source without a small bound. The executor repeats the search (task 1.3) and reports any call site missing from this table before building.

Reported, not fixed here:
- *Helio's own request bodies.* Parsing them is safe. Turning them into `Map[String, String]` is not: 16,000 same-hash names in one map cost 0.9 s, and a body may be 8 MB. It applies to REST source `headers` and `parameters`, `rename` and `cast` configs, dataset column lists, and any later code that puts schema names in a set. Many places, so not a small fix.
- *Rows x all columns.* `newDatasetSourceAction` fills every column for every row, so rows that share no names cost rows x columns there with ordinary names too. It is so today; D4 makes such batches faster to load and so easier to bring there.
- *Names cut short.* `InsightContextBuilder.rowJson` cuts names to 200 characters before putting them in a map, so names that differ only later can share a hash code: one row of 16,000 (3.4 MB) takes 1.3 s, up to 50 rows, on an insight Output or an Ask question.
- *Values.* `groupBy` over 16,000 same-hash cell values takes 2.2 s; `aggregate`, `groupby`, `pivot`, `join`, `lookup` and `dedupe` group by values.

**D9. The 30-second limits do not cover this work.** The REST limit is on receiving the body (`toStrict`); a paged read's budget is checked between pages; the SQL deadline is checked per row while reading, and not while flattening. All of the CPU work here happens after them, on a pool thread, and nothing interrupts it. A browser gets its own time-out after 20 s, and the work goes on. This is why the size of the work has to be bounded. To be written on the ticket at delivery. Task 1.3 confirms it against the code, with line references.

## Risks / Trade-offs

- Names with different hash codes that share a bucket still pass, and Scala's mutable maps are slow on them (one `distinct`: 2.2 s for 65,536 names, 6.4 s for 196,608, a 3.5 MB reply) → every call site given a source's names is listed and fixed or bounded (D8a). New code can bring the problem back; the helper's comment says when to use it.

- A saved source whose names already clash stops loading → only possible with chosen names; the message says what to do.
- The refusal text differs by path ("set the root selector" against "rename some columns") → each names what that user can do.
- A CSV with clashing headers that was stored before this change can no longer be previewed or run → same as a stored file over a size limit today.

## Migration Plan

None. Revert the commit to roll back.
