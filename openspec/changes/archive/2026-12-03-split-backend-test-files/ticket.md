# HEL-1972: Wave 4a: split backend test files over 400 lines in domain, spark and testsupport

## Description

Sub-wave 4a of HEL-1948 (wave 4 of the file-length cleanup backlog). Owner ruling 2026-12-03: six sub-waves by
package, one PR each, a child ticket per sub-wave, 4a first.

Split every tracked Scala file over the CONTRIBUTING.md ~400-line limit under `backend/src/test` in the `domain`,
`spark` and `testsupport` packages (12 files, 9,867 lines at a6aaa3a54), with no behaviour change. `testsupport/` goes
first so that later sub-waves have a home for shared helpers. Excluded (driver ruling): `.sql` and `.json` data
fixtures.

The run's telemetry and evidence stay keyed to HEL-1948 (`.concertino/runs/HEL-1948/`); the branch, commits and PR name
HEL-1972. The parent epic's ticket id is never written anywhere in this change, the PR, the branch, commits or Linear
comments: Linear closes a referenced issue on merge, and closing the epic cascade-closes every open wave.

## Acceptance criteria (HEL-1948's, applied to the 4a files)

- Re-measure at start. Record the before and after line counts in the PR.
- Split specs by behaviour group. Every test name is kept, and the total test count does not drop: compare the
  before and after counts from `sbt testFull` (run in shards).
- `test-suite-weights.tsv` (HEL-1926) is regenerated or updated for the new suite names, so CI's backend shards stay
  balanced with real headroom. Record the shard timings from the PR's CI, and note the effect on HEL-1936.
- Shared fixtures move into helpers rather than being copied. The Scala quality check and the scalatest-name guard
  stay green.
- Every resulting file is at or under ~400 lines.
- PR title "HEL-1972 Split backend test files over 400 lines (wave 4a)"; body says "Closes HEL-1972" and
  "Part of HEL-1948".

## File list (4a, at a6aaa3a54)

- `testsupport/DraftRaceFixture.scala` 406
- `domain/steps/AggregateStepSpec.scala` 414
- `domain/connectors/ReadOnlySqlGuardSpec.scala` 434
- `spark/SparkJobSubmitterSpec.scala` 463
- `domain/steps/ConvertFormatStepSpec.scala` 485
- `domain/engine/InProcessPipelineEngineTreeWalkSpec.scala` 493
- `domain/steps/PipelineStepRequiredConfigSpec.scala` 547
- `domain/engine/AnalyzeSchemaWarningsSpec.scala` 569
- `domain/engine/SchemaInferenceEngineSpec.scala` 768
- `domain/engine/ExpressionEvaluatorSpec.scala` 856
- `domain/engine/PipelineAnalyzeServiceSpec.scala` 1,593
- `domain/engine/InProcessPipelineEngineSpec.scala` 2,839
