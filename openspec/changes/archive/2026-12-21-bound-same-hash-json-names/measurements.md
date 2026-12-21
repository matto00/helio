# Measurements on c3779558d (before any change)

Ryzen 5 7600X, Java and sbt as in the repo build, `nice -n 19`, two other lanes running. Source and full output: `measurement-runs/`. One run each; read the growth, not the last digit.

## Names that share one hash code (one object, 36-character names)

| Step | 4,000 | 8,000 | 16,000 | 16,000 ordinary names |
| -- | -- | -- | -- | -- |
| spray-json parse | 1.6 ms | 3.7 ms | 6.9 ms | 6.4 ms |
| Jackson `readTree` | 5.0 ms | 8.0 ms | 12.0 ms | 9.8 ms |
| `detectMapPaths` | 28 ms | 116 ms | 503 ms | 13 ms |
| `jsRowToRow` | 75 ms | 399 ms | 1,602 ms | 12 ms |
| `inferSchemaFromRows` | 140 ms | 760 ms | 3,288 ms | 34 ms |
| `Vector.distinct` | 26 ms | 103 ms | 514 ms | 2 ms |
| `toSet` | 25 ms | 110 ms | 504 ms | 1 ms |
| `java.util.HashSet` | 4 ms | 1.4 ms | 3.2 ms | 1 ms |
| convertformat csv to json, one row | 24 ms | 90 ms | 334 ms | 14 ms |
| convertformat json to csv, one object | 83 ms | 314 ms | 1,319 ms | 18 ms |
| CSV loader, one data row | 32 ms | 146 ms | 565 ms | 6 ms |
| dataset rows, one row | 41 ms | 194 ms | 721 ms | 3 ms |

- Parsing is not affected. 180,000 such names (8 MB) parse in 198 ms, against 98 ms for ordinary names.
- The names need not be in one object: 1,000 rows of 8 same-hash names each took 339 ms in `detectMapPaths`, 703 ms to infer.
- The parsed object's own map is a `TreeMap` (spray-json 1.3.6), which orders names and does not hash them.

## Ordinary names, different in every row

| Rows x names per row | Reply | `detectMapPaths` | building all the rows |
| -- | -- | -- | -- |
| 1,000 x 20 | 230 KB | 0.84 s | 14 ms |
| 2,000 x 20 | 482 KB | 3.7 s | 23 ms |
| 4,000 x 20 | 986 KB | 16.3 s | 29 ms |
| 2,000 x 100 | 2.5 MB | 26.8 s | 78 ms |
| 4,000 x the same 20 | | 20 ms | |

Four times the work for twice the reply.

## The check itself

- `tooManySameHash` on 16,384 names with 16,384 DIFFERENT hash codes that share a bucket of its `mutable.HashMap[Int, _]`: 255 ms, against about 4 ms for 16,000 ordinary names. The same names in `java.util.HashSet`: 12 ms.
- Sorting 750,000 hash codes: 2.2 ms (nearly ordered input).

## How many ordinary names can share a hash code

Letters and digits, upper and lower case: every 2-character name, 3; every 3-character name (238,328 of them), 9; 100,000 random names of 4, 5 and 20 characters: 4, 3 and 2.

## Values, not names

`groupBy` over 16,000 same-hash strings: 2,196 ms, against 14 ms.

## Names that pass the check but share a bucket (design gate round 1, skeptic's probe)

65,536 names, at most 2 per hash code, one 944 KB object: `detectMapPaths` 24 ms, inference 100 ms, `Vector.distinct` 1,069 ms, `RowColumnOrder.orderRow` 1,107 ms for one row (ordinary names: 20 ms). 32,768 names: 365 ms.

Design gate round 2, skeptic's probes (at most 8 names per hash code, 65,536 names):

| | chosen names | ordinary names | `java.util.LinkedHashSet` |
| -- | -- | -- | -- |
| join column naming, 5 right rows (5.9 MB) | 22.4 s | 0.10 s | 0.04 s |
| join column naming, 1 wide row and 20,000 narrow (4.8 MB) | 36.2 s | 0.03 s | 0.03 s |
| new dataset's column order, 5 rows | 21.7 s | 0.03 s | |

One `distinct`: 65,536 names 2.2 s; 131,072 names 4.3 s; 196,608 names (3.5 MB) 6.4 s.

Design gate round 3, skeptic's probes, ordinary names:

- `OutputSummaryReducer.summarize`, one Output: 1,000 x 20 own names 1.0 s; 2,000 x 20 3.8 s; 4,000 x 20 (1.07 MB) 14.9 s.
- `InsightContextBuilder.rowJson`, one row: 8,000 columns 115 ms; 16,000 487 ms; 32,000 (725 KB) 2,220 ms.

## Task 1.3: D8 and D9 checked against the code (executor, on c3779558d, before any implementation)

Nothing contradicts the design. Findings, with `backend/src/main/scala/com/helio/` paths:

- **Every flattening caller goes through `detectMapPaths`:** `domain/engine/EngineSourceLoadOps.scala:43` (a run's REST, SQL and BigQuery load), `domain/engine/SchemaInferenceEngine.scala:151` (`inferSchemaFromRows`, also behind `domain/connectors/RestApiConnectorDriver.scala:214` and `:385`), `services/sources/SourceRefreshPreviewOps.scala:109` (preview). No other caller.
- **AnalyzeWithAi reply bound (D8):** the reply's keys become a Scala set at `domain/steps/AnalyzeWithAiStep.scala:129-135`; the reply is capped by the model's output limit, `maxOutputTokens` = 4096 by default (`infrastructure/ai/ClaudeConfig.scala:39`, `CLAUDE_MAX_TOKENS` overrides it), and a reply whose keys differ from the at most 50 declared ones (`domain/steps/AnalyzeWithAiConfig.scala:30`) fails. Not affected. (Its error text quotes the reply's undeclared keys: an existing text, outside this ticket.)
- **JSON columns are never parsed:** `domain/connectors/SqlRowReader.scala:95-125` reads every non-numeric, non-boolean column with `getString` into one `JsString`; BigQuery's reader (`domain/connectors/BigQuery*.scala`) has no parse call. Not affected.
- **D8a, fresh search** (`distinct`, `groupBy`, `diff`, `toSet`, `mutable.*` over `domain`, `services`, `infrastructure`): every call site of the table is where the table says (`RowColumnOrder.scala:19,27,31`, `DraftPreviewSchema.scala:22`, `JoinColumnNaming.scala:37` called from `JoinStep.scala:66`, `DataSourceWriteBackOps.scala:140`, `ColumnClassifier.scala:58-60`, `AnalyzeSchemaWarnings.scala:162,207,248`, `MultiInputSchemaInference.scala:46`). The sites that take names from a step's own config (`LookupStep.scala:90-93`, `StepSchemaInference.scala:75-76`, `FillNullStep.scala:143`, `AnalyzeWithAiConfig.scala:71`, `DatasetSchemaMigration.scala:65-79`) are config-written, as the table says. **Nothing found that the table misses.** Two sites beside the table, both over cell VALUES and so inside D8's "Values" finding: `PipelineRowJson.scala:127` (`staticColumnRuntimeType`: at most three kinds), `AssertStep.scala:198` (values).
- **D9, where the time limits stop:** the REST body is read with `toStrict(timeout, limit)` at `domain/connectors/RestRequestIssuer.scala:132`, with a body timeout of at most 30 s (`RestPagedFetch.scala:75`, `RestRequestIssuer.scala:60`); the whole paged read has a 120 s budget (`RestPagination.scala:50`: `TotalTimeout`), checked between pages (`RestPagedFetch.scala:56`, `overdue`). The SQL read has a 30 s deadline (`SqlReadTimeoutSeconds`), armed at `SqlRowReader.scala:55-59` and checked per row at `:130`. Flattening, inference and row building all run after those (`EngineSourceLoadOps.scala:43` takes rows already read), on a pool thread, and nothing there reads a deadline. **The 30-second limits do not cover this CPU work.** (Beside D9's text: the paged read's own budget is 120 s, not 30 s; the 30 s is the single body read.)

## Task 3.4: after-change numbers (executor, probe `Hel2212After`, one worker, `nice -n 19`)

Probe source: `measurement-runs/Hel2212After.scala.txt`. Raw output after the change: `measurement-runs/after-change-output.txt`; the same probe on `c3779558d` (a detached worktree, removed after): `measurement-runs/base-c3779558d-output.txt`. Milliseconds, one run each (the ordinary table three times).

| Row | before (c3779558d) | after |
| --- | --- | --- |
| same-hash 4,000 names: `detectMapPaths` | 33 (read) | 6 (refused) |
| same-hash 8,000: `detectMapPaths` / `inferSchemaFromRows` | 104 / 683 | 6 / 5 (refused) |
| same-hash 16,000: `detectMapPaths` / `inferSchemaFromRows` | 469 / 3,200 | 12 / 12.7 (refused) |
| 180,000 same-hash names (7.4 MB): `detectMapPaths` | 154,161 (read, 2.6 minutes) | 161 (refused) |
| ConvertFormat json->csv 16,000 same-hash keys | 1,519 | 25 |
| ConvertFormat csv->json 16,000 same-hash names | 371 | 13 |
| 4,000 rows x 20 own names: `detectMapPaths` | 4,230 | 50 |
| 4,000 x 20: `inferSchemaFromRows` | 4,114 | 135 |
| 4,000 x 20: `OutputSummaryReducer.summarize` (Output 1 / Output 2; a run with two Outputs) | 6,991 / 6,627 | 118 / 57 |
| 4,000 x 20: `RowColumnOrder.order`, page of 200 rows | 2,076 | 23 |
| ordinary 25,000 rows x 60 nested fields: `detectMapPaths` (runs 1, 2, 3) | 601 / 370 / 369 | 277 / 131 / 132 |
| ordinary: building all rows (runs 1, 2, 3) | 381 / 381 / 345 | 384 / 306 / 285 |
| ordinary: `inferSchemaFromRows` | 693 | 438 |

Left slow in the probe (not paths this change covers): `jsRowToRow` with an EMPTY map-path set on 16,000 same-hash names, 1,651 ms (the same before, 1,662); it is only reachable after a refusal-free classification, which now refuses those names, and the probe calls it directly.

Pass rule (3.4): no slow row remains in the covered paths (every same-hash row is a refusal in single-digit to low-tens of milliseconds, every own-names row is under 150 ms), and the ordinary table is not slower than before: it is faster (detect 132 vs 369, infer 438 vs 693, build 285-384 vs 345-381, within noise). Pass.

### Jackson, corrected (deviation from D8's "Parsing" row)

First reading, a probe that parsed the same names twice, said Jackson is unaffected. A fresh-JVM first parse of same-hash names is slow once: `Hel2212Jackson` (`measurement-runs/jackson-output.txt`) shows 8,192 same-hash names at 477 ms on the first parse in a JVM and 10 ms from then on, for every later size (65,536 names: 59 ms; ordinary names of the same count: 33 ms). So the cost is a one-off warm-up of the JIT and the symbol table, does not grow with the names, and is not quadratic (my first reading of 1 s for 32,768 was that same one-off). No change to Jackson's configuration was kept; `ConvertFormatStep` uses its default mapper, and `SameBucketWorkSpec` pays the warm-up before its measured calls.
