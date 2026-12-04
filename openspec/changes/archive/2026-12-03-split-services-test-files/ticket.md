# HEL-1974: Wave 4c: split backend test files over 400 lines in services (pipelines, proposals, alerts, auth)

## Description

Sub-wave 4c of HEL-1948 (wave 4 of the file-length cleanup backlog). Owner ruling 2026-12-03: six sub-waves by
package, one PR each.

Split every tracked Scala file over the CONTRIBUTING.md ~400-line limit under `backend/src/test` in
`services/pipelines`, `services/proposals`, `services/alerts` and `services/auth` (14 files, 10,069 lines at
a6aaa3a54; re-measured identical at the base db252ac8c), with no behaviour change. HEL-1948's acceptance criteria
apply. Reuse the method sub-waves 4a (HEL-1972, PR #1354) and 4b (HEL-1973, PR #1357) confirmed.

The branch, commits and PR name HEL-1974 only. The parent file-length cleanup epic's ticket id is never written
anywhere in this change, the PR, the branch, commits or Linear comments: Linear closes a referenced issue on merge,
and closing that epic cascade-closes every open wave.

## Acceptance criteria (HEL-1948's, applied to the 4c files)

- Re-measure at start. Record the before and after line counts in the PR. Report any spec in these four packages now
  over the limit that the sub-wave proposal did not list (none at db252ac8c). `RowCapRunSpec` (202 lines) is out of
  scope.
- Split specs by behaviour group. Every test name is kept, and the total test count does not drop: compare the
  sorted multiset of full test names (and name+outcome) before and after from `sbt testFull` (run in exact-partition
  shards), plus the CI JUnit artifacts of a base run and the PR run.
- `backend/project/test-suite-weights.tsv` (HEL-1926) updated for the new suite names with times from the PR's own CI
  run plus max(1.0 s, measured per-class setup), so CI's backend shards stay balanced under the 660 s ci-sbt deadline.
  Record the shard timings from the PR's CI, and note the effect on HEL-1936.
- Shared fixtures move into helpers rather than being copied. The Scala quality check, the scalatest-name guard and
  `check:test-temp-dir-hygiene` stay green.
- Each suite's DB lifecycle stays per class: a split class that needs a migrated state sets it up itself or through a
  shared helper, never by relying on suite order.
- Name-pinned references to moved specs are updated in the same PR.
- Every resulting file is at or under ~400 lines. CI green.
- Test titles stay byte-identical (the C11 flake list matches on title; `AuthoringTelemetrySpec` "accepts rejected and
  emits a correlated telemetry line" is a candidate flake).
- PR title "HEL-1974 Split backend test files over 400 lines (wave 4c)"; body says "Closes HEL-1974" and
  "Part of HEL-1948", and names no other ticket of the cleanup epic.

## File list (4c, at db252ac8c, `backend/src/test/scala/com/helio/services/`)

- `pipelines/PipelineRunGuardIntegrationSpec.scala` 408
- `alerts/AlertRuleServiceSpec.scala` 410
- `auth/AuthServiceSpec.scala` 441
- `pipelines/PipelineScheduleServiceSpec.scala` 441
- `pipelines/FireTimeRunConfigGateSpec.scala` 456
- `alerts/AlertEvaluationServiceSpec.scala` 494
- `pipelines/AutoRunTriggerServiceSpec.scala` 496
- `pipelines/PipelineRunEditorPersistenceSpec.scala` 528
- `proposals/AuthoringTelemetrySpec.scala` 535
- `pipelines/PipelineRunServiceTerminalOrderingSpec.scala` 642
- `pipelines/PipelineCreateTransactionalSpec.scala` 734
- `pipelines/PipelineCycleDetectionServiceSpec.scala` 815
- `proposals/DashboardAuthoringServiceSpec.scala` 932
- `pipelines/PipelineRunServiceSpec.scala` 2,737
