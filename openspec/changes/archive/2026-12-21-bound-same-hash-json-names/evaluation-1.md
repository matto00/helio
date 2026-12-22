## Evaluation Report — Cycle 1 (evaluation-1.md)

Reviewed commit: `3b48a24d8513fedce42d5f7ff5d5e63ef511fc6a` against `origin/main` `88ca5c2ec`.

### Phase 1: Spec Review — FAIL

Issues:
- One "Fixed" row of design D8a is not implemented. `ColumnClassifier.classify` still puts the CSV header names in a Scala `mutable.Set`; a different line, over cell values, was changed instead (change request 1).
- Task 3.1 is ticked, but the old-vs-new comparison for the insight pack does not exist (change request 2).

Everything else checked against D8, D8a, D8b and the ticket:

| Area | Result |
| -- | -- |
| REST run, inference, preview, refresh, infer | All three callers of the flattener go through `detectMapPaths` (`EngineSourceLoadOps:43`, `SchemaInferenceEngine:151`, `SourceRefreshPreviewOps:109`) |
| SQL | `SqlRowReader:99`, before the first `next()` |
| CSV | Every consumer calls `CsvLimits.violation` before parsing: upload, URL create, infer, both refreshes, preview, run. `CsvObjectRows` calls `headerViolation`. The checked line is the same first physical line that the run loader, inference and preview use as header |
| Dataset run | `EnginePreReadOps:144`; the only caller of `parseStaticRows` in main |
| D8a other rows | `RowColumnOrder`, `DraftPreviewSchema`, `JoinColumnNaming`, `AnalyzeSchemaWarnings`, `DataSourceWriteBackOps` done as designed |
| D8b | `OutputSummaryReducer`, `InsightContextBuilder` done as designed |
| 30-second limit | Answered in measurements.md with line references; still to be written on the ticket at delivery |
| Scope, schemas, migrations | No drift; no route shape change; README and API-contract skill updated |

### Phase 2: Code Review — FAIL

Issues: change requests 1 to 3 below.

Gates run fresh by me at the reviewed commit (sbt project path line names this worktree in each run):

| Run | Result |
| -- | -- |
| `domain.engine`, `steps`, `history`, `insights`, `connectors` | exit 0, `Tests: succeeded 4377, failed 0, canceled 10` |
| `services.sources`, `firstrun`, `pipelines`, `api.routes.sources`, `api.SameHash*`, `persistence.sources` | exit 0, `Tests: succeeded 2094, failed 0, canceled 5` |
| `SameBucketWorkSpec`, `NewDatasetColumnOrderSpec`, `ClassifyWorkSpec`, 6 times with 3 busy loops running | 6 x exit 0, 17 of 17 |
| `check:scala-quality`, `openspec`, `spec-structure`, `test-temp-dir-hygiene`, `no-credential-leak`, `schemas`, `format:check` | all exit 0 |

I did not run the other backend shards. The full run at `8c11b7df2` covers them, and since then only `DataSourceCsvTextCreateOps` and `DataSourceRefreshOps` changed in main code. A full run is still owed after the fixes.

My own probes, compiled outside the worktree against the built jars:
- **Computed hash and refusal.** 60,000 random batches (empty keys, NUL, dotted keys, surrogate pairs, 11 levels deep): classification equals the old code, no wrong answer. 40,000 dense batches of clashing dotted, nested and literal names: 10,571 refused, 29,429 read, and every answer matched a brute-force count of the real leaf names.
- **Insight pack order.** 5,000 random heads: citation order and values equal the old rule. The missing test should pass at once.
- **Timing margins.** `tooManySameHash` 9 ms of 77 allowed; `orderRow` 11 of 106; draft preview 38 of 149; join naming 36 of 152; insight pack 41 to 51 ms of the fixed 500. Not flaky here, with room for a slower CI runner.

Other checks: refusals and logs quote no name (asserted at route level for REST and CSV). No file over 400 lines was created or grown (largest touched: `SourceReadLimits.scala`, 361). The mutation files are raw sbt output, and every failure count in mutations.md matches its file. The `-n` commits are disclosed with their reason.

### Phase 3: UI Review — N/A

No `frontend/**`, `ApiRoutes.scala`, `schemas/**` or canonical `openspec/specs/**` file changed. The REST and CSV answers are covered by the route specs in the second run; no server was started.

### Overall: FAIL

### Change Requests

1. **`backend/src/main/scala/com/helio/services/firstrun/ColumnClassifier.scala:45` — the header names are still in a Scala mutable set.**
   - Design D8a lists this call site ("a CSV's header, once") as fixed with a `java.util.HashSet`. Line 45 is still `val seen = mutable.Set.empty[String]`, and `seen.add(name)` runs for every header name.
   - Measured: a header of same-bucket names that `CsvLimits.violation` accepts costs 365 ms for 16,384 names and about 1.9 s for 65,536 (an 813 KB file), against 13 to 23 ms for ordinary names. A CSV header may hold 300,000 names. It is reached through the first-run build (`FirstRunDashboardService.scala:62`). Output: `/home/matt/Development/helio/.concertino/runs/HEL-2212/evidence/.concertino/scratch/HEL-2212/eval1/classifier-probe.txt`.
   - Fix: make `seen` a `java.util.HashSet[String]` and drop the unused `scala.collection.mutable` import.
   - Revert line 61 to `nonBlank.distinct.size`. That line counts the values of at most 200 sampled rows, so it was never slow, it is not in the design, and `DistinctNames` is documented as being for column names.
   - Add a test to `SameBucketWorkSpec` that classifies a same-bucket header against ordinary names. Record its raw red run on the present code, and add a mutation (`mutable.Set` restored) with its output to mutations.md.

2. **`backend/src/test/scala/com/helio/domain/engine/SameHashUnchangedSpec.scala` — the insight pack has no old-vs-new test.** Task 3.1 names "`summarize` and the insight pack: old-vs-new JSON on generated rows" and is ticked, but only `summarize` is there. Add a seeded comparison of `InsightContextBuilder.pack` with the replaced `rowJson` order (columns the row has, then the other keys sorted). Include missing and extra keys, and names longer than `maxCellChars`. Compare the citations as well as the JSON, because their ids follow the visiting order.

3. **Evidence text that does not match its files.**
   - `mutations.md`, row m09: "the repeats guard" is not among the three failures in `m09-repeats-counted.txt`. The third is `SameHashUnchangedSpec` "classify as rows x names did, on rows with disjoint names and on map-like batches".
   - `measurements.md`, after-change table: ordinary table, run 1, says 278; `after-change-output.txt` says 277.0. `inferSchemaFromRows` at 16,000 says 12; the file says 12.7.

### Non-blocking Suggestions

- `DataSourceCsvTextCreateOps.scala:122-155`: the inner `case Some` and `case None` sit at the same indent as the outer `case Right(bytes) =>`, so the two matches are hard to tell apart. Indent them as `DataSourceRefreshOps` does.
- `JsonFlattener.LevelEntry` creates an `ArrayBuffer` (16 slots) for every distinct name, scalar names included. Creating it at the first object would save memory on very wide replies.
