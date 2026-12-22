## Skeptic Report — final gate (round 1, skeptic-final-1.md)

Reviewed HEAD `7da51b37a41055d0217bec8554049e31d7f2ed59` against the live base `d8260a94772ba6ca4579c0c0edfe515b79185792` (resolve-review-base.sh, origin/main, includes HEL-2211). Backend only; no UI, so the design step does not apply.

### What I verified (with evidence)

**Spawn guard.** assert-cwd.sh answered `READY ambient=/home/matt/Development/helio branch=bug/same-hash-json-names/hel-2212`.

**I read the code myself, not the reports.** I read the full diff of `backend/src/main` (22 files).
- `JsonFlattener.detectMapPaths`. Classification now groups each level's rows by name in one pass, using a `java.util.LinkedHashMap`. The map rule (`looksLikeMap`) uses a `java.util.HashMap`.
  - The map rule gives the same answers as before. Rows are still taken in row order, so the coverage float sum is unchanged. "The intersection is empty" is now "no name appears in every row", and that is equivalent because each row's keys are unique.
  - Column hashes are computed incrementally by `hashOfName`. It follows `walk`'s rule that a field under an empty name gets no leading dot. The codes go into an `Int` array that is sorted, and the check then looks for 9 equal values in a row. So the check is O(n log n): no Scala-hashed collection holds outside names, and nothing is quadratic.
  - The names counted are exactly the names `walk` emits: non-object leaves, map paths, objects at the depth bound, and names that are a scalar in one row and an object in another. Parents are not counted, keys under a map path or inside an array are not counted, and empty objects produce no column in either place.
  - The refusal comes before `mapPaths.asScala.toSet` and before `leaves`/`jsRowToRow`.
- Spray-json 1.3.6 parses objects into an `immutable.TreeMap`. My probe printed the class and timed the parse: 65,536 same-hash names (2.4 MB) parsed in 66 ms. So parsing happens before our check but is not itself the weak spot.
- SQL: the labels are checked before the first `next()`.
- Dataset: the declared `columns` are checked before `parseStaticRows`. The row keys are exactly those declared names (`PipelineRowJson.scala:145-153`).
- CSV: `CsvLimits.violation` checks the first line, raw and trimmed. The loader (`linesIterator`) and inference (`csvLines`, which splits on LF, CR and CRLF) break lines at the same places, so the check and the readers see the same header. Every `violation` caller now answers with its own message: the two URL paths were fixed, and the engine fails with a source-named `SourceReadLimitException`. `CsvObjectRows` calls `headerViolation` itself.
- ConvertFormat: duplicate headers are found with a `java.util.HashSet`. The key-set comparison is now "same size, and every key of the first object". That is equivalent for Jackson `ObjectNode`, whose keys are unique.
- D8a/D8b (`RowColumnOrder`/`ColumnPositions`, `DraftPreviewSchema`, `JoinColumnNaming`, `DataSourceWriteBackOps`, `ColumnClassifier`, `OutputSummaryReducer`, `InsightContextBuilder`): I traced each against the old code.
  - The order rules are the same: schema names first, deduplicated by first appearance, then the remaining names in code-unit order.
  - The summary keeps the row-order sum from 0.0. Its min/max use the same `Ordering[Double]` as `IterableOnce.min/max`, which compare with `lteq`/`gteq`, so results are identical.

**Acceptance criteria traced.**
1. *Refused quickly with a clear message, or read in linear time.* My throwaway probe (deleted afterwards; output in `.concertino/scratch/HEL-2212/skeptic-final-probe.txt`) measured:
   - 16,000 and 65,536 same-hash names: refused in 37–56 ms in `detectMapPaths`, whether in one object or spread over 2,000–8,192 rows of 8. REST infer took 40–44 ms; a REST engine load failed with `SourceReadLimitException` in 45–57 ms.
   - Clashes that exist only once a parent's name is in front (4,096 clashing parents, each with child `z`) are refused in 3–12 ms.
   - Literal dotted keys, mixed literal and nested spellings, and nesting under an empty top-level key are all refused.
   - The refusal text holds no field name (I checked the first 50 names against the load's message).
   - The fixed message names the root selector as the user's action.
2. *Every path, listed.* `design.md` D8 lists them, and I re-derived the list myself: REST (infer, preview, refresh, run), SQL, CSV (every route and the run), object-format CSV, dataset and ConvertFormat are covered. BigQuery and REST header rows were already covered by HEL-2203. I found no step that expands a JSON cell into columns; `git grep parseJson` over `domain/steps` and `domain/engine` shows only config parsing, AnalyzeWithAi and ConvertFormat. There is no webhook source type (`domain/model/DataSource.scala`).
3. *Does the 30-second limit cover this work?* `measurements.md` (Task 1.3) answers no, with line references. It cites `RestRequestIssuer.scala:132` (`toStrict`), the paged-read budget checked between pages, and the SQL deadline checked per row; flattening and row building run after all of them. This still has to be written on the ticket at delivery (orchestrator).
4. *Ordinary wide replies unchanged.*
   - `FlattenedNameUnchangedSpec` and its fixtures are not in the diff, and they pass at HEAD.
   - `SameHashUnchangedSpec` adds old-vs-new comparisons.
   - In my probe, an ordinary 2,000 x 60 nested batch took 44 ms. Same-bucket (not same-hash) sets of 16,384 and 65,536 names pass the check, and `jsRowToRow` builds the row in 68 and 110 ms.
5. *Tests fail on today's code.*
   - Red commit `1fa2c344c` holds specs and planning files only; `git show --stat` lists no `src/main` file.
   - `red-run.txt` is raw runner output: `Tests: succeeded 21, failed 31`.
   - `red-run-cycle2-classifier.txt` holds the cycle-2 red run.
   - I spot-checked the mutation runs m03, m08, m12, m20 and m24; each has failing tests in its saved output.

**Gates I re-ran at HEAD myself.** Every run used `nice -n 19 sbt -J-Xmx3g` with the lane database. The output files are in `.concertino/scratch/HEL-2212/`.
- New specs plus JsonFlattenerSpec, FlattenedNameUnchangedSpec and my probe: 77 succeeded, 0 failed.
- Route and service specs (CsvSameHashRoutesSpec, SameHashPreviewRoutesSpec, DataSourceServiceCsvSameHashSpec, NewDatasetColumnOrderSpec, FlattenedNameBoundary/BoundSeam, SourceReadLimitsSameHashSpec, RowColumnOrderSpec, OutputSummaryReducerSpec, InsightContextBuilderSpec, ConvertFormatStep/Failure, CsvLimitsSpec): 155 succeeded, 0 failed.
- The HEL-2211 merge came after evaluation 2, so I re-ran the specs where the two changes meet: `BigQuery*`, `SourceReadLimits*`, BigQuerySourceServiceSpec and RowCapReadPathsSpec. 137 succeeded, 0 failed.

**Constraints.**
- No file in the diff is over 400 lines, and `RestApiConnectorDriver.scala` is still exactly 400 lines.
- There is no migration.
- The worktree is as I found it: `git status` is clean apart from this report, and the probe file was removed.

### Verdict: CONFIRM

### Non-blocking notes
- The evaluator's full-suite shards (`shards.md`) ran at `d0e87edb2`, before the HEL-2211 merge. I covered the files both changes touch, but the full suite at HEAD will first run in CI.
- Edge case in the CSV check: inference strips trailing Unicode whitespace from the line (`stripTrailing`), while the check uses `.trim`. This can only change the last header name, so it moves the count by at most one name. It is not exploitable.
- As D2 accepts, a column reached by several routes (literal `a.b` beside nested `a`→`b`) is counted once per route. An ordinary reply never hits this.
- These are reported findings, not blockers for this ticket, and I agree with that call: Helio's own request bodies turned into `Map[String, String]`, the insight pack's 200-character truncation, and cell values in group-by, pivot, join and similar steps (design D8). They belong in follow-up triage.
- D9 ("the 30-second limits do not cover this work; the paged read's budget is 120 s") must still be posted on the ticket at delivery.
