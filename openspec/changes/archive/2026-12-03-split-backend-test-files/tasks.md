## Standing Constraints

- [C1] Before every recorded test run, move all `backend/target/**/test-reports` dirs aside (recorded); cross-check each run's XML counts against ScalaTest's own summary in the captured log, re-run on mismatch
- [C2] Verbatim proof is per test (body by full test name), plus a line multiset for non-test code per original file
- [C3] Split classes building `engine`/`restEngine`/`typedSystem` keep `HelioRouteTest`; no new implicit `ExecutionContext`

## 1. Backend: baseline (before any file moves)

- [x] 1.1 Re-measure the twelve files' line counts at the base; commit `evidence/line-counts-before.txt`
- [x] 1.2 Run the affected set (twelve files' suites + four `DraftSave*Spec`) with `testOnly` per C1; record per-suite counts and sorted full test names
- [x] 1.3 Run full `sbt testFull` in exact-partition shards (each shard < 600 s) per C1; record per-shard and total counts and sorted full test names
- [x] 1.4 Commit the baseline records (with the summary cross-checks) as `.txt` under `evidence/` before any split commit

## 2. Backend: splits (design D1-D4)

- [x] 2.1 Split `testsupport/DraftRaceFixture` (public API unchanged)
- [x] 2.2 Split `domain/steps`: `PipelineStepRequiredConfigSpec`, `ConvertFormatStepSpec`, `AggregateStepSpec`
- [x] 2.3 Split `domain/connectors/ReadOnlySqlGuardSpec` and `spark/SparkJobSubmitterSpec`
- [x] 2.4 Split `ExpressionEvaluatorSpec`, `SchemaInferenceEngineSpec`, `AnalyzeSchemaWarningsSpec`, `InProcessPipelineEngineTreeWalkSpec`
- [x] 2.5 Split `PipelineAnalyzeServiceSpec`
- [x] 2.6 Split `InProcessPipelineEngineSpec`
- [x] 2.7 Move shared helpers to support files (D2); no helper duplicated across files
- [x] 2.8 Update name-pinned references found by a whole-repo `git grep -w` (D7)
- [x] 2.9 Update `backend/project/test-suite-weights.tsv` for removed and new suite names (D6, first pass)

## 3. Tests: proof (design D5)

- [x] 3.1 Re-run the affected set per C1; commit the empty full-name multiset diff and the redistribution table
- [x] 3.2 Re-run full `sbt testFull` in the same shard count per C1; commit totals equal to baseline
- [x] 3.3 Commit the per-test body check and per-file non-test line check (C2), every difference explained
- [x] 3.4 Commit `evidence/line-counts-after.txt`: every touched or new file at or under 400 lines
- [x] 3.5 `check:scala-quality`, the source-scanning guard specs (D5.4), summary guard and pre-commit hook green
- [x] 3.6 After the PR's first green CI: refresh EVERY touched weights row from that run (D6); record shard step times
