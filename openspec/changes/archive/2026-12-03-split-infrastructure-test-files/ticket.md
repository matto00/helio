# HEL-1973: Wave 4b: split backend test files over 400 lines in infrastructure

## Description

Sub-wave 4b of HEL-1948 (wave 4 of the file-length cleanup backlog). Owner ruling 2026-12-03: six sub-waves by
package, one PR each.

Split every tracked Scala file over the CONTRIBUTING.md ~400-line limit under `backend/src/test` in the
`infrastructure` package (13 files, 8,744 lines at a6aaa3a54; re-measured identical at 0af9138a6), with no behaviour
change. HEL-1948's acceptance criteria apply. Reuse the method sub-wave 4a (HEL-1972, 7b35f39db) confirmed.

The branch, commits and PR name HEL-1973 only. The parent file-length cleanup epic's ticket id is never written
anywhere in this change, the PR, the branch, commits or Linear comments: Linear closes a referenced issue on merge,
and closing that epic cascade-closes every open wave.

## Acceptance criteria (HEL-1948's, applied to the 4b files)

- Re-measure at start. Record the before and after line counts in the PR.
- Split specs by behaviour group. Every test name is kept, and the total test count does not drop: compare the
  sorted multiset of full test names before and after from `sbt testFull` (run in exact-partition shards), plus the
  CI JUnit artifacts of a base run and the PR run.
- `backend/project/test-suite-weights.tsv` (HEL-1926) updated for the new suite names with times from the PR's own CI
  run, so CI's backend shards stay balanced under the 660 s ci-sbt deadline. Record the shard timings from the PR's
  CI, and note the effect on HEL-1936.
- Shared fixtures move into helpers rather than being copied. The Scala quality check and the scalatest-name guard
  stay green.
- Each suite's DB lifecycle stays per class: a split class that needs a migrated state sets it up itself or through a
  shared helper, never by relying on suite order.
- Name-pinned references to moved specs are updated in the same PR.
- Every resulting file is at or under ~400 lines. CI green.
- PR title "HEL-1973 Split backend test files over 400 lines (wave 4b)"; body says "Closes HEL-1973" and
  "Part of HEL-1948", and names no other ticket of the cleanup epic.

## File list (4b, at 0af9138a6, `backend/src/test/scala/com/helio/infrastructure/persistence/`)

- `RlsSharingAwareTablesSpec.scala` 410
- `alerts/AlertEventRepositorySpec.scala` 411
- `RlsPrivilegedDmlSpec.scala` 463
- `V98PipelineRootsMigrationSpec.scala` 467
- `FlywayNonSuperuserMigrationSpec.scala` 499
- `V100ZeroRootGuardNonSuperuserSpec.scala` 564
- `sources/ConnectorRepositorySpec.scala` 605
- `pipelines/PipelineRunRepositorySpec.scala` 736
- `sources/DataSourceReferenceGuardNonSuperuserSpec.scala` 740
- `pipelines/PipelineStepRepositorySpliceSpec.scala` 799
- `sources/DataSourceRepositorySpec.scala` 897
- `pipelines/V94OutputsMigrationSpec.scala` 1,069
- `RlsOwnerTablesSpec.scala` 1,084
