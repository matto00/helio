# HEL-1975: Wave 4d: split backend test files over 400 lines in services (patchsets, workspace, assistant, sources)

## Description

Sub-wave 4d of HEL-1948 (wave 4 of the file-length cleanup backlog). Owner ruling 2026-12-03: six sub-waves by
package, one PR each.

Split every tracked Scala file over the CONTRIBUTING.md ~400-line limit under `backend/src/test` in
`services/patchsets`, `services/workspace`, `services/assistant` and `services/sources` (16 files, 10,309 lines at
a6aaa3a54; re-measured identical at the base 7856c18dc), with no behaviour change. HEL-1948's acceptance criteria
apply. Reuse the method sub-waves 4b (HEL-1973, PR #1357) and 4c (HEL-1974, PR #1360) confirmed. Runs after HEL-1907
(merged as f9c6c10da, an ancestor of the base), which edited the source specs.

The branch, commits and PR name HEL-1975 only. The parent file-length cleanup epic's ticket id is never written
anywhere in this change, the PR, the branch, commits or Linear comments: Linear closes a referenced issue on merge,
and closing that epic cascade-closes every open wave. No Linear issue other than HEL-1975 is changed by this run.

## Acceptance criteria (HEL-1948's, applied to the 4d files)

- Re-measure at start. Record the before and after line counts in the PR. Report any spec in these four packages now
  over the limit that the sub-wave proposal did not list (none at 7856c18dc).
- Split specs by behaviour group. Every test name is kept, and the total test count does not drop: compare the
  sorted multiset of full test names (and name+outcome) before and after from `sbt testFull` (run in exact-partition
  shards), plus the CI JUnit artifacts of a base run and the PR run.
- `backend/project/test-suite-weights.tsv` (HEL-1926) updated for the new suite names with times from the PR's own CI
  run plus max(1.0 s, measured per-class setup), so CI's backend shards stay balanced under the 660 s ci-sbt deadline
  (560 s acceptance signal). Record the shard timings from the PR's CI, and note the effect on HEL-1936.
- Shared fixtures move into helpers rather than being copied. The Scala quality check, the scalatest-name guard and
  `check:test-temp-dir-hygiene` stay green.
- Each suite's DB lifecycle stays per class: a split class that needs a migrated state sets it up itself or through a
  shared helper, never by relying on suite order.
- Name-pinned references to moved specs are updated in the same PR.
- Every resulting file is at or under ~400 lines. CI green.
- Test titles stay byte-identical (the lane C11 flake list matches on title).
- PR title "HEL-1975 Split backend test files over 400 lines (wave 4d)"; body says "Closes HEL-1975" and
  "Part of HEL-1948", and names no other ticket of the cleanup epic.
- HEL-1948's "fold in any open split ticket" AC: this run changes no Linear issue other than HEL-1975 (driver rule);
  any such ticket found is reported, not closed.

## File list (4d, at 7856c18dc, `backend/src/test/scala/com/helio/services/`)

- `sources/ConnectorCompletionServiceSpec.scala` 409
- `patchsets/PatchSetUndoInlineDatasetLaterWorkSpec.scala` 411
- `patchsets/PatchSetPreviewWriteParitySpec.scala` 413
- `workspace/WorkspaceSearchServiceSpec.scala` 414
- `workspace/WorkspaceContextServiceComputeColumnStatsSpec.scala` 438
- `patchsets/RefinementServiceSpec.scala` 444
- `workspace/WorkspaceContextServiceApplyBudgetSpec.scala` 447
- `patchsets/PatchSetUndoDatasetLaterWorkSpec.scala` 455
- `sources/FormAndConversationObjectDrainSpec.scala` 464
- `workspace/WorkspaceTeardownServiceSpec.scala` 567
- `sources/SourceServiceSpec.scala` 626
- `patchsets/PatchSetPreviewServiceSpec.scala` 750
- `assistant/AssistantToolExecutorSpec.scala` 772
- `sources/DataSourceServiceSpec.scala` 1,104
- `workspace/WorkspaceContextServiceSpec.scala` 1,249
- `patchsets/PatchSetApplyServiceSpec.scala` 1,346
