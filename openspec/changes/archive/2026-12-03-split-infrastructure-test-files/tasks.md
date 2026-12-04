## Standing Constraints

- [C1] Before every recorded test run, move all `backend/target/**/test-reports` dirs aside (recorded); cross-check each run's XML counts against ScalaTest's own summary in the captured log, re-run on mismatch
- [C2] Verbatim proof is per test (body by full test name), plus a line multiset for non-test code per original file; the one restructured body (D4) has its own concatenation rule
- [C3] Every new class owns a fresh EmbeddedPostgres and its full original setup (via a shared support trait, never copied); no class depends on suite order or shares a DB; `HelioRouteTest` classes keep it and add no new implicit `ExecutionContext`
- [C4] In an original that does not clean the DB between tests (Connector, PipelineRun, PipelineStepRepositorySplice, V94, V100ZeroRootGuardNonSuperuser, DataSourceReferenceGuardNonSuperuser), a test reading DB rows/state another test wrote stays in that writer's class in original order; the executor commits, per new class, which tests now run on a fresh DB and why none depends on earlier rows
- [C5] Refreshed weight per touched row = CI JUnit time + max(1.0, measured per-class beforeAll setup); every backend CI leg's "Compile and test" step <= 560 s
- [C6] Before/after comparison also covers the multiset of (full name, outcome: succeeded/canceled/ignored)

## 1. Backend: baseline (before any file moves)

- [x] 1.1 Re-measure line counts of every Scala file under `backend/src/test/scala/com/helio/infrastructure` over 400 lines at the base; commit `evidence/line-counts-before.txt` (list any file not in `ticket.md`)
- [x] 1.2 Run the affected set (thirteen suites) with `testOnly` per C1; record per-suite counts and sorted full test names, plus per-class wall time (setup cost input for D6)
- [x] 1.3 Run full `sbt testFull` in exact-partition shards (each shard < 600 s) per C1; record per-shard and total counts and sorted full test names
- [x] 1.4 Commit the baseline records (with the summary cross-checks and procedure) as `.txt` under `evidence/` before any split commit

## 2. Backend: splits (design D1-D4)

- [x] 2.1 Split `RlsSharingAwareTablesSpec`, `AlertEventRepositorySpec`, `RlsPrivilegedDmlSpec`
- [x] 2.2 Split `V98PipelineRootsMigrationSpec` and restructure `FlywayNonSuperuserMigrationSpec` (D4)
- [x] 2.3 Split `V100ZeroRootGuardNonSuperuserSpec`, `DataSourceReferenceGuardNonSuperuserSpec`
- [x] 2.4 Split `ConnectorRepositorySpec`, `DataSourceRepositorySpec`
- [x] 2.5 Split `PipelineRunRepositorySpec`, `PipelineStepRepositorySpliceSpec`
- [x] 2.6 Split `V94OutputsMigrationSpec` (shared fixture trait, D3)
- [x] 2.7 Split `RlsOwnerTablesSpec`
- [x] 2.8 Shared lifecycle/helpers in support files (D2); no helper duplicated across files
- [x] 2.9 Update name-pinned references found by a whole-repo `git grep -w` (D7); commit the hit list
- [x] 2.10 Update `backend/project/test-suite-weights.tsv` for removed and new suite names (D6, first pass)

## 3. Tests: proof (design D5)

- [x] 3.1 Re-run the affected set per C1; commit the empty full-name multiset diff and the redistribution table
- [x] 3.2 Re-run full `sbt testFull` in the same shard count per C1; commit totals equal to baseline
- [x] 3.3 Commit the per-test body check and per-file non-test line check (C2), every difference explained
- [x] 3.4 Commit `evidence/line-counts-after.txt`: every touched or new file at or under 400 lines
- [x] 3.5 `check:scala-quality`, the source-scanning guard specs (D5.4), summary guard and pre-commit hook green
- [x] 3.6 After the PR's first green CI: refresh EVERY touched weights row from that run (D6); record shard step times and the HEL-1936 note
